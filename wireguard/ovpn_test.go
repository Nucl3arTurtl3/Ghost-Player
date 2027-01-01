// Copyright (C) 2027 Ghost Cable TV contributors
// SPDX-License-Identifier: GPL-3.0-only

package main

import (
	"bytes"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

// These run against a real OpenVPN server on this computer. They need root, the
// openvpn program and our client built for this computer (openvpn/build.sh host),
// named by GHOST_OVPN. Without them they're skipped, unless GHOST_OVPN is set.

type pki struct{ ca, cert, key, clientCert, clientKey, tlsCrypt string }

func makePKI(t *testing.T) pki {
	t.Helper()
	pemOf := func(kind string, b []byte) string {
		return string(pem.EncodeToMemory(&pem.Block{Type: kind, Bytes: b}))
	}
	must := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	caKey, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	must(err)
	from, to := time.Now().Add(-time.Hour), time.Now().Add(24*time.Hour)
	ca := &x509.Certificate{SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "ca"}, NotBefore: from, NotAfter: to, IsCA: true, BasicConstraintsValid: true, KeyUsage: x509.KeyUsageCertSign}
	caDER, err := x509.CreateCertificate(rand.Reader, ca, ca, &caKey.PublicKey, caKey)
	must(err)
	leaf := func(n int64, name string, use x509.ExtKeyUsage) (string, string) {
		k, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
		must(err)
		c := &x509.Certificate{SerialNumber: big.NewInt(n), Subject: pkix.Name{CommonName: name}, NotBefore: from, NotAfter: to, KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{use}}
		der, err := x509.CreateCertificate(rand.Reader, c, ca, &k.PublicKey, caKey)
		must(err)
		kd, err := x509.MarshalPKCS8PrivateKey(k)
		must(err)
		return pemOf("CERTIFICATE", der), pemOf("PRIVATE KEY", kd)
	}
	p := pki{ca: pemOf("CERTIFICATE", caDER)}
	p.cert, p.key = leaf(2, "server", x509.ExtKeyUsageServerAuth)
	p.clientCert, p.clientKey = leaf(3, "client", x509.ExtKeyUsageClientAuth)
	secret := make([]byte, 256)
	_, _ = rand.Read(secret)
	var b strings.Builder
	b.WriteString("-----BEGIN OpenVPN Static key V1-----\n")
	for i := 0; i < 256; i += 16 {
		fmt.Fprintf(&b, "%x\n", secret[i:i+16])
	}
	b.WriteString("-----END OpenVPN Static key V1-----\n")
	p.tlsCrypt = b.String()
	return p
}

var ovpnNet atomic.Int32 // every server its own network

type ovpnServer struct {
	t       *testing.T
	pki     pki
	port, n int
	starts  int
	proto   string
	extra   string
	cmd     *exec.Cmd
	log     string
}

func ovpnProgram(t *testing.T) string {
	t.Helper()
	p := os.Getenv("GHOST_OVPN")
	if p == "" {
		t.Skip("GHOST_OVPN is not set")
	}
	return p
}

func newOvpnServer(t *testing.T, proto, extra string) *ovpnServer {
	t.Helper()
	ovpnProgram(t)
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	s := &ovpnServer{t: t, pki: makePKI(t), port: l.Addr().(*net.TCPAddr).Port, n: int(ovpnNet.Add(1)) + 70, proto: proto, extra: extra}
	_ = l.Close()
	s.start()
	t.Cleanup(s.stop)
	at := [4]byte{10, 99, byte(s.n), 1}
	ln, err := net.Listen("tcp", s.ip()+":80")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ln.Close() })
	mux := http.NewServeMux()
	mux.HandleFunc("/hello", func(w http.ResponseWriter, r *http.Request) {
		_, _ = io.Copy(io.Discard, r.Body)
		fmt.Fprintf(w, "hello %s", strings.Split(r.RemoteAddr, ":")[0])
	})
	mux.HandleFunc("/big", func(w http.ResponseWriter, r *http.Request) {
		http.ServeContent(w, r, "big.ts", time.Time{}, bytes.NewReader(bigBody))
	})
	go http.Serve(ln, mux)
	pc, err := net.ListenPacket("udp", s.ip()+":53")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = pc.Close() })
	go serveDNS(pc, at)
	return s
}

func (s *ovpnServer) ip() string { return fmt.Sprintf("10.99.%d.1", s.n) }

