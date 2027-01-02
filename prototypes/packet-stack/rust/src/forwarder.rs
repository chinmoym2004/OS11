//! One thread, one `poll` loop. smoltcp has no notion of an unknown connection, so this file looks at
//! each packet first, connects to the real server and only then lets smoltcp see the opening packet.

use crate::sys::{self, ConnectError};
use smoltcp::iface::{Config, Interface, SocketHandle, SocketSet};
use smoltcp::phy::{Device, DeviceCapabilities, Medium};
use smoltcp::socket::{tcp, udp};
use smoltcp::time::{Duration as SmolDuration, Instant as SmolInstant};
use smoltcp::wire::{
    HardwareAddress, IpAddress, IpCidr, IpListenEndpoint, IpProtocol, Ipv4Address, Ipv4Packet, Ipv6Address,
    Ipv6ExtHeader, Ipv6Packet, TcpPacket, UdpPacket,
};
use std::collections::{HashMap, HashSet, VecDeque};
use std::io::ErrorKind;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::os::fd::{AsRawFd, OwnedFd, RawFd};
use std::sync::atomic::{AtomicI64, Ordering::Relaxed};
use std::sync::Arc;
use std::time::{Duration, Instant};

const MAX_TCP: usize = 512;
const MAX_UDP: usize = 512;
const TCP_BUFFER: usize = 256 << 10;
const UDP_BUFFER: usize = 128 << 10;
const UDP_PACKETS: usize = 128;
const CONNECT_TIMEOUT: Duration = Duration::from_secs(10);
/// How long an app may take to complete a connection after the server accepted.
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(10);
const TCP_SILENCE_LIMIT: SmolDuration = SmolDuration::from_secs(120);
/// Packets taken from one descriptor before the others get a turn.
const BATCH: usize = 64;

/// In the order of the enum in native/forwarder/fwd.h.
#[derive(Default)]
pub struct Stats {
    pub running: AtomicI64,
    tcp_open: AtomicI64,
    tcp_total: AtomicI64,
    tcp_over_limit: AtomicI64,
    tcp_failed: AtomicI64,
    udp_open: AtomicI64,
    udp_total: AtomicI64,
    udp_over_limit: AtomicI64,
    protect_failed: AtomicI64,
    packets_in: AtomicI64,
    malformed: AtomicI64,
    up: AtomicI64,
    down: AtomicI64,
    pings: AtomicI64,
    forbidden: AtomicI64,
}
pub const STAT_COUNT: usize = 15;

impl Stats {
    pub fn values(&self) -> [i64; STAT_COUNT] {
        [
            &self.running, &self.tcp_open, &self.tcp_total, &self.tcp_over_limit, &self.tcp_failed, &self.udp_open,
            &self.udp_total, &self.udp_over_limit, &self.protect_failed, &self.packets_in, &self.malformed, &self.up,
            &self.down, &self.pings, &self.forbidden,
        ]
        .map(|v| v.load(Relaxed))
    }
}

fn add(counter: &AtomicI64, n: usize) {
    counter.fetch_add(n as i64, Relaxed);
}

/// The tunnel as smoltcp sees it: one packet in, any number out.
struct Tun {
    fd: OwnedFd,
    mtu: usize,
    incoming: Option<Vec<u8>>,
    /// Packets the tunnel had no room for.
    waiting: VecDeque<Vec<u8>>,
    scratch: Vec<u8>,
}

impl Tun {
    fn flush(&mut self) {
        while let Some(packet) = self.waiting.front() {
            match sys::write(self.fd.as_raw_fd(), packet) {
                Err(e) if e.kind() == ErrorKind::WouldBlock => return,
                _ => drop(self.waiting.pop_front()),
            }
        }
    }
}

struct Rx(Vec<u8>);
struct Tx<'a> {
    fd: RawFd,
    waiting: &'a mut VecDeque<Vec<u8>>,
    scratch: &'a mut Vec<u8>,
}

