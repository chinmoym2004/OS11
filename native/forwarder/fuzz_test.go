//go:build !android

package main

import (
	"bytes"
	"context"
	"encoding/binary"
	"errors"
	"flag"
	"math/rand/v2"
	"net"
	"net/netip"
	"os"
	"runtime"
	"sync"
	"testing"
	"time"

	"golang.org/x/sys/unix"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
)

// The tests turn bytes into packets for the forwarder. Servers are socket pairs inside this process,
// so nothing reaches a network. Two ports are kept for the check that good traffic still works.
const (
	testMTU     = 1500
	probePort   = 7
	refusedPort = 9
)

func protect(uintptr) bool { panic("a test tried to open a real connection") }

// testLink is the tunnel: packets in by hand, packets out through a channel.
type testLink struct {
	*channel.Endpoint
	to stack.NetworkDispatcher
}

func (l *testLink) Attach(to stack.NetworkDispatcher) {
	if to != nil {
		l.to = to
	}
	l.Endpoint.Attach(to)
}

type echoConn struct {
	*net.UnixConn
	peer *net.UnixConn
}

func (echoConn) SetLinger(int) error { return nil }

// Close ends the echo side too. A closed datagram pair does not wake its reader on macOS.
func (c echoConn) Close() error {
	c.peer.Close()
	return c.UnixConn.Close()
}

func pair(kind int) (ours, theirs *net.UnixConn, err error) {
	fds, err := unix.Socketpair(unix.AF_UNIX, kind, 0)
	if err != nil {
		return nil, nil, err
	}
	conns := [2]*net.UnixConn{}
	for i, fd := range fds {
		file := os.NewFile(uintptr(fd), "pair")
		conn, err := net.FileConn(file)
		file.Close()
		if err != nil {
			return nil, nil, err
		}
		conns[i] = conn.(*net.UnixConn)
	}
	return conns[0], conns[1], nil
}

type bench struct {
	t       testing.TB
	f       *forwarder
	link    *testLink
	cancel  context.CancelFunc
	workers sync.WaitGroup
	out     chan []byte

	mu     sync.Mutex
	dialed map[string]int
	bad    string
}

func newBench(t testing.TB, redirect bool, udpIdleSeconds int) *bench {
	b := &bench{t: t, link: &testLink{Endpoint: channel.New(1024, testMTU, "")}, out: make(chan []byte, 4096), dialed: map[string]int{}}
	f, err := newForwarder(b.link, func() {}, redirect, udpIdleSeconds)
	if err != nil {
		t.Fatal(err)
	}
	f.dial = b.dial
	b.f = f
	ctx, cancel := context.WithCancel(context.Background())
	b.cancel = cancel
	b.workers.Add(1)
	go func() {
		defer b.workers.Done()
		for {
			pkt := b.link.ReadContext(ctx)
			if pkt == nil {
				return
			}
			view := pkt.ToView()
			data := bytes.Clone(view.AsSlice())
			view.Release()
			pkt.DecRef()
			select {
			case b.out <- data:
			default: // Like a full tunnel.
			}
		}
	}()
	return b
}

func (b *bench) dial(network, address string) (net.Conn, error) {
	to := netip.MustParseAddrPort(address)
	ip := to.Addr()
	wrong := to.Port() == 0
	if b.f.redirect {
		wrong = wrong || !ip.IsLoopback()
	} else {
		wrong = wrong || ip.IsLoopback() || ip.IsUnspecified() || ip.IsMulticast() || ip.Is4In6() || ip.String() == "255.255.255.255"
	}
	b.mu.Lock()
	b.dialed[network+" "+address]++
	if wrong {
		b.bad = network + " " + address
	}
	b.mu.Unlock()
	if to.Port() == refusedPort {
		return nil, errors.New("refused")
	}
	kind := unix.SOCK_STREAM
	if network == "udp" {
		kind = unix.SOCK_DGRAM
	}
	ours, theirs, err := pair(kind)
	if err != nil {
		return nil, err
	}
	b.workers.Add(1)
	go func() {
		defer b.workers.Done()
		defer theirs.Close()
		buf := make([]byte, 65535)
		for {
			n, err := theirs.Read(buf)
			if err != nil {
				return
			}
			if _, err := theirs.Write(buf[:n]); err != nil {
				return
			}
		}
	}()
	return echoConn{ours, theirs}, nil
}

