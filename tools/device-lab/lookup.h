/* Additional markers only in the standalone pre-entry executable. */
#include <stdlib.h>
static int watching;
static char lab_stack[128 * 1024] __attribute__((aligned(16)));

static void lab_marker(const char *what, const char *value) {
    if (watching)
        fprintf(stderr, "LAB_IO %s %s\n", what, value);
}

static void enable_stack(struct sigaction *copy) {
    stack_t old;
    if (sigaltstack(NULL, &old) == 0) {
        if (old.ss_flags & SS_DISABLE) {
            stack_t tmp = {.ss_sp=lab_stack, .ss_size=sizeof(lab_stack)};
            if (sigaltstack(&tmp, NULL)) return;
        }
        copy->sa_flags |= SA_ONSTACK;
    }
}

static int is_sndio(const char *path) {
    return path && strstr(path, "libsndio.so") != NULL;
}

extern int __real_FileIsX64ELF(const char *);
int __wrap_FileIsX64ELF(const char *path) {
    lab_marker("probe", !path ? "null" : !strchr(path, '/') ? "cwd" :
               (strstr(path, "/../") ? "runpath" : "lookup"));
    int rc = __real_FileIsX64ELF(path);
    lab_marker("probe", rc ? "ok" : "missing");
    return rc;
}

extern int __real_FileExist(const char *, int);
int __wrap_FileExist(const char *path, int f) {
    lab_marker("stat", "begin");
    int rc = __real_FileExist(path, f);
    lab_marker("stat", rc ? "ok" : "missing");
    return rc;
}

extern char *__real_box_realpath(const char *, char *);
char *__wrap_box_realpath(const char *path, char *dest) {
    lab_marker("realpath", "begin");
    char *p = __real_box_realpath(path, dest);
    lab_marker("realpath", p ? "ok" : "missing");
    return p;
}

extern elfheader_t *__real_LoadAndCheckElfHeader(FILE *, const char *, int);
elfheader_t *__wrap_LoadAndCheckElfHeader(FILE *f, const char *name, int mainbin) {
    lab_marker("header", "begin");
    elfheader_t *h = __real_LoadAndCheckElfHeader(f, name, mainbin);
    lab_marker("header", h ? "ok" : "failed");
    return h;
}

#define CHECK_INT(F, Decl, Args) \
    extern int __real_##F Decl; \
    int __wrap_##F Decl { \
        lab_marker(#F, "begin"); \
        int v = __real_##F Args; \
        if (watching) fprintf(stderr, "LAB_IO " #F " return=%d\n", v); \
        return v; \
    }
CHECK_INT(CalcLoadAddr, (elfheader_t *h), (h))
CHECK_INT(AllocLoadElfMemory, (box64context_t *c, elfheader_t *h, int m), (c,h,m))
CHECK_INT(isElfHasNeededVer, (elfheader_t *h, const char *n, elfheader_t *needed), (h,n,needed))
CHECK_INT(AddElfHeader, (box64context_t *c, elfheader_t *h), (c,h))

extern void __real_loadProtectionFromMap(void);
void __wrap_loadProtectionFromMap(void) {
    lab_marker("maps", "begin");
    __real_loadProtectionFromMap();
    lab_marker("maps", "end");
}

extern void *__real_find47bitBlockElf(size_t, int, uintptr_t);
void *__wrap_find47bitBlockElf(size_t n, int m, uintptr_t mask) {
    if (watching) fprintf(stderr, "LAB_IO find begin size=%zx mask=%lx\n", n, mask);
    void *p = __real_find47bitBlockElf(n, m, mask);
    if (watching) fprintf(stderr, "LAB_IO find result=%p\n", p);
    return p;
}

extern void *__real_InternalMmap(void *, unsigned long, int, int, int, ssize_t);
void *__wrap_InternalMmap(void *addr, unsigned long n, int prot, int flags, int fd, ssize_t offset) {
    if (watching) fprintf(stderr, "LAB_IO mmap begin addr=%p size=%lx prot=%x file=%d off=%zx\n",
                          addr, n, prot, fd>=0, (size_t)offset);
    void *p = __real_InternalMmap(addr, n, prot, flags, fd, offset);
    int err = errno;
    if (watching) fprintf(stderr, "LAB_IO mmap result=%p errno=%d\n", p, p == (void *)-1 ? err : 0);
    errno = err;
    return p;
}

extern void __real_setProtection_elf(uintptr_t, size_t, uint32_t);
void __wrap_setProtection_elf(uintptr_t addr, size_t n, uint32_t prot) {
    lab_marker("elf-prot", "begin");
    __real_setProtection_elf(addr, n, prot);
    lab_marker("elf-prot", "end");
}

extern void __real_ElfAttachLib(elfheader_t *, library_t *);
void __wrap_ElfAttachLib(elfheader_t *h, library_t *lib) {
    lab_marker("attach", "begin");
    __real_ElfAttachLib(h, lib);
    lab_marker("attach", "end");
}
