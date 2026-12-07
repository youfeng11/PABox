#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

extern int *__errno_location(void);
#undef errno
#define errno (*__errno_location())

/* This object is linked by glibc, while the compiler uses the NDK sysroot. */
struct gnu_spawn_actions {
    int allocated;
    int used;
    void *actions;
    int padding[16];
};
extern int posix_spawn_file_actions_init(struct gnu_spawn_actions *);
extern int posix_spawn_file_actions_destroy(struct gnu_spawn_actions *);
extern int posix_spawn_file_actions_adddup2(struct gnu_spawn_actions *, int, int);
extern int posix_spawn(pid_t *, const char *, const struct gnu_spawn_actions *,
        const void *, char *const [], char *const []);
extern char **environ;

struct child_pipe {
    FILE *stream;
    pid_t pid;
    struct child_pipe *next;
};

static struct child_pipe *children;
static atomic_flag pipes_lock = ATOMIC_FLAG_INIT;

static void lock_pipes(void)
{
    while (atomic_flag_test_and_set_explicit(&pipes_lock, memory_order_acquire)) {}
}

static void unlock_pipes(void)
{
    atomic_flag_clear_explicit(&pipes_lock, memory_order_release);
}

static const char *lookup_selector(const char *command)
{
    static const char *const invocations[] = {
        "/bin/lsof -P -F upnR -i ", "/sbin/lsof -P -F upnR -i ",
        "/usr/bin/lsof -P -F upnR -i ", "/usr/sbin/lsof -P -F upnR -i ",
        "lsof -P -F upnR -i ",
    };
    static const char prefix[] = "TCP@127.0.0.1:";
    if (!command)
        return NULL;
    for (size_t i = 0; i < sizeof(invocations) / sizeof(invocations[0]); ++i) {
        size_t length = strlen(invocations[i]);
        if (strncmp(command, invocations[i], length) != 0)
            continue;
        const char *selector = command + length;
        if (strncmp(selector, prefix, sizeof(prefix) - 1) != 0)
            return NULL;
        const char *port = selector + sizeof(prefix) - 1;
        const char *end = port + strspn(port, "0123456789");
        if (end == port || end - port > 5 || *end != '\0')
            return NULL;
        return selector;
    }
    return NULL;
}

static int reap(pid_t child)
{
    int status;
    pid_t waited;
    do {
        waited = waitpid(child, &status, 0);
    } while (waited < 0 && errno == EINTR);
    return waited == child ? status : -1;
}

static FILE *start_lookup(const char *adapter, const char *selector)
{
    struct child_pipe *pipe_child = malloc(sizeof(*pipe_child));
    if (!pipe_child)
        return NULL;
    int pipe_fds[2];
    if (pipe2(pipe_fds, O_CLOEXEC) != 0) {
        free(pipe_child);
        return NULL;
    }
    struct gnu_spawn_actions actions;
    int error = posix_spawn_file_actions_init(&actions);
    if (!error) {
        error = posix_spawn_file_actions_adddup2(&actions, pipe_fds[1], STDOUT_FILENO);
        if (!error) {
            char *argv[] = {(char *)adapter, "-P", "-F", "upnR", "-i", (char *)selector, NULL};
            error = posix_spawn(&pipe_child->pid, adapter, &actions, NULL, argv, environ);
        }
        posix_spawn_file_actions_destroy(&actions);
    }
    close(pipe_fds[1]);
    if (error) {
        close(pipe_fds[0]);
        free(pipe_child);
        errno = error;
        return NULL;
    }
    pipe_child->stream = fdopen(pipe_fds[0], "r");
    if (!pipe_child->stream) {
        error = errno;
        close(pipe_fds[0]);
        reap(pipe_child->pid);
        free(pipe_child);
        errno = error;
        return NULL;
    }
    FILE *stream = pipe_child->stream;
    lock_pipes();
    pipe_child->next = children;
    children = pipe_child;
    unlock_pipes();
    return stream;
}

static FILE *routed_pipe(const char *symbol, const char *command, const char *mode)
{
    const char *adapter = getenv("PRIDROID_STEAM_LSOF");
    const char *selector = lookup_selector(command);
    if (selector && adapter && adapter[0] == '/' && mode
            && (strcmp(mode, "r") == 0 || strcmp(mode, "re") == 0))
        return start_lookup(adapter, selector);

    FILE *(*open_pipe)(const char *, const char *) = dlsym(RTLD_NEXT, symbol);
    if (!open_pipe) {
        errno = ENOSYS;
        return NULL;
    }
    return open_pipe(command, mode);
}

__attribute__((visibility("default")))
FILE *popen(const char *command, const char *mode)
{
    return routed_pipe("popen", command, mode);
}

__attribute__((visibility("default")))
FILE *popen64(const char *command, const char *mode)
{
    return routed_pipe("popen64", command, mode);
}

__attribute__((visibility("default")))
int pclose(FILE *stream)
{
    lock_pipes();
    struct child_pipe **entry = &children;
    while (*entry && (*entry)->stream != stream)
        entry = &(*entry)->next;
    struct child_pipe *child = *entry;
    if (child)
        *entry = child->next;
    unlock_pipes();
    if (!child) {
        int (*close_pipe)(FILE *) = dlsym(RTLD_NEXT, "pclose");
        if (!close_pipe) {
            errno = ENOSYS;
            return -1;
        }
        return close_pipe(stream);
    }

    int closed = fclose(stream);
    int error = errno;
    int status = reap(child->pid);
    free(child);
    if (closed != 0) {
        errno = error;
        return -1;
    }
    return status;
}
