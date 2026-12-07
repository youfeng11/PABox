/* Xvfb drops privileges before launching xkbcomp. Android has already put
 * both processes under the app's UID and GID. Accept only an operation that
 * would leave every credential unchanged. */
#include <asm-generic/errno.h>
#include <sys/types.h>

extern int getresuid(uid_t *real, uid_t *effective, uid_t *saved);
extern int getresgid(gid_t *real, gid_t *effective, gid_t *saved);
extern int *__errno_location(void);

__attribute__((visibility("default")))
int setuid(uid_t uid)
{
    uid_t real, effective, saved;
    if (getresuid(&real, &effective, &saved) == 0
            && uid == real && uid == effective && uid == saved)
        return 0;
    *__errno_location() = EPERM;
    return -1;
}

__attribute__((visibility("default")))
int setgid(gid_t gid)
{
    gid_t real, effective, saved;
    if (getresgid(&real, &effective, &saved) == 0
            && gid == real && gid == effective && gid == saved)
        return 0;
    *__errno_location() = EPERM;
    return -1;
}
