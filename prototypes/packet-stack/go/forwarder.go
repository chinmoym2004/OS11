package main

import (
	"bytes"
	"context"
	"errors"
	"io"
	"net"
	"net/netip"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"golang.org/x/sys/unix"
	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv6"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"gvisor.dev/gvisor/pkg/tcpip/transport/icmp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/udp"
	"gvisor.dev/gvisor/pkg/waiter"
)

const (
	nic            = 1
	maxTCP         = 512
	maxUDP         = 512
	bufferSize     = 256 << 10
	connectTimeout = 10 * time.Second
	// How long an app may take to complete a connection after the server accepted. The stack alone
	// would hold the slot and the server connection for minutes.
	handshakeTimeout = 10 * time.Second
)

var (
	testNet4 = netip.MustParsePrefix("192.0.2.0/24")
	testNet6 = netip.MustParsePrefix("2001:db8::/32")
	packets  = sync.Pool{New: func() any { b := make([]byte, 65535); return &b }}
)

type forwarder struct {
	stack    *stack.Stack
	closeTun func()
	redirect bool
	udpIdle  time.Duration
	// dial is replaced in tests, which must not reach real servers.
	dial   func(network, address string) (net.Conn, error)
	ctx    context.Context
	cancel context.CancelFunc
	flows  sync.WaitGroup

	// stopping guards flows, which must not grow once stop waits for it.
	stopMu   sync.Mutex
	stopping bool

	tcpOpen, tcpTotal, tcpOverLimit, tcpFailed atomic.Int64
	udpOpen, udpTotal, udpOverLimit            atomic.Int64
	protectFailed, up, down, pings, forbidden  atomic.Int64
}

// tcpServer is the part of a TCP connection that serveTCP needs.
type tcpServer interface {
	net.Conn
	CloseWrite() error
	SetLinger(seconds int) error
}

// deliver hands one packet to the stack, which does all checks beyond the version.
func deliver(to stack.NetworkDispatcher, packet []byte) {
	var protocol tcpip.NetworkProtocolNumber
	switch header.IPVersion(packet) {
	case header.IPv4Version:
		protocol = header.IPv4ProtocolNumber
	case header.IPv6Version:
		protocol = header.IPv6ProtocolNumber
	default:
		return
	}
	pkt := stack.NewPacketBuffer(stack.PacketBufferOptions{Payload: buffer.MakeWithData(packet)})
	to.DeliverNetworkPacket(protocol, pkt)
	pkt.DecRef()
}

// newForwarder calls closeTun at the end, also when it fails.
func newForwarder(link stack.LinkEndpoint, closeTun func(), redirect bool, udpIdleSeconds int) (*forwarder, error) {
	s := stack.New(stack.Options{
		NetworkProtocols: []stack.NetworkProtocolFactory{ipv4.NewProtocol, ipv6.NewProtocol},
		TransportProtocols: []stack.TransportProtocolFactory{
			tcp.NewProtocol, udp.NewProtocol, icmp.NewProtocol4, icmp.NewProtocol6,
		},
	})
	f := &forwarder{stack: s, closeTun: closeTun, redirect: redirect, udpIdle: time.Duration(udpIdleSeconds) * time.Second}
	f.dial = f.dialProtected
	f.ctx, f.cancel = context.WithCancel(context.Background())

	receive := tcpip.TCPReceiveBufferSizeRangeOption{Min: 4 << 10, Default: bufferSize, Max: bufferSize}
	send := tcpip.TCPSendBufferSizeRangeOption{Min: 4 << 10, Default: bufferSize, Max: bufferSize}
	sack := tcpip.TCPSACKEnabled(true)
	for _, option := range []tcpip.SettableTransportProtocolOption{&receive, &send, &sack} {
		if err := s.SetTransportProtocolOption(tcp.ProtocolNumber, option); err != nil {
			return nil, f.abandon(err)
		}
	}
	s.SetTransportProtocolHandler(tcp.ProtocolNumber, tcp.NewForwarder(s, bufferSize, maxTCP, f.serveTCP).HandlePacket)
	udpFlows := udp.NewForwarder(s, f.acceptUDP)
	s.SetTransportProtocolHandler(udp.ProtocolNumber, func(id stack.TransportEndpointID, pkt *stack.PacketBuffer) bool {
		return !validUDP(s, pkt) || udpFlows.HandlePacket(id, pkt)
	})
	// The stack would answer a ping to any address itself, which says nothing about the real host.
	drop := func(stack.TransportEndpointID, *stack.PacketBuffer) bool { f.pings.Add(1); return true }
	s.SetTransportProtocolHandler(icmp.ProtocolNumber4, drop)
	s.SetTransportProtocolHandler(icmp.ProtocolNumber6, drop)

	if err := s.CreateNIC(nic, link); err != nil {
		return nil, f.abandon(err)
	}
	// Accept packets for every address and answer from it.
	if err := s.SetPromiscuousMode(nic, true); err != nil {
		return nil, f.abandon(err)
	}
	if err := s.SetSpoofing(nic, true); err != nil {
		return nil, f.abandon(err)
	}
	s.SetRouteTable([]tcpip.Route{
		{Destination: header.IPv4EmptySubnet, NIC: nic},
		{Destination: header.IPv6EmptySubnet, NIC: nic},
	})
	return f, nil
}

