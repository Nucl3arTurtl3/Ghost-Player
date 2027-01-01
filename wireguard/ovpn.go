// Copyright (C) 2027 Ghost Cable TV contributors
// SPDX-License-Identifier: GPL-3.0-only

package main

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"io"
	"net/netip"
	"os"
	"os/exec"
	"slices"
	"strconv"
	"strings"
	"syscall"
	"time"

	"golang.zx2c4.com/wireguard/tun"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

// ovpnConfig is an OpenVPN file as the app sends it (OpenVpnConfig.kt): all in
// one text, its servers already addresses. Program is OpenVPN's own client,
// openvpn/main.cpp, which makes the encrypted connection.
type ovpnConfig struct {
	Profile string `json:"profile"`
	User    string `json:"user"`
	Pass    string `json:"pass"`
	Program string `json:"program"`
}

// Room for the other headers in a packet of 1500: OpenVPN's own and, on the
// way, the home connection's.
const ovpnMTU = 1400

// startOvpn starts the client and gives the engine a network once the server
// has said which address is ours. Until then, and while it reconnects,
// connections wait.
func startOvpn(c ovpnConfig) (*engine, error) {
	// One message is one packet, and nothing is lost in between.
	fds, err := syscall.Socketpair(syscall.AF_UNIX, syscall.SOCK_SEQPACKET|syscall.SOCK_CLOEXEC, 0)
	if err != nil {
		return nil, fmt.Errorf("socket pair: %w", err)
	}
	for _, fd := range fds {
		_ = syscall.SetsockoptInt(fd, syscall.SOL_SOCKET, syscall.SO_SNDBUF, 4<<20) // as much as the device allows
	}
	_ = syscall.SetNonblock(fds[0], true)
	ours, theirs := os.NewFile(uintptr(fds[0]), "tunnel"), os.NewFile(uintptr(fds[1]), "tunnel")
	cmd := exec.Command(c.Program)
	cmd.ExtraFiles = []*os.File{theirs} // file 3
	cmd.Stderr = os.Stderr
	in, err := cmd.StdinPipe()
	if err != nil {
		return nil, err
	}
	out, err := cmd.StdoutPipe()
	if err != nil {
		return nil, err
	}
	err = cmd.Start()
	_ = theirs.Close()
	if err != nil {
		_ = ours.Close()
		return nil, fmt.Errorf("OpenVPN program: %w", err)
	}
	go func() {
		_, _ = fmt.Fprintf(in, "%d %d %d\n%s%s%s", len(c.Profile), len(c.User), len(c.Pass), c.Profile, c.User, c.Pass)
	}()
	e, err := newEngine()
	if err != nil {
		_ = cmd.Process.Kill()
		return nil, err
	}
	ended := make(chan struct{})
	e.closeTunnel = func() {
		_ = in.Close() // it says goodbye to the server, so the account's connection is free at once
		select {
		case <-ended:
		case <-time.After(2 * time.Second):
			_ = cmd.Process.Kill()
		}
	}
	go e.fromServer(ours)
	go func() {
		r := bufio.NewScanner(out)
		for r.Scan() {
			e.said(r.Text(), ours)
		}
		_ = cmd.Wait()
		e.mu.Lock()
		if e.failed == "" {
			e.failed = "no_vpn"
		}
		e.up = false
		e.changedLocked()
		e.mu.Unlock()
		close(ended)
	}()
	return e, nil
}

// said takes one line of the client's (see openvpn/main.cpp).
func (e *engine) said(line string, sock *os.File) {
	parts := strings.Fields(line)
	if len(parts) == 0 {
		return
	}
	switch parts[0] {
	case "UP":
		if err := e.tunnelUp(parts[1:], sock); err != nil {
			logf("ovpn: %v", err)
		}
	case "DOWN":
		e.mu.Lock()
		e.up = false
		e.changedLocked()
		e.mu.Unlock()
	case "FAIL":
		e.mu.Lock()
		e.up = false
		e.failed = failReason(strings.Join(parts[1:], " "))
		e.changedLocked()
		e.mu.Unlock()
	}
}

