/* Run through the PABox Box64 binary, with no game executable. */
extern long syscall(long number, ...);
extern long write(int fd, const void *data, unsigned long length);
extern void _exit(int status) __attribute__((noreturn));
struct head { void *next; long offset; void *pending; };
__attribute__((force_align_arg_pointer, noreturn)) void _start(void) {
    struct head *head = 0;
    unsigned long size = 0;
    if (syscall(274, 0, &head, &size) || !head || size != 24 ||
        head->next != head || head->offset != -32 || head->pending)
        _exit(73);
    static const char ok[] = "LAB_STEAM_FUTEX_OK\n";
    write(1, ok, sizeof(ok) - 1);
    _exit(0);
}
