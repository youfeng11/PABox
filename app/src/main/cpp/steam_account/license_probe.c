/* Read-only query against the real Steam client. No game or game patches are loaded. */
typedef unsigned long long SteamId;
typedef unsigned long Address;
extern void *dlopen(const char *, int);
extern void *dlsym(void *, const char *);
extern _Noreturn void __libc_start_main(int (*)(int, char **, char **), int, char **,
                                      void *, void *, void *, void *);

enum { OWNED = 0, NOT_OWNED = 10, NOT_READY = 11, UNSUPPORTED = 12, OWNED_OFFLINE = 13, APP_ID = 233450 };
typedef void *(*Factory)(const char *, int *);
typedef int (*CreatePipe)(void *);
typedef _Bool (*ReleasePipe)(void *, int);
typedef int (*ConnectUser)(void *, int);
typedef void (*ReleaseUser)(void *, int, int);
typedef void *(*UserInterface)(void *, int, int, const char *);
typedef _Bool (*LoggedOn)(void *);
typedef SteamId (*GetUserId)(void *);
typedef _Bool (*SubscribedApp)(void *, unsigned int);

static void *method(void *object, unsigned int slot) {
    return object && *(void ***)object ? (*(void ***)object)[slot] : (void *)0;
}

static int probe_main(int argc, char **argv, char **env) {
    (void)env;
    if (argc != 2) return UNSUPPORTED;
    void *library = dlopen(argv[1], 2);
    if (!library) return UNSUPPORTED;
    Factory factory = (Factory)dlsym(library, "CreateInterface");
    if (!factory) return UNSUPPORTED;
    int error = 0;
    void *client = factory("SteamClient017", &error);
    CreatePipe create = (CreatePipe)method(client, 0);
    ReleasePipe release_pipe = (ReleasePipe)method(client, 1);
    ConnectUser connect_user = (ConnectUser)method(client, 2);
    ReleaseUser release_user = (ReleaseUser)method(client, 4);
    UserInterface get_user = (UserInterface)method(client, 5);
    UserInterface get_apps = (UserInterface)method(client, 15);
    if (!create || !release_pipe || !connect_user || !release_user || !get_user || !get_apps) return UNSUPPORTED;
    int pipe = create(client);
    if (!pipe) return NOT_READY;
    int user = connect_user(client, pipe);
    int result = NOT_READY;
    if (user) {
        void *steam_user = get_user(client, user, pipe, "SteamUser019");
        void *apps = get_apps(client, user, pipe, "STEAMAPPS_INTERFACE_VERSION008");
        LoggedOn logged_on = (LoggedOn)method(steam_user, 1);
        GetUserId user_id = (GetUserId)method(steam_user, 2);
        SubscribedApp subscribed = (SubscribedApp)method(apps, 6);
        if (user_id && subscribed && logged_on) {
            SteamId before = user_id(steam_user);
            if (before) {
                _Bool owned = subscribed(apps, APP_ID);
                _Bool online = logged_on(steam_user);
                /* Do not accept a result from an account which changed during the query. */
                SteamId after = user_id(steam_user);
                if (after == before) result = !owned ? NOT_OWNED : (online ? OWNED : OWNED_OFFLINE);
            }
        }
        release_user(client, pipe, user);
    }
    release_pipe(client, pipe);
    return result;
}

__attribute__((noreturn, visibility("hidden")))
void probe_start(Address *stack) {
    __libc_start_main(probe_main, (int)stack[0], (char **)(stack + 1),
                      (void *)0, (void *)0, (void *)0, stack);
}
__asm__(".text\n.global _start\n.type _start,%function\n_start:\nmov x0, sp\nbl probe_start\n");