func (b *bench) send(packet []byte) { deliver(b.link.to, packet) }

// answer waits for a packet that matches.
func (b *bench) answer(wait time.Duration, match func(seen) bool) (seen, bool) {
	limit := time.NewTimer(wait)
	defer limit.Stop()
	for {
		select {
		case packet := <-b.out:
			if s, ok := parse(packet); ok && match(s) {
				return s, true
			}
		case <-limit.C:
			return seen{}, false
		}
	}
}

// probe checks that ordinary traffic passes.
func (b *bench) probe(round int) {
	b.t.Helper()
	from := uint16(50000 + round%10000)
	for _, v6 := range []bool{false, true} {
		src, dst := addresses(v6, 0)
		ask := []byte("still there?")
		b.send(ipPacket(src, dst, 17, udpPacket(src, dst, from, probePort, ask)))
		if _, ok := b.answer(5*time.Second, func(s seen) bool {
			return s.protocol == 17 && s.to == from && bytes.Equal(s.data, ask)
		}); !ok {
			b.t.Fatalf("UDP no longer works, IPv6 %v, counters %v", v6, b.f.stats())
		}
		toUs := func(s seen) bool { return s.protocol == 6 && s.to == from && s.from == probePort }
		b.send(ipPacket(src, dst, 6, tcpPacket(src, dst, from, probePort, 100, 0, 2, 65535, nil, nil)))
		syn, ok := b.answer(5*time.Second, func(s seen) bool { return toUs(s) && s.flags == 0x12 })
		if !ok || syn.ack != 101 {
			b.t.Fatalf("TCP no longer connects, IPv6 %v, counters %v", v6, b.f.stats())
		}
		b.send(ipPacket(src, dst, 6, tcpPacket(src, dst, from, probePort, 101, syn.seq+1, 0x18, 65535, nil, ask)))
		if _, ok := b.answer(5*time.Second, func(s seen) bool { return toUs(s) && bytes.Equal(s.data, ask) }); !ok {
			b.t.Fatalf("TCP no longer carries data, IPv6 %v, counters %v", v6, b.f.stats())
		}
		b.send(ipPacket(src, dst, 6, tcpPacket(src, dst, from, probePort, 101+uint32(len(ask)), syn.seq+1, 0x14, 0, nil, nil)))
	}
}

// close stops the forwarder and checks that it leaves nothing behind.
func (b *bench) close() {
	b.t.Helper()
	done := make(chan struct{})
	go func() { b.f.stop(); close(done) }()
	select {
	case <-done:
	case <-time.After(10 * time.Second):
		all := make([]byte, 1<<20)
		b.t.Fatalf("stop hangs, counters %v\n%s", b.f.stats(), all[:runtime.Stack(all, true)])
	}
	b.cancel()
	b.workers.Wait()
	if s := b.f.stats(); s[1] != 0 || s[5] != 0 {
		b.t.Fatalf("flows left after stop: %v", s)
	}
	if b.bad != "" {
		b.t.Fatalf("dialled a forbidden address: %s", b.bad)
	}
}

// ---- Packets, built and read without the stack's own code ----

func sum(parts ...[]byte) uint16 {
	var total uint32
	for _, p := range parts {
		for i := 0; i < len(p); i += 2 {
			total += uint32(p[i]) << 8
			if i+1 < len(p) {
				total += uint32(p[i+1])
			}
		}
	}
	for total > 0xffff {
		total = total>>16 + total&0xffff
	}
	return uint16(total)
}

// transportSum covers the pseudo header too. Over a valid packet it is 0xffff.
func transportSum(src, dst netip.Addr, protocol byte, data []byte) uint16 {
	rest := binary.BigEndian.AppendUint32(nil, uint32(len(data)))
	return sum(src.AsSlice(), dst.AsSlice(), rest, []byte{0, protocol}, data)
}

