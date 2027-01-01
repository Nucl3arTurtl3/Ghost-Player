// Copyright (C) 2026 VesperTV contributors
// Copyright (C) 2026 Ghost Cable TV contributors
// SPDX-License-Identifier: GPL-3.0-only

// Command wireguard is Ghost Cable TV's VPN engine: one WireGuard tunnel in
// user space (wireguard-go and its gVisor network stack), or one OpenVPN
// tunnel with the same stack (ovpn.go), so no VPN permission is
// asked and no other app's traffic goes through it. Adapted in December 2026
// from VesperTV's engine (https://github.com/NoXqc/VesperTV): its relay ports
// became one HTTP proxy with a password, names are only ever looked up inside
// the tunnel, and it ends by itself when unused.
//
// Vpns.kt starts it (an executable named libghost_wg.so so Android extracts it
// with the app's native libraries), writes the tunnel as one JSON line on stdin
// and reads "READY <port> <token> <protocol>" (or "ERROR <reason>") from
// stdout. It exits when stdin closes, or after a while without connections.
//
// On 127.0.0.1:<port>, always with Proxy-Authorization: Basic tv:<token> (407
// without it: ffmpeg only sends the password after one):
//
//	CONNECT host:port     a raw connection to host:port through the tunnel
//	GET http://host/path  the same for plain http, the request sent on as is
//	GET /status           {"handshake":unix seconds (0 = none yet),"rx":bytes,
//	                      "tx":bytes,"open":connections}
//
// A connection that can't be made is answered 502 with X-Reason: no_dns (a
// name, and the tunnel has no DNS), no_vpn (its server doesn't answer) or
// no_host (the VPN works, that server doesn't answer). OpenVPN also has
// bad_login, bad_profile (an option this engine can't do) and refused (the
// certificates: the file is too old, or for another server).
package main

import (
	"bufio"
	"context"
	"crypto/rand"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/netip"
	"os"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

// Protocol is what READY means; Vpns.kt checks it.
const Protocol = 2

type peerConfig struct {
	PublicKey    string   `json:"public_key"`
	PresharedKey string   `json:"preshared_key"`
	Endpoint     string   `json:"endpoint"`
	AllowedIPs   []string `json:"allowed_ips"`
	Keepalive    int      `json:"keepalive"`
}

// tunnelConfig is the [Interface] + [Peer] sections of a wg-quick file, as the
// app sends them (WireGuardConfig.kt): keys in base64, the
// endpoint already an address (the app looks names up: Go finds no DNS
// settings on Android).
type tunnelConfig struct {
	PrivateKey string       `json:"private_key"`
	Addresses  []string     `json:"addresses"`
	DNS        []string     `json:"dns"`
	MTU        int          `json:"mtu"`
	Peers      []peerConfig `json:"peers"`

	// Instead of all that, an OpenVPN file.
	OpenVPN *ovpnConfig `json:"openvpn"`
}

func keyHex(b64 string) (string, error) {
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(b64))
	if err != nil || len(raw) != 32 {
		return "", errors.New("not a WireGuard key")
	}
	return hex.EncodeToString(raw), nil
}

func parsePrefix(s string) (netip.Prefix, error) {
	s = strings.TrimSpace(s)
	if p, err := netip.ParsePrefix(s); err == nil {
		return p.Masked(), nil
	}
	a, err := netip.ParseAddr(s)
	if err != nil {
		return netip.Prefix{}, err
	}
	return netip.PrefixFrom(a, a.BitLen()), nil
}

