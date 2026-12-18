// PABox-specific callbacks. The process may omit the optional Steam adapter.
// Resolve only at initial load so dynamically loaded libraries cannot register one.
use super::{boot, CChar, CInt};
use core::sync::atomic::{AtomicUsize, Ordering};

static LOCKS: AtomicUsize = AtomicUsize::new(0);
static HOST: AtomicUsize = AtomicUsize::new(0);

pub unsafe fn bind(map: usize) {
    for (slot, name) in [
        (&LOCKS, b"pabox_steam_thread_locks\0" as &[u8]),
        (&HOST, b"pabox_android_host\0" as &[u8]),
    ] {
        let addr = boot::nr_resolve_name(map, name.as_ptr() as usize, name.len() - 1);
        slot.store(addr, Ordering::Release);
    }
}

pub unsafe fn thread_locks(head: usize, size: usize) -> Option<CInt> {
    let addr = LOCKS.load(Ordering::Acquire);
    if addr == 0 { return None; }
    let get: unsafe extern "C" fn(usize, usize) -> CInt = core::mem::transmute(addr);
    Some(get(head, size))
}

pub unsafe fn android_host(path: *const CChar, argv: *const *const CChar) -> *const CChar {
    let addr = HOST.load(Ordering::Acquire);
    if addr == 0 || argv.is_null() { return core::ptr::null(); }
    let host: unsafe extern "C" fn(*const CChar, *const *const CChar) -> *const CChar = core::mem::transmute(addr);
    host(path, argv)
}
