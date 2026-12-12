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
extern void *fopen(const char *path, const char *mode);
extern int fclose(void *file);

static const char OPEN_URL[] =
        "_ZN12SteamWrapper7OpenURLERKNSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEE";
enum { FRIENDS_CONTEXT = 2, OPEN_WEB_PAGE = 30 };

typedef struct {
    OpenPage *methods;
    void *original;
} WorkshopFriends;

static void open_workshop(WorkshopFriends *friends, const char *url) {
    const char *request = getenv("PRIDROID_WORKSHOP_REQUEST");
    if (request && url && (!strcmp(url, "http://steamcommunity.com/workshop/browse?appid=233450"
                                       "&requiredtags%5B%5D=mod")
                          || !strcmp(url, "https://steamcommunity.com/workshop/browse?appid=233450"
                                          "&requiredtags%5B%5D=mod"))) {
        void *file = fopen(request, "w");
        if (file) {
            fclose(file);
            return;
        }
    }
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
