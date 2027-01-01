package main

import (
	"sync"

	"golang.org/x/sys/unix"
	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/rawfile"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/fdbased"
	"gvisor.dev/gvisor/pkg/tcpip/link/stopfd"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
)

// tunLink writes packets with fdbased but reads them itself. To spread packets over
// its workers, fdbased wants 4 bytes after the IP header and drops a packet with fewer.
// That loses the last fragment, and so the whole datagram, when it holds 1 to 3 bytes.
// Here one goroutine reads every packet and leaves all checks to the IP layer.
type tunLink struct {
	stack.LinkEndpoint
	tun    int
	stop   stopfd.StopFD
	reader sync.WaitGroup

	mu       sync.Mutex
	attached bool
}

func newTunLink(tun int, mtu uint32) (*tunLink, error) {
	// This also makes the tunnel non-blocking, which the reader needs.
	writer, err := fdbased.New(&fdbased.Options{FDs: []int{tun}, MTU: mtu})
	if err != nil {
		return nil, err
	}
	stop, err := stopfd.New()
	if err != nil {
		writer.Close()
		return nil, err
	}
	return &tunLink{LinkEndpoint: writer, tun: tun, stop: stop}, nil
}

// Attach starts the reader. The stack passes nil to stop it. The writer is never attached.
func (l *tunLink) Attach(to stack.NetworkDispatcher) {
	l.mu.Lock()
	defer l.mu.Unlock()
	switch {
	case to != nil && !l.attached:
		l.attached = true
		l.reader.Add(1)
		go l.read(to)
	case to == nil && l.attached:
		l.attached = false
		l.stop.Stop()
		l.reader.Wait()
	}
}

func (l *tunLink) IsAttached() bool {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.attached
}

func (l *tunLink) Wait() { l.reader.Wait() }

// Close runs after Attach(nil), so nothing polls the stop descriptor any more.
func (l *tunLink) Close() {
	l.stop.Close()
	l.LinkEndpoint.Close()
}

func (l *tunLink) read(to stack.NetworkDispatcher) {
	defer l.reader.Done()
	packet := make([]byte, 65535)
	into := []unix.Iovec{{Base: &packet[0]}}
	into[0].SetLen(len(packet))
	for {
		n, errno := rawfile.BlockingReadvUntilStopped(l.stop.EFD, l.tun, into)
		if n <= 0 || errno != 0 {
			return
		}
		var protocol tcpip.NetworkProtocolNumber
		switch header.IPVersion(packet[:n]) {
		case header.IPv4Version:
			protocol = header.IPv4ProtocolNumber
		case header.IPv6Version:
			protocol = header.IPv6ProtocolNumber
		default:
			continue
		}
		pkt := stack.NewPacketBuffer(stack.PacketBufferOptions{Payload: buffer.MakeWithData(packet[:n])})
		to.DeliverNetworkPacket(protocol, pkt)
		pkt.DecRef()
	}
}
