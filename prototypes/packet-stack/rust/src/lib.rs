//! The smoltcp half of the packet stack prototype. It is linked with the JNI code in
//! native/forwarder and implements the fwd.h there.

#[cfg(not(test))]
mod ffi;
mod forwarder;
#[cfg(test)]
mod fuzz;
#[cfg_attr(test, path = "fake_sys.rs")]
mod sys;
