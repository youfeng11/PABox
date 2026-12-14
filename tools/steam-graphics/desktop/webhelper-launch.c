// Steam's CEF build chooses its own subprocess executable. Route only its
// GPU child to the Android entry point before tgcompat selects the GNU loader.
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static const char *gpu_host(const char *path, char *const argv[]) {
    const char *helper = getenv("TGCOMPAT_PROC_SELF_EXE");
    if (!helper || (strcmp(path, helper) && strcmp(path, "/proc/self/exe") &&
                    strcmp(path, "steamwebhelper"))) return NULL;
    for (int i = 1; argv[i]; ++i) {
        if (!strncmp(argv[i], "--type=", 7))
            return strcmp(argv[i], "--type=gpu-process") ? NULL : getenv("PABOX_WEB_HOST");
    }
    return NULL;
}

#define CHILD_EXEC(name, params, args) \
    int name params { \
        const char *host = gpu_host(path, argv); \
        if (host) path = host; \
        typeof(&name) next = dlsym(RTLD_NEXT, #name); \
        if (!next) { errno = ENOSYS; return -1; } \
        return next args; \
    }

CHILD_EXEC(execv, (const char *path, char *const argv[]), (path, argv))
CHILD_EXEC(execvp, (const char *path, char *const argv[]), (path, argv))
CHILD_EXEC(execve, (const char *path, char *const argv[], char *const env[]), (path, argv, env))
CHILD_EXEC(execvpe, (const char *path, char *const argv[], char *const env[]), (path, argv, env))