impl smoltcp::phy::RxToken for Rx {
    fn consume<R, F: FnOnce(&[u8]) -> R>(self, f: F) -> R {
        f(&self.0)
    }
}

impl smoltcp::phy::TxToken for Tx<'_> {
    fn consume<R, F: FnOnce(&mut [u8]) -> R>(self, len: usize, f: F) -> R {
        self.scratch.clear();
        self.scratch.resize(len, 0);
        let result = f(self.scratch);
        let blocked = !self.waiting.is_empty()
            || matches!(sys::write(self.fd, self.scratch), Err(e) if e.kind() == ErrorKind::WouldBlock);
        if blocked {
            self.waiting.push_back(self.scratch.clone());
        }
        result
    }
}

impl Device for Tun {
    type RxToken<'a> = Rx;
    type TxToken<'a> = Tx<'a>;

    fn receive(&mut self, _: SmolInstant) -> Option<(Rx, Tx<'_>)> {
        let packet = self.incoming.take()?;
        Some((Rx(packet), Tx { fd: self.fd.as_raw_fd(), waiting: &mut self.waiting, scratch: &mut self.scratch }))
    }

    fn transmit(&mut self, _: SmolInstant) -> Option<Tx<'_>> {
        if self.waiting.len() >= BATCH {
            return None;
        }
        Some(Tx { fd: self.fd.as_raw_fd(), waiting: &mut self.waiting, scratch: &mut self.scratch })
    }

    fn capabilities(&self) -> DeviceCapabilities {
        let mut c = DeviceCapabilities::default();
        c.medium = Medium::Ip;
        c.max_transmission_unit = self.mtu;
        c
    }
}

/// Client address first, then the address the client asked for.
pub(crate) type FlowKey = (SocketAddr, SocketAddr);

enum TcpFlow {
    Connecting { server: OwnedFd, opening: Vec<u8>, deadline: Instant },
    Open { server: OwnedFd, socket: SocketHandle,
        deadline: Instant, client_done: bool, server_done: bool },
    /// The server is gone and smoltcp still has to tell the client.
    Closing { socket: SocketHandle },
}

struct UdpFlow {
    server: OwnedFd,
    last_used: Instant,
}

struct UdpPort {
    socket: SocketHandle,
    flows: usize,
}

pub(crate) enum Seen {
    Malformed,
    Ping,
    /// The first packet of a TCP connection.
    TcpOpening(FlowKey),
    Udp(FlowKey),
    Other,
}

pub struct Forwarder<'a> {
    tun: Tun,
    wake: Arc<OwnedFd>,
    redirect: bool,
    udp_idle: Duration,
    stats: &'a Stats,
    started: Instant,
    iface: Interface,
    sockets: SocketSet<'static>,
    tcp: HashMap<FlowKey, TcpFlow>,
    udp: HashMap<FlowKey, UdpFlow>,
    ports: HashMap<u16, UdpPort>,
}

impl<'a> Forwarder<'a> {
    pub fn new(fd: OwnedFd, wake: Arc<OwnedFd>, mtu: usize, redirect: bool, udp_idle: u64, stats: &'a Stats) -> Self {
        let mut tun = Tun { fd, mtu, incoming: None, waiting: VecDeque::new(), scratch: Vec::with_capacity(mtu) };
        let mut config = Config::new(HardwareAddress::Ip);
        config.random_seed = std::hash::BuildHasher::hash_one(&std::collections::hash_map::RandomState::new(), 0);
        let mut iface = Interface::new(config, &mut tun, SmolInstant::ZERO);
        // Accept packets for every address and answer from it. The addresses only give routing a start.
        iface.set_any_ip(true);
        let (v4, v6) = (Ipv4Address::new(192, 0, 0, 8), Ipv6Address::new(0x100, 0, 0, 0, 0, 0, 0, 1));
        iface.update_ip_addrs(|a| {
            a.push(IpCidr::new(IpAddress::Ipv4(v4), 0)).unwrap();
            a.push(IpCidr::new(IpAddress::Ipv6(v6), 0)).unwrap();
        });
        iface.routes_mut().add_default_ipv4_route(v4).unwrap();
        iface.routes_mut().add_default_ipv6_route(v6).unwrap();
        Self {
            tun,
            wake,
            redirect,
            udp_idle: Duration::from_secs(udp_idle),
            stats,
            started: Instant::now(),
            iface,
            sockets: SocketSet::new(Vec::new()),
            tcp: HashMap::new(),
            udp: HashMap::new(),
            ports: HashMap::new(),
        }
    }

