#ifndef PABOX_LOADER_PATH_H
#define PABOX_LOADER_PATH_H

#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

/* Keep the normal libc path for ordinary file names. Directory checks in
 * realpath can fault in the Android-hosted GNU runtime, e.g. $ORIGIN/../lib64.
 * Let the kernel traverse the original components, including symlinks, first. */
static inline int pabox_directory_path(const char *path)
{
    if (!path || !*path) return 0;
    for (const char *p = path; *p;) {
        const char *slash = strchr(p, '/');
        size_t len = slash ? (size_t)(slash - p) : strlen(p);
        if ((len == 2 && p[0] == '.' && p[1] == '.') ||
            (len == 1 && p[0] == '.') || (slash && !slash[1]))
            return 1;
        if (!slash) break;
        p = slash + 1;
    }
    return 0;
}

/* Like the caller's realpath(path, buf), buf holds PATH_MAX bytes. Never
 * manufacture a path by erasing "dir/..": dir may be a symlink or a file. */
static inline char *pabox_fd_path(const char *path, char *buf)
{
    int fd = open(path, O_PATH | O_CLOEXEC);
    if (fd == -1) return NULL;
    char link[64];
    snprintf(link, sizeof(link), "/proc/self/fd/%d", fd);
    ssize_t len = readlink(link, buf, PATH_MAX);
    int error = errno;
    if (len >= PATH_MAX) {
        error = ENAMETOOLONG;
    } else if (len == 0 || (len > 0 && buf[0] != '/')) {
        error = ENOENT;
    } else if (len > 0) {
        buf[len] = '\0';
        struct stat opened, named;
        if (fstat(fd, &opened) || stat(buf, &named)) {
            error = errno;
        } else if (opened.st_dev != named.st_dev || opened.st_ino != named.st_ino) {
            error = ENOENT;
        } else {
            close(fd);
            return buf;
        }
    }
    close(fd);
    errno = error;
    return NULL;
}

static inline char *pabox_loader_path(const char *path, char *buf)
{
    if (pabox_directory_path(path))
        return pabox_fd_path(path, buf);
    return realpath(path, buf);
}

#endif
