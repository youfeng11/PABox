/* Run as an unprivileged process on Linux or Android. Build without -DNDEBUG. */
#define _GNU_SOURCE
#include <assert.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include "loader_path.h"

static void expect_path(const char *path, const char *expected)
{
    char actual[PATH_MAX], reference[PATH_MAX];
    assert(realpath(expected, reference));
    assert(pabox_loader_path(path, actual) == actual);
    assert(!strcmp(reference, actual));
}

static void expect_error(const char *path, int error)
{
    char buf[PATH_MAX];
    errno = 0;
    assert(!pabox_loader_path(path, buf));
    assert(errno == error);
}

int main(void)
{
    char dir[] = "./pabox-path-XXXXXX";
    const char *lib = "Prison Architect/lib64/libsndio.so.6.1";
    assert(mkdtemp(dir) && chdir(dir) == 0);
    assert(mkdir("Prison Architect", 0700) == 0);
    assert(mkdir("Prison Architect/lib64", 0700) == 0);
    assert(mkdir("Prison Architect/sub", 0700) == 0);
    int fd = open(lib, O_CREAT | O_WRONLY | O_EXCL, 0600);
    assert(fd >= 0 && close(fd) == 0);
    assert(symlink("Prison Architect/sub", "alias") == 0);
    assert(symlink("loop", "loop") == 0);
    assert(!pabox_directory_path(lib));
    assert(!pabox_directory_path("a/b..c/..git/a.b"));
    assert(pabox_directory_path("lib64/../lib64/file"));
    assert(pabox_directory_path("a/./b"));
    assert(pabox_directory_path("d/"));
    assert(pabox_directory_path(".."));
    expect_path(lib, lib);
    expect_path("Prison Architect/lib64/../lib64/libsndio.so.6.1", lib);
    expect_path("Prison Architect/./lib64//libsndio.so.6.1", lib);
    expect_path("alias/../lib64/libsndio.so.6.1", lib);
    expect_path("Prison Architect/sub/../", "Prison Architect");
    expect_path("alias/../../", ".");
    expect_path("/../", "/");
    char absolute[PATH_MAX];
    assert(getcwd(absolute, sizeof(absolute)));
    const char *suffix = "/alias/../lib64/libsndio.so.6.1";
    assert(strlen(absolute) + strlen(suffix) < sizeof(absolute));
    strcat(absolute, suffix);
    expect_path(absolute, lib);
    expect_error("missing/../Prison Architect", ENOENT);
    expect_error("Prison Architect/lib64/libsndio.so.6.1/..", ENOTDIR);
    expect_error("Prison Architect/lib64/libsndio.so.6.1/", ENOTDIR);
    expect_error("loop/../lib64", ELOOP);
    char long_path[PATH_MAX + 10];
    memset(long_path, 'a', sizeof long_path);
    strcpy(long_path + PATH_MAX, "/..");
    expect_error(long_path, ENAMETOOLONG);
    int check_fd = open(".", O_PATH);
    assert(check_fd >= 0 && close(check_fd) == 0);
    for (int n = 0; n < 256; n++) {
        expect_path("alias/../lib64/libsndio.so.6.1", lib);
        expect_error("missing/../alias", ENOENT);
    }
    fd = open(".", O_PATH);
    assert(fd == check_fd && close(fd) == 0);
    assert(!unlink("loop") && !unlink("alias") && !unlink(lib));
    assert(!rmdir("Prison Architect/sub") && !rmdir("Prison Architect/lib64"));
    assert(!rmdir("Prison Architect") && !chdir("..") && !rmdir(dir));
    printf("PASS: loader path resolution, no FD leaks, page size %ld\n", sysconf(_SC_PAGESIZE));
    return 0;
}
