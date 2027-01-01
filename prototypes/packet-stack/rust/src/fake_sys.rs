//! Stands in for sys.rs in host tests. No packet leaves the process: a TCP server is a local socket
//! pair that echoes, and a UDP server is a loopback socket connected to itself.

use std::io::{Error, ErrorKind, Read, Result, Write};
use std::net::{SocketAddr, UdpSocket};
use std::os::fd::{OwnedFd, RawFd};
use std::os::unix::net::UnixStream;

/// Connecting to this port fails at once, and to the next one later.
pub const REFUSED: u16 = 9;
pub const REFUSED_LATE: u16 = 10;

fn check(result: isize) -> Result<usize> {
    if result < 0 { Err(Error::last_os_error()) } else { Ok(result as usize) }
}

pub fn read(fd: RawFd, buf: &mut [u8]) -> Result<usize> {
    check(unsafe { libc::read(fd, buf.as_mut_ptr().cast(), buf.len()) })
}

pub fn write(fd: RawFd, buf: &[u8]) -> Result<usize> {
    let result = check(unsafe { libc::write(fd, buf.as_ptr().cast(), buf.len()) });
    // How macOS reports a full datagram socket. Linux reports that it would block.
    result.map_err(|e| if e.raw_os_error() == Some(libc::ENOBUFS) { ErrorKind::WouldBlock.into() } else { e })
}

pub fn send(fd: RawFd, buf: &[u8]) -> Result<usize> {
    check(unsafe { libc::send(fd, buf.as_ptr().cast(), buf.len(), 0) })
}

pub fn recv(fd: RawFd, buf: &mut [u8]) -> Result<usize> {
    check(unsafe { libc::recv(fd, buf.as_mut_ptr().cast(), buf.len(), 0) })
}

pub fn shutdown_write(fd: RawFd) {
    unsafe { libc::shutdown(fd, libc::SHUT_WR) };
}

pub fn reset_on_close(_: RawFd) {}
pub fn no_delay(_: RawFd) {}

/// A late refusal is a pair whose other end is already closed.
pub fn connect_result(fd: RawFd) -> Result<()> {
    let mut byte = [0u8; 1];
    match check(unsafe { libc::recv(fd, byte.as_mut_ptr().cast(), 1, libc::MSG_PEEK) }) {
        Ok(0) => Err(ErrorKind::ConnectionRefused.into()),
        _ => Ok(()),
    }
}

pub enum ConnectError {
    #[allow(dead_code)]
    Protect,
    Failed,
}

pub fn connect(to: SocketAddr, stream: bool) -> std::result::Result<OwnedFd, ConnectError> {
    // A panic here ends the forwarder's thread, which the test reports.
    assert!(to.ip().is_loopback() && to.port() != 0, "dialled a forbidden address: {to}");
    if to.port() == REFUSED {
        return Err(ConnectError::Failed);
    }
    if !stream {
        let server = UdpSocket::bind("127.0.0.1:0").map_err(|_| ConnectError::Failed)?;
        server.connect(server.local_addr().unwrap()).unwrap();
        server.set_nonblocking(true).unwrap();
        return Ok(server.into());
    }
    let (ours, mut theirs) = UnixStream::pair().map_err(|_| ConnectError::Failed)?;
    ours.set_nonblocking(true).unwrap();
    if to.port() != REFUSED_LATE {
        std::thread::spawn(move || {
            let mut buf = [0; 4096];
            while let Ok(n @ 1..) = theirs.read(&mut buf) {
                if theirs.write_all(&buf[..n]).is_err() {
                    break;
                }
            }
        });
    }
    Ok(ours.into())
}

pub fn poll(fds: &mut [libc::pollfd], timeout_ms: i32) {
    if unsafe { libc::poll(fds.as_mut_ptr(), fds.len() as libc::nfds_t, timeout_ms) } < 0 {
        assert_eq!(Error::last_os_error().kind(), ErrorKind::Interrupted, "poll failed");
        fds.iter_mut().for_each(|f| f.revents = 0);
    }
}
