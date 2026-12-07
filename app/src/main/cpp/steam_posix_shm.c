/* Linux Steam needs POSIX shared memory on Android, which has no /dev/shm.
 *
 * Built for the GNU/Linux guest, not linked against Android's Bionic libc.
 * The launcher supplies an application-private directory shared by Steam
 * and its web helper. Ordinary GNU/Linux behavior is used without it.
 */
#include <asm/fcntl.h>
#include <asm-generic/errno.h>
#include <stddef.h>

extern int open(const char *path, int flags, ...);
extern int openat(int dirfd, const char *path, int flags, ...);
extern int unlinkat(int dirfd, const char *path, int flags);
extern int close(int fd);
extern char *getenv(const char *name);
extern int *__errno_location(void);
extern void *dlsym(void *handle, const char *name);

#define NEXT_SYMBOL ((void *)-1)
#define SHM_DIRECTORY_ENV "PRIDROID_STEAM_SHM_DIR"

static const char *object_name(const char *name) {
    if (name) {
        while (*name == '/') ++name;
        /* POSIX names are a single path component. */
        if (*name && !(name[0] == '.' &&
                       (!name[1] || (name[1] == '.' && !name[2])))) {
            const char *character = name;
            while (*character && *character != '/') ++character;
            if (!*character) return name;
        }
    }
    *__errno_location() = EINVAL;
    return NULL;
}

static int open_directory(const char *directory) {
    if (directory[0] != '/') {
        *__errno_location() = EINVAL;
        return -1;
    }
    return open(directory, O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW);
}

static int close_directory(int directory, int result) {
    int saved_error = *__errno_location();
    close(directory);
    *__errno_location() = saved_error;
    return result;
}

__attribute__((visibility("default")))
int shm_open(const char *name, int flags, unsigned int mode) {
    const char *directory = getenv(SHM_DIRECTORY_ENV);
    if (!directory || !*directory) {
        int (*original)(const char *, int, unsigned int) = dlsym(NEXT_SYMBOL, "shm_open");
        if (original) return original(name, flags, mode);
        *__errno_location() = ENOSYS;
        return -1;
    }

    name = object_name(name);
    if (!name) return -1;
    int dirfd = open_directory(directory);
    if (dirfd < 0) return -1;
    int result = openat(dirfd, name, flags | O_NOFOLLOW | O_CLOEXEC | O_NONBLOCK, mode);
    return close_directory(dirfd, result);
}

__attribute__((visibility("default")))
int shm_unlink(const char *name) {
    const char *directory = getenv(SHM_DIRECTORY_ENV);
    if (!directory || !*directory) {
        int (*original)(const char *) = dlsym(NEXT_SYMBOL, "shm_unlink");
        if (original) return original(name);
        *__errno_location() = ENOSYS;
        return -1;
    }

    name = object_name(name);
    if (!name) return -1;
    int dirfd = open_directory(directory);
    if (dirfd < 0) return -1;
    return close_directory(dirfd, unlinkat(dirfd, name, 0));
}