func (f *forwarder) abandon(err tcpip.Error) error {
	f.stop()
	return errors.New(err.String())
}

// begin counts a new flow, unless the forwarder is stopping.
func (f *forwarder) begin() bool {
	f.stopMu.Lock()
	defer f.stopMu.Unlock()
	if f.stopping {
		return false
	}
	f.flows.Add(1)
	return true
}

func (f *forwarder) stop() {
	f.stopMu.Lock()
	f.stopping = true
	f.stopMu.Unlock()
	f.cancel()
	ended := make(chan struct{})
	go func() {
		f.flows.Wait()
		close(ended)
	}()
	// The stack waits for an app that never finishes its handshake and has no way to cancel that
	// wait. Aborting the endpoint ends it. A flow can get there late, hence the repetition.
	for waiting := true; waiting; {
		for _, e := range f.stack.RegisteredEndpoints() {
			if e, ok := e.(*tcp.Endpoint); ok {
				e.Abort()
			}
		}
		select {
		case <-ended:
			waiting = false
		case <-time.After(10 * time.Millisecond):
		}
	}
	f.stack.Destroy()
	f.closeTun()
}

func (f *forwarder) stats() []int64 {
	s := f.stack.Stats()
	malformed := s.IP.MalformedPacketsReceived.Value() + s.TCP.InvalidSegmentsReceived.Value() +
		s.TCP.ChecksumErrors.Value() + s.UDP.MalformedPacketsReceived.Value() + s.UDP.ChecksumErrors.Value()
	return []int64{
		1, f.tcpOpen.Load(), f.tcpTotal.Load(), f.tcpOverLimit.Load(), f.tcpFailed.Load(),
		f.udpOpen.Load(), f.udpTotal.Load(), f.udpOverLimit.Load(), f.protectFailed.Load(),
		int64(s.IP.PacketsReceived.Value()), int64(malformed), f.up.Load(), f.down.Load(),
		f.pings.Load(), f.forbidden.Load(),
	}
}

// target returns where to connect for a destination, or false if apps must not reach it this way.
// Without this check a crafted packet could reach servers that only listen on this device.
func (f *forwarder) target(dst netip.AddrPort) (string, bool) {
	addr := dst.Addr().Unmap()
	if dst.Port() == 0 {
		f.forbidden.Add(1)
		return "", false
	}
	if f.redirect && testNet4.Contains(addr) {
		addr = netip.AddrFrom4([4]byte{127, 0, 0, 1})
	} else if f.redirect && testNet6.Contains(addr) {
		addr = netip.IPv6Loopback()
	} else if f.redirect || addr.IsLoopback() || addr.IsUnspecified() || addr.IsMulticast() ||
		addr == netip.AddrFrom4([4]byte{255, 255, 255, 255}) {
		f.forbidden.Add(1)
		return "", false
	}
	return netip.AddrPortFrom(addr, dst.Port()).String(), true
}

