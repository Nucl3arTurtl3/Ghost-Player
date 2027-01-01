// Copyright (C) 2026 VesperTV contributors
// Copyright (C) 2026 Ghost Cable TV contributors
// SPDX-License-Identifier: GPL-3.0-only

package main

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"strings"
	"testing"
	"time"

	"golang.org/x/crypto/curve25519"
	"golang.org/x/net/dns/dnsmessage"
	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/conn/bindtest"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

func keyPair(t *testing.T) (priv, pub []byte) {
	t.Helper()
	priv = make([]byte, 32)
	if _, err := rand.Read(priv); err != nil {
		t.Fatal(err)
	}
	priv[0] &= 248
	priv[31] = (priv[31] & 127) | 64
	pub, err := curve25519.X25519(priv, curve25519.Basepoint)
	if err != nil {
		t.Fatal(err)
	}
	return priv, pub
}

var b64 = base64.StdEncoding.EncodeToString

// bigBody is served by the server peer: the relay must carry it intact.
var bigBody = func() []byte {
	b := make([]byte, 5<<20)
	_, _ = rand.Read(b)
	return b
}()

// serveDNS answers *.wg.test with the address given, anything else NXDOMAIN.
func serveDNS(pc net.PacketConn, at [4]byte) {
	buf := make([]byte, 1500)
	for {
		n, from, err := pc.ReadFrom(buf)
		if err != nil {
			return
		}
		var p dnsmessage.Parser
		h, err := p.Start(buf[:n])
		if err != nil {
			continue
		}
		q, err := p.Question()
		if err != nil {
			continue
		}
		known := strings.HasSuffix(strings.ToLower(q.Name.String()), ".wg.test.")
		rh := dnsmessage.Header{ID: h.ID, Response: true, Authoritative: true}
		if !known {
			rh.RCode = dnsmessage.RCodeNameError
		}
		b := dnsmessage.NewBuilder(nil, rh)
		b.EnableCompression()
		_ = b.StartQuestions()
		_ = b.Question(q)
		_ = b.StartAnswers()
		if known && q.Type == dnsmessage.TypeA {
			_ = b.AResource(dnsmessage.ResourceHeader{Name: q.Name, Class: dnsmessage.ClassINET, TTL: 60},
				dnsmessage.AResource{A: at})
		}
		out, err := b.Finish()
		if err == nil {
			_, _ = pc.WriteTo(out, from)
		}
	}
}

// serverPeer is the far end: reachable only through the tunnel, at 10.13.13.1.
func serverPeer(t *testing.T, bind conn.Bind, priv, clientPub []byte) {
	t.Helper()
	tunDev, tnet, err := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr("10.13.13.1")}, nil, 1420)
	if err != nil {
		t.Fatal(err)
	}
	dev := device.NewDevice(tunDev, bind, device.NewLogger(device.LogLevelSilent, ""))
	if err := dev.IpcSet(fmt.Sprintf("private_key=%s\npublic_key=%s\nallowed_ip=10.13.13.2/32\n",
		hex.EncodeToString(priv), hex.EncodeToString(clientPub))); err != nil {
		t.Fatal(err)
	}
	if err := dev.Up(); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(dev.Close)
	ln, err := tnet.ListenTCP(&net.TCPAddr{Port: 80})
	if err != nil {
		t.Fatal(err)
	}
	mux := http.NewServeMux()
	mux.HandleFunc("/hello", func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprintf(w, "through the tunnel to %s", r.Host)
	})
	mux.HandleFunc("/big", func(w http.ResponseWriter, r *http.Request) {
		http.ServeContent(w, r, "big.ts", time.Time{}, bytes.NewReader(bigBody))
	})
	go http.Serve(ln, mux)
	pc, err := tnet.ListenUDP(&net.UDPAddr{Port: 53})
	if err != nil {
		t.Fatal(err)
	}
	go serveDNS(pc, [4]byte{10, 13, 13, 1})
}

func pair(t *testing.T, mutate func(*tunnelConfig)) *engine {
	t.Helper()
	binds := bindtest.NewChannelBinds()
	serverPriv, serverPub := keyPair(t)
	clientPriv, clientPub := keyPair(t)
	serverPeer(t, binds[1], serverPriv, clientPub)
	c := tunnelConfig{
		PrivateKey: b64(clientPriv),
		Addresses:  []string{"10.13.13.2/32"},
		DNS:        []string{"10.13.13.1"},
		Peers: []peerConfig{{
			PublicKey:  b64(serverPub),
			Endpoint:   "127.0.0.1:1", // bindtest: the other bind
			AllowedIPs: []string{"10.13.13.0/24"},
		}},
	}
	if mutate != nil {
		mutate(&c)
	}
	e, err := startWith(c, binds[0])
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(e.dev.Close)
	return e
}

