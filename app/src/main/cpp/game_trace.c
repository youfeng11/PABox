#define _GNU_SOURCE
#include <errno.h>
#include <inttypes.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/ptrace.h>
#include <sys/uio.h>
#include <sys/wait.h>
#include <unistd.h>
#include <elf.h>
#include <fcntl.h>
#include <sys/stat.h>

static int remote_word(pid_t tid, uint64_t address, uint64_t *value) {
    errno = 0;
    long result = ptrace(PTRACE_PEEKDATA, tid, (void *)(uintptr_t)address, NULL);
    if (result == -1 && errno) return -1;
    *value = (uint64_t)result;
    return 0;
}

static void module_identity(const char *path) {
    int fd = open(path, O_RDONLY | O_CLOEXEC | O_NONBLOCK);
    if (fd < 0) return;
    Elf64_Ehdr eh;
    if (pread(fd, &eh, sizeof(eh), 0) != sizeof(eh) ||
        memcmp(eh.e_ident, ELFMAG, SELFMAG) || eh.e_ident[EI_CLASS] != ELFCLASS64 ||
        eh.e_ident[EI_DATA] != ELFDATA2LSB || eh.e_phentsize != sizeof(Elf64_Phdr)) {
        close(fd);
        return;
    }
    for (unsigned i = 0; i < eh.e_phnum && i < 256; ++i) {
        Elf64_Phdr ph;
        if (pread(fd, &ph, sizeof(ph), eh.e_phoff + i * sizeof(ph)) != sizeof(ph)) break;
        if (ph.p_type != PT_NOTE || ph.p_filesz > 16384) continue;
        unsigned char bytes[16384];
        if (pread(fd, bytes, ph.p_filesz, ph.p_offset) != (ssize_t)ph.p_filesz) continue;
        for (size_t at = 0; at + sizeof(Elf64_Nhdr) <= ph.p_filesz;) {
            Elf64_Nhdr note;
            memcpy(&note, bytes + at, sizeof(note));
            size_t name = at + sizeof(note);
            size_t desc = name + (((size_t)note.n_namesz + 3) & ~(size_t)3);
            size_t end = desc + (((size_t)note.n_descsz + 3) & ~(size_t)3);
            if (end > ph.p_filesz || end <= at) break;
            if (note.n_type == NT_GNU_BUILD_ID && note.n_namesz == 4 &&
                !memcmp(bytes + name, "GNU\0", 4) && note.n_descsz <= 64) {
                fprintf(stderr, " build_id=");
                for (unsigned j = 0; j < note.n_descsz; ++j) fprintf(stderr, "%02x", bytes[desc + j]);
                close(fd);
                return;
            }
            at = end;
        }
    }
    close(fd);
}

struct registers { uint64_t x[31], sp, pc, pstate; };

static void describe_pc(pid_t tid, const char *label, uint64_t address) {
    char path[64], line[4096];
    snprintf(path, sizeof(path), "/proc/%d/maps", tid);
    FILE *maps = fopen(path, "re");
    if (!maps) return;
    while (fgets(line, sizeof(line), maps)) {
        uint64_t start, end, offset;
        int consumed = 0;
        if (sscanf(line, "%" SCNx64 "-%" SCNx64 " %*s %" SCNx64 " %*s %*s %n",
                   &start, &end, &offset, &consumed) < 3 || !consumed ||
            address < start || address >= end) continue;
        char *name = line + consumed;
        name[strcspn(name, "\r\n")] = '\0';
        char *slash = strrchr(name, '/');
        if (slash) name = slash + 1;
        fprintf(stderr, "PABOX_TRACE %s module=%.100s file_offset=0x%" PRIx64,
                label, *name ? name : "[anonymous]", address - start + offset);
        if (line[consumed] == '/') module_identity(line + consumed);
        fputc('\n', stderr);
        break;
    }
    fclose(maps);
}