func addresses(v6 bool, selector byte) (src, dst netip.Addr) {
	four := []string{"192.0.2.1", "192.0.2.77", "127.0.0.1", "0.0.0.0", "255.255.255.255", "224.0.0.1", "10.0.0.2", "198.51.100.7"}
	six := []string{"2001:db8::1", "2001:db8:1::77", "::1", "::", "::ffff:127.0.0.1", "ff02::1", "fd00::2", "::ffff:192.0.2.1"}
	names, src := four, netip.MustParseAddr("10.0.0.2")
	if v6 {
		names, src = six, netip.MustParseAddr("fd00::2")
	}
	// Mostly the addresses that lead somewhere.
	if selector < 192 {
		return src, netip.MustParseAddr(names[selector%2])
	}
	if selector >= 248 {
		src = netip.MustParseAddr(names[selector%8])
	}
	return src, netip.MustParseAddr(names[selector/8%8])
}

func udpPacket(src, dst netip.Addr, from, to uint16, data []byte) []byte {
	p := binary.BigEndian.AppendUint16(nil, from)
	p = binary.BigEndian.AppendUint16(p, to)
	p = binary.BigEndian.AppendUint16(p, uint16(8+len(data)))
	p = append(append(p, 0, 0), data...)
	check := ^transportSum(src, dst, 17, p)
	if check == 0 {
		check = 0xffff
	}
	binary.BigEndian.PutUint16(p[6:], check)
	return p
}

func tcpPacket(src, dst netip.Addr, from, to uint16, seq, ack uint32, flags byte, window uint16, options, data []byte) []byte {
	for len(options)%4 != 0 {
		options = append(options, 1)
	}
	p := binary.BigEndian.AppendUint16(nil, from)
	p = binary.BigEndian.AppendUint16(p, to)
	p = binary.BigEndian.AppendUint32(p, seq)
	p = binary.BigEndian.AppendUint32(p, ack)
	p = append(p, byte(5+len(options)/4)<<4, flags)
	p = binary.BigEndian.AppendUint16(p, window)
	p = append(append(append(p, 0, 0, 0, 0), options...), data...)
	binary.BigEndian.PutUint16(p[16:], ^transportSum(src, dst, 6, p))
	return p
}

func ipPacket(src, dst netip.Addr, protocol byte, data []byte) []byte {
	return ipPart(src, dst, protocol, data, 0, 0, false)
}

// ipPart builds one fragment. An offset of 0 without more to come is a whole packet.
func ipPart(src, dst netip.Addr, protocol byte, data []byte, id uint16, offset int, more bool) []byte {
	field := uint16(offset) &^ 7
	if src.Is4() {
		field /= 8
		if more {
			field |= 0x2000
		}
		p := []byte{0x45, 0}
		p = binary.BigEndian.AppendUint16(p, uint16(20+len(data)))
		p = binary.BigEndian.AppendUint16(p, id)
		p = binary.BigEndian.AppendUint16(p, field)
		p = append(p, 64, protocol, 0, 0)
		p = append(append(p, src.AsSlice()...), dst.AsSlice()...)
		binary.BigEndian.PutUint16(p[10:], ^sum(p))
		return append(p, data...)
	}
	if offset != 0 || more {
		if more {
			field |= 1
		}
		header := binary.BigEndian.AppendUint16([]byte{protocol, 0}, field)
		data = append(binary.BigEndian.AppendUint32(header, uint32(id)), data...)
		protocol = 44
	}
	p := binary.BigEndian.AppendUint16([]byte{0x60, 0, 0, 0}, uint16(len(data)))
	p = append(append(p, protocol, 64), append(src.AsSlice(), dst.AsSlice()...)...)
	return append(p, data...)
}

type seen struct {
	src, dst netip.Addr
	protocol byte
	from, to uint16
	seq, ack uint32
	flags    byte
	data     []byte
	// complete is false for fragments and packets with extension headers.
	complete bool
}