    fn now(&self) -> SmolInstant {
        SmolInstant::from_micros(self.started.elapsed().as_micros() as i64)
    }

    pub fn run(&mut self) {
        let mut buf = vec![0u8; 65535];
        let mut fds = Vec::new();
        let (mut tcp_keys, mut udp_keys) = (Vec::new(), Vec::new());
        loop {
            fds.clear();
            tcp_keys.clear();
            udp_keys.clear();
            let watch = |fd: RawFd, events: i16| libc::pollfd { fd, events, revents: 0 };
            fds.push(watch(self.wake.as_raw_fd(), libc::POLLIN));
            // Reading on while answers wait would store them without limit.
            let tun_events = if self.tun.waiting.is_empty() { libc::POLLIN } else { libc::POLLOUT };
            fds.push(watch(self.tun.fd.as_raw_fd(), tun_events));
            for (key, flow) in &self.tcp {
                let (fd, events) = match flow {
                    TcpFlow::Connecting { server, .. } => (server.as_raw_fd(), libc::POLLOUT),
                    TcpFlow::Open { server, socket, server_done, .. } => {
                        let socket = self.sockets.get::<tcp::Socket>(*socket);
                        let read = if !server_done && socket.can_send() { libc::POLLIN } else { 0 };
                        let write = if socket.can_recv() { libc::POLLOUT } else { 0 };
                        // With no events poll still reports a reset, and would do so for ever.
                        if read | write == 0 { (-1, 0) } else { (server.as_raw_fd(), read | write) }
                    }
                    TcpFlow::Closing { .. } => continue,
                };
                fds.push(watch(fd, events));
                tcp_keys.push(*key);
            }
            for (key, flow) in &self.udp {
                let room = self.sockets.get::<udp::Socket>(self.ports[&key.1.port()].socket).send_queue() < UDP_BUFFER / 2;
                fds.push(watch(if room { flow.server.as_raw_fd() } else { -1 }, libc::POLLIN));
                udp_keys.push(*key);
            }

            sys::poll(&mut fds, self.timeout());
            if fds[0].revents != 0 {
                return self.reset_all();
            }
            self.tun.flush();
            if fds[1].revents & libc::POLLIN != 0 {
                for _ in 0..BATCH {
                    match sys::read(self.tun.fd.as_raw_fd(), &mut buf) {
                        Ok(n) if n > 0 => self.packet(&buf[..n]),
                        _ => break,
                    }
                }
            }
            for (key, fd) in tcp_keys.iter().zip(&fds[2..]) {
                if fd.revents != 0 {
                    self.connected(*key);
                }
            }
            let udp_fds = &fds[2 + tcp_keys.len()..];
            for (key, fd) in udp_keys.iter().zip(udp_fds) {
                if fd.revents != 0 {
                    self.udp_replies(*key, &mut buf);
                }
            }
            self.move_tcp_data();
            self.send_packets();
            self.expire();
        }
    }

    fn timeout(&mut self) -> i32 {
        let now = self.now();
        let mut wait = Duration::from_secs(1);
        if let Some(delay) = self.iface.poll_delay(now, &self.sockets) {
            wait = wait.min(delay.into());
        }
        // With a full tunnel smoltcp would ask to run at once. Room in the tunnel wakes the loop.
        if !self.tun.waiting.is_empty() { 1000 } else { wait.as_micros().div_ceil(1000) as i32 }
    }