static void record_fault(pid_t tid, int sig, const siginfo_t *info) {
    // debuggerd may fault in a foreign TLS domain before it reports the original
    // signal. Record its provenance at the delivery stop, before forwarding it.
    if (sig == SIGSYS && info->si_code == SYS_SECCOMP) {
        fprintf(stderr, "PABOX_TRACE syscall tid=%d nr=%d arch=0x%x call_site=%p\n",
                tid, info->si_syscall, info->si_arch, info->si_call_addr);
    }
    struct registers regs = {0};
    struct iovec io = { &regs, sizeof(regs) };
    if (ptrace(PTRACE_GETREGSET, tid, (void *)(uintptr_t)NT_PRSTATUS, &io) == -1) {
        fprintf(stderr, "PABOX_TRACE signal tid=%d sig=%d code=%d register_errno=%d\n",
                tid, sig, info->si_code, errno);
        return;
    }
    fprintf(stderr, "PABOX_TRACE signal tid=%d sig=%d code=%d pc=0x%" PRIx64
                    " lr=0x%" PRIx64, tid, sig, info->si_code, regs.pc, regs.x[30]);
    if (info->si_code > 0 && (sig == SIGSEGV || sig == SIGBUS || sig == SIGILL ||
                             sig == SIGFPE || sig == SIGTRAP)) {
        fprintf(stderr, " fault=%p", info->si_addr);
    }
    fputc('\n', stderr);
    describe_pc(tid, "pc", regs.pc);
    describe_pc(tid, "lr", regs.x[30]);
    // Do not persist raw registers or thread-local data.
    uint64_t fp = regs.x[29];
    for (unsigned depth = 0; depth < 48; ++depth) {
        uint64_t next, ret;
        if (!fp || (fp & 15) || fp < regs.sp || fp - regs.sp > 16 * 1024 * 1024 ||
            remote_word(tid, fp, &next) || remote_word(tid, fp + 8, &ret)) {
            fprintf(stderr, "PABOX_TRACE unwind end depth=%u reason=unreadable-frame\n", depth);
            break;
        }
        // AArch64 return addresses may carry PAC bits. Preserve the raw value as well.
        uint64_t address = ret & UINT64_C(0x0000ffffffffffff);
        fprintf(stderr, "PABOX_TRACE frame depth=%u raw_lr=0x%" PRIx64 "\n", depth, ret);
        char label[40];
        snprintf(label, sizeof(label), "frame_%u", depth);
        describe_pc(tid, label, address ? address - 4 : 0);
        if (next <= fp || next - fp > 1024 * 1024) {
            fprintf(stderr, "PABOX_TRACE unwind end depth=%u reason=nonascending-frame\n", depth);
            break;
        }
        fp = next;
    }
}

int main(int argc, char **argv) {
    if (argc < 2) return 125;
    setvbuf(stderr, NULL, _IONBF, 0);
    const pid_t parent = getpid();
    pid_t child = fork();
    if (child < 0) {
        fprintf(stderr, "PABOX_TRACE fork unavailable errno=%d\n", errno);
        execv(argv[1], argv + 1);
        return 126;
    }
    if (child == 0) {
        if (prctl(PR_SET_PDEATHSIG, SIGKILL) || getppid() != parent) _exit(125);
        if (ptrace(PTRACE_TRACEME, 0, NULL, NULL) == -1) {
            fprintf(stderr, "PABOX_TRACE unavailable errno=%d; continuing untraced\n", errno);
        } else {
            raise(SIGSTOP);
        }
        execv(argv[1], argv + 1);
        fprintf(stderr, "PABOX_TRACE exec failed errno=%d\n", errno);
        _exit(126);
    }
    unsigned reports[NSIG] = {0};
    int status;
    pid_t result;
    do { result = waitpid(child, &status, 0); } while (result < 0 && errno == EINTR);
    if (result < 0) return 125;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    if (ptrace(PTRACE_SETOPTIONS, child, NULL,
               (void *)(uintptr_t)(PTRACE_O_TRACECLONE | PTRACE_O_TRACEEXEC | PTRACE_O_TRACEEXIT | PTRACE_O_EXITKILL)) == -1) {
        fprintf(stderr, "PABOX_TRACE setup errno=%d; detaching\n", errno);
        if (ptrace(PTRACE_DETACH, child, NULL, NULL) == -1) {
            kill(child, SIGKILL);
            return 125;
        }
    } else {
        fprintf(stderr, "PABOX_TRACE attached pid=%d\n", child);
        if (ptrace(PTRACE_CONT, child, NULL, NULL) == -1) return 125;
    }
    for (;;) {
        pid_t tid = waitpid(-1, &status, __WALL);
        if (tid < 0 && errno == EINTR) continue;
        if (tid < 0) return 125;
        if (WIFEXITED(status) || WIFSIGNALED(status)) {
            if (tid != child) continue;
            if (WIFEXITED(status)) {
                fprintf(stderr, "PABOX_TRACE exit pid=%d code=%d\n", child, WEXITSTATUS(status));
                return WEXITSTATUS(status);
            }
            const int sig = WTERMSIG(status);
            fprintf(stderr, "PABOX_TRACE death pid=%d signal=%d\n", child, sig);
            return 128 + sig;
        }
        if (!WIFSTOPPED(status)) continue;
        unsigned event = (unsigned)status >> 16;
        int sig = WSTOPSIG(status);
        int deliver = 0;
        if (event == PTRACE_EVENT_EXIT) {
            unsigned long exit_status = 0;
            if (!ptrace(PTRACE_GETEVENTMSG, tid, NULL, &exit_status) &&
                WIFSIGNALED((int)exit_status)) {
                fprintf(stderr, "PABOX_TRACE exiting tid=%d signal=%d\n", tid, WTERMSIG((int)exit_status));
            }
        } else if (!event && sig != SIGSTOP) {
            deliver = sig;
            if (sig == SIGSEGV || sig == SIGBUS || sig == SIGILL || sig == SIGABRT ||
                sig == SIGTRAP || sig == SIGSYS || sig == SIGFPE) {
                siginfo_t info;
                if (reports[sig]++ < 8 && !ptrace(PTRACE_GETSIGINFO, tid, NULL, &info))
                    record_fault(tid, sig, &info);
            }
        }
        if (ptrace(PTRACE_CONT, tid, NULL, (void *)(uintptr_t)deliver) == -1 && errno != ESRCH) {
            fprintf(stderr, "PABOX_TRACE resume tid=%d errno=%d\n", tid, errno);
            return 125;
        }
    }
}
