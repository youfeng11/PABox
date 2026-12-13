// The Jailhouse 1.02 Linux x86-64. Called only by the dedicated game translator.
#ifndef PABOX_AOT_H
#define PABOX_AOT_H
#include <stdint.h>

extern int pabox_active;
void pabox_neighbors(void);
void pabox_navigate(void);
#define DECLARE(name) extern const uint32_t pabox_##name[], pabox_##name##_end[]
DECLARE(material);
DECLARE(count);
DECLARE(object);
DECLARE(slot);
#undef DECLARE

// Report the first actual emission, not just a matching source executable.
void pabox_emitted(unsigned index, uintptr_t pc);
#if STEP == 3
#define PABOX_REPORT(index, pc) pabox_emitted(index, pc)
#else
#define PABOX_REPORT(index, pc) ((void)0)
#endif
#define PABOX_COPY(name) do { \
    for (const uint32_t* word = pabox_##name; (uintptr_t)word < (uintptr_t)pabox_##name##_end; ++word) { \
        EMIT(*word); \
    } \
} while (0)
#endif