func (f *forwarder) dialProtected(network, address string) (net.Conn, error) {
	d := net.Dialer{
		Timeout: connectTimeout,
		Control: func(_, _ string, c syscall.RawConn) error {
			ok := false
			if err := c.Control(func(fd uintptr) { ok = protect(fd) }); err != nil {
				return err
			}
			if !ok {
				f.protectFailed.Add(1)
				return errors.New("the socket would loop back into the tunnel")
			}
			return nil
		},
	}
	return d.DialContext(f.ctx, network, address)
}

// enter counts a flow, or returns false at the limit.
func enter(open, total, overLimit *atomic.Int64, limit int64) bool {
	for n := open.Load(); n < limit; n = open.Load() {
		if open.CompareAndSwap(n, n+1) {
			total.Add(1)
			return true
		}
	}
	overLimit.Add(1)
	return false
}

// serveTCP runs in its own goroutine per new connection. The app's connect() succeeds only after the
// real server accepted.
func (f *forwarder) serveTCP(r *tcp.ForwarderRequest) {
	if !f.begin() {
		r.Complete(false)
		return
	}
	defer f.flows.Done()
	id := r.ID() // Not readable after Complete.
	address, ok := f.target(id.Local)
	if !ok {
		r.Complete(true)
		return
	}
	if !enter(&f.tcpOpen, &f.tcpTotal, &f.tcpOverLimit, maxTCP) {
		r.Complete(true)
		return
	}
	defer f.tcpOpen.Add(-1)
	dialled, err := f.dial("tcp", address)
	if err != nil {
		f.tcpFailed.Add(1)
		r.Complete(true)
		return
	}
	server := dialled.(tcpServer)
	var queue waiter.Queue
	late := time.AfterFunc(handshakeTimeout, func() {
		// The endpoint is not ours before the handshake ends, so look it up.
		for _, e := range f.stack.RegisteredEndpoints() {
			if e, ok := e.(*tcp.Endpoint); ok && e.Info().(*stack.TransportEndpointInfo).ID == id {
				e.Abort()
			}
		}
	})
	ep, tcpErr := r.CreateEndpoint(&queue)
	late.Stop()
	if tcpErr != nil {
		server.Close()
		r.Complete(true)
		return
	}
	r.Complete(false)
	client := gonet.NewTCPConn(&queue, ep)

	// A failure on one side becomes a reset on the other. An orderly end becomes a half-close.
	var once sync.Once
	reset := func() {
		once.Do(func() {
			server.SetLinger(0)
			server.Close()
			ep.Abort()
		})
	}
	defer context.AfterFunc(f.ctx, reset)()
	var both sync.WaitGroup
	pump := func(dst interface {
		io.Writer
		CloseWrite() error
	}, src io.Reader, count *atomic.Int64) {
		defer both.Done()
		buf := make([]byte, 32<<10)
		for {
			n, err := src.Read(buf)
			if n > 0 {
				if _, err := dst.Write(buf[:n]); err != nil {
					reset()
					return
				}
				count.Add(int64(n))
			}
			if err == io.EOF {
				if dst.CloseWrite() != nil {
					reset()
				}
				return
			}
			if err != nil {
				reset()
				return
			}
		}
	}
	both.Add(2)
	go pump(server, client, &f.up)
	go pump(client, server, &f.down)
	both.Wait()
	server.Close()
	client.Close()
}