func TestUAPI(t *testing.T) {
	priv := b64(bytes.Repeat([]byte{1}, 32))
	pub := b64(bytes.Repeat([]byte{2}, 32))
	c := tunnelConfig{
		PrivateKey: priv,
		Peers: []peerConfig{{
			PublicKey:  pub,
			Endpoint:   "203.0.113.5:51820",
			AllowedIPs: []string{"0.0.0.0/0", "10.1.2.3", " ::/0 "},
		}},
	}
	got, err := c.uapi()
	if err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{
		"private_key=" + strings.Repeat("01", 32),
		"public_key=" + strings.Repeat("02", 32),
		"endpoint=203.0.113.5:51820",
		"persistent_keepalive_interval=25",
		"allowed_ip=0.0.0.0/0",
		"allowed_ip=10.1.2.3/32",
		"allowed_ip=::/0",
	} {
		if !strings.Contains(got, want+"\n") {
			t.Errorf("missing %q in\n%s", want, got)
		}
	}
	if strings.Contains(got, "preshared_key") {
		t.Error("no preshared key was given")
	}

	bad := c
	bad.PrivateKey = "not a key"
	if _, err := bad.uapi(); err == nil {
		t.Error("a bad private key must fail")
	}
	named := c
	named.Peers = []peerConfig{{PublicKey: pub, Endpoint: "vpn.example.com:51820"}}
	if _, err := named.uapi(); err == nil {
		t.Error("the app sends the endpoint as an address")
	}
	none := c
	none.Peers = nil
	if _, err := none.uapi(); err == nil {
		t.Error("no peer must fail")
	}
}

func TestDNSServers(t *testing.T) {
	full := tunnelConfig{Peers: []peerConfig{{AllowedIPs: []string{"0.0.0.0/0"}}}}
	if got := full.dnsServers(); len(got) != 2 || got[0].String() != "1.1.1.1" {
		t.Errorf("full tunnel without DNS: %v", got)
	}
	split := tunnelConfig{Peers: []peerConfig{{AllowedIPs: []string{"192.168.1.0/24"}}}}
	if got := split.dnsServers(); len(got) != 0 {
		t.Errorf("split tunnel without DNS: %v", got)
	}
	own := tunnelConfig{DNS: []string{"10.2.0.1"}, Peers: full.Peers}
	if got := own.dnsServers(); len(got) != 1 || got[0].String() != "10.2.0.1" {
		t.Errorf("the config's DNS: %v", got)
	}
}

// via is the engine's proxy, and a client that uses it.
func via(t *testing.T, e *engine) (net.Listener, *http.Client) {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { ln.Close() })
	go e.serve(ln)
	proxy := &url.URL{Scheme: "http", Host: ln.Addr().String(), User: url.UserPassword("tv", e.token)}
	return ln, &http.Client{Transport: &http.Transport{Proxy: http.ProxyURL(proxy), DisableKeepAlives: true}}
}

func fetch(t *testing.T, c *http.Client, u, rng string) (*http.Response, []byte) {
	t.Helper()
	req, _ := http.NewRequest("GET", u, nil)
	if rng != "" {
		req.Header.Set("Range", rng)
	}
	res, err := c.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	b, _ := io.ReadAll(res.Body)
	return res, b
}

// raw sends one request as is and returns everything that comes back.
func raw(t *testing.T, ln net.Listener, request string) string {
	t.Helper()
	c, err := net.Dial("tcp", ln.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(30 * time.Second))
	fmt.Fprint(c, request)
	b, _ := io.ReadAll(c)
	return string(b)
}

func auth(e *engine) string {
	return "Proxy-Authorization: Basic " + b64([]byte("tv:"+e.token)) + "\r\n"
}

