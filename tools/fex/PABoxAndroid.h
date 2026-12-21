// SPDX-License-Identifier: MIT
#pragma once

#include <cerrno>
#include <cstdlib>
#include <cstring>
#include <limits.h>
#include <fcntl.h>
#include <signal.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

namespace PABoxAndroid {
inline bool IsGame() {
  static const bool Enabled = std::getenv("PABOX_GAME") != nullptr;
  return Enabled;
}

// Some Android app policies trap faccessat2 before glibc can fall back on
// ENOSYS. Even glibc faccessat(..., 0) can take that path. Keep permission
// decisions in the kernel, including SELinux and noexec mount checks.
inline long AccessAt(int Dir, const char* Path, int Mode, int Flags) {
  if (Flags == 0) {
    return ::syscall(SYS_faccessat, Dir, Path, Mode);
  }
  if (!IsGame()) {
    return ::syscall(SYS_faccessat2, Dir, Path, Mode, Flags);
  }
  if ((Mode & ~(R_OK | W_OK | X_OK)) || (Flags & ~(AT_EACCESS | AT_SYMLINK_NOFOLLOW | AT_EMPTY_PATH))) {
    errno = EINVAL;
    return -1;
  }
  if ((Flags & AT_EACCESS) && (getuid() != geteuid() || getgid() != getegid())) {
    errno = ENOSYS;
    return -1;
  }
  if (Flags & (AT_SYMLINK_NOFOLLOW | AT_EMPTY_PATH)) {
    struct stat Info {};
    if (fstatat(Dir, Path, &Info, Flags & ~AT_EACCESS) < 0) {
      return -1;
    }
    if (Mode == F_OK) {
      return 0;
    }
    // Legacy faccessat would follow a link or reject an empty pathname.
    if (S_ISLNK(Info.st_mode) || ((Flags & AT_EMPTY_PATH) && (!Path || !*Path))) {
      errno = ENOSYS;
      return -1;
    }
  }
  return ::syscall(SYS_faccessat, Dir, Path, Mode);
}

// PABox creates a private overlay with real directories and regular files.
// Walk relative to directory descriptors without following links or "..".
// Guest requests for openat2 itself are handled separately.
inline int OpenOverlay(int Dir, const char* Path, int Flags, mode_t Mode) {
  if (Dir == AT_FDCWD) {
    return openat(Dir, Path, Flags, Mode); // FEX thunk path, not a RootFS lookup.
  }
  char Relative[PATH_MAX];
  const auto Size = strnlen(Path, sizeof(Relative));
  if (Size == sizeof(Relative)) {
    errno = ENAMETOOLONG;
    return -1;
  }
  memcpy(Relative, Path, Size + 1);
  int Parent = Dir;
  int Result = -1;
  char* Part = Relative;
  for (;;) {
    char* Slash = strchr(Part, '/');
    if (Slash) {
      *Slash = '\0';
    }
    if (strcmp(Part, "..") == 0) {
      errno = ENOENT;
      break;
    }
    if (!Slash) {
      Result = openat(Parent, *Part ? Part : ".", Flags | O_NOFOLLOW, Mode);
      break;
    }
    if (*Part) {
      const int Next = openat(Parent, Part, O_PATH | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
      if (Next < 0) {
        break;
      }
      if (Parent != Dir) {
        close(Parent);
      }
      Parent = Next;
    }
    Part = Slash + 1;
  }
  if (Parent != Dir) {
    const int Saved = errno;
    close(Parent);
    errno = Saved;
  }
  return Result;
}

// The bridge enters glibc without exec. The inherited Android debuggerd
// handler expects Bionic TLS. Detach only its shared dispositions, before
// FEX saves the old actions. Do not replace custom or ignored signals.
inline void PrepareWorkerSignals() {
  if (!IsGame() || !std::getenv("PRIDROID_WORKER_BRIDGE")) {
    return;
  }
  struct sigaction Fatal {};
  if (sigaction(SIGSEGV, nullptr, &Fatal) || !(Fatal.sa_flags & SA_SIGINFO) ||
      Fatal.sa_handler == SIG_DFL || Fatal.sa_handler == SIG_IGN) {
    return;
  }
  constexpr int Signals[] = {SIGSYS, SIGTRAP, SIGFPE};
  struct sigaction Default {};
  Default.sa_handler = SIG_DFL;
  sigemptyset(&Default.sa_mask);
  for (int Signal : Signals) {
    struct sigaction Current {};
    if (!sigaction(Signal, nullptr, &Current) && (Current.sa_flags & SA_SIGINFO) &&
        Current.sa_sigaction == Fatal.sa_sigaction) {
      sigaction(Signal, &Default, nullptr);
    }
  }
}
} // namespace PABoxAndroid