// uapi is the config in wireguard-go's own text form.
func (c tunnelConfig) uapi() (string, error) {
	var b strings.Builder
	key, err := keyHex(c.PrivateKey)
	if err != nil {
		return "", fmt.Errorf("private key: %w", err)
	}
	fmt.Fprintf(&b, "private_key=%s\nreplace_peers=true\n", key)
	if len(c.Peers) == 0 {
		return "", errors.New("no [Peer]")
	}
	for i, p := range c.Peers {
		pub, err := keyHex(p.PublicKey)
		if err != nil {
			return "", fmt.Errorf("peer %d public key: %w", i+1, err)
		}
		fmt.Fprintf(&b, "public_key=%s\n", pub)
		if strings.TrimSpace(p.PresharedKey) != "" {
			psk, err := keyHex(p.PresharedKey)
			if err != nil {
				return "", fmt.Errorf("peer %d preshared key: %w", i+1, err)
			}
			fmt.Fprintf(&b, "preshared_key=%s\n", psk)
		}
		if strings.TrimSpace(p.Endpoint) != "" {
			ap, err := netip.ParseAddrPort(strings.TrimSpace(p.Endpoint))
			if err != nil {
				return "", fmt.Errorf("peer %d endpoint: an address and port", i+1)
			}
			fmt.Fprintf(&b, "endpoint=%s\n", ap)
		}
		// A keepalive keeps the box's router mapping open and, set while the
		// device is up, sends the first handshake at once (the health check
		// then sees the tunnel without waiting for traffic).
		keepalive := p.Keepalive
		if keepalive <= 0 {
			keepalive = 25
		}
		fmt.Fprintf(&b, "persistent_keepalive_interval=%d\nreplace_allowed_ips=true\n", keepalive)
		for _, a := range p.AllowedIPs {
			if strings.TrimSpace(a) == "" {
				continue
			}
			pfx, err := parsePrefix(a)
			if err != nil {
				return "", fmt.Errorf("peer %d allowed IP %q", i+1, a)
			}
			fmt.Fprintf(&b, "allowed_ip=%s\n", pfx)
		}
	}
	return b.String(), nil
}

func (c tunnelConfig) localAddresses() ([]netip.Addr, error) {
	var out []netip.Addr
	for _, a := range c.Addresses {
		if strings.TrimSpace(a) == "" {
			continue
		}
		p, err := netip.ParsePrefix(strings.TrimSpace(a))
		if err != nil {
			addr, err2 := netip.ParseAddr(strings.TrimSpace(a))
			if err2 != nil {
				return nil, fmt.Errorf("address %q", a)
			}
			out = append(out, addr)
			continue
		}
		out = append(out, p.Addr())
	}
	if len(out) == 0 {
		return nil, errors.New("no Address in [Interface]")
	}
	return out, nil
}

// dnsServers: the config's DNS, else Cloudflare + Google when everything goes
// through the tunnel (they are reached through it), else none.
func (c tunnelConfig) dnsServers() []netip.Addr {
	var out []netip.Addr
	for _, d := range c.DNS {
		if a, err := netip.ParseAddr(strings.TrimSpace(d)); err == nil {
			out = append(out, a)
		}
	}
	if len(out) > 0 {
		return out
	}
	for _, p := range c.Peers {
		for _, a := range p.AllowedIPs {
			if pfx, err := parsePrefix(a); err == nil && pfx.Bits() == 0 && pfx.Addr().Is4() {
				return []netip.Addr{netip.MustParseAddr("1.1.1.1"), netip.MustParseAddr("8.8.8.8")}
			}
		}
	}
	return nil
}

type answer struct {
	addrs []string
	until time.Time
}

type engine struct {
	dev         *device.Device // WireGuard's; nil for OpenVPN
	closeTunnel func()
	token       string
	rx, tx      atomic.Int64 // OpenVPN's

	mu     sync.Mutex
	tnet   *netstack.Net
	hasDNS bool
	names  map[string]answer
	open   int
	last   time.Time // when the last connection ended
	conns  map[net.Conn]struct{}

	// OpenVPN's server says later which network it is, and may change its mind.
	// WireGuard's file says it all: up from the start.
	up      bool
	failed  string        // the X-Reason, when it gave up
	changed chan struct{} // closed when one of these changes
	tun     tun.Device
	local   []netip.Addr
	dns     []netip.Addr
	mtu     int
}

func logf(format string, args ...any) {
	fmt.Fprintf(os.Stderr, format+"\n", args...)
}

func newEngine() (*engine, error) {
	token := make([]byte, 16)
	if _, err := rand.Read(token); err != nil {
		return nil, err
	}
	return &engine{token: hex.EncodeToString(token), names: map[string]answer{}, last: time.Now(), conns: map[net.Conn]struct{}{}, changed: make(chan struct{})}, nil
}

func start(c tunnelConfig) (*engine, error) {
	if c.OpenVPN != nil {
		return startOvpn(*c.OpenVPN)
	}
	return startWith(c, conn.NewDefaultBind())
}

