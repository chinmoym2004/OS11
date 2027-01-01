//! Random and damaged traffic against the whole forwarding loop, on the development computer.
//! FUZZ_SECONDS sets the length of each fuzz test and FUZZ_SEED repeats one.

use crate::forwarder::{inspect, Forwarder, Stats};
use crate::sys::{REFUSED, REFUSED_LATE};
use std::io::Write;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
use std::os::fd::AsRawFd;
use std::os::unix::net::{UnixDatagram, UnixStream};
use std::sync::Arc;
use std::thread::{sleep, JoinHandle};
use std::time::{Duration, Instant};

const MTU: usize = 1500;
const CLIENTS: usize = 64;
const PORTS: [u16; 8] = [80, 53, 443, 7, 0, REFUSED, REFUSED_LATE, 65535];
const SYN: u8 = 2;

/// splitmix64
struct Random(u64);

impl Random {
    fn next(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9e37_79b9_7f4a_7c15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94d0_49bb_1331_11eb);
        z ^ (z >> 31)
    }
    fn below(&mut self, n: usize) -> usize {
        (self.next() % n as u64) as usize
    }
    fn one_in(&mut self, n: usize) -> bool {
        self.below(n) == 0
    }
    fn pick<T: Copy>(&mut self, from: &[T]) -> T {
        from[self.below(from.len())]
    }
    fn bytes(&mut self, n: usize) -> Vec<u8> {
        (0..n).map(|_| self.next() as u8).collect()
    }
}

/// The internet checksum. Only the last part may have an odd length.
fn sum(parts: &[&[u8]]) -> u16 {
    let mut total = 0u32;
    for (i, b) in parts.iter().flat_map(|p| p.iter()).enumerate() {
        total += if i % 2 == 0 { (*b as u32) << 8 } else { *b as u32 };
    }
    while total > 0xffff {
        total = (total & 0xffff) + (total >> 16);
    }
    !(total as u16)
}

fn octets(a: IpAddr) -> Vec<u8> {
    match a {
        IpAddr::V4(a) => a.octets().to_vec(),
        IpAddr::V6(a) => a.octets().to_vec(),
    }
}

/// Fills in the checksum at `at`.
fn sealed(src: IpAddr, dst: IpAddr, protocol: u8, mut data: Vec<u8>, at: usize) -> Vec<u8> {
    let length = (data.len() as u32).to_be_bytes();
    let c = sum(&[&octets(src), &octets(dst), &length, &[0, protocol], &data]);
    data[at..at + 2].copy_from_slice(&(if c == 0 { 0xffff } else { c }).to_be_bytes());
    data
}

fn udp(src: IpAddr, dst: IpAddr, from: u16, to: u16, data: &[u8]) -> Vec<u8> {
    let length = data.len() as u16 + 8;
    let mut p = [from.to_be_bytes(), to.to_be_bytes(), length.to_be_bytes(), [0, 0]].concat();
    p.extend(data);
    sealed(src, dst, 17, p, 6)
}

struct Tcp<'a> {
    from: u16,
    to: u16,
    seq: u32,
    ack: u32,
    flags: u8,
    window: u16,
    options: &'a [u8],
    data: &'a [u8],
}

fn tcp(src: IpAddr, dst: IpAddr, t: &Tcp) -> Vec<u8> {
    let mut p = [t.from.to_be_bytes(), t.to.to_be_bytes()].concat();
    p.extend(t.seq.to_be_bytes());
    p.extend(t.ack.to_be_bytes());
    p.extend([((5 + t.options.len() / 4) as u8) << 4, t.flags]);
    p.extend(t.window.to_be_bytes());
    p.extend([0; 4]);
    p.extend(t.options);
    p.extend(t.data);
    sealed(src, dst, 6, p, 16)
}

