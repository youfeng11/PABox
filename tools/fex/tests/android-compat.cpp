// Regression tests for the Android FEX worker. Run in an empty directory.
#include "../PABoxAndroid.h"
#include <cassert>
#include <cstdio>

static void inherited(int, siginfo_t*, void*) {}
static void custom(int, siginfo_t*, void*) {}

static struct sigaction action(int sig) {
  struct sigaction result {};
  assert(!sigaction(sig, nullptr, &result));
  return result;
}

static void signals() {
  struct sigaction shared {};
  shared.sa_flags = SA_SIGINFO;
  shared.sa_sigaction = inherited;
  sigemptyset(&shared.sa_mask);
  assert(!sigaction(SIGSEGV, &shared, nullptr));
  assert(!sigaction(SIGSYS, &shared, nullptr));
  shared.sa_sigaction = custom;
  assert(!sigaction(SIGFPE, &shared, nullptr));
  assert(signal(SIGTRAP, SIG_IGN) != SIG_ERR);
  assert(!unsetenv("PRIDROID_WORKER_BRIDGE"));
  PABoxAndroid::PrepareWorkerSignals();
  assert(action(SIGSYS).sa_sigaction == inherited);
  assert(!setenv("PRIDROID_WORKER_BRIDGE", "1", 1));
  PABoxAndroid::PrepareWorkerSignals();
  assert(action(SIGSYS).sa_handler == SIG_DFL);
  assert(action(SIGSEGV).sa_sigaction == inherited);
  assert(action(SIGFPE).sa_sigaction == custom);
  assert(action(SIGTRAP).sa_handler == SIG_IGN);
}

int main() {
  using namespace PABoxAndroid;
  assert(!setenv("PABOX_GAME", "1", 1));
  signals();
  assert(!mkdir("overlay", 0700));
  const int root = open("overlay", O_DIRECTORY | O_RDONLY);
  assert(root >= 0 && !mkdirat(root, "etc", 0700));
  const int file = openat(root, "etc/plain", O_CREAT | O_EXCL | O_RDWR, 0600);
  assert(file >= 0);
  assert(!symlinkat("missing", root, "dangling"));
  assert(!symlinkat("etc", root, "link"));
  assert(!AccessAt(root, "etc/plain", F_OK, 0));
  assert(!AccessAt(root, "etc/plain", R_OK, AT_EACCESS));
  assert(!AccessAt(file, "", F_OK, AT_EMPTY_PATH));
  assert(!AccessAt(root, "dangling", F_OK, AT_SYMLINK_NOFOLLOW));
  assert(AccessAt(root, "dangling", F_OK, 0) == -1 && errno == ENOENT);
  assert(AccessAt(root, "dangling", R_OK, AT_SYMLINK_NOFOLLOW) == -1 && errno == ENOSYS);
  assert(AccessAt(root, "etc/plain", X_OK, 0) == -1 && errno == EACCES);
  assert(AccessAt(root, "etc/plain", F_OK, 0x8000) == -1 && errno == EINVAL);
  const int found = OpenOverlay(root, "etc/plain", O_RDONLY, 0);
  assert(found >= 0);
  assert(OpenOverlay(root, "link/plain", O_RDONLY, 0) == -1);
  assert(OpenOverlay(root, "../overlay/etc/plain", O_RDONLY, 0) == -1);
  assert(!close(found) && !close(file) && !close(root));
  puts("Android worker signals, permissions and overlay checks passed");
}