    fn send_packets(&mut self) {
        let now = self.now();
        self.iface.poll_maintenance(now);
        while self.tun.waiting.is_empty()
            && self.iface.poll_egress(now, &mut self.tun, &mut self.sockets) != smoltcp::iface::PollResult::None
        {}
    }

    fn give_to_stack(&mut self, packet: &[u8]) {
        self.tun.incoming = Some(packet.to_vec());
        self.iface.poll_ingress_single(self.now(), &mut self.tun, &mut self.sockets);
        self.tun.incoming = None;
    }

    fn packet(&mut self, packet: &[u8]) {
        add(&self.stats.packets_in, 1);
        match inspect(packet) {
            Seen::Malformed => add(&self.stats.malformed, 1),
            // Answering here would say nothing about the real host.
            Seen::Ping => add(&self.stats.pings, 1),
            Seen::TcpOpening(key) if !self.tcp.contains_key(&key) => self.open_tcp(key, packet),
            // The client repeats its opening packet while the server is still being contacted.
            Seen::TcpOpening(key) if matches!(self.tcp[&key], TcpFlow::Connecting { .. }) => {}
            Seen::Udp(key) => {
                if self.udp.contains_key(&key) || self.open_udp(key) {
                    self.give_to_stack(packet);
                    self.udp_requests(key.1.port());
                }
            }
            // smoltcp refuses packets of unknown connections with a reset.
            _ => {
                self.give_to_stack(packet);
                // A reassembled datagram can complete here.
                if !self.ports.is_empty() && is_fragment(packet) {
                    let ports: Vec<u16> = self.ports.keys().copied().collect();
                    ports.into_iter().for_each(|p| self.udp_requests(p));
                }
            }
        }
    }

    /// Where to connect, or None if apps must not reach the address this way. Without this check a
    /// crafted packet could reach servers that only listen on this device.
    fn target(&self, dst: SocketAddr) -> Option<SocketAddr> {
        let ip = dst.ip().to_canonical();
        if dst.port() == 0 {
            add(&self.stats.forbidden, 1);
            return None;
        }
        let ip = match ip {
            IpAddr::V4(a) if self.redirect && a.octets()[..3] == [192, 0, 2] => Ipv4Addr::LOCALHOST.into(),
            IpAddr::V6(a) if self.redirect && a.segments()[..2] == [0x2001, 0xdb8] => Ipv6Addr::LOCALHOST.into(),
            _ if self.redirect || ip.is_loopback() || ip.is_unspecified() || ip.is_multicast() || ip == Ipv4Addr::BROADCAST => {
                add(&self.stats.forbidden, 1);
                return None;
            }
            _ => ip,
        };
        Some(SocketAddr::new(ip, dst.port()))
    }

    fn connect(&self, to: SocketAddr, stream: bool) -> Option<OwnedFd> {
        match sys::connect(to, stream) {
            Ok(fd) => Some(fd),
            Err(e) => {
                if matches!(e, ConnectError::Protect) {
                    add(&self.stats.protect_failed, 1);
                }
                None
            }
        }
    }

    fn open_tcp(&mut self, key: FlowKey, packet: &[u8]) {
        let Some(target) = self.target(key.1) else { return self.give_to_stack(packet) };
        if self.tcp.len() >= MAX_TCP {
            add(&self.stats.tcp_over_limit, 1);
            return self.give_to_stack(packet);
        }
        add(&self.stats.tcp_total, 1);
        match self.connect(target, true) {
            Some(server) => {
                let deadline = Instant::now() + CONNECT_TIMEOUT;
                self.tcp.insert(key, TcpFlow::Connecting { server, opening: packet.to_vec(), deadline });
                self.stats.tcp_open.store(self.tcp.len() as i64, Relaxed);
            }
            None => {
                add(&self.stats.tcp_failed, 1);
                self.give_to_stack(packet);
            }
        }
    }