/// `offset` counts bytes and must be a multiple of 8. IPv6 ignores the last three arguments.
fn ip(src: IpAddr, dst: IpAddr, protocol: u8, data: &[u8], id: u16, offset: usize, more: bool) -> Vec<u8> {
    let mut p = Vec::new();
    if src.is_ipv4() {
        let fragment = (offset / 8) as u16 | if more { 0x2000 } else { 0 };
        p.extend([0x45, 0]);
        p.extend((data.len() as u16 + 20).to_be_bytes());
        p.extend(id.to_be_bytes());
        p.extend(fragment.to_be_bytes());
        p.extend([64, protocol, 0, 0]);
        p.extend(octets(src));
        p.extend(octets(dst));
        reseal(&mut p);
    } else {
        p.extend([0x60, 0, 0, 0]);
        p.extend((data.len() as u16).to_be_bytes());
        p.extend([protocol, 64]);
        p.extend(octets(src));
        p.extend(octets(dst));
    }
    p.extend(data);
    p
}

/// Makes the IPv4 header checksum right again.
fn reseal(p: &mut [u8]) {
    if p.len() >= 20 && p[0] >> 4 == 4 {
        p[10..12].fill(0);
        let header = ((p[0] & 15) as usize * 4).clamp(20, p.len());
        let c = sum(&[&p[..header]]);
        p[10..12].copy_from_slice(&c.to_be_bytes());
    }
}

/// What an app knows about one of its connections.
#[derive(Clone, Copy, Default)]
struct Client {
    next: u32,
    peer: u32,
}

struct Bench {
    app: UnixDatagram,
    wake: UnixStream,
    stats: Arc<Stats>,
    thread: Option<JoinHandle<()>>,
    clients: Vec<Client>,
    sent: usize,
}

impl Bench {
    fn new() -> Self {
        let (app, tun) = UnixDatagram::pair().unwrap();
        for s in [&app, &tun] {
            s.set_nonblocking(true).unwrap();
            for option in [libc::SO_SNDBUF, libc::SO_RCVBUF] {
                let size: libc::c_int = 1 << 20;
                let (value, length) = ((&size as *const libc::c_int).cast(), size_of::<libc::c_int>() as u32);
                // SAFETY: value points at an int, as these options expect.
                let result = unsafe { libc::setsockopt(s.as_raw_fd(), libc::SOL_SOCKET, option, value, length) };
                assert_eq!(result, 0);
            }
        }
        let (wake, woken) = UnixStream::pair().unwrap();
        let stats = Arc::new(Stats::default());
        let inner = stats.clone();
        let thread = std::thread::spawn(move || {
            Forwarder::new(tun.into(), Arc::new(woken.into()), MTU, true, 1, &inner).run()
        });
        Self { app, wake, stats, thread: Some(thread), clients: vec![Client::default(); CLIENTS], sent: 0 }
    }

    fn alive(&self) -> bool {
        !self.thread.as_ref().unwrap().is_finished()
    }

    fn send(&mut self, packet: &[u8]) {
        self.sent += 1;
        let start = Instant::now();
        while self.app.send(packet).is_err() {
            self.hear(|_| false);
            assert!(start.elapsed() < Duration::from_secs(10), "the forwarder stopped reading");
            if !self.alive() {
                return;
            }
            std::thread::yield_now();
        }
    }

    /// Reads what the forwarder wrote, and learns sequence numbers from it.
    fn hear(&mut self, mut wanted: impl FnMut(&[u8]) -> bool) -> bool {
        let mut buf = [0; 65535];
        while let Ok(n) = self.app.recv(&mut buf) {
            let p = &buf[..n];
            assert!((20..=MTU).contains(&n), "the forwarder wrote {n} bytes");
            let (at, protocol) = if p[0] >> 4 == 4 { (20, p[9]) } else { (40, p[6]) };
            if protocol == 6 && n >= at + 20 {
                let t = &p[at..];
                let client = u16::from_be_bytes([t[2], t[3]]) as usize;
                if (1000..1000 + CLIENTS).contains(&client) {
                    let seq = u32::from_be_bytes(t[4..8].try_into().unwrap());
                    let data = t.len().saturating_sub((t[12] >> 4) as usize * 4) as u32;
                    let flags = (t[13] & 1) as u32 + (t[13] >> 1 & 1) as u32;
                    self.clients[client - 1000].peer = seq.wrapping_add(data + flags);
                }
            }
            if wanted(p) {
                return true;
            }
        }
        false
    }