// startWith takes the UDP side as a parameter: tests pair two devices in memory.
func startWith(c tunnelConfig, bind conn.Bind) (*engine, error) {
	uapi, err := c.uapi()
	if err != nil {
		return nil, err
	}
	local, err := c.localAddresses()
	if err != nil {
		return nil, err
	}
	dns := c.dnsServers()
	mtu := c.MTU
	if mtu <= 0 {
		mtu = 1420
	}
	tunDev, tnet, err := netstack.CreateNetTUN(local, dns, mtu)
	if err != nil {
		return nil, fmt.Errorf("network stack: %w", err)
	}
	logger := &device.Logger{
		Verbosef: device.DiscardLogf,
		Errorf:   func(f string, a ...any) { logf("wg: "+f, a...) },
	}
	dev := device.NewDevice(tunDev, bind, logger)
	// Up first: a keepalive set on a running device starts the handshake.
	if err := dev.Up(); err != nil {
		dev.Close()
		return nil, fmt.Errorf("up: %w", err)
	}
	if err := dev.IpcSet(uapi); err != nil {
		dev.Close()
		return nil, fmt.Errorf("config: %w", err)
	}
	e, err := newEngine()
	if err != nil {
		dev.Close()
		return nil, err
	}
	e.dev, e.closeTunnel, e.tnet, e.hasDNS, e.up = dev, dev.Close, tnet, len(dns) > 0, true
	return e, nil
}

// lookup finds host's addresses through the tunnel, kept 5 minutes.
func (e *engine) lookup(ctx context.Context, tnet *netstack.Net, host string) ([]string, error) {
	if _, err := netip.ParseAddr(host); err == nil {
		return []string{host}, nil
	}
	e.mu.Lock()
	a, ok := e.names[host]
	hasDNS := e.hasDNS
	e.mu.Unlock()
	if !hasDNS {
		return nil, errNoDNS
	}
	if ok && time.Now().Before(a.until) {
		return a.addrs, nil
	}
	addrs, err := tnet.LookupContextHost(ctx, host)
	if err != nil {
		return nil, err
	}
	e.mu.Lock()
	e.names[host] = answer{addrs, time.Now().Add(5 * time.Minute)}
	e.mu.Unlock()
	return addrs, nil
}

var errNoDNS = errors.New("no_dns")

func (e *engine) dial(ctx context.Context, host string, port int) (net.Conn, error) {
	tnet, err := e.network(ctx)
	if err != nil {
		return nil, err
	}
	addrs, err := e.lookup(ctx, tnet, host)
	if err != nil {
		return nil, err
	}
	var last error
	for _, a := range addrs {
		c, err := tnet.DialContext(ctx, "tcp", net.JoinHostPort(a, strconv.Itoa(port)))
		if err == nil {
			return c, nil
		}
		last = err
		if ctx.Err() != nil {
			break
		}
	}
	if last == nil {
		last = errors.New("no address")
	}
	return nil, last
}

const (
	dialTimeout = 15 * time.Second
	headTimeout = 10 * time.Second
	maxHead     = 64 << 10
	// A handshake is renewed every two minutes while there is traffic.
	handshakeTooOld = 180 * time.Second
)

func (e *engine) serve(ln net.Listener) {
	for {
		c, err := ln.Accept()
		if err != nil {
			return
		}
		go func() {
			e.count(1)
			defer e.count(-1)
			e.handle(c)
		}()
	}
}

func (e *engine) count(n int) {
	e.mu.Lock()
	e.open += n
	e.last = time.Now()
	e.mu.Unlock()
}

func (e *engine) keep(c net.Conn, open bool) {
	e.mu.Lock()
	defer e.mu.Unlock()
	if open {
		e.conns[c] = struct{}{}
	} else {
		delete(e.conns, c)
	}
}

// idle: no connection for that long.
func (e *engine) idle(d time.Duration) bool {
	e.mu.Lock()
	defer e.mu.Unlock()
	return e.open == 0 && time.Since(e.last) > d
}

// readHead: the request line and the header lines, without their line ends.
func readHead(r *bufio.Reader) (string, []string, error) {
	var lines []string
	size := 0
	for {
		line, err := r.ReadSlice('\n')
		if err != nil {
			return "", nil, err
		}
		if size += len(line); size > maxHead {
			return "", nil, errors.New("head too long")
		}
		text := strings.TrimRight(string(line), "\r\n")
		if text == "" {
			if len(lines) == 0 {
				return "", nil, errors.New("no request")
			}
			return lines[0], lines[1:], nil
		}
		lines = append(lines, text)
	}
}