// parse takes a packet apart. It returns false for anything a receiver must drop.
func parse(p []byte) (s seen, ok bool) {
	var body []byte
	switch {
	case len(p) >= 20 && p[0]>>4 == 4:
		head, total := int(p[0]&15)*4, int(binary.BigEndian.Uint16(p[2:]))
		if head < 20 || total < head || total > len(p) || sum(p[:head]) != 0xffff {
			return s, false
		}
		s.src, s.dst = netip.AddrFrom4([4]byte(p[12:16])), netip.AddrFrom4([4]byte(p[16:20]))
		s.protocol, body = p[9], p[head:total]
		s.complete = binary.BigEndian.Uint16(p[6:])&0x3fff == 0
	case len(p) >= 40 && p[0]>>4 == 6:
		total := 40 + int(binary.BigEndian.Uint16(p[4:]))
		if total > len(p) {
			return s, false
		}
		s.src, s.dst = netip.AddrFrom16([16]byte(p[8:24])), netip.AddrFrom16([16]byte(p[24:40]))
		s.protocol, body = p[6], p[40:total]
		s.complete = true
	default:
		return s, false
	}
	switch {
	case !s.complete:
		return s, true
	case s.protocol == 17:
		if len(body) < 8 {
			return s, false
		}
		n := int(binary.BigEndian.Uint16(body[4:]))
		zero := body[6] == 0 && body[7] == 0
		if n < 8 || n > len(body) || (zero && s.src.Is6()) || (!zero && transportSum(s.src, s.dst, 17, body[:n]) != 0xffff) {
			return s, false
		}
		s.data = body[8:n]
	case s.protocol == 6:
		if len(body) < 20 || int(body[12]>>4)*4 < 20 || int(body[12]>>4)*4 > len(body) || transportSum(s.src, s.dst, 6, body) != 0xffff {
			return s, false
		}
		s.seq, s.ack, s.flags = binary.BigEndian.Uint32(body[4:]), binary.BigEndian.Uint32(body[8:]), body[13]
		s.data = body[int(body[12]>>4)*4:]
	default:
		s.complete = s.protocol != 0 && s.protocol != 43 && s.protocol != 44 && s.protocol != 60
		return s, true
	}
	s.from, s.to = binary.BigEndian.Uint16(body), binary.BigEndian.Uint16(body[2:])
	return s, true
}

// ---- From bytes to packets ----

// source hands out the bytes of a test case, then zeros.
type source struct{ rest []byte }

func (s *source) next() byte {
	if len(s.rest) == 0 {
		return 0
	}
	b := s.rest[0]
	s.rest = s.rest[1:]
	return b
}

func (s *source) next16() uint16 { return uint16(s.next())<<8 | uint16(s.next()) }

func (s *source) take(n int) []byte {
	n = min(n, len(s.rest))
	b := bytes.Clone(s.rest[:n])
	s.rest = s.rest[n:]
	return b
}

type client struct{ next, peer uint32 }

type player struct {
	clients [16]client
	// allowed holds how often each UDP flow may open, judged by the valid whole packets sent. A
	// refused flow ends at once, so each packet may open it again. It means nothing once
	// loose is set, which a fragment or an extension header does.
	allowed map[[2]netip.AddrPort]int
	loose   bool
}

const maxPackets = 200

// play runs a test case. Each step starts with a byte that selects what to send.
func (p *player) play(b *bench, input []byte) {
	s := &source{input}
	for sent := 0; len(s.rest) > 0 && sent < maxPackets; sent++ {
		kind := s.next()
		switch kind % 8 {
		case 0:
			p.send(b, s.take(int(s.next16())%testMTU))
		case 1:
			limit := time.Duration(kind>>3) * 100 * time.Microsecond
			b.answer(limit, func(got seen) bool { p.learn(got); return false })
		case 2, 3, 4:
			p.transport(b, s, 6)
		case 5, 6:
			p.transport(b, s, 17)
		case 7:
			p.transport(b, s, s.next())
		}
	}
}

