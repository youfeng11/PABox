// Only preloaded in the PABox ARM64 Steam session. No hooks in the game or Android process.
#define _GNU_SOURCE
#include "../../box64-aot/steam_futex.h"

__attribute__((constructor))
static void steam_environment(void) {
    // The executable has already been relocated. Don't pass GNU libraries to Android tools.
    unsetenv("LD_PRELOAD");
}

int pabox_steam_thread_locks(uintptr_t head, uintptr_t length) {
    return pabox_steam_locks_enabled() ? pabox_get_thread_locks(head, length) : ENOSYS;
}

// The same-UID peer lookup and WebHelper GPU child are Android executables.
// The regular renderer, broker and other Linux children keep the Husk path policy.
const char *pabox_android_host(const char *path, const char *const *args) {
    const char *peer = getenv("PRIDROID_STEAM_LSOF");
    if (peer && !strcmp(path, peer) && args[0] && !strcmp(args[0], peer)) {
        const char *file = strrchr(peer, '/');
        if (file && !strcmp(file, "/libpridroid_steam_lsof.so")) return peer;
    }
    const char *helper = getenv("TGCOMPAT_PROC_SELF_EXE");
    if (!helper || !args[0] || !strstr(helper, "/steamrtarm64/steamwebhelper")) return NULL;
    const char *name = strrchr(path, '/');
    if (strcmp(path, "/proc/self/exe") && strcmp(name ? name + 1 : path, "steamwebhelper")) return NULL;
    for (int i = 1; args[i]; ++i) {
        if (strncmp(args[i], "--type=", 7)) continue;
        if (strcmp(args[i], "--type=gpu-process")) return NULL;
        const char *host = getenv("PABOX_WEB_HOST");
        const char *base = host ? strrchr(host, '/') : NULL;
        return base && !strcmp(base, "/libpabox_web_host.so") ? host : NULL;
    }
    return NULL;
}