func headerName(line string) string {
	name, _, _ := strings.Cut(line, ":")
	return strings.ToLower(strings.TrimSpace(name))
}

func (e *engine) allowed(headers []string) bool {
	want := "Basic " + base64.StdEncoding.EncodeToString([]byte("tv:"+e.token))
	for _, h := range headers {
		if headerName(h) == "proxy-authorization" {
			_, v, _ := strings.Cut(h, ":")
			return subtle.ConstantTimeCompare([]byte(strings.TrimSpace(v)), []byte(want)) == 1
		}
	}
	return false
}

func reply(c net.Conn, status string, headers ...string) {
	b := "HTTP/1.1 " + status + "\r\n"
	for _, h := range headers {
		b += h + "\r\n"
	}
	_, _ = io.WriteString(c, b+"Content-Length: 0\r\nConnection: close\r\n\r\n")
}

// splitTarget: "host:port", "[v6]:port" or, with a default port, "host".
func splitTarget(s string, def int) (string, int, bool) {
	host, p, err := net.SplitHostPort(s)
	if err != nil {
		if def == 0 {
			return "", 0, false
		}
		host, p = strings.TrimSuffix(strings.TrimPrefix(s, "["), "]"), strconv.Itoa(def)
	}
	port, err := strconv.Atoi(p)
	if host == "" || err != nil || port <= 0 || port > 65535 {
		return "", 0, false
	}
	return strings.ToLower(host), port, true
}

// originForm: a proxy request's address as host, port and the path the server
// itself gets. The path is passed on untouched: some panels are picky.
func originForm(target string) (host string, port int, path string, ok bool) {
	if len(target) < 7 || !strings.EqualFold(target[:7], "http://") {
		return "", 0, "", false
	}
	rest := target[7:]
	path = "/"
	if i := strings.IndexAny(rest, "/?#"); i >= 0 {
		rest, path = rest[:i], rest[i:]
		if path[0] != '/' {
			path = "/" + path
		}
	}
	if i := strings.LastIndexByte(rest, '@'); i >= 0 {
		rest = rest[i+1:]
	}
	host, port, ok = splitTarget(rest, 80)
	return host, port, path, ok
}

func (e *engine) handle(c net.Conn) {
	defer c.Close()
	_ = c.SetReadDeadline(time.Now().Add(headTimeout))
	in := bufio.NewReaderSize(c, maxHead)
	first, headers, err := readHead(in)
	if err != nil {
		return
	}
	_ = c.SetReadDeadline(time.Time{})
	if !e.allowed(headers) {
		reply(c, "407 Proxy Authentication Required", `Proxy-Authenticate: Basic realm="tv"`)
		return
	}
	parts := strings.Split(first, " ")
	if len(parts) != 3 {
		reply(c, "400 Bad Request")
		return
	}
	method, target := parts[0], parts[1]
	if target == "/status" {
		body, _ := json.Marshal(e.status())
		fmt.Fprintf(c, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: %d\r\nConnection: close\r\n\r\n%s", len(body), body)
		return
	}
	var host, path string
	var port int
	var ok bool
	if method == "CONNECT" {
		host, port, ok = splitTarget(target, 0)
	} else {
		host, port, path, ok = originForm(target)
	}
	if !ok {
		reply(c, "400 Bad Request")
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), dialTimeout)
	up, err := e.dial(ctx, host, port)
	cancel()
	if err != nil {
		reason := e.reason(err)
		// No host name in the log: Send logs reach the developers.
		logf("couldn't open a server (port %d) through the tunnel: %s", port, reason)
		reply(c, "502 Bad Gateway", "X-Reason: "+reason)
		return
	}
	e.keep(up, true)
	defer func() { e.keep(up, false); up.Close() }()
	if method == "CONNECT" {
		_, err = io.WriteString(c, "HTTP/1.1 200 Connection established\r\n\r\n")
	} else {
		var b strings.Builder
		b.WriteString(method + " " + path + " " + parts[2] + "\r\n")
		for _, h := range headers {
			if n := headerName(h); n != "connection" && !strings.HasPrefix(n, "proxy-") {
				b.WriteString(h + "\r\n")
			}
		}
		// One request a connection: the next may be for another server.
		b.WriteString("Connection: close\r\n\r\n")
		_, err = io.WriteString(up, b.String())
	}
	if err == nil {
		pipe(c, in, up)
	}
}

