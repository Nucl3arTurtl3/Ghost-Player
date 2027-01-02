// Copyright (C) 2027 Ghost Cable TV contributors
// SPDX-License-Identifier: GPL-3.0-only

//go:build !windows

package main

import (
	"os"
	"syscall"
)

// packetPair is the way to the OpenVPN client and back: one message is one
// packet, and nothing is lost in between.
func packetPair() (ours, theirs *os.File, err error) {
	fds, err := syscall.Socketpair(syscall.AF_UNIX, syscall.SOCK_SEQPACKET|syscall.SOCK_CLOEXEC, 0)
	if err != nil {
		return nil, nil, err
	}
	for _, fd := range fds {
		_ = syscall.SetsockoptInt(fd, syscall.SOL_SOCKET, syscall.SO_SNDBUF, 4<<20) // as much as the device allows
	}
	_ = syscall.SetNonblock(fds[0], true)
	return os.NewFile(uintptr(fds[0]), "tunnel"), os.NewFile(uintptr(fds[1]), "tunnel"), nil
}

func writePacket(fd uintptr, packet []byte) (int, error) { return syscall.Write(int(fd), packet) }