    /// Ordinary traffic must still work. A single loss is allowed, as for any datagram.
    fn probe(&mut self, r: &mut Random) {
        let token = r.next().to_be_bytes();
        let src = Ipv4Addr::new(10, 9, 9, 9).into();
        let dst = Ipv4Addr::new(192, 0, 2, 7).into();
        let packet = ip(src, dst, 17, &udp(src, dst, 7777, 7, &token), 1, 0, false);
        let start = Instant::now();
        while start.elapsed() < Duration::from_secs(20) {
            assert!(self.alive(), "the forwarder ended");
            self.send(&packet);
            for _ in 0..50 {
                if self.hear(|p| p.ends_with(&token)) {
                    return;
                }
                sleep(Duration::from_millis(1));
            }
        }
        panic!("no answer after other traffic, counters {:?}", self.stats.values());
    }

    fn finish(mut self) {
        self.wake.write_all(&[1]).unwrap();
        let (thread, start) = (self.thread.take().unwrap(), Instant::now());
        while !thread.is_finished() {
            self.hear(|_| false);
            assert!(start.elapsed() < Duration::from_secs(10), "stop hangs");
            sleep(Duration::from_millis(1));
        }
        thread.join().expect("the forwarder panicked");
    }
}

fn addresses(r: &mut Random) -> (IpAddr, IpAddr) {
    const ODD_4: [&str; 6] = ["0.0.0.0", "255.255.255.255", "127.0.0.1", "224.0.0.1", "192.0.0.8", "169.254.1.1"];
    const ODD_6: [&str; 7] = ["::", "::1", "ff02::1", "fe80::1", "::ffff:127.0.0.1", "::ffff:192.0.2.1", "100::1"];
    let last = 1 + r.below(3) as u16;
    let (odd, mut src, mut dst): (&[&str], IpAddr, IpAddr) = if r.one_in(3) {
        (&ODD_6, "fd00::2".parse().unwrap(), Ipv6Addr::new(0x2001, 0xdb8, 0, 0, 0, 0, 0, last).into())
    } else {
        (&ODD_4, "10.0.0.2".parse().unwrap(), Ipv4Addr::new(192, 0, 2, last as u8).into())
    };
    if r.one_in(20) {
        src = r.pick(odd).parse().unwrap();
    }
    if r.one_in(12) {
        dst = r.pick(odd).parse().unwrap();
    }
    (src, dst)
}

/// A UDP packet, a TCP segment of an app that behaves or misbehaves, or nonsense.
fn transport(r: &mut Random, clients: &mut [Client], src: IpAddr, dst: IpAddr) -> (u8, Vec<u8>) {
    let port = r.pick(&PORTS);
    match r.below(10) {
        0..=2 => {
            let size = r.pick(&[0, 1, 32, 1400, 1473, 3000, 9000]);
            let spread = r.pick(&[40, 4000]);
            let from = if r.one_in(30) { 0 } else { 2000 + r.below(spread) as u16 };
            (17, udp(src, dst, from, port, &r.bytes(size)))
        }
        3..=8 => {
            let i = r.below(CLIENTS);
            let c = &mut clients[i];
            let odd = r.one_in(8);
            let flags = if odd { r.next() as u8 } else { r.pick(&[SYN, SYN, 0x10, 0x10, 0x18, 0x18, 0x18, 0x11, 0x14]) };
            let size = if flags & 8 != 0 { r.pick(&[1, 100, 1400]) } else { 0 };
            let data = r.bytes(size);
            let mut options = if r.one_in(4) {
                let count = r.below(11) * 4;
                r.bytes(count)
            } else if flags == SYN {
                vec![2, 4, 5, 180, 1, 3, 3, 7]
            } else {
                vec![]
            };
            if options.len() >= 4 && r.one_in(6) {
                // A known kind with any length.
                options[0] = r.pick(&[2, 3, 4, 5, 8]);
                options[1] = r.below(12) as u8;
            }
            if flags == SYN {
                c.next = r.pick(&[0, 1, 0x7fff_ffff, 0xffff_ffff, 0xffff_fff0]);
            }
            let jump = if odd { r.pick(&[1, u32::MAX, 1 << 16, 1 << 31, u32::MAX << 16]) } else { 0 };
            let ack_jump = if r.one_in(10) { r.next() as u32 } else { 0 };
            let segment = tcp(src, dst, &Tcp {
                // Openings from ports that say nothing more fill the connection table.
                from: if flags == SYN && r.one_in(2) { 20000 + r.below(4000) } else { 1000 + i } as u16,
                to: port,
                seq: c.next.wrapping_add(jump),
                ack: c.peer.wrapping_add(ack_jump),
                flags,
                window: r.pick(&[0, 1, 1000, 65535]),
                options: &options,
                data: &data,
            });
            c.next = c.next.wrapping_add(size as u32 + (flags & 1) as u32 + (flags >> 1 & 1) as u32);
            (6, segment)
        }
        _ => {
            let size = r.below(80);
            (r.pick(&[1, 58, 2, 47, 50, 255]), r.bytes(size))
        }
    }
}