func TestPlainHTTPThroughTheTunnel(t *testing.T) {
	e := pair(t, nil)
	_, c := via(t, e)
	if _, body := fetch(t, c, "http://tv.wg.test/hello", ""); string(body) != "through the tunnel to tv.wg.test" {
		t.Fatalf("got %q", body)
	}
	// A movie: intact, and a range request too.
	if _, body := fetch(t, c, "http://tv.wg.test/big", ""); !bytes.Equal(body, bigBody) {
		t.Fatalf("big body: %d bytes, not the same", len(body))
	}
	res, part := fetch(t, c, "http://10.13.13.1/big", "bytes=1000-1999")
	if res.StatusCode != http.StatusPartialContent || !bytes.Equal(part, bigBody[1000:2000]) {
		t.Fatalf("range: %d, %d bytes", res.StatusCode, len(part))
	}
	if s := e.status(); s.Handshake == 0 || s.RX == 0 {
		t.Errorf("status %+v", s)
	}
}

func TestConnectThroughTheTunnel(t *testing.T) {
	e := pair(t, nil)
	ln, _ := via(t, e)
	got := raw(t, ln, "CONNECT TV.wg.test:80 HTTP/1.1\r\nHost: x\r\n"+auth(e)+"\r\nGET /hello HTTP/1.0\r\nHost: me\r\n\r\n")
	if !strings.HasPrefix(got, "HTTP/1.1 200 ") || !strings.HasSuffix(got, "through the tunnel to me") {
		t.Fatalf("got %q", got)
	}
}

func TestNothingWithoutThePassword(t *testing.T) {
	e := pair(t, nil)
	ln, _ := via(t, e)
	for _, h := range []string{"", "Proxy-Authorization: Basic " + b64([]byte("tv:wrong")) + "\r\n"} {
		for _, first := range []string{"CONNECT tv.wg.test:80", "GET http://tv.wg.test/hello", "GET /status"} {
			got := raw(t, ln, first+" HTTP/1.1\r\n"+h+"\r\n")
			if !strings.HasPrefix(got, "HTTP/1.1 407 ") || !strings.Contains(got, "Proxy-Authenticate: Basic") {
				t.Errorf("%s: %q", first, got)
			}
		}
	}
}

func TestReasons(t *testing.T) {
	e := pair(t, nil)
	ln, _ := via(t, e)
	fetchReason := func(target string) string {
		got := raw(t, ln, "CONNECT "+target+" HTTP/1.1\r\n"+auth(e)+"\r\n")
		_, after, _ := strings.Cut(got, "X-Reason: ")
		reason, _, _ := strings.Cut(after, "\r\n")
		return reason
	}
	if got := fetchReason("nowhere.example:80"); got != "no_host" {
		t.Errorf("an unknown name: %q", got)
	}
	if got := fetchReason("10.13.13.1:81"); got != "no_host" {
		t.Errorf("a closed port: %q", got)
	}
	// Names are never looked up outside the tunnel.
	e.hasDNS = false
	if got := fetchReason("localhost:80"); got != "no_dns" {
		t.Errorf("no DNS: %q", got)
	}
}

func TestServerThatDoesNotAnswer(t *testing.T) {
	// The far end doesn't know this key: no handshake.
	e := pair(t, func(c *tunnelConfig) { c.PrivateKey = b64(bytes.Repeat([]byte{8}, 32)) })
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	_, err := e.dial(ctx, "10.13.13.1", 80)
	if err == nil {
		t.Fatal("no tunnel, no connection")
	}
	if got := e.reason(err); got != "no_vpn" {
		t.Errorf("reason %q", got)
	}
}

func TestOriginForm(t *testing.T) {
	for in, want := range map[string]string{
		"http://h/a//b?x=%7E1": "h 80 /a//b?x=%7E1",
		"HTTP://H:8080":        "h 8080 /",
		"http://h?x=1":         "h 80 /?x=1",
		"http://u:p@h:81/@a":   "h 81 /@a",
		"http://[::1]:8/a":     "::1 8 /a",
	} {
		h, p, path, ok := originForm(in)
		if got := fmt.Sprintf("%s %d %s", h, p, path); !ok || got != want {
			t.Errorf("%s: %q", in, got)
		}
	}
	for _, in := range []string{"https://h/", "/x", "ftp://h/", "http:///x", "http://h:0/"} {
		if _, _, _, ok := originForm(in); ok {
			t.Errorf("%s should be refused", in)
		}
	}
}

func TestIdle(t *testing.T) {
	e := &engine{last: time.Now().Add(-time.Hour)}
	if !e.idle(time.Minute) {
		t.Error("nothing for an hour")
	}
	e.count(1)
	e.last = time.Now().Add(-time.Hour)
	if e.idle(time.Minute) {
		t.Error("one is still open")
	}
	e.count(-1)
	if e.idle(time.Minute) {
		t.Error("it only just ended")
	}
}
