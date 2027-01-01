//go:build android

// Command forwarder is the gVisor netstack half of the packet stack prototype. It is built as a C
// shared library and implements ../fwd.h.
package main

// int fwd_protect(int fd);
import "C"

import (
	"sync"
	"unsafe"
)

var (
	mu      sync.Mutex
	current *forwarder
)

//export fwd_start
func fwd_start(tunFD, mtu, redirect, udpIdleSeconds C.int) C.int {
	mu.Lock()
	defer mu.Unlock()
	if current != nil {
		return -1
	}
	f, err := start(int(tunFD), uint32(mtu), redirect != 0, int(udpIdleSeconds))
	if err != nil {
		return -1
	}
	current = f
	return 0
}

//export fwd_stop
func fwd_stop() {
	mu.Lock()
	defer mu.Unlock()
	if current != nil {
		current.stop()
		current = nil
	}
}

//export fwd_stats
func fwd_stats(out *C.longlong) {
	mu.Lock()
	defer mu.Unlock()
	if current == nil {
		return
	}
	for i, v := range current.stats() {
		*(*C.longlong)(unsafe.Add(unsafe.Pointer(out), i*C.sizeof_longlong)) = C.longlong(v)
	}
}

func protect(fd uintptr) bool { return C.fwd_protect(C.int(fd)) != 0 }

func main() {}
