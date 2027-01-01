//! The smoltcp half of the packet stack prototype. It is linked with ../jni.c and implements
//! ../fwd.h.

#[cfg(not(test))]
mod ffi;
mod forwarder;
#[cfg(test)]
mod fuzz;
#[cfg_attr(test, path = "fake_sys.rs")]
mod sys;
