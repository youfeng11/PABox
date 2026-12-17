/* Optional link-time instrumentation for an isolated lab translator only.
 * Markers describe execution phases. A handled signal alone does not imply a crash. */
#define _GNU_SOURCE
#include <errno.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <ucontext.h>
#include <unistd.h>
#include "elfloader.h"

typedef struct path_collection_s path_collection_t;
extern void my_box64signalhandler(int32_t, siginfo_t *, void *);
static volatile sig_atomic_t samples;

#ifdef LAB_DETAIL
#include "lookup.h"
#endif

static char *hexword(char *p, uintptr_t n) {
    const char digits[] = "0123456789abcdef";
    *p++ = '0';
    *p++ = 'x';
    for (int bit = 60; bit >= 0; bit -= 4) *p++ = digits[(n >> bit) & 15u];
    return p;
}

/* No stack unwinding, allocations or formatted I/O on the signal path. */
static void first_signal(int sig, siginfo_t *info, void *context) {
    int saved = errno;
    if (__atomic_fetch_add(&samples, 1, __ATOMIC_RELAXED) < 32) {
        char buf[224], *p = buf;
        const ucontext_t *frame = context;
#define LITERAL(S) do { __builtin_memcpy(p, S, sizeof(S)-1); p += sizeof(S)-1; } while (0)
        LITERAL("LAB_SIGNAL sig="); p = hexword(p, sig);
        LITERAL(" code="); p = hexword(p, (unsigned)info->si_code);
        LITERAL(" pc="); p = hexword(p, frame->uc_mcontext.pc);
        LITERAL(" lr="); p = hexword(p, frame->uc_mcontext.regs[30]);
        LITERAL(" fault="); p = hexword(p, (uintptr_t)info->si_addr);
        *p++ = '\n';
        (void)write(STDERR_FILENO, buf, (size_t)(p - buf));
#undef LITERAL
    }
    errno = saved;
    my_box64signalhandler(sig, info, context);
}

extern int __real_sigaction(int, const struct sigaction *, struct sigaction *);
int __wrap_sigaction(int sig, const struct sigaction *action, struct sigaction *old) {
    struct sigaction copy;
    if (action && (action->sa_flags & SA_SIGINFO) &&
        action->sa_sigaction == my_box64signalhandler) {
        copy = *action;
        copy.sa_sigaction = first_signal;
#ifdef LAB_DETAIL
        enable_stack(&copy);
#endif
        action = &copy;
    }
    int rc = __real_sigaction(sig, action, old);
    if (!rc && old && (old->sa_flags & SA_SIGINFO) && old->sa_sigaction == first_signal)
        old->sa_sigaction = my_box64signalhandler;
    return rc;
}

static void mark(const char *stage, const char *when, const char *name) {
    if (!name) name = "unknown";
    const char *slash = strrchr(name, '/');
    fprintf(stderr, "LAB_ELF %s %s %.110s\n", stage, when, slash ? slash+1 : name);
}

extern library_t *__real_NewLibrary(const char *, box64context_t *, elfheader_t *, path_collection_t *);
library_t *__wrap_NewLibrary(const char *name, box64context_t *c, elfheader_t *v, path_collection_t *r) {
    mark("library", "begin", name);
#ifdef LAB_DETAIL
    int outer = watching;
    if (is_sndio(name)) {
        watching = 1;
        if (getenv("LAB_NO_SNDIO_RUNPATH")) r = NULL;
        lab_marker("sndio", r ? "with-runpath" : "no-runpath");
    }
#endif
    library_t *result = __real_NewLibrary(name, c, v, r);
#ifdef LAB_DETAIL
    watching = outer;
#endif
    mark("library", result ? "end" : "miss", name);
    return result;
}

extern int __real_LoadNeededLibs(elfheader_t *, lib_t *, int, int, int, box64context_t *, x64emu_t *);
int __wrap_LoadNeededLibs(elfheader_t *h, lib_t *m, int local, int now, int deep,
                          box64context_t *c, x64emu_t *e) {
    mark("needed", "begin", ElfName(h));
    int rc = __real_LoadNeededLibs(h, m, local, now, deep, c, e);
    mark("needed", rc ? "fail" : "end", ElfName(h));
    return rc;
}

#define RELOCATE(F) \
    extern int __real_##F(lib_t *, lib_t *, int, int, elfheader_t *); \
    int __wrap_##F(lib_t *m, lib_t *l, int now, int deep, elfheader_t *h) { \
        mark(#F, "begin", ElfName(h)); \
        int rc = __real_##F(m, l, now, deep, h); \
        mark(#F, rc ? "fail" : "end", ElfName(h)); \
        return rc; \
    }
RELOCATE(RelocateElf)
RELOCATE(RelocateElfPlt)

extern void __real_RunElfInit(elfheader_t *, x64emu_t *);
void __wrap_RunElfInit(elfheader_t *h, x64emu_t *e) {
    mark("init", "begin", h ? ElfName(h) : NULL);
    __real_RunElfInit(h, e);
    mark("init", "end", h ? ElfName(h) : NULL);
}

extern void __real_RunDeferredElfInit(x64emu_t *);
void __wrap_RunDeferredElfInit(x64emu_t *e) {
    mark("deferred", "begin", "all");
    __real_RunDeferredElfInit(e);
    mark("deferred", "end", "all");
}

extern void __real_RefreshElfTLS(elfheader_t *, x64emu_t *);
void __wrap_RefreshElfTLS(elfheader_t *h, x64emu_t *e) {
    mark("tls", "begin", h ? ElfName(h) : NULL);
    __real_RefreshElfTLS(h, e);
    mark("tls", "end", h ? ElfName(h) : NULL);
}
