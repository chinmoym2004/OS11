//! The smoltcp half of the packet stack prototype. It is linked with ../jni.c and implements
//! ../fwd.h.

mod forwarder;
mod sys;

use forwarder::{Forwarder, Stats, STAT_COUNT};
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd};
use std::os::raw::{c_int, c_longlong};
use std::sync::{atomic::Ordering, Arc, Mutex};
use std::thread::JoinHandle;

struct Running {
    thread: JoinHandle<()>,
    wake: Arc<OwnedFd>,
    stats: Arc<Stats>,
}

static CURRENT: Mutex<Option<Running>> = Mutex::new(None);

#[no_mangle]
pub extern "C" fn fwd_start(tun: c_int, mtu: c_int, redirect: c_int, udp_idle_seconds: c_int) -> c_int {
    // SAFETY: the caller hands over ownership of the descriptor.
    let tun = unsafe { OwnedFd::from_raw_fd(tun) };
    sys::set_nonblocking(tun.as_raw_fd());
    let mut current = CURRENT.lock().unwrap();
    if current.is_some() {
        return -1;
    }
    let Ok(wake) = sys::event().map(Arc::new) else { return -1 };
    let stats = Arc::new(Stats::default());
    let (thread_wake, thread_stats) = (wake.clone(), stats.clone());
    let spawned = std::thread::Builder::new().name("forwarder".into()).spawn(move || {
        // A panic ends this thread only. The statistics then report that nothing is running.
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            Forwarder::new(tun, thread_wake, mtu as usize, redirect != 0, udp_idle_seconds as u64, &thread_stats).run()
        }));
        thread_stats.running.store(0, Ordering::Relaxed);
    });
    let Ok(thread) = spawned else { return -1 };
    stats.running.store(1, Ordering::Relaxed);
    *current = Some(Running { thread, wake, stats });
    0
}

#[no_mangle]
pub extern "C" fn fwd_stop() {
    if let Some(running) = CURRENT.lock().unwrap().take() {
        sys::signal(running.wake.as_raw_fd());
        let _ = running.thread.join();
    }
}

/// # Safety
/// `out` must have room for `FWD_STAT_COUNT` values.
#[no_mangle]
pub unsafe extern "C" fn fwd_stats(out: *mut c_longlong) {
    if let Some(running) = CURRENT.lock().unwrap().as_ref() {
        std::slice::from_raw_parts_mut(out, STAT_COUNT).copy_from_slice(&running.stats.values());
    }
}
