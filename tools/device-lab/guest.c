/* A synthetic ELF initialization test. No game executable, account library or game data. */
#ifdef CHECK_TLS
extern void uuid_unparse_lower(const unsigned char *, char *);
static __thread volatile int marker = 17;
static int initialized;

__attribute__((constructor)) static void initialize(void) {
    unsigned char zero[16] = {0};
    char text[37] = {0};
    uuid_unparse_lower(zero, text);
    if (marker == 17 && text[8] == '-' && text[35] == '0') {
        marker += 25;
        initialized = 1;
    }
}
int check_tls(void) { return initialized && marker == 42; }

#elif defined(CHECK_AUDIO)
extern const char *snd_asoundlib_version(void);
int check_audio(void) {
    const char *v = snd_asoundlib_version();
    return v && *v;
}
#else
extern int check_tls(void);
extern int check_audio(void);
extern long write(int fd, const void *bytes, unsigned long length);
extern void _exit(int code) __attribute__((noreturn));
#define MARK(x) write(1, x "\n", sizeof(x))
__attribute__((force_align_arg_pointer, noreturn)) void _start(void) {
    MARK("LAB_GUEST_ENTRY");
    if (!check_tls()) _exit(71);
    MARK("LAB_TLS_UUID_OK");
    if (!check_audio()) _exit(72);
    MARK("LAB_ASOUND_OK");
    _exit(0);
}
#endif