func (p *player) learn(got seen) {
	if got.protocol == 6 && got.to >= 10000 && got.to < 10016 {
		c := &p.clients[got.to-10000]
		c.peer = got.seq + uint32(len(got.data)) + uint32(got.flags&1) + uint32(got.flags>>1&1)
	}
}

func (p *player) transport(b *bench, s *source, protocol byte) {
	shape, flow := s.next(), s.next()
	v6 := shape&1 != 0
	src, dst := addresses(v6, s.next())
	index := flow & 7
	if v6 {
		index |= 8
	}
	from := 10000 + uint16(index)
	to := []uint16{80, 443, refusedPort, 0}[flow>>3&3]
	size := int(s.next())
	if shape&2 != 0 {
		size *= 24
	}
	data := make([]byte, size)
	for i := range data {
		data[i] = byte(i)
	}
	var body []byte
	switch protocol {
	case 6:
		c := &p.clients[index]
		flags := s.next()
		off, window := s.next(), s.next16()
		seq, ack := c.next, c.peer
		if off == 0 {
			if flags&2 != 0 {
				size = min(size, 1)
				data = data[:size]
			}
			c.next += uint32(size) + uint32(flags&1) + uint32(flags>>1&1)
		} else if off < 128 {
			seq += uint32(int8(off << 1))
		} else {
			ack += uint32(int8(off << 1))
		}
		var options []byte
		if shape&4 != 0 {
			options = s.take(int(s.next()) % 41)
		}
		body = tcpPacket(src, dst, from, to, seq, ack, flags, window, options, data)
	case 17:
		body = udpPacket(src, dst, from, to, data)
	default:
		body = s.take(size)
	}
	// Damage inside the transport packet, sometimes with the checksum put right again.
	damage := shape >> 3 & 7
	if damage >= 4 && len(body) > 0 {
		for range damage - 3 {
			body[int(s.next16())%len(body)] ^= s.next()
		}
		if at := map[byte]int{6: 16, 17: 6}[protocol]; at > 0 && len(body) > at+1 && shape&64 != 0 {
			body[at], body[at+1] = 0, 0
			binary.BigEndian.PutUint16(body[at:], ^transportSum(src, dst, protocol, body))
		}
	}
	if shape&128 != 0 {
		p.pieces(b, s, src, dst, protocol, body)
		return
	}
	// Extension headers and damage to the packet around it.
	extra := s.next()
	if v6 && extra&1 != 0 {
		for range extra >> 1 & 3 {
			kind := []byte{0, 43, 60, 44}[s.next()&3]
			header := append([]byte{protocol, 0}, s.take(6)...)
			for len(header) < 8 {
				header = append(header, 0)
			}
			if extra&8 != 0 {
				header[1] = s.next()
			}
			body, protocol = append(header, body...), kind
		}
	}
	packet := ipPacket(src, dst, protocol, body)
	switch extra >> 4 {
	case 1:
		packet = packet[:int(s.next16())%(len(packet)+1)]
	case 2:
		packet = append(packet, s.take(int(s.next()))...)
	case 3, 4:
		at := int(s.next()) % min(len(packet), 60)
		packet[at] = s.next()
		if extra>>4 == 4 && !v6 {
			if head := int(packet[0]&15) * 4; head >= 20 && head <= len(packet) {
				packet[10], packet[11] = 0, 0
				binary.BigEndian.PutUint16(packet[10:], ^sum(packet[:head]))
			}
		}
	}
	p.send(b, packet)
}

// pieces sends a packet in fragments that can overlap, repeat, be missing or come in any order.
func (p *player) pieces(b *bench, s *source, src, dst netip.Addr, protocol byte, body []byte) {
	id, count := uint16(s.next()&3), int(s.next()&7)+1
	step := (len(body)/count + 8) &^ 7
	for i := range count {
		how := s.next()
		at := i * step
		if how&1 != 0 {
			at = int(how>>4) * step
		}
		if how&2 != 0 {
			at += 8 * int(int8(s.next()))
		}
		at = max(at, 0)
		part := body[min(at, len(body)):min(at+step, len(body))]
		more := at+step < len(body)
		if how&4 != 0 {
			at, more = int(s.next16()), how&8 != 0
		}
		p.send(b, ipPart(src, dst, protocol, part, id, at, more))
	}
}