// failReason: what the app can tell people about it.
func failReason(event string) string {
	switch {
	case event == "AUTH_FAILED" || event == "SESSION_EXPIRED" || event == "LOGIN":
		return "bad_login"
	case event == "DYNAMIC_CHALLENGE" || event == "PROFILE":
		return "bad_profile"
	case strings.HasPrefix(event, "TLS_") || strings.HasPrefix(event, "SSL_") || strings.HasPrefix(event, "CERT_"):
		return "refused"
	}
	return "no_vpn"
}

func (e *engine) tunnelUp(parts []string, sock *os.File) error {
	if len(parts) < 2 {
		return errors.New("UP without its numbers")
	}
	mtu, err := strconv.Atoi(parts[0])
	if err != nil || mtu > ovpnMTU {
		mtu = ovpnMTU
	}
	mtu = max(mtu, 576)
	var local, dns []netip.Addr
	for _, p := range parts[2:] {
		k, v, _ := strings.Cut(p, "=")
		a, err := netip.ParseAddr(v)
		if err != nil {
			continue
		}
		if k == "ip" {
			local = append(local, a)
		} else if k == "dns" {
			dns = append(dns, a)
		}
	}
	if len(local) == 0 {
		return errors.New("the server gave no address")
	}
	// No DNS from the server: public ones, when everything goes through the tunnel.
	if len(dns) == 0 && parts[1] == "1" {
		dns = []netip.Addr{netip.MustParseAddr("1.1.1.1"), netip.MustParseAddr("8.8.8.8")}
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.tnet == nil || !slices.Equal(local, e.local) || !slices.Equal(dns, e.dns) || mtu != e.mtu {
		dev, tnet, err := netstack.CreateNetTUN(local, dns, mtu)
		if err != nil {
			return fmt.Errorf("network stack: %w", err)
		}
		// Connections made from the old address can't go on: the players connect again. The old stack is
		// left, unused: closing it while it sends panics.
		for c := range e.conns {
			_ = c.Close()
		}
		e.tnet, e.tun, e.local, e.dns, e.mtu, e.hasDNS = tnet, dev, local, dns, mtu, len(dns) > 0
		e.names = map[string]answer{}
		go e.toServer(dev, sock)
	}
	e.up = true
	e.changedLocked()
	return nil
}

// toServer passes on what the network stack sends. While the tunnel is down it
// is dropped: TCP sends it again. So is what finds the queue full, for waiting
// could last forever: the client, busy handing us packets, waits for us too.
func (e *engine) toServer(dev tun.Device, sock *os.File) {
	out, err := sock.SyscallConn()
	if err != nil {
		return
	}
	buf, size := [][]byte{make([]byte, 2048)}, []int{0}
	for {
		if _, err := dev.Read(buf, size, 0); err != nil {
			return
		}
		e.mu.Lock()
		pass := e.up && e.tun == dev
		e.mu.Unlock()
		if !pass {
			continue
		}
		_ = out.Write(func(fd uintptr) bool {
			if n, err := syscall.Write(int(fd), buf[0][:size[0]]); err == nil {
				e.tx.Add(int64(n))
			}
			return true
		})
	}
}

func (e *engine) fromServer(sock *os.File) {
	buf := make([]byte, 65536)
	for {
		n, err := sock.Read(buf)
		if err != nil {
			if !errors.Is(err, io.EOF) && !errors.Is(err, os.ErrClosed) {
				logf("ovpn: packets: %v", err)
			}
			return
		}
		e.rx.Add(int64(n))
		e.mu.Lock()
		dev := e.tun
		e.mu.Unlock()
		if dev != nil && n > 0 {
			_, _ = dev.Write([][]byte{buf[:n]}, 0)
		}
	}
}

// changedLocked wakes whoever waits for the tunnel. With e.mu held.
func (e *engine) changedLocked() {
	close(e.changed)
	e.changed = make(chan struct{})
}

// network is the tunnel's network stack, once the tunnel is up.
func (e *engine) network(ctx context.Context) (*netstack.Net, error) {
	for {
		e.mu.Lock()
		tnet, up, failed, changed := e.tnet, e.up, e.failed, e.changed
		e.mu.Unlock()
		if failed != "" {
			return nil, tunnelError(failed)
		}
		if up {
			return tnet, nil
		}
		select {
		case <-ctx.Done():
			return nil, tunnelError("no_vpn")
		case <-changed:
		}
	}
}

// tunnelError is an X-Reason.
type tunnelError string

func (t tunnelError) Error() string { return string(t) }
