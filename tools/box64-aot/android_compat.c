#define _GNU_SOURCE
#include "android_compat.h"
#include <signal.h>
#include <stdlib.h>

#include <errno.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

// Some Android app policies trap faccessat2 before glibc can see ENOSYS.
// Use the kernel's original directory-relative check, including SELinux and
// mount restrictions. Never grant access based on permission bits alone.
int pabox_faccessat(int dir, const char *path, int mode, int flags)
{
    if ((mode & ~(R_OK | W_OK | X_OK)) ||
        (flags & ~(AT_EACCESS | AT_SYMLINK_NOFOLLOW | AT_EMPTY_PATH))) {
        errno = EINVAL;
        return -1;
    }
    if ((flags & AT_EACCESS) && (getuid() != geteuid() || getgid() != getegid())) {
        errno = ENOSYS;
        return -1;
    }
    if (flags & (AT_SYMLINK_NOFOLLOW | AT_EMPTY_PATH)) {
        struct stat st;
        if (fstatat(dir, path, &st, flags & ~AT_EACCESS) < 0)
            return -1;
        if (mode == F_OK)
            return 0;
        // Legacy faccessat cannot check an fd or a link without following it.
        if (((flags & AT_EMPTY_PATH) && (!path || !*path)) || S_ISLNK(st.st_mode)) {
            errno = ENOSYS;
            return -1;
        }
    }
    return syscall(SYS_faccessat, dir, path, mode);
}

// The GNU worker is entered by domain_swap, without exec resetting the
// Android linker's crash handlers. They cannot use Bionic TLS on a GNU
// thread. Only reset handlers shared with debuggerd, before Box64 or the
// guest installs its own. Keep unrelated handlers and SIG_IGN intact.
void pabox_prepare_worker_signals(void)
{
    if (!getenv("PRIDROID_WORKER_BRIDGE"))
        return;
    struct sigaction fatal;
    if (sigaction(SIGSEGV, NULL, &fatal) || !(fatal.sa_flags & SA_SIGINFO) ||
        fatal.sa_handler == SIG_DFL || fatal.sa_handler == SIG_IGN)
        return;
    const int signals[] = { SIGSYS, SIGFPE, SIGTRAP };
    struct sigaction def = { .sa_handler = SIG_DFL };
    sigemptyset(&def.sa_mask);
    for (unsigned i = 0; i < sizeof(signals) / sizeof(signals[0]); ++i) {
        struct sigaction current;
        if (!sigaction(signals[i], NULL, &current) &&
            (current.sa_flags & SA_SIGINFO) && current.sa_sigaction == fatal.sa_sigaction)
            sigaction(signals[i], &def, NULL);
    }
}