    /// Lets smoltcp answer the client now that the server has. Does nothing for open connections.
    fn connected(&mut self, key: FlowKey) {
        if !matches!(self.tcp.get(&key), Some(TcpFlow::Connecting { .. })) {
            return;
        }
        let Some(TcpFlow::Connecting { server, opening, .. }) = self.tcp.remove(&key) else { return };
        if sys::connect_result(server.as_raw_fd()).is_err() {
            add(&self.stats.tcp_failed, 1);
            self.give_to_stack(&opening);
            return;
        }
        sys::no_delay(server.as_raw_fd());
        let buffer = || tcp::SocketBuffer::new(vec![0; TCP_BUFFER]);
        let mut socket = tcp::Socket::new(buffer(), buffer());
        socket.set_nagle_enabled(false);
        socket.set_timeout(Some(TCP_SILENCE_LIMIT));
        if socket.listen(IpListenEndpoint { addr: Some(key.1.ip().into()), port: key.1.port() }).is_err() {
            return;
        }
        let handle = self.sockets.add(socket);
        self.give_to_stack(&opening);
        if self.sockets.get::<tcp::Socket>(handle).is_listening() {
            self.sockets.remove(handle);
            return;
        }
        self.tcp.insert(key, TcpFlow::Open {
            server,
            socket: handle,
            deadline: Instant::now() + HANDSHAKE_TIMEOUT,
            client_done: false,
            server_done: false,
        });
    }

    fn move_tcp_data(&mut self) {
        let (sockets, stats, now) = (&mut self.sockets, self.stats, Instant::now());
        self.tcp.retain(|_, flow| {
            let mut end = None;
            match flow {
                TcpFlow::Connecting { .. } => {}
                TcpFlow::Open { server, socket: handle, deadline, client_done, server_done } => {
                    let socket = sockets.get_mut::<tcp::Socket>(*handle);
                    let late = socket.state() == tcp::State::SynReceived && *deadline <= now;
                    if late || !exchange(server.as_raw_fd(), socket, client_done, server_done, stats) {
                        // A failure on one side becomes a reset on the other.
                        sys::reset_on_close(server.as_raw_fd());
                        socket.abort();
                        end = Some(*handle);
                    } else if *client_done && *server_done && matches!(socket.state(), tcp::State::TimeWait | tcp::State::Closed) {
                        sockets.remove(*handle);
                        return false;
                    }
                }
                TcpFlow::Closing { socket: handle } => {
                    let socket = sockets.get::<tcp::Socket>(*handle);
                    if socket.remote_endpoint().is_none() {
                        sockets.remove(*handle);
                        return false;
                    }
                }
            }
            if let Some(socket) = end {
                *flow = TcpFlow::Closing { socket };
            }
            true
        });
        stats.tcp_open.store(self.tcp.len() as i64, Relaxed);
    }

    fn open_udp(&mut self, key: FlowKey) -> bool {
        let Some(target) = self.target(key.1) else { return false };
        if self.udp.len() >= MAX_UDP {
            add(&self.stats.udp_over_limit, 1);
            return false;
        }
        add(&self.stats.udp_total, 1);
        let Some(server) = self.connect(target, false) else { return false };
        let sockets = &mut self.sockets;
        let port = self.ports.entry(key.1.port()).or_insert_with(|| {
            let buffer = || udp::PacketBuffer::new(vec![udp::PacketMetadata::EMPTY; UDP_PACKETS], vec![0; UDP_BUFFER]);
            let mut socket = udp::Socket::new(buffer(), buffer());
            socket.bind(key.1.port()).expect("a new socket and a port that is not 0");
            UdpPort { socket: sockets.add(socket), flows: 0 }
        });
        port.flows += 1;
        self.udp.insert(key, UdpFlow { server, last_used: Instant::now() });
        self.stats.udp_open.store(self.udp.len() as i64, Relaxed);
        true
    }

