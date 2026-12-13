#include <stdint.h>
#include <stdio.h>
#include <string.h>
typedef struct {
    uint64_t *data;
    int32_t capacity, count;
} Out;
typedef struct {
    int32_t capacity, count;
    uint64_t *data;
    uint8_t *used;
} Slots;
typedef struct {
    uint64_t index, wide;
} Result;
extern Result cell_test_entry(uintptr_t, uintptr_t, uintptr_t, uint64_t, uint64_t, uint64_t *);

static unsigned char world[0x4700], objects[128][64], active[128], used[128];
static uintptr_t pointers[128];
static uint64_t ids[128];
static unsigned seed = 12345;
static unsigned random32(void) {
    seed = seed * 1664525u + 1013904223u;
    return seed;
}
static uintptr_t reference(uint64_t id) {
    int32_t k = (int32_t)(id >> 32);
    if (k < 0 || k >= 128 || !active[k] || !pointers[k])
        return 0;
    int32_t a = *(int32_t *)(pointers[k] + 56), b = *(int32_t *)(pointers[k] + 60);
    return a != -1 && b != -1 && (int32_t)id != -1 && a == (int32_t)id && b == k ? pointers[k] : 0;
}
int main(void) {
    *(int32_t *)(world + 0x46a4) = 128;
    *(uintptr_t *)(world + 0x46a8) = (uintptr_t)pointers;
    *(uintptr_t *)(world + 0x46b0) = (uintptr_t)active;

    for (unsigned round = 0; round < 16384; round++) {
        for (unsigned i = 0; i < 128; i++) {
            pointers[i] = (random32() % 11) ? (uintptr_t)objects[i] : 0;
            active[i] = (random32() % 5) != 0;
            used[i] = (random32() % 3) != 0;
            *(int32_t *)(objects[i] + 56) = i + 100;
            *(int32_t *)(objects[i] + 60) = i;
            ids[i] = ((uint64_t)i << 32) | (i + 100);
            if (random32() % 7 == 0)
                ids[i] ^= 1;
            if (random32() % 17 == 0)
                ids[i] = UINT64_MAX;
        }
        uint64_t a[256], b[256];
        memset(a, 0xa5, sizeof(a));
        memcpy(b, a, sizeof(a));
        int cap = random32() % 256, count = cap ? random32() % (cap + 1) : 0;
        Out actual = {a, cap, count}, expected = {b, cap, count};
        Slots list = {128, 128, ids, used};
        uint64_t k = random32() % 128, begin = k;
        used[k] = 1;
        while (k < (uint32_t)list.count) {
            if (!used[k] || !reference(ids[k])) {
                ++k;
                continue;
            }
            if (expected.count >= cap)
                break;
            expected.data[expected.count++] = ids[k++];
        }
        uint64_t desired = k > begin ? k - 1 : begin, retval = k > begin ? 0 : reference(ids[begin]),
                 wide;
        Result r = cell_test_entry((uintptr_t)world, (uintptr_t)&list, (uintptr_t)&actual, begin, begin,
                                   &wide);
        if (r.index != desired || wide != desired || r.wide != retval ||
            actual.count != expected.count || actual.capacity != expected.capacity ||
            memcmp(a, b, sizeof(a))) {
            printf("CELL_TEST mismatch round=%u k=%lu got=%lu/%lu count=%d/%d\n", round, desired,
                   r.index, wide, actual.count, expected.count);
            return 1;
        }
        r = cell_test_entry((uintptr_t)world, (uintptr_t)&list, (uintptr_t)&actual, begin, begin + 1,
                            &wide);
        if (r.index != begin || wide != begin + 1 || r.wide != reference(ids[begin]))
            return 2;
    }
    puts("CELL_TEST passed=16384 boundary_and_output_cases; mismatched_index_fallback=16384");
    return 0;
}
