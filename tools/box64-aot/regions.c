#include <stddef.h>
#include <stdint.h>
#define NAV_BROKEN_BITS 0x3f333333u
static inline uintptr_t material(uintptr_t base, int32_t index, int32_t count, unsigned stride) {
    return index >= 0 && index < count ? base + (uint64_t)(uint32_t)index * stride : base;
}
// Validate occupancy and both halves of the ID before reading an object.
static inline uintptr_t object(uintptr_t world, uint64_t id) {
    int32_t slot = (int32_t)(id >> 32);
    if (slot < 0 || slot >= *(int32_t *)(world + 0x46a4))
        return 0;
    if (!((uint8_t *)*(uintptr_t *)(world + 0x46b0))[slot])
        return 0;
    uintptr_t p = ((uintptr_t *)*(uintptr_t *)(world + 0x46a8))[slot];
    if (!p)
        return 0;
    int32_t a = *(int32_t *)(p + 0x38), b = *(int32_t *)(p + 0x3c);
    return a != -1 && b != -1 && (int32_t)id != -1 && a == (int32_t)id && b == slot ? p : 0;
}
/* Ordered binary32 >= a known positive finite threshold, including NaNs. */
static inline int broken(uint32_t value) {
    return !(value >> 31) && (value & 0x7fffffff) <= 0x7f800000u && value >= NAV_BROKEN_BITS;
}
__attribute__((always_inline)) static inline int blocked(uintptr_t world, int32_t x, int32_t y,
                                                         uintptr_t floorbase, int32_t floorcount,
                                                         uintptr_t defs, int32_t defcount,
                                                         uintptr_t dummy) {
    uintptr_t cell = dummy;
    int32_t width = *(int32_t *)(world + 0x60), height = *(int32_t *)(world + 0x64);
    if (x >= 0 && y >= 0 && x < width && y < height) {
        int32_t index = (int32_t)((uint32_t)y * (uint32_t)width + (uint32_t)x);
        cell = *(uintptr_t *)(world + 0x4b18) + (int64_t)index * 224;
    }
    uintptr_t m = material(floorbase, *(int32_t *)(cell + 0x18), floorcount, 584);
    if (*(uint8_t *)(m + 0x48))
        return 1;
    int32_t n = *(int32_t *)(cell + 0x5c);
    const uint8_t *used = *(const uint8_t **)(cell + 0x68);
    const uint64_t *ids = *(const uint64_t **)(cell + 0x60);
    for (int32_t i = 0; i < n; i++)
        if (used[i]) {
            uintptr_t p = object(world, ids[i]);
            if (!p)
                continue;
            if (*(int32_t *)(p + 0xa8)) {
                uintptr_t carrier = object(world, *(uint64_t *)(p + 0x98));
                if (carrier) {
                    uintptr_t cm = material(defs, *(int32_t *)(carrier + 0x40), defcount, 408);
                    if ((*(uint64_t *)(cm + 0x98) >> 1) & 1)
                        continue;
                }
            }
            if (broken(*(uint32_t *)(p + 0x68)))
                continue;
            uintptr_t d = material(defs, *(int32_t *)(p + 0x40), defcount, 408);
            if (*(uint64_t *)(d + 0x98) & 0x80)
                return 1;
        }
    return 0;
}
// Preserve east, west, south, north short-circuit order.
static void nav_group(uintptr_t world, int32_t x, int32_t y, uintptr_t stack, uintptr_t floors,
                      int32_t nf, uintptr_t defs, int32_t nd, uintptr_t dummy) {

    int all = 1;
#pragma clang loop unroll(disable)
    for (unsigned i = 0; i < 4; i++) {
        int32_t nx = x, ny = y;
        if (i < 2)
            nx = (int32_t)((uint32_t)x + (i ? UINT32_MAX : 1));
        else
            ny = (int32_t)((uint32_t)y + (i == 2 ? 1 : UINT32_MAX));
        if (!blocked(world, nx, ny, floors, nf, defs, nd, dummy)) {
            all = 0;
            break;
        }
    }
    /* Only the conjunction is live in the pinned caller after these four calls. */
    *(uint8_t *)(stack + 0xf0) = all;
    *(uint8_t *)(stack + 0x150) = 1;
    *(uint8_t *)(stack + 0x1b0) = 1;
    *(uint8_t *)(stack + 0x210) = 1;
}
// World, floor library and object definitions belong to The Jailhouse 1.02.
void pabox_navigation(uintptr_t x, uintptr_t y, uintptr_t stack) {
    uintptr_t app = *(uintptr_t *)0x14c9fc0, world = *(uintptr_t *)(app + 0x198);
    nav_group(world, (int32_t)x, (int32_t)y, stack, *(uintptr_t *)0x1563260, *(int32_t *)0x156321c,
              *(uintptr_t *)0x1563250, *(int32_t *)0x157deec, 0x157dae0);
}

// Each occupied cell contributes IDs in order. Return to the guest for list growth,
// leaving the first unconsumed object at the original append call.
typedef struct {
    uint64_t *data;
    int32_t capacity, count;
} Output;
typedef struct {
    int32_t capacity, count;
    uint64_t *data;
    uint8_t *used;
} Slots;
typedef struct {
    uint64_t index, value;
} ScanResult;
ScanResult pabox_cell(uintptr_t world, const Slots *list, Output *out, uint64_t begin,
                      const uint64_t *first, uint64_t wide) {
    ScanResult result = {begin, object(world, *first)};
    if (begin != wide || begin > INT32_MAX)
        return result;
    uint64_t k = begin;
    while ((int32_t)k < list->count) {
        if (k != begin && !list->used[k]) {
            ++k;
            continue;
        }
        uint64_t id = k == begin ? *first : list->data[k];
        if (!(k == begin ? result.value : object(world, id))) {
            ++k;
            continue;
        }
        int32_t n = out->count;
        if (n < 0 || n >= out->capacity || !out->data)
            break;
        out->count = n + 1;
        out->data[n] = id;
        ++k;
    }
    if (k != begin) {
        result.index = k - 1;
        result.value = 0;
    }
    return result;
}