    fn udp_requests(&mut self, port: u16) {
        let socket = self.sockets.get_mut::<udp::Socket>(self.ports[&port].socket);
        while let Ok((data, meta)) = socket.recv() {
            let Some(local) = meta.local_address else { continue };
            let key = (SocketAddr::new(meta.endpoint.addr.into(), meta.endpoint.port), SocketAddr::new(local.into(), port));
            if let Some(flow) = self.udp.get_mut(&key) {
                flow.last_used = Instant::now();
                // A refusal from the server shows up here. UDP apps expect loss, so the flow goes on.
                if let Ok(n) = sys::send(flow.server.as_raw_fd(), data) {
                    add(&self.stats.up, n);
                }
            }
        }
    }

    fn udp_replies(&mut self, key: FlowKey, buf: &mut [u8]) {
        let Some(flow) = self.udp.get_mut(&key) else { return };
        let socket = self.sockets.get_mut::<udp::Socket>(self.ports[&key.1.port()].socket);
        for _ in 0..BATCH {
            if !socket.can_send() || socket.send_queue() >= UDP_BUFFER / 2 {
                break;
            }
            match sys::recv(flow.server.as_raw_fd(), buf) {
                Ok(n) => {
                    flow.last_used = Instant::now();
                    let mut meta = udp::UdpMetadata::from(smoltcp::wire::IpEndpoint::new(key.0.ip().into(), key.0.port()));
                    meta.local_address = Some(key.1.ip().into());
                    if socket.send_slice(&buf[..n], meta).is_ok() {
                        add(&self.stats.down, n);
                    }
                }
                Err(e) if e.kind() == ErrorKind::ConnectionRefused => continue,
                Err(_) => break,
            }
        }
    }

    fn expire(&mut self) {
        let now = Instant::now();
        let (idle, ports, sockets) = (self.udp_idle, &mut self.ports, &mut self.sockets);
        self.udp.retain(|key, flow| {
            if now - flow.last_used < idle {
                return true;
            }
            let port = ports.get_mut(&key.1.port()).expect("every flow has its port");
            port.flows -= 1;
            if port.flows == 0 {
                sockets.remove(port.socket);
                ports.remove(&key.1.port());
            }
            false
        });
        self.stats.udp_open.store(self.udp.len() as i64, Relaxed);
        let late: Vec<FlowKey> = self
            .tcp
            .iter()
            .filter(|(_, f)| matches!(f, TcpFlow::Connecting { deadline, .. } if *deadline <= now))
            .map(|(k, _)| *k)
            .collect();
        for key in late {
            if let Some(TcpFlow::Connecting { opening, .. }) = self.tcp.remove(&key) {
                add(&self.stats.tcp_failed, 1);
                self.give_to_stack(&opening);
            }
        }
    }

    fn reset_all(&mut self) {
        let mut opening = HashSet::new();
        for flow in self.tcp.values() {
            match flow {
                TcpFlow::Open { server, socket, .. } => {
                    sys::reset_on_close(server.as_raw_fd());
                    self.sockets.get_mut::<tcp::Socket>(*socket).abort();
                }
                TcpFlow::Connecting { opening: packet, .. } => drop(opening.insert(packet.clone())),
                TcpFlow::Closing { .. } => {}
            }
        }
        opening.iter().for_each(|p| self.give_to_stack(p));
        self.send_packets();
    }
}