/// One step of an app: usually one packet, or the fragments of one.
fn packets(r: &mut Random, clients: &mut [Client]) -> Vec<Vec<u8>> {
    let (src, dst) = addresses(r);
    let (mut protocol, mut body) = transport(r, clients, src, dst);
    if r.one_in(12) {
        // Extension headers, with right and wrong lengths.
        for _ in 0..1 + r.below(3) {
            let size = 6 + 8 * r.below(3);
            let length = if r.one_in(3) { r.next() as u8 } else { (size / 8) as u8 };
            let mut header = vec![protocol, length];
            header.extend(if r.one_in(2) { r.bytes(size) } else { vec![0; size] });
            header.extend(&body);
            protocol = r.pick(&[0, 0, 0, 43, 44, 60]);
            body = header;
        }
    }
    let mut out = Vec::new();
    if src.is_ipv4() && (body.len() > MTU - 20 || r.one_in(10)) {
        let id = r.below(6) as u16;
        let size = r.pick(&[8, 64, 512, 1480]);
        for (i, piece) in body.chunks(size).enumerate().take(64) {
            let gap = if r.one_in(40) { 8 * r.below(8000) } else { 0 };
            if !r.one_in(30) {
                let more = (i + 1) * size < body.len();
                out.push(ip(src, dst, protocol, piece, id, (i * size + gap).min(65528), more));
            }
        }
        if r.one_in(3) {
            out.reverse();
        }
    } else {
        out.push(ip(src, dst, protocol, &body, 1, 0, false));
    }
    for p in &mut out {
        if r.one_in(6) {
            for _ in 0..1 + r.below(4) {
                let i = r.below(p.len().min(80));
                let any = r.next() as u8;
                p[i] = r.pick(&[0, 1, 0x7f, 0x80, 0xff, any]);
            }
            if r.one_in(2) {
                reseal(p);
            }
        }
        if r.one_in(25) {
            let keep = 1 + r.below(p.len());
            p.resize(keep, 0);
        }
    }
    if r.one_in(50) {
        let size = 1 + r.below(100);
        out.push(r.bytes(size));
    }
    out
}

fn setup() -> (Random, Duration) {
    let number = |name: &str| std::env::var(name).ok().map(|v| v.parse::<u64>().unwrap());
    let time = std::time::UNIX_EPOCH.elapsed().unwrap().as_nanos() as u64;
    let seed = number("FUZZ_SEED").unwrap_or(time);
    println!("FUZZ_SEED={seed}");
    (Random(seed), Duration::from_secs(number("FUZZ_SECONDS").unwrap_or(2)))
}

#[test]
fn inspect_survives_anything() {
    let (mut r, time) = setup();
    let (start, mut count, mut clients) = (Instant::now(), 0u64, vec![Client::default(); CLIENTS]);
    while start.elapsed() < time {
        for p in packets(&mut r, &mut clients) {
            inspect(&p);
            inspect(&p[..r.below(p.len())]);
            count += 2;
        }
    }
    println!("inspected {count} packets");
}

