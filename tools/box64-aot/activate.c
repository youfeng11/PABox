#include <stdio.h>
#include <string.h>
#include "elfloader.h"
#include "pabox_aot.h"

int pabox_active;

void pabox_emitted(unsigned index, uintptr_t pc)
{
    static unsigned emitted;
    unsigned bit = 1u << index;
    if (!(__atomic_fetch_or(&emitted, bit, __ATOMIC_RELAXED) & bit))
        fprintf(stderr, "PABox AOT emitted %lx\n", (unsigned long)pc);
}

// The launcher supplies this translator only for a verified game overlay.
// Check the executable and the live call sites as one unit before translating.
// In particular, the last three navigation calls depend on the first one.
void pabox_init(elfheader_t* header)
{
    if (!header || GetElfDelta(header) || GetEntryPoint(NULL, header) != 0x6d2ba0)
        return;
    for (unsigned i = 0; i < 4; ++i) {
        uintptr_t pc = 0xc15f47 + 18 * i;
        int32_t displacement;
        if (!IsAddressInElfSpace(header, pc) || *(uint8_t*)pc != 0xe8)
            return;
        memcpy(&displacement, (void*)(pc + 1), 4);
        if (pc + 5 + displacement != 0xc14500)
            return;
    }
    if (!IsAddressInElfSpace(header, 0xda9185) || *(uint8_t*)0xda9185 != 0xe8)
        return;
    pabox_active = 1;
    fprintf(stderr, "PABox AOT active\n");
}
