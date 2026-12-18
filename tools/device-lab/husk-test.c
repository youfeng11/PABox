/* Process-local checks only. No real Steam account, LAN or game is used. */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <gnu/libc-version.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/sem.h>
#include <sys/shm.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <unistd.h>

#ifdef WEBHELPER_TLS
static __thread volatile char web_tls[4216] __attribute__((aligned(64)));
#endif
static __thread volatile int tls = 11;
static void *thread(void *arg) {
    if (tls != 11) return NULL;
    tls = 17;
    return arg;
}

static int marker(int dir, const char *name) {
    int fd = openat(dir, name, O_RDONLY);
    if (fd < 0) return 0;
    char buf[5] = {0};
    int ok = read(fd, buf, 5) == 5 && !memcmp(buf, "PABox", 5);
    close(fd);
    return ok;
}

static void check(const char *name, int ok) {
    printf("CHECK %s=%s", name, ok ? "ok" : "fail");
    if (!ok) printf(" errno=%d", errno);
    puts("");
    errno = 0;
}

// Steam opens the same named event from several processes. A failed wait must
// preserve the last PID, whereas a successful signal must publish the new one.
static int semaphore_pid(void) {
    int id = semget(IPC_PRIVATE, 2, IPC_CREAT | 0600);
    if (id < 0) return 1;
    pid_t parent = getpid();
    int ok = semctl(id, 0, SETVAL, 0) == 0 && semctl(id, 0, GETPID) == parent;
    pid_t child = fork();
    if (!child) {
        struct sembuf op = {0, -1, IPC_NOWAIT};
        if (semop(id, &op, 1) == 0 || errno != EAGAIN || semctl(id, 0, GETPID) != parent) _exit(1);
        op.sem_op = 1;
        _exit(semop(id, &op, 1) != 0);
    }
    int status = 0;
    int passed = child > 0 && waitpid(child, &status, 0) == child &&
        WIFEXITED(status) && !WEXITSTATUS(status) && semctl(id, 0, GETPID) == child &&
        semctl(id, 1, GETPID) == 0 && semctl(id, 0, GETVAL) == 1;
    semctl(id, 0, IPC_RMID);
    check("semaphore_pid", ok && passed);
    return !(ok && passed);
}

static int cross_semaphore(const char *mode) {
    const char *record = "tmp/cross-sem.txt";
    const key_t key = 0x50414214;
    int id = -1, last = -1;
    if (!strcmp(mode, "cross-create")) {
        id = semget(key, 2, IPC_CREAT | IPC_EXCL | 0600);
        if (id < 0) return 1;
        int ok = semctl(id, 0, SETVAL, 1) == 0 && semctl(id, 0, GETPID) == getpid();
        FILE *f = ok ? fopen(record, "w") : NULL;
        if (!f) { semctl(id, 0, IPC_RMID); return 1; }
        fprintf(f, "%d %d\n", id, (int)getpid());
        return fclose(f) != 0;
    }
    FILE *f = fopen(record, "r");
    if (!f) return 1;
    int ok = fscanf(f, "%d %d", &id, &last) == 2;
    fclose(f);
    ok = ok && semget(key, 2, 0600) == id && semctl(id, 0, GETPID) == last &&
        semctl(id, 0, GETVAL) == 1 && semctl(id, 1, GETPID) == 0;
    if (!strcmp(mode, "cross-consume")) {
        struct sembuf pair[] = {{0, -1, IPC_NOWAIT}, {0, 1, IPC_NOWAIT}};
        ok = ok && semop(id, pair, 2) == 0 && semctl(id, 0, GETPID) == getpid();
        f = ok ? fopen(record, "w") : NULL;
        if (!f) return 1;
        fprintf(f, "%d %d\n", id, (int)getpid());
        return fclose(f) != 0;
    }
    if (id >= 0) ok = semctl(id, 0, IPC_RMID) == 0 && ok;
    unlink(record);
    check("cross_semaphore", ok);
    return !ok;
}

