// GNU game adapter. Both binaries compile the same Husk ipc_sem module.
// Apache-2.0 upstream code is moved by ipc-module.patch at build time.
#![no_std]
use core::ffi::{c_char as CChar, c_int as CInt, CStr};

const AT_FDCWD: CInt = -100;
const SYS_READ: usize = 63;
const SYS_WRITE: usize = 64;
const SYS_GETPID: usize = 172;

mod ipc_sem;

extern "C" {
    fn __errno_location() -> *mut CInt;
    fn getenv(name: *const CChar) -> *const CChar;
    fn syscall(nr: usize, ...) -> isize;
    fn abort() -> !;
    #[link_name = "openat"]
    fn host_openat(dir: CInt, path: *const CChar, flags: CInt, mode: CInt) -> CInt;
    #[link_name = "unlinkat"]
    fn host_unlinkat(dir: CInt, path: *const CChar, flags: CInt) -> CInt;
    #[link_name = "mkdirat"]
    fn host_mkdirat(dir: CInt, path: *const CChar, mode: CInt) -> CInt;
}

mod rc {
    extern "C" { pub fn close(fd: i32) -> i32; }
}

// The GNU target references this symbol even for panic=abort in a no_std cdylib.
#[no_mangle]
pub extern "C" fn rust_eh_personality() -> ! { unsafe { abort() } }

#[panic_handler]
fn panic(_: &core::panic::PanicInfo) -> ! { unsafe { abort() } }

unsafe fn set_errno(e: CInt) -> CInt {
    *__errno_location() = e;
    -1
}

unsafe fn ret_or_errno(value: isize) -> CInt {
    if value < 0 { set_errno(-value as CInt) } else { value as CInt }
}

unsafe fn syscall4(nr: usize, a: usize, b: usize, c: usize, d: usize) -> isize {
    // Husk's retry delay supplies a timespec pointer, i.e. nanosleep on arm64.
    let result = syscall(if nr == 115 { 101 } else { nr }, a, b, c, d);
    if result == -1 { -(*__errno_location() as isize) } else { result }
}

// Only the generated IPC code calls these helpers. Preserve the host's other paths.
unsafe fn guest_path(name: *const CChar, op: impl FnOnce(*const CChar) -> CInt) -> CInt {
    let prefix = getenv(c"PABOX_STEAM_ROOT".as_ptr());
    if prefix.is_null() { return set_errno(2); }
    let root = CStr::from_ptr(prefix).to_bytes();
    let part = CStr::from_ptr(name).to_bytes_with_nul();
    if !root.starts_with(b"/") || !part.starts_with(b"/run/husk/ipc") { return set_errno(22); }
    let mut full = [0u8; 1024];
    if root.len() + part.len() > full.len() { return set_errno(36); }
    full[..root.len()].copy_from_slice(root);
    full[root.len()..root.len() + part.len()].copy_from_slice(part);
    op(full.as_ptr().cast())
}

unsafe fn openat(dir: CInt, path: *const CChar, flags: CInt, mode: CInt) -> CInt {
    guest_path(path, |name| host_openat(dir, name, flags | 0o2000000, mode))
}

unsafe fn unlinkat(dir: CInt, path: *const CChar, flags: CInt) -> CInt {
    guest_path(path, |name| host_unlinkat(dir, name, flags))
}

unsafe fn mkdirat(dir: CInt, path: *const CChar, mode: CInt) -> CInt {
    guest_path(path, |name| host_mkdirat(dir, name, mode))
}