func (e *engine) reason(err error) string {
	if errors.Is(err, errNoDNS) {
		return "no_dns"
	}
	if t := tunnelError(""); errors.As(err, &t) {
		return string(t)
	}
	if h := e.status().Handshake; h == 0 || time.Since(time.Unix(h, 0)) > handshakeTooOld {
		return "no_vpn"
	}
	return "no_host"
}

// pipe copies both ways. A player that leaves ends the server's connection at
// once (many panels allow only one); a server that ends lets the player read
// the rest first.
func pipe(c net.Conn, in io.Reader, up net.Conn) {
	left := make(chan struct{})
	go func() {
		_, _ = io.Copy(up, in)
		close(left)
		_ = up.Close()
	}()
	_, _ = io.Copy(c, up)
	if t, ok := c.(*net.TCPConn); ok {
		_ = t.CloseWrite()
	}
	select {
	case <-left:
	case <-time.After(5 * time.Second):
	}
}

type status struct {
	Handshake int64 `json:"handshake"`
	RX        int64 `json:"rx"`
	TX        int64 `json:"tx"`
	Open      int   `json:"open"`
}

func (e *engine) status() status {
	var s status
	if e.dev == nil {
		e.mu.Lock()
		defer e.mu.Unlock()
		s.RX, s.TX, s.Open = e.rx.Load(), e.tx.Load(), e.open
		if e.up {
			s.Handshake = time.Now().Unix() // it watches its server by itself, and says when that is gone
		}
		return s
	}
	text, err := e.dev.IpcGet()
	if err == nil {
		for _, line := range strings.Split(text, "\n") {
			k, v, ok := strings.Cut(line, "=")
			if !ok {
				continue
			}
			n, _ := strconv.ParseInt(v, 10, 64)
			switch k {
			case "last_handshake_time_sec":
				if n > s.Handshake {
					s.Handshake = n
				}
			case "rx_bytes":
				s.RX += n
			case "tx_bytes":
				s.TX += n
			}
		}
	}
	e.mu.Lock()
	s.Open = e.open
	e.mu.Unlock()
	return s
}

// watch logs the tunnel coming up, and once when it hasn't after 30 s.
func (e *engine) watch(stop <-chan struct{}) {
	t0 := time.Now()
	var up, warned bool
	tick := time.NewTicker(2 * time.Second)
	defer tick.Stop()
	for {
		select {
		case <-stop:
			return
		case <-tick.C:
		}
		s := e.status()
		switch {
		case s.Handshake > 0 && !up:
			up = true
			logf("tunnel up after %.1f s", time.Since(t0).Seconds())
		case s.Handshake == 0 && !warned && time.Since(t0) > 30*time.Second:
			warned = true
			logf("not connected after 30 s: check the server, the keys and the network")
		}
	}
}

func main() {
	in := bufio.NewReaderSize(os.Stdin, 64*1024)
	line, err := in.ReadString('\n')
	if err != nil && line == "" {
		fmt.Println("ERROR no config")
		os.Exit(1)
	}
	var c tunnelConfig
	if err := json.Unmarshal([]byte(line), &c); err != nil {
		fmt.Println("ERROR config: not JSON")
		os.Exit(1)
	}
	e, err := start(c)
	if err != nil {
		fmt.Println("ERROR " + strings.ReplaceAll(err.Error(), "\n", " "))
		os.Exit(1)
	}
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		fmt.Println("ERROR port: " + err.Error())
		os.Exit(1)
	}
	go e.serve(ln)
	stop := make(chan struct{})
	go e.watch(stop)
	fmt.Printf("READY %d %s %d\n", ln.Addr().(*net.TCPAddr).Port, e.token, Protocol)
	logf("engine started (protocol %d, OpenVPN %v, %d peer(s))", Protocol, c.OpenVPN != nil, len(c.Peers))
	// The app holds stdin open for as long as it wants the tunnel.
	closed := make(chan struct{})
	go func() {
		_, _ = io.Copy(io.Discard, in)
		close(closed)
	}()
	// Unused, its keepalives would go on for as long as Android keeps the app in memory: the next connection starts it again.
	tick := time.NewTicker(20 * time.Second)
	for running := true; running; {
		select {
		case <-closed:
			running = false
		case <-tick.C:
			running = !e.idle(5 * time.Minute)
		}
	}
	close(stop)
	_ = ln.Close()
	e.closeTunnel()
	logf("engine stopped")
}