func (s *ovpnServer) start() {
	s.t.Helper()
	dir := s.t.TempDir()
	s.starts++ // a name of its own: the last one may not be gone yet
	verify := filepath.Join(dir, "verify.sh")
	_ = os.WriteFile(verify, []byte("#!/bin/sh\n[ \"$(head -1 \"$1\")\" = viewer ] && [ \"$(tail -1 \"$1\")\" = 'p@ss wörd' ]\n"), 0o755)
	s.log = filepath.Join(dir, "log")
	conf := fmt.Sprintf(`dev gt%d_%d
dev-type tun
topology subnet
server 10.99.%d.0 255.255.255.0
proto %s
local 127.0.0.1
port %d
dh none
keepalive 1 5
verb 3
log %s
script-security 2
auth-user-pass-verify %s via-file
tmp-dir %s
push "dhcp-option DNS %s"
<ca>
%s</ca>
<cert>
%s</cert>
<key>
%s</key>
<tls-crypt>
%s</tls-crypt>
%s
`, s.n, s.starts, s.n, s.proto, s.port, s.log, verify, dir, s.ip(), s.pki.ca, s.pki.cert, s.pki.key, s.pki.tlsCrypt, s.extra)
	file := filepath.Join(dir, "server.conf")
	_ = os.WriteFile(file, []byte(conf), 0o600)
	s.cmd = exec.Command("openvpn", "--config", file)
	if err := s.cmd.Start(); err != nil {
		s.t.Fatal(err)
	}
	for range 100 {
		if b, _ := os.ReadFile(s.log); bytes.Contains(b, []byte("Initialization Sequence Completed")) {
			return
		}
		time.Sleep(50 * time.Millisecond)
	}
	b, _ := os.ReadFile(s.log)
	s.t.Fatalf("the OpenVPN server didn't start:\n%s", b)
}

func (s *ovpnServer) stop() {
	if s.cmd != nil {
		// Not killed: a server with its data in the kernel (OpenVPN 2.7) would leave its device, and its address, behind.
		_ = s.cmd.Process.Signal(os.Interrupt)
		late := time.AfterFunc(5*time.Second, func() { _ = s.cmd.Process.Kill() })
		_ = s.cmd.Wait()
		late.Stop()
		s.cmd = nil
	}
}

func (s *ovpnServer) profile(extra string) string {
	return fmt.Sprintf("client\ndev tun\nproto %s\nremote 127.0.0.1 %d\nnobind\nremote-cert-tls server\nauth-user-pass\n%s\n<ca>\n%s</ca>\n<cert>\n%s</cert>\n<key>\n%s</key>\n<tls-crypt>\n%s</tls-crypt>\n",
		strings.Replace(s.proto, "-server", "-client", 1), s.port, extra, s.pki.ca, s.pki.clientCert, s.pki.clientKey, s.pki.tlsCrypt)
}

func (s *ovpnServer) client(t *testing.T, profile, pass string) *engine {
	t.Helper()
	e, err := start(tunnelConfig{OpenVPN: &ovpnConfig{Profile: profile, User: "viewer", Pass: pass, Program: ovpnProgram(t)}})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(e.closeTunnel)
	t.Cleanup(func() {
		if t.Failed() {
			b, _ := os.ReadFile(s.log)
			t.Logf("server:\n%s", b)
		}
	})
	return e
}

const goodPass = "p@ss wörd"

func TestOpenVPN(t *testing.T) {
	for name, c := range map[string]struct{ proto, server, client string }{
		"UDP":                {"udp", "push \"redirect-gateway def1\"", ""},
		"TCP":                {"tcp-server", "", ""},
		"ChaCha20":           {"udp", "data-ciphers CHACHA20-POLY1305", "data-ciphers CHACHA20-POLY1305"},
		"AES-CBC of old":     {"udp", "data-ciphers AES-256-CBC\nauth SHA256", "cipher AES-256-CBC\nauth SHA256"},
		"compression framed": {"udp", "comp-lzo no\npush \"comp-lzo no\"", "comp-lzo no"},
	} {
		t.Run(name, func(t *testing.T) {
			s := newOvpnServer(t, c.proto, c.server)
			e := s.client(t, s.profile(c.client), goodPass)
			_, hc := via(t, e)
			_, body := fetch(t, hc, "http://tv.wg.test/hello", "") // its name too is looked up in the tunnel
			if want := fmt.Sprintf("hello 10.99.%d.2", s.n); string(body) != want {
				t.Fatalf("got %q, want %q", body, want)
			}
			from := time.Now()
			if _, body = fetch(t, hc, "http://"+s.ip()+"/big", ""); !bytes.Equal(body, bigBody) {
				t.Fatalf("the big file came through changed: %d bytes", len(body))
			}
			t.Logf("5 MB in %v", time.Since(from))
			if st := e.status(); st.Handshake == 0 || st.RX < 5<<20 || st.TX == 0 {
				t.Errorf("status: %+v", st)
			}
		})
	}
}

