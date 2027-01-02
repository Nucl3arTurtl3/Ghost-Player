// Copyright (C) 2027 Ghost Cable TV contributors
// SPDX-License-Identifier: GPL-3.0-only

package main

import (
	"errors"
	"os"
)

// On Windows the app takes WireGuard files only: OpenVPN's client isn't built
// for it, and is never asked for.
var errNoOvpn = errors.New("no OpenVPN on Windows")

func packetPair() (ours, theirs *os.File, err error) { return nil, nil, errNoOvpn }

func writePacket(uintptr, []byte) (int, error) { return 0, errNoOvpn }
