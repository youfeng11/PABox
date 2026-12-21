// Minimal x86-64 guest for the Android worker lab. Run in a scratch
// directory containing "plain" (0644) and "dangling" -> "missing".
extern int faccessat(int, const char *, int, int);
extern int *__errno_location(void);
extern long syscall(long, ...);
extern void _exit(int) __attribute__((noreturn));

static long raw_access(const char *path, int mode, int flags)
{
    register long r10 __asm__("r10") = flags;
    long result;
    __asm__ volatile("syscall" : "=a"(result)
                     : "a"(439L), "D"(-100L), "S"(path), "d"((long)mode), "r"(r10)
                     : "rcx", "r11", "memory");
    return result;
}

__attribute__((force_align_arg_pointer, noreturn)) void _start(void)
{
    if (faccessat(-100, "plain", 0, 0x100)) _exit(11);
    if (faccessat(-100, "missing", 0, 0x100) != -1 || *__errno_location() != 2) _exit(12);
    if (faccessat(-100, "dangling", 0, 0x100)) _exit(13);
    if (faccessat(-100, "dangling", 0, 0) != -1 || *__errno_location() != 2) _exit(14);
    if (faccessat(-100, "plain", 1, 0) != -1 || *__errno_location() != 13) _exit(15);
    if (faccessat(-100, "plain", 0, 0x8000) != -1 || *__errno_location() != 22) _exit(16);
    if (syscall(439L, -100L, "dangling", 0L, 0x100L)) _exit(17);
    if (syscall(269L, -100L, "missing", 0L) != -1 || *__errno_location() != 2) _exit(18);
    if (raw_access("plain", 0, 0x100) || raw_access("missing", 0, 0x100) != -2) _exit(19);
    if (raw_access("plain", 1, 0) != -13 || raw_access("plain", 8, 0) != -22) _exit(20);
    _exit(0);
}