// validUDP checks and counts a datagram like the stack's UDP endpoint does. The stack itself only
// does so once a flow is open, so without this a damaged datagram would take up a flow.
func validUDP(s *stack.Stack, pkt *stack.PacketBuffer) bool {
	network := pkt.Network()
	length, checksum := header.UDPValid(
		header.UDP(pkt.TransportHeader().Slice()),
		func() uint16 { return pkt.Data().Checksum() },
		uint16(pkt.Data().Size()),
		pkt.NetworkProtocolNumber,
		network.SourceAddress(),
		network.DestinationAddress(),
		pkt.RXChecksumValidated)
	if !length {
		s.Stats().UDP.MalformedPacketsReceived.Increment()
	} else if !checksum {
		s.Stats().UDP.ChecksumErrors.Increment()
	}
	return length && checksum
}

// acceptUDP runs on the packet path. It registers the flow before the next datagram is handled.
func (f *forwarder) acceptUDP(r *udp.ForwarderRequest) bool {
	address, ok := f.target(r.ID().Local)
	if !ok || !f.begin() {
		return true
	}
	started := false
	defer func() {
		if !started {
			f.flows.Done()
		}
	}()
	if !enter(&f.udpOpen, &f.udpTotal, &f.udpOverLimit, maxUDP) {
		return true
	}
	queue := new(waiter.Queue)
	ep, err := r.CreateEndpoint(queue)
	if err != nil {
		f.udpOpen.Add(-1)
		return true
	}
	// By default the stack marks answers "don't fragment", yet still sends large ones in fragments,
	// all with the ID 0. Two at once could then be joined wrongly.
	if err := ep.SetSockOptInt(tcpip.MTUDiscoverOption, int(tcpip.PMTUDiscoveryDont)); err != nil {
		ep.Close()
		f.udpOpen.Add(-1)
		return true
	}
	started = true
	go f.serveUDP(address, queue, ep)
	return true
}

func (f *forwarder) serveUDP(address string, queue *waiter.Queue, ep tcpip.Endpoint) {
	defer f.flows.Done()
	defer f.udpOpen.Add(-1)
	defer ep.Close()
	dialled, err := f.dial("udp", address)
	if err != nil {
		return
	}
	server := dialled.(interface {
		net.Conn
		syscall.Conn
	})
	ctx, cancel := context.WithCancel(f.ctx)
	idle := time.AfterFunc(f.udpIdle, cancel)
	defer idle.Stop()

	replies := make(chan struct{})
	defer func() { cancel(); server.Close(); <-replies }()
	go func() {
		defer close(replies)
		raw, err := server.SyscallConn()
		if err != nil {
			return
		}
		for ctx.Err() == nil {
			// Borrow a buffer only while there is something to read, so that idle flows stay small.
			var buf *[]byte
			var n int
			var readErr error
			err := raw.Read(func(fd uintptr) bool {
				buf = packets.Get().(*[]byte)
				n, _, readErr = unix.Recvfrom(int(fd), *buf, 0)
				if readErr == unix.EAGAIN {
					packets.Put(buf)
					return false
				}
				return true
			})
			if err != nil {
				return
			}
			if readErr == nil {
				var data bytes.Reader
				data.Reset((*buf)[:n])
				if _, err := ep.Write(&data, tcpip.WriteOptions{}); err == nil {
					f.down.Add(int64(n))
				}
				idle.Reset(f.udpIdle)
			}
			packets.Put(buf)
		}
	}()

	entry, readable := waiter.NewChannelEntry(waiter.ReadableEvents)
	queue.EventRegister(&entry)
	defer queue.EventUnregister(&entry)
	var data bytes.Buffer
	for {
		data.Reset()
		_, err := ep.Read(&data, tcpip.ReadOptions{})
		if _, empty := err.(*tcpip.ErrWouldBlock); empty {
			select {
			case <-readable:
				continue
			case <-ctx.Done():
				return
			}
		}
		if err != nil {
			return
		}
		// A refusal from the server shows up here. UDP apps expect loss, so the flow goes on.
		if n, err := server.Write(data.Bytes()); err == nil {
			f.up.Add(int64(n))
		}
		idle.Reset(f.udpIdle)
	}
}