int main(int argc, char **argv) {
    setbuf(stdout, NULL);
    if (argc == 2 && !strncmp(argv[1], "cross-", 6)) return cross_semaphore(argv[1]);
    if (argc == 2 && !strcmp(argv[1], "semaphore-pid")) return semaphore_pid();
#ifdef WEBHELPER_TLS
    web_tls[4215] = 1;
    check("cef_symbol", dlsym(RTLD_DEFAULT, "cef_version_info") != NULL);
#endif
    printf("LIBC %s\n", gnu_get_libc_version());
    if (argc == 2 && !strcmp(argv[1], "display")) {
        void *x11 = dlopen("libX11.so.6", RTLD_NOW);
        if (!x11) { puts(dlerror()); return 2; }
        void *(*open_display)(const char *) = dlsym(x11, "XOpenDisplay");
        int (*close_display)(void *) = dlsym(x11, "XCloseDisplay");
        void *display = open_display && close_display ? open_display(NULL) : NULL;
        check("x11_connection", display != NULL);
        if (!display) return 3;
        close_display(display);
        return 0;
    }
    if (argc == 3 && !strcmp(argv[1], "load")) {
        void *handle = dlopen(argv[2], RTLD_NOW | RTLD_LOCAL);
        if (!handle) { printf("DLOPEN %s\n", dlerror()); return 1; }
        puts("DLOPEN ok");
        return 0;
    }
    if (argc == 2 && !strcmp(argv[1], "child")) return !marker(AT_FDCWD, "/etc/lab-marker");
    pthread_t t;
    void *value = NULL;
    int rc = pthread_create(&t, NULL, thread, &t);
    if (!rc) rc = pthread_join(t, &value);
    errno = rc;
    check("thread_tls", !rc && value == &t && tls == 11);
    if (argc == 2 && !strcmp(argv[1], "control")) return rc != 0;
    check("absolute", marker(AT_FDCWD, "/etc/lab-marker"));
    int dir = open("/etc", O_DIRECTORY | O_RDONLY);
    check("openat", dir >= 0 && marker(dir, "lab-marker"));
    if (dir >= 0) close(dir);
    struct sockaddr_un un = {.sun_family = AF_UNIX, .sun_path = "/tmp/pa-lab.sock"};
    int sock = socket(AF_UNIX, SOCK_STREAM, 0);
    unlink(un.sun_path);
    int bound = sock >= 0 && !bind(sock, (struct sockaddr *)&un, sizeof(un)) && !listen(sock, 1);
    int peer = socket(AF_UNIX, SOCK_STREAM, 0);
    check("unix_socket", bound && peer >= 0 && !connect(peer, (struct sockaddr *)&un, sizeof(un)));
    if (sock >= 0) close(sock);
    if (peer >= 0) close(peer);
    if (bound) unlink(un.sun_path);
    int mem = shm_open("/pabox-lab", O_CREAT | O_RDWR | O_EXCL, 0600);
    check("posix_shm", mem >= 0 && !ftruncate(mem, 4096));
    if (mem >= 0) { close(mem); shm_unlink("/pabox-lab"); }
    int id = shmget(IPC_PRIVATE, 4096, IPC_CREAT | 0600);
    void *shared = id < 0 ? (void *)-1 : shmat(id, NULL, 0);
    check("sysv_shm", shared != (void *)-1);
    if (shared != (void *)-1) shmdt(shared);
    if (id >= 0) shmctl(id, IPC_RMID, NULL);
    int status = 0;
    pid_t child = fork();
    if (!child) {
        execl("/bin/husk-test", "husk-test", "child", NULL);
        perror("child exec");
        _exit(127);
    }
    check("exec", child > 0 && waitpid(child, &status, 0) == child && WIFEXITED(status) && !WEXITSTATUS(status));
    return 0;
}
