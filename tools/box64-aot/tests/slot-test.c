#define _GNU_SOURCE
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>
extern const unsigned char pabox_slot[], pabox_slot_end[];
typedef struct {
    uint64_t wide, index, changed;
} Result;
extern void slot_test_entry(void *, void *, uint64_t, Result *);
static uint64_t seed = 0x123456789abcdef0ULL;
static uint64_t rng(void) {
    seed ^= seed << 13;
    seed ^= seed >> 7;
    seed ^= seed << 17;
    return seed;
}
int main(void) {
    size_t page = (size_t)sysconf(_SC_PAGESIZE);
    unsigned char *area = mmap(0, page * 3, 0, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (area == MAP_FAILED || mprotect(area + page, page, 3))
        abort();
    size_t len = (uintptr_t)pabox_slot_end - (uintptr_t)pabox_slot;
    unsigned char *code = mmap(0, page, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (code == MAP_FAILED || len + 4 > page)
        abort();
    memcpy(code, pabox_slot, len);
    *(uint32_t *)(code + len) = 0xd65f03c0;
    __builtin___clear_cache((char *)code, (char *)code + len + 4);
    if (mprotect(code, page, PROT_READ | PROT_EXEC))
        abort();
    struct {
        int32_t count, extent;
        void *data;
        unsigned char *used;
    } list;
    unsigned skipped = 0;
    for (unsigned r = 0; r < 1048576; r++) {
        unsigned n = (unsigned)(rng() % 512) + 1;
        unsigned char *flags = area + 2 * page - n;
        list.used = flags;
        list.extent = (int32_t)n;
        memset(flags, 0, n);
        unsigned first = (unsigned)(rng() % (n + 1));
        if (r % 4 == 0)
            first = 0;
        else if (r % 4 == 1)
            first = n;
        else if (r % 4 == 2)
            first = n - 1;
        if (first < n)
            flags[first] = (unsigned char)(1 + rng() % 255);
        for (unsigned k = first + 1; k < n; k++)
            flags[k] = (unsigned char)rng();
        unsigned expected = 0;
        while (expected < n - 1 && !flags[expected])
            expected++;
        Result result = {0};
        uint64_t count = (rng() & 0xffffffff00000000ULL) | n;
        slot_test_entry(code, &list, count, &result);
        if (result.wide != expected || result.index != expected || result.changed) {
            printf("SLOT_NATIVE MISMATCH round=%u n=%u expected=%u got=%lu/%lu changed=%lu\n", r, n,
                   expected, result.wide, result.index, result.changed);
            return 1;
        }
        skipped += expected;
    }
    printf(
        "SLOT_NATIVE passed=1048576 skipped=%u guarded-page/sparse/dense/single-slot/input-registers\n",
        skipped);
    return 0;
}