#[test]
fn forwarding_survives_anything() {
    let (mut r, time) = setup();
    let (start, mut total, mut rounds, mut sums) = (Instant::now(), 0, 0, [0; 15]);
    while start.elapsed() < time {
        let mut b = Bench::new();
        for _ in 0..r.pick(&[20, 200, 2000, 10000]) {
            b.hear(|_| false);
            let batch = packets(&mut r, &mut b.clients);
            for p in batch {
                b.send(&p);
            }
            if r.one_in(4) {
                std::thread::yield_now();
            }
        }
        b.probe(&mut r);
        let s = b.stats.values();
        assert!(s[1] <= 512 && s[5] <= 512, "too many flows: {s:?}");
        (total, rounds) = (total + b.sent, rounds + 1);
        sums = std::array::from_fn(|i| sums[i] + s[i]);
        b.finish();
    }
    println!("forwarded {total} packets in {rounds} rounds, counters {sums:?}");
}

/// An app that never completes its connections must not keep the table full for other apps.
#[test]
fn unfinished_handshake_frees_its_slot() {
    let mut b = Bench::new();
    let src = "10.0.0.2".parse().unwrap();
    let dst = "192.0.2.1".parse().unwrap();
    for i in 0..32 {
        let syn = Tcp { from: 20000 + i, to: 80, seq: 1, ack: 0, flags: SYN, window: 65535, options: &[], data: &[] };
        b.send(&ip(src, dst, 6, &tcp(src, dst, &syn), 1, 0, false));
    }
    let start = Instant::now();
    loop {
        b.hear(|_| false);
        let s = b.stats.values();
        if s[2] == 32 && s[1] == 0 {
            break;
        }
        assert!(b.alive() && start.elapsed() < Duration::from_secs(15), "still held: {s:?}");
        sleep(Duration::from_millis(10));
    }
    println!("freed after {:?}", start.elapsed());
    b.finish();
}

/// With nobody reading the answers the forwarder must stop reading too, not store them without limit.
#[test]
fn full_tunnel_stops_reading() {
    let mut b = Bench::new();
    let src = "10.0.0.2".parse().unwrap();
    let dst = "192.0.2.1".parse().unwrap();
    // Belongs to no connection, so each one is answered with a reset.
    let stray = Tcp { from: 20000, to: 80, seq: 1, ack: 1, flags: 0x10, window: 65535, options: &[], data: &[] };
    let packet = ip(src, dst, 6, &tcp(src, dst, &stray), 1, 0, false);
    let (mut sent, mut last) = (0, Instant::now());
    while last.elapsed() < Duration::from_millis(1500) {
        if b.app.send(&packet).is_ok() {
            (sent, last) = (sent + 1, Instant::now());
            assert!(sent < 1_000_000, "the forwarder keeps reading");
        } else {
            std::thread::yield_now();
        }
    }
    println!("stopped reading after {sent} packets");
    b.probe(&mut Random(1));
    b.finish();
}

#[test]
fn flow_limits_are_exact() {
    let mut b = Bench::new();
    let src = "10.0.0.2".parse().unwrap();
    let dst = "192.0.2.1".parse().unwrap();
    for i in 0..600 {
        let syn = Tcp { from: 20000 + i, to: 80, seq: 1, ack: 0, flags: SYN, window: 65535, options: &[], data: &[] };
        b.send(&ip(src, dst, 6, &tcp(src, dst, &syn), 1, 0, false));
    }
    let start = Instant::now();
    while b.stats.values()[3] < 88 && start.elapsed() < Duration::from_secs(5) {
        b.hear(|_| false);
    }
    assert_eq!(b.stats.values()[1..4], [512, 512, 88], "TCP open, total, over the limit");
    for i in 0..600 {
        b.send(&ip(src, dst, 17, &udp(src, dst, 20000 + i, 7, b"x"), 1, 0, false));
    }
    let start = Instant::now();
    while b.stats.values()[7] < 88 && start.elapsed() < Duration::from_secs(5) {
        b.hear(|_| false);
    }
    assert_eq!(b.stats.values()[5..8], [512, 512, 88], "UDP open, total, over the limit");
    b.finish();
}
