#define _GNU_SOURCE
#include "../steam_futex.h"
#include <assert.h>
#include <stdio.h>
#include <unistd.h>

static struct robust_list_head *main_head;
static struct test_lock {
    uint32_t word;
    char padding[28];
    struct robust_list link;
} held, pending, unrelated;
static pthread_barrier_t ready;

static struct robust_list_head *query(void)
{
    struct robust_list_head *head = NULL;
    size_t size = 0;
    assert(!pabox_get_thread_locks((uintptr_t)&head, (uintptr_t)&size));
    assert(head && size == 24 && head->futex_offset == -32);
    return head;
}

static void *owner(void *data)
{
    (void)data;
    struct robust_list_head *head = query();
    assert(head != main_head && head->list.next == &head->list);
    assert(((struct robust_list **)head)[-1] == &head->list);
    uint32_t tid = (uint32_t)syscall(SYS_gettid);
    held.word = tid | FUTEX_WAITERS;
    pending.word = tid;
    head->list.next = &held.link;
    held.link.next = &unrelated.link;
    unrelated.link.next = &head->list;
    head->list_op_pending = &pending.link;
    assert(query() == head && head->list.next == &held.link);
    pthread_barrier_wait(&ready);
    usleep(50000);
    return NULL;
}

int main(void)
{
    unsetenv("PABOX_STEAM_FUTEX");
    assert(!pabox_steam_locks_enabled());
    setenv("PABOX_STEAM_FUTEX", "local", 1);
    assert(!pabox_steam_locks_enabled());
    setenv("PABOX_STEAM_FUTEX", "steam", 1);
    assert(pabox_steam_locks_enabled());
    assert(pabox_get_thread_locks(0, 0) == EFAULT);
    main_head = query();
    assert(pthread_barrier_init(&ready, NULL, 2) == 0);
    unrelated.word = (uint32_t)syscall(SYS_gettid);
    pthread_t thread;
    assert(!pthread_create(&thread, NULL, owner, NULL));
    pthread_barrier_wait(&ready);
    const struct timespec timeout = {.tv_sec = 2};
    uint32_t expected = __atomic_load_n(&held.word, __ATOMIC_ACQUIRE);
    if (!(expected & FUTEX_OWNER_DIED)) {
        long rc = syscall(SYS_futex, &held.word, FUTEX_WAIT, expected, &timeout, NULL, 0);
        assert(rc == 0 || errno == EAGAIN);
    }
    assert(!pthread_join(thread, NULL));
    assert(query() == main_head && main_head->list.next == &main_head->list);
    assert(held.word == (FUTEX_WAITERS | FUTEX_OWNER_DIED));
    assert(pending.word == FUTEX_OWNER_DIED);
    assert(unrelated.word == (uint32_t)syscall(SYS_gettid));
    assert(!pthread_barrier_destroy(&ready));
    puts("PASS: mode, ABI, thread isolation, owner exit, pending lock and futex wake");
}