func (p *player) send(b *bench, packet []byte) {
	if got, ok := parse(packet); ok {
		if !got.complete {
			p.loose = true
		} else if got.protocol == 17 {
			flow := [2]netip.AddrPort{netip.AddrPortFrom(got.src, got.from), netip.AddrPortFrom(got.dst, got.to)}
			if got.to == refusedPort || p.allowed[flow] == 0 {
				p.allowed[flow]++
			}
		}
	}
	b.send(packet)
}

func run(t testing.TB, input []byte, redirect bool) {
	before := runtime.NumGoroutine()
	b := newBench(t, redirect, 30)
	p := &player{allowed: map[[2]netip.AddrPort]int{}}
	p.play(b, input)
	allowed := 0
	for _, times := range p.allowed {
		allowed += times
	}
	if opened := b.f.udpTotal.Load(); !p.loose && opened > int64(allowed) {
		t.Errorf("%d UDP flows opened, %d allowed", opened, allowed)
	}
	if redirect {
		b.probe(0)
	}
	b.close()
	for wait := time.Now(); runtime.NumGoroutine() > before; time.Sleep(time.Millisecond) {
		if time.Since(wait) > 10*time.Second {
			all := make([]byte, 1<<20)
			t.Fatalf("%d goroutines left behind\n%s", runtime.NumGoroutine()-before, all[:runtime.Stack(all, true)])
		}
	}
}

// seeds cover the ordinary course of a connection, which random bytes rarely hit.
func seeds() [][]byte {
	const wait = 1 | 20<<3
	flow := func(family byte) []byte {
		packet := func(size, flags byte) []byte {
			return []byte{2, family, 0, 0, size, flags, 0, 255, 255, 0}
		}
		return bytes.Join([][]byte{packet(0, 2), {wait}, packet(0, 16), packet(100, 24), {wait}, packet(0, 17), {wait}, packet(0, 16)}, nil)
	}
	return [][]byte{
		flow(0), flow(1),
		{5, 0, 0, 0, 100, 0}, {5, 1, 0, 0, 100, 0},
		{5, 1, 0, 0, 100, 5, 0, 1, 2, 3, 4, 5, 6, 2, 1, 2, 3, 4, 5, 6},
		{5, 130, 0, 0, 200, 1, 3, 0, 0, 0, 0, wait}, {5, 131, 0, 0, 200, 1, 3, 0, 0, 0, 0, wait},
		{5, 128, 0, 0, 2, 0, 0, 0}, {5, 32, 0, 0, 20, 0, 5, 1, 0},
		{7, 1, 0, 0, 8, 128, 0, 0, 0, 0, 0, 0, 0, 0}, {7, 58, 1, 0, 0, 8, 128, 0, 0, 0, 0, 0, 0, 0, 0},
	}
}

func FuzzPackets(f *testing.F) {
	for _, s := range seeds() {
		f.Add(s, true)
		f.Add(s, false)
	}
	f.Fuzz(func(t *testing.T, input []byte, redirect bool) { run(t, input, redirect) })
}

// TestStopDuringHandshake covers an app that opens connections and never answers.
func TestStopDuringHandshake(t *testing.T) {
	b := newBench(t, true, 30)
	for i := range 32 {
		src, dst := addresses(i%2 == 1, 0)
		b.send(ipPacket(src, dst, 6, tcpPacket(src, dst, uint16(20000+i), 80, 1, 0, 2, 65535, nil, nil)))
		if _, ok := b.answer(5*time.Second, func(s seen) bool { return s.flags == 0x12 }); !ok {
			t.Fatal("no answer to a new connection")
		}
	}
	start := time.Now()
	b.close()
	if took := time.Since(start); took > time.Second {
		t.Errorf("stop took %v", took)
	}
}

