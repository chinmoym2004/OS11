//! The few system calls the forwarder needs. All descriptors are non-blocking.

use std::io::{Error, ErrorKind, Result};
use std::mem::{size_of, zeroed};
use std::net::{IpAddr, SocketAddr};
use std::os::fd::{FromRawFd, OwnedFd, RawFd};

extern "C" {
    fn fwd_protect(fd: libc::c_int) -> libc::c_int;
}

fn check(result: isize) -> Result<usize> {
    if result < 0 { Err(Error::last_os_error()) } else { Ok(result as usize) }
}

pub fn event() -> Result<OwnedFd> {
    // SAFETY: a descriptor returned by the kernel is ours.
    unsafe { Ok(OwnedFd::from_raw_fd(check(libc::eventfd(0, libc::EFD_NONBLOCK | libc::EFD_CLOEXEC) as isize)? as RawFd)) }
}

pub fn signal(fd: RawFd) {
    let one = 1u64;
    unsafe { libc::write(fd, (&one as *const u64).cast(), 8) };
}

pub fn set_nonblocking(fd: RawFd) {
    unsafe { libc::fcntl(fd, libc::F_SETFL, libc::fcntl(fd, libc::F_GETFL) | libc::O_NONBLOCK) };
}

pub fn read(fd: RawFd, buf: &mut [u8]) -> Result<usize> {
    check(unsafe { libc::read(fd, buf.as_mut_ptr().cast(), buf.len()) })
}

pub fn write(fd: RawFd, buf: &[u8]) -> Result<usize> {
    check(unsafe { libc::write(fd, buf.as_ptr().cast(), buf.len()) })
}

pub fn send(fd: RawFd, buf: &[u8]) -> Result<usize> {
    check(unsafe { libc::send(fd, buf.as_ptr().cast(), buf.len(), libc::MSG_NOSIGNAL) })
}

pub fn recv(fd: RawFd, buf: &mut [u8]) -> Result<usize> {
    check(unsafe { libc::recv(fd, buf.as_mut_ptr().cast(), buf.len(), 0) })
}

pub fn shutdown_write(fd: RawFd) {
    unsafe { libc::shutdown(fd, libc::SHUT_WR) };
}

/// Makes the coming close send a reset instead of an orderly end.
pub fn reset_on_close(fd: RawFd) {
    let linger = libc::linger { l_onoff: 1, l_linger: 0 };
    unsafe {
        libc::setsockopt(fd, libc::SOL_SOCKET, libc::SO_LINGER, (&linger as *const libc::linger).cast(), size_of::<libc::linger>() as u32)
    };
}

pub fn no_delay(fd: RawFd) {
    let on: libc::c_int = 1;
    unsafe { libc::setsockopt(fd, libc::IPPROTO_TCP, libc::TCP_NODELAY, (&on as *const libc::c_int).cast(), 4) };
}

/// The outcome of a connection attempt that `poll` reported as finished.
pub fn connect_result(fd: RawFd) -> Result<()> {
    let (mut code, mut len): (libc::c_int, u32) = (0, 4);
    check(unsafe { libc::getsockopt(fd, libc::SOL_SOCKET, libc::SO_ERROR, (&mut code as *mut libc::c_int).cast(), &mut len) } as isize)?;
    if code == 0 { Ok(()) } else { Err(Error::from_raw_os_error(code)) }
}

pub enum ConnectError {
    /// Android refused to keep the socket out of the tunnel.
    Protect,
    Failed,
}

/// Starts connecting. For TCP the result arrives later as writability.
pub fn connect(to: SocketAddr, stream: bool) -> std::result::Result<OwnedFd, ConnectError> {
    let family = if to.is_ipv4() { libc::AF_INET } else { libc::AF_INET6 };
    let kind = if stream { libc::SOCK_STREAM } else { libc::SOCK_DGRAM };
    // SAFETY: the address structures are fully initialised and their exact length is passed.
    unsafe {
        let raw = libc::socket(family, kind | libc::SOCK_NONBLOCK | libc::SOCK_CLOEXEC, 0);
        if raw < 0 {
            return Err(ConnectError::Failed);
        }
        let fd = OwnedFd::from_raw_fd(raw);
        if fwd_protect(raw) == 0 {
            return Err(ConnectError::Protect);
        }
        let result = match to.ip() {
            IpAddr::V4(ip) => {
                let mut a: libc::sockaddr_in = zeroed();
                a.sin_family = libc::AF_INET as u16;
                a.sin_port = to.port().to_be();
                a.sin_addr.s_addr = u32::from_ne_bytes(ip.octets());
                libc::connect(raw, (&a as *const libc::sockaddr_in).cast(), size_of::<libc::sockaddr_in>() as u32)
            }
            IpAddr::V6(ip) => {
                let mut a: libc::sockaddr_in6 = zeroed();
                a.sin6_family = libc::AF_INET6 as u16;
                a.sin6_port = to.port().to_be();
                a.sin6_addr.s6_addr = ip.octets();
                libc::connect(raw, (&a as *const libc::sockaddr_in6).cast(), size_of::<libc::sockaddr_in6>() as u32)
            }
        };
        if result < 0 && Error::last_os_error().raw_os_error() != Some(libc::EINPROGRESS) {
            return Err(ConnectError::Failed);
        }
        Ok(fd)
    }
}

pub fn poll(fds: &mut [libc::pollfd], timeout_ms: i32) {
    let result = unsafe { libc::poll(fds.as_mut_ptr(), fds.len() as libc::nfds_t, timeout_ms) };
    if result < 0 {
        assert_eq!(Error::last_os_error().kind(), ErrorKind::Interrupted, "poll failed");
        fds.iter_mut().for_each(|f| f.revents = 0);
    }
}
