#define _GNU_SOURCE
#include <arpa/inet.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

static long parse_number(const char *value, long maximum)
{
    char *end;
    if (value[0] < '0' || value[0] > '9')
        return -1;
    errno = 0;
    long number = strtol(value, &end, 10);
    return errno == 0 && *end == '\0' && number <= maximum ? number : -1;
}

static long requested_port(int argc, char **argv)
{
    static const char prefix[] = "TCP@127.0.0.1:";
    for (int i = 1; i < argc; ++i) {
        const char *argument = argv[i];
        if (strncmp(argument, "-i", 2) == 0)
            argument = argument[2] == '\0' && i + 1 < argc ? argv[++i] : argument + 2;
        else
            continue;
        if (strncmp(argument, prefix, sizeof(prefix) - 1) == 0)
            return parse_number(argument + sizeof(prefix) - 1, UINT16_MAX);
    }
    return -1;
}

static long process_parent(int process)
{
    int fd = openat(process, "status", O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0)
        return -1;
    FILE *status = fdopen(fd, "r");
    if (!status) {
        close(fd);
        return -1;
    }
    char *line = NULL;
    size_t capacity = 0;
    long parent = -1;
    while (getline(&line, &capacity, status) >= 0) {
        if (sscanf(line, "PPid: %ld", &parent) == 1)
            break;
    }
    free(line);
    fclose(status);
    return parent;
}

static int loopback_port(const struct sockaddr_storage *endpoint, socklen_t length)
{
    if (endpoint->ss_family == AF_INET && length == sizeof(struct sockaddr_in)) {
        const struct sockaddr_in *address = (const struct sockaddr_in *)endpoint;
        if (address->sin_addr.s_addr == htonl(INADDR_LOOPBACK))
            return ntohs(address->sin_port);
    }
    if (endpoint->ss_family == AF_INET6 && length == sizeof(struct sockaddr_in6)) {
        const struct sockaddr_in6 *address = (const struct sockaddr_in6 *)endpoint;
        static const unsigned char v4_loopback[16] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 255, 255, 127, 0, 0, 1};
        if (memcmp(address->sin6_addr.s6_addr, v4_loopback, sizeof(v4_loopback)) == 0)
            return ntohs(address->sin6_port);
    }
    return -1;
}

static int socket_peer(int socket, int source_port)
{
    struct sockaddr_storage endpoint;
    socklen_t length = sizeof(endpoint);
    if (getsockname(socket, (struct sockaddr *)&endpoint, &length) != 0
            || loopback_port(&endpoint, length) != source_port)
        return -1;
    int protocol;
    length = sizeof(protocol);
    if (getsockopt(socket, SOL_SOCKET, SO_PROTOCOL, &protocol, &length) != 0
            || protocol != IPPROTO_TCP)
        return -1;
    length = sizeof(endpoint);
    if (getpeername(socket, (struct sockaddr *)&endpoint, &length) != 0)
        return -1;
    return loopback_port(&endpoint, length);
}

static bool report_process(int process, long pid, uid_t uid, int source_port)
{
    int process_fd = syscall(__NR_pidfd_open, pid, 0);
    if (process_fd < 0)
        return false;
    int descriptor_fd = openat(process, "fd", O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW);
    DIR *descriptors = descriptor_fd >= 0 ? fdopendir(descriptor_fd) : NULL;
    if (!descriptors) {
        if (descriptor_fd >= 0)
            close(descriptor_fd);
        close(process_fd);
        return false;
    }
    struct dirent *entry;
    bool found = false;
    while ((entry = readdir(descriptors)) != NULL) {
        long target = parse_number(entry->d_name, INT_MAX);
        if (target < 0)
            continue;
        char link[32];
        ssize_t size = readlinkat(descriptor_fd, entry->d_name, link, sizeof(link));
        if (size < 8 || memcmp(link, "socket:[", 8) != 0)
            continue;
        int socket = syscall(__NR_pidfd_getfd, process_fd, target, 0);
        if (socket < 0)
            continue;
        int peer_port = socket_peer(socket, source_port);
        close(socket);
        if (peer_port > 0) {
            long parent = process_parent(process);
            if (parent >= 0) {
                printf("p%ld\nR%ld\nu%lu\nf%ld\nn127.0.0.1:%d->127.0.0.1:%d\n",
                        pid, parent, (unsigned long)uid, target, source_port, peer_port);
                found = true;
                break;
            }
        }
    }
    closedir(descriptors);
    close(process_fd);
    return found;
}

int main(int argc, char **argv)
{
    long port = requested_port(argc, argv);
    if (port <= 0)
        return 1;
    DIR *proc = opendir("/proc");
    if (!proc)
        return 1;
    uid_t uid = geteuid();
    bool found = false;
    struct dirent *entry;
    while ((entry = readdir(proc)) != NULL) {
        long pid = parse_number(entry->d_name, INT_MAX);
        if (pid <= 0 || pid == getpid())
            continue;
        int process = openat(dirfd(proc), entry->d_name,
                O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW);
        if (process < 0)
            continue;
        struct stat owner;
        if (fstat(process, &owner) == 0 && owner.st_uid == uid
                && report_process(process, pid, uid, (int)port))
            found = true;
        close(process);
    }
    closedir(proc);
    return found ? 0 : 1;
}