// TestUnfinishedHandshakeFreesItsSlot covers an app that fills the table with connections it never
// completes. Other apps must get through again soon.
func TestUnfinishedHandshakeFreesItsSlot(t *testing.T) {
	b := newBench(t, true, 30)
	defer b.close()
	src, dst := addresses(false, 0)
	for i := range 32 {
		b.send(ipPacket(src, dst, 6, tcpPacket(src, dst, uint16(20000+i), 80, 1, 0, 2, 65535, nil, nil)))
	}
	start := time.Now()
	for b.f.tcpTotal.Load() < 32 || b.f.tcpOpen.Load() > 0 {
		if time.Since(start) > handshakeTimeout+5*time.Second {
			t.Fatalf("still held after %v: %v", time.Since(start), b.f.stats())
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Logf("freed after %v", time.Since(start))
}

func TestPortZeroIsForbidden(t *testing.T) {
	for _, redirect := range []bool{true, false} {
		b := newBench(t, redirect, 30)
		for _, v6 := range []bool{false, true} {
			src, dst := addresses(v6, 0)
			b.send(ipPacket(src, dst, 17, udpPacket(src, dst, 1234, 0, []byte("x"))))
			b.send(ipPacket(src, dst, 6, tcpPacket(src, dst, 1234, 0, 1, 0, 2, 65535, nil, nil)))
		}
		for wait := time.Now(); b.f.forbidden.Load() < 4 && time.Since(wait) < 5*time.Second; {
			time.Sleep(time.Millisecond)
		}
		b.close()
		if s := b.f.stats(); s[14] != 4 || len(b.dialed) != 0 {
			t.Errorf("redirect %v: counters %v, dialled %v", redirect, s, b.dialed)
		}
	}
}

var (
	soakTime = flag.Duration("soak", 2*time.Second, "how long TestSoak sends packets")
	soakSeed = flag.Uint64("seed", 0, "seed of TestSoak, 0 for a random one")
)

// TestSoak keeps one forwarder busy, so that leaks and full tables show.
func TestSoak(t *testing.T) {
	seed := *soakSeed
	if seed == 0 {
		seed = rand.Uint64()
	}
	t.Logf("seed %d", seed)
	random := rand.New(rand.NewPCG(seed, 0))
	b := newBench(t, true, 1)
	p := &player{allowed: map[[2]netip.AddrPort]int{}}
	start, packets := time.Now(), 0
	var peak uint64
	for round := 1; time.Since(start) < *soakTime; round++ {
		input := make([]byte, 20+random.IntN(400))
		for i := range input {
			input[i] = byte(random.Uint32())
		}
		if round%4 == 0 {
			all := seeds()
			input = append(bytes.Clone(all[random.IntN(len(all))]), input...)
		}
		// Many source addresses, so that the tables fill up.
		p.play(b, input)
		src := netip.AddrFrom4([4]byte{10, 1, byte(random.Uint32()), byte(random.Uint32())})
		_, dst := addresses(false, 0)
		b.send(ipPacket(src, dst, 17, udpPacket(src, dst, 1234, 80, []byte("x"))))
		b.send(ipPacket(src, dst, 6, tcpPacket(src, dst, 1234, 80, 1, 0, 2, 65535, nil, nil)))
		packets++
		if s := b.f.stats(); s[1] > maxTCP || s[5] > maxUDP {
			t.Fatalf("too many flows: %v", s)
		}
		if round%1000 == 0 {
			var m runtime.MemStats
			runtime.ReadMemStats(&m)
			peak = max(peak, m.HeapAlloc)
		}
	}
	t.Logf("%d rounds, counters %v, peak heap %d MB", packets, b.f.stats(), peak>>20)
	b.close()
	runtime.GC()
	var m runtime.MemStats
	runtime.ReadMemStats(&m)
	t.Logf("heap after stop %d MB", m.HeapAlloc>>20)
	// A fresh forwarder in the same process still works.
	again := newBench(t, true, 1)
	again.probe(0)
	again.close()
}
