#ifndef PABOX_STEAM_FUTEX_H
#define PABOX_STEAM_FUTEX_H

#include <assert.h>
#include <errno.h>
#include <linux/futex.h>
#include <pthread.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/syscall.h>
#include <unistd.h>

// The Android worker has no kernel-registered glibc robust list. Steam's
// x86-64 mutexes maintain a doubly linked NPTL list themselves. In particular
// the sentinel needs a prev word directly BEFORE the Linux ABI head.
typedef struct {
    struct robust_list *prev;
    struct robust_list_head head;
} pabox_thread_locks;
static_assert(sizeof(struct robust_list_head) == 24, "Expected Linux 64-bit robust list");
static_assert(offsetof(pabox_thread_locks, head) == 8, "Expected NPTL prev word");

static pthread_once_t pabox_locks_once = PTHREAD_ONCE_INIT;
static pthread_key_t pabox_locks_key;
static int pabox_locks_error;

static void pabox_release_lock(struct robust_list *link, uint32_t tid, int pending)
{
    // Steam uses ordinary, process-shared futexes. Never handle tagged PI entries.
    if (!link || ((uintptr_t)link & 1)) return;
    uint32_t *word = (uint32_t *)((char *)link - 32);
    uint32_t before = __atomic_load_n(word, __ATOMIC_RELAXED);
    do {
        if (pending && !before) break;
        if ((before & FUTEX_TID_MASK) != tid) return;
    } while (!__atomic_compare_exchange_n(word, &before, (before & FUTEX_WAITERS) | FUTEX_OWNER_DIED,
                                           0, __ATOMIC_RELEASE, __ATOMIC_RELAXED));
    if ((before & FUTEX_WAITERS) || !before)
        syscall(SYS_futex, word, FUTEX_WAKE, 1, NULL, NULL, 0);
}

// Covers orderly pthread exit, not SIGKILL or a process dying abruptly.
static void pabox_locks_exit(void *data)
{
    pabox_thread_locks *locks = (pabox_thread_locks *)data;
    struct robust_list_head *head = &locks->head;
    struct robust_list *entry = head->list.next;
    struct robust_list *pending = head->list_op_pending;
    if (entry != &head->list || pending) {
        uint32_t tid = (uint32_t)syscall(SYS_gettid);
        for (int n = 0; entry && entry != &head->list && n < ROBUST_LIST_LIMIT; ++n) {
            if ((uintptr_t)entry & 1) break;
            struct robust_list *next = entry->next;
            if (entry != pending) pabox_release_lock(entry, tid, 0);
            entry = next;
        }
        if (pending != &head->list) pabox_release_lock(pending, tid, 1);
    }
    free(locks);
}

static void pabox_locks_init(void)
{
    pabox_locks_error = pthread_key_create(&pabox_locks_key, pabox_locks_exit);
}

static int pabox_steam_locks_enabled(void)
{
    const char *mode = getenv("PABOX_STEAM_FUTEX");
    return mode && strcmp(mode, "steam") == 0;
}

// Only get_robust_list(0, ...) in the Steam game process uses this ABI.
// The native Steam client and other threads' kernel lists are untouched.
static int pabox_get_thread_locks(uintptr_t pointer, uintptr_t length)
{
    if (!pointer || !length) return EFAULT;
    pthread_once(&pabox_locks_once, pabox_locks_init);
    if (pabox_locks_error) return pabox_locks_error;
    pabox_thread_locks *locks = (pabox_thread_locks *)pthread_getspecific(pabox_locks_key);
    if (!locks) {
        locks = (pabox_thread_locks *)calloc(1, sizeof(*locks));
        if (!locks) return ENOMEM;
        locks->prev = locks->head.list.next = &locks->head.list;
        locks->head.futex_offset = -32;
        int error = pthread_setspecific(pabox_locks_key, locks);
        if (error) {
            free(locks);
            return error;
        }
    }
    *(struct robust_list_head **)pointer = &locks->head;
    *(size_t *)length = sizeof(locks->head);
    return 0;
}
#endif