/// Moves what both sides have room for. False means that one side failed.
fn exchange(server: RawFd, socket: &mut tcp::Socket, client_done: &mut bool, server_done: &mut bool, stats: &Stats) -> bool {
    while socket.can_recv() {
        let mut result = Ok(0);
        let _ = socket.recv(|data| {
            result = sys::send(server, data);
            (*result.as_ref().unwrap_or(&0), ())
        });
        match result {
            Ok(n) => add(&stats.up, n),
            Err(e) if e.kind() == ErrorKind::WouldBlock => break,
            Err(_) => return false,
        }
    }
    use tcp::State::*;
    if !*client_done && !socket.can_recv() && matches!(socket.state(), CloseWait | LastAck | Closing | TimeWait) {
        sys::shutdown_write(server);
        *client_done = true;
    }
    while !*server_done && socket.can_send() {
        let mut result = Ok(0);
        let _ = socket.send(|room| {
            result = sys::recv(server, room);
            (*result.as_ref().unwrap_or(&0), ())
        });
        match result {
            Ok(0) => {
                *server_done = true;
                socket.close();
            }
            Ok(n) => add(&stats.down, n),
            Err(e) if e.kind() == ErrorKind::WouldBlock => break,
            Err(_) => return false,
        }
    }
    // Closed before both sides finished: the client sent a reset or fell silent.
    socket.state() != Closed || (*client_done && *server_done)
}

fn is_fragment(packet: &[u8]) -> bool {
    Ipv4Packet::new_checked(packet).is_ok_and(|p| p.version() == 4 && (p.more_frags() || p.frag_offset() != 0))
}

/// Classifies a packet without trusting any length in it.
pub(crate) fn inspect(packet: &[u8]) -> Seen {
    let (src, dst, mut protocol, mut payload, whole): (IpAddress, IpAddress, _, _, _) = match packet.first().map(|b| b >> 4) {
        Some(4) => {
            let Ok(ip) = Ipv4Packet::new_checked(packet) else { return Seen::Malformed };
            if ip.header_len() < 20 || !ip.verify_checksum() {
                return Seen::Malformed;
            }
            if ip.frag_offset() != 0 {
                return Seen::Other;
            }
            (ip.src_addr().into(), ip.dst_addr().into(), ip.next_header(), ip.payload(), !ip.more_frags())
        }
        Some(6) => {
            let Ok(ip) = Ipv6Packet::new_checked(packet) else { return Seen::Malformed };
            (ip.src_addr().into(), ip.dst_addr().into(), ip.next_header(), ip.payload(), true)
        }
        _ => return Seen::Malformed,
    };
    // smoltcp itself skips only this extension header.
    if protocol == IpProtocol::HopByHop {
        let Ok(header) = Ipv6ExtHeader::new_checked(payload) else { return Seen::Malformed };
        protocol = header.next_header();
        payload = &payload[(header.header_len() as usize + 1) * 8..];
    }
    let key = |from: u16, to: u16| (SocketAddr::new(src.into(), from), SocketAddr::new(dst.into(), to));
    match protocol {
        IpProtocol::Tcp => match TcpPacket::new_checked(payload) {
            Ok(tcp) if !whole || tcp.verify_checksum(&src, &dst) => {
                if whole && tcp.syn() && !tcp.ack() && !tcp.rst() && !tcp.fin() {
                    Seen::TcpOpening(key(tcp.src_port(), tcp.dst_port()))
                } else {
                    Seen::Other
                }
            }
            _ => Seen::Malformed,
        },
        IpProtocol::Udp if whole => match UdpPacket::new_checked(payload) {
            Ok(udp) if udp.verify_checksum(&src, &dst) => Seen::Udp(key(udp.src_port(), udp.dst_port())),
            _ => Seen::Malformed,
        },
        // In a first fragment the length covers the whole datagram, so only the ports can be read.
        IpProtocol::Udp if payload.len() >= 8 => {
            let port = |i: usize| u16::from_be_bytes([payload[i], payload[i + 1]]);
            Seen::Udp(key(port(0), port(2)))
        }
        IpProtocol::Icmp | IpProtocol::Icmpv6 => Seen::Ping,
        _ => Seen::Other,
    }
}
