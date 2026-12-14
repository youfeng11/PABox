/* Guest-side Steam API bridge for Prison Architect's Workshop links. */
#include <stddef.h>

typedef void **(*ContextInit)(void *);
typedef void (*OpenPage)(void *, const char *);

typedef struct {
    const char *file;
    void *base;
    const char *symbol;
    void *address;
} SymbolInfo;

extern void *dlsym(void *handle, const char *symbol);
extern int dladdr(const void *address, SymbolInfo *info);
extern const char *getenv(const char *name);
extern int strcmp(const char *left, const char *right);
extern int strncmp(const char *, const char *, size_t);
extern size_t strlen(const char *);
extern void *memcpy(void *, const void *, size_t);
extern int mkstemp(char *);
extern long write(int, const void *, size_t);
extern int close(int);
extern int rename(const char *, const char *);
extern int unlink(const char *);

static const char OPEN_URL[] =
        "_ZN12SteamWrapper7OpenURLERKNSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEE";
enum { FRIENDS_CONTEXT = 2, OPEN_WEB_PAGE = 30 };

typedef struct {
    OpenPage *methods;
    void *original;
} WorkshopFriends;

static int starts_with(const char *value, const char *prefix) {
    return strncmp(value, prefix, strlen(prefix)) == 0;
}

static int workshop_url(const char *url) {
    if (starts_with(url, "http://")) url += 7;
    else if (starts_with(url, "https://")) url += 8;
    else return 0;
    if (!starts_with(url, "steamcommunity.com/")) return 0;
    url += sizeof("steamcommunity.com") - 1;
    return starts_with(url, "/workshop/browse?") || starts_with(url, "/workshop/browse/?") ||
           starts_with(url, "/sharedfiles/browse?") || starts_with(url, "/sharedfiles/browse/?") ||
           starts_with(url, "/sharedfiles/filedetails/?") || starts_with(url, "/sharedfiles/filedetails?") ||
           starts_with(url, "/workshop/filedetails/?") || starts_with(url, "/workshop/filedetails?") ||
           starts_with(url, "/app/233450/workshop/") || !strcmp(url, "/app/233450/workshop");
}

// Publish the entire URL at once. The desktop polls from a different process.
static int publish(const char *request, const char *url) {
    char temporary[4096];
    const size_t length = strlen(url), path_length = strlen(request);
    static const char suffix[] = ".XXXXXX";
    if (length > 2048 || path_length + sizeof(suffix) > sizeof(temporary)) return 0;
    memcpy(temporary, request, path_length);
    memcpy(temporary + path_length, suffix, sizeof(suffix));
    int fd = mkstemp(temporary);
    if (fd < 0) return 0;
    long written = write(fd, url, length);
    if (!close(fd) && written == (long)length && !rename(temporary, request)) return 1;
    unlink(temporary);
    return 0;
}

static void open_workshop(WorkshopFriends *friends, const char *url) {
    const char *request = getenv("PRIDROID_WORKSHOP_REQUEST");
    if (request && url && workshop_url(url) && publish(request, url)) return;
    if (!friends || !friends->original) return;
    OpenPage *methods = *(OpenPage **) friends->original;
    if (methods && methods[OPEN_WEB_PAGE]) methods[OPEN_WEB_PAGE](friends->original, url);
}

/* An unavailable context has no interfaces; existing callers can test each slot. */
static void *empty_context[64];

static OpenPage workshop_methods[OPEN_WEB_PAGE + 1] = {
    [OPEN_WEB_PAGE] = (OpenPage) open_workshop,
};

__attribute__((visibility("default")))
void **SteamInternal_ContextInit(void *state) {
    ContextInit upstream = (ContextInit) dlsym((void *) -1, "SteamInternal_ContextInit");
    if (!upstream) return empty_context;
    void **context = upstream(state);
    if (!context) return empty_context;

    SymbolInfo caller;
    if (!dladdr(__builtin_return_address(0), &caller) || !caller.symbol
            || strcmp(caller.symbol, OPEN_URL) || !context[FRIENDS_CONTEXT]) {
        return context;
    }

    // OpenURL only uses the third context pointer, and only for ActivateGameOverlayToWebPage.
    static _Thread_local WorkshopFriends friends;
    static _Thread_local void *workshop_context[FRIENDS_CONTEXT + 1];
    friends.methods = workshop_methods;
    friends.original = context[FRIENDS_CONTEXT];
    workshop_context[0] = context[0];
    workshop_context[1] = context[1];
    workshop_context[FRIENDS_CONTEXT] = &friends;
    return workshop_context;
}