func TestOpenVPNWrongPassword(t *testing.T) {
	s := newOvpnServer(t, "udp", "")
	e := s.client(t, s.profile(""), "no")
	_, hc := via(t, e)
	from := time.Now()
	resp, _ := fetch(t, hc, "http://"+s.ip()+"/hello", "")
	if resp.StatusCode != 502 || resp.Header.Get("X-Reason") != "bad_login" {
		t.Fatalf("%s, reason %q", resp.Status, resp.Header.Get("X-Reason"))
	}
	if time.Since(from) > 8*time.Second {
		t.Errorf("took %v", time.Since(from))
	}
}

func TestOpenVPNReasons(t *testing.T) {
	s := newOvpnServer(t, "udp", "")
	other := makePKI(t)
	for name, c := range map[string]struct{ profile, reason string }{
		"another server's file": {strings.Replace(s.profile(""), s.pki.ca, other.ca, 1), "refused"},
		"unknown option":        {s.profile("fragment 1200"), "bad_profile"},
	} {
		t.Run(name, func(t *testing.T) {
			_, hc := via(t, s.client(t, c.profile, goodPass))
			resp, _ := fetch(t, hc, "http://"+s.ip()+"/hello", "")
			if resp.Header.Get("X-Reason") != c.reason {
				t.Fatalf("%s, reason %q", resp.Status, resp.Header.Get("X-Reason"))
			}
		})
	}
}

// Many at once, both ways: no packet may end up waiting for another.
func TestOpenVPNUnderLoad(t *testing.T) {
	s := newOvpnServer(t, "udp", "")
	_, hc := via(t, s.client(t, s.profile(""), goodPass))
	hc.Timeout = 50 * time.Second
	done := make(chan error)
	const n = 24
	for i := range n {
		go func() {
			var resp *http.Response
			var err error
			if i%3 == 0 {
				resp, err = hc.Post("http://"+s.ip()+"/hello", "video/mp2t", bytes.NewReader(bigBody))
			} else {
				resp, err = hc.Get("http://" + s.ip() + "/big")
			}
			if err == nil {
				var b []byte
				b, err = io.ReadAll(resp.Body)
				_ = resp.Body.Close()
				if err == nil && i%3 != 0 && !bytes.Equal(b, bigBody) {
					err = fmt.Errorf("changed on the way: %d bytes", len(b))
				}
			}
			done <- err
		}()
	}
	for range n {
		if err := <-done; err != nil {
			t.Error(err)
		}
	}
}

// A restart of the server: the same engine goes on by itself.
func TestOpenVPNReconnects(t *testing.T) {
	s := newOvpnServer(t, "udp", "")
	e := s.client(t, s.profile(""), goodPass)
	_, hc := via(t, e)
	if resp, _ := fetch(t, hc, "http://"+s.ip()+"/hello", ""); resp.StatusCode != 200 {
		t.Fatal(resp.Status)
	}
	s.stop()
	time.Sleep(time.Second)
	s.start()
	for from := time.Now(); time.Since(from) < time.Minute; {
		if resp, err := hc.Get("http://tv.wg.test/hello"); err == nil {
			_ = resp.Body.Close()
			if resp.StatusCode == 200 && e.status().Handshake != 0 {
				return
			}
		}
		time.Sleep(time.Second)
	}
	t.Fatal("never came back")
}

// Nothing may leave the computer another way when the VPN's server is gone.
func TestOpenVPNNeverGoesAround(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	var seen atomic.Bool
	go http.Serve(ln, http.HandlerFunc(func(http.ResponseWriter, *http.Request) { seen.Store(true) }))
	s := newOvpnServer(t, "udp", "")
	s.stop()
	_, hc := via(t, s.client(t, s.profile(""), goodPass))
	resp, _ := fetch(t, hc, "http://"+ln.Addr().String()+"/", "")
	if resp.StatusCode != 502 || resp.Header.Get("X-Reason") != "no_vpn" || seen.Load() {
		t.Fatalf("%s, reason %q, reached %v", resp.Status, resp.Header.Get("X-Reason"), seen.Load())
	}
}
