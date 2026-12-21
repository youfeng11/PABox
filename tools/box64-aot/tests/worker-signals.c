#define _GNU_SOURCE
#include <assert.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include "../android_compat.h"

static void inherited(int sig, siginfo_t *info, void *context) {}
static void custom(int sig, siginfo_t *info, void *context) {}

static struct sigaction get_action(int sig)
{
    struct sigaction action;
    assert(!sigaction(sig, NULL, &action));
    return action;
}

int main(void)
{
    struct sigaction action = { .sa_flags = SA_SIGINFO, .sa_sigaction = inherited };
    sigemptyset(&action.sa_mask);
    assert(!sigaction(SIGSEGV, &action, NULL));
    assert(!sigaction(SIGSYS, &action, NULL));
    action.sa_sigaction = custom;
    assert(!sigaction(SIGFPE, &action, NULL));
    assert(signal(SIGTRAP, SIG_IGN) != SIG_ERR);

    assert(!unsetenv("PRIDROID_WORKER_BRIDGE"));
    pabox_prepare_worker_signals();
    assert(get_action(SIGSYS).sa_sigaction == inherited);
    assert(!setenv("PRIDROID_WORKER_BRIDGE", "1", 1));
    pabox_prepare_worker_signals();
    assert(get_action(SIGSYS).sa_handler == SIG_DFL);
    assert(get_action(SIGSEGV).sa_sigaction == inherited);
    assert(get_action(SIGFPE).sa_sigaction == custom);
    assert(get_action(SIGTRAP).sa_handler == SIG_IGN);
    puts("Worker signal inheritance checks passed");
    return 0;
}
