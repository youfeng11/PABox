#define _GNU_SOURCE
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>
extern void nav_test_entry(uint64_t *);
enum { W = 9, H = 7, N = 128, M = 24, K = 5 };
static unsigned char app[512], world[0x4c00], grid[W * H][224], objects[N][192], used[N],
    floor_defs[M][584], object_defs[M][408];
static uintptr_t pointers[N];
static uint64_t cell_ids[W * H + 1][K];
static uint8_t cell_used[W * H + 1][K];
static unsigned seed = 56789;
static unsigned random32(void) {
    seed = seed * 1664525u + 1013904223u;
    return seed;
}
static void page(uintptr_t addr) {
    size_t size = sysconf(_SC_PAGESIZE);
    addr &= ~(uintptr_t)(size - 1);
    void *p = mmap((void *)addr, size, 3, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if ((uintptr_t)p != addr)
        abort();
}
static int slot(uint64_t id) {
    int k = (int)(id >> 32);
    if (k < 0 || k >= N || !used[k] || !pointers[k])
        return -1;
    int a = *(int *)(pointers[k] + 56), b = *(int *)(pointers[k] + 60);
    return a != -1 && b != -1 && (int)id != -1 && a == (int)id && b == k ? k : -1;
}
static int refblock(int x, int y) {
    unsigned char *c = (x < 0 || y < 0 || x >= W || y >= H) ? (void *)0x157dae0 : grid[y * W + x];
    int material = *(int *)(c + 24);
    if (material < 0 || material >= M)
        material = 0;
    if (floor_defs[material][72])
        return 1;
    int count = *(int *)(c + 92);
    uint8_t *u = *(uint8_t **)(c + 104);
    uint64_t *ids = *(uint64_t **)(c + 96);
    for (int j = 0; j < count; j++)
        if (u[j]) {
            int k = slot(ids[j]);
            if (k < 0)
                continue;
            unsigned char *o = objects[k];
            if (*(int *)(o + 168)) {
                int carrier = slot(*(uint64_t *)(o + 152));
                if (carrier >= 0) {
                    int type = *(int *)(objects[carrier] + 64);
                    if (type < 0 || type >= M)
                        type = 0;
                    if ((*(uint64_t *)(object_defs[type] + 152) & 2) != 0)
                        continue;
                }
            }
            float damage;
            memcpy(&damage, o + 104, 4);
            if (damage >= 0.7f)
                continue;
            int type = *(int *)(o + 64);
            if (type < 0 || type >= M)
                type = 0;
            if (*(uint64_t *)(object_defs[type] + 152) & 128)
                return 1;
        }
    return 0;
}
int main(void) {
    page(0x14c9fc0);
    page(0x1563260);
    page(0x157dae0);
    *(uintptr_t *)0x14c9fc0 = (uintptr_t)app;
    *(uintptr_t *)(app + 408) = (uintptr_t)world;
    *(uintptr_t *)0x1563260 = (uintptr_t)floor_defs;
    *(int *)0x156321c = M;
    *(uintptr_t *)0x1563250 = (uintptr_t)object_defs;
    *(int *)0x157deec = M;
    *(int *)(world + 96) = W;
    *(int *)(world + 100) = H;
    *(int *)(world + 0x46a4) = N;
    *(uintptr_t *)(world + 0x46a8) = (uintptr_t)pointers;
    *(uintptr_t *)(world + 0x46b0) = (uintptr_t)used;
    *(uintptr_t *)(world + 0x4b18) = (uintptr_t)grid;
    const uint32_t damages[] = {0,          0x3f000000, 0x3f333332, 0x3f333333, 0x3f800000,
                                0x7f800000, 0xff800000, 0x7fc00000, 0x80000000, 1};
    for (unsigned r = 0; r < 16384; r++) {
        for (int i = 0; i < M; i++) {
            floor_defs[i][72] = (random32() % 5) == 0;
            *(uint64_t *)(object_defs[i] + 152) =
                (random32() % 3 == 0 ? 128 : 0) | (random32() % 4 == 0 ? 2 : 0);
        }
        for (int i = 0; i < N; i++) {
            pointers[i] = random32() % 9 ? (uintptr_t)objects[i] : 0;
            used[i] = random32() % 6 != 0;
            *(int *)(objects[i] + 56) = i + 100;
            *(int *)(objects[i] + 60) = i;
            *(int *)(objects[i] + 64) = (int)(random32() % (M + 4)) - 2;
            *(uint32_t *)(objects[i] + 104) = damages[random32() % (sizeof(damages) / 4)];
            *(int *)(objects[i] + 168) = random32() % 2;
            unsigned k = random32() % N;
            *(uint64_t *)(objects[i] + 152) = ((uint64_t)k << 32) | (k + 100);
        }
        for (int i = 0; i <= W * H; i++) {
            unsigned char *c = i == W * H ? (void *)0x157dae0 : grid[i];
            *(int *)(c + 24) = (int)(random32() % (M + 4)) - 2;
            *(int *)(c + 92) = random32() % (K + 1);
            *(uintptr_t *)(c + 96) = (uintptr_t)cell_ids[i];
            *(uintptr_t *)(c + 104) = (uintptr_t)cell_used[i];
            for (int j = 0; j < K; j++) {
                unsigned k = random32() % N;
                cell_ids[i][j] = ((uint64_t)k << 32) | (k + 100);
                if (random32() % 11 == 0)
                    cell_ids[i][j] = UINT64_MAX;
                cell_used[i][j] = random32() % 3 != 0;
            }
        }
        int x = (int)(random32() % (W + 6)) - 3, y = (int)(random32() % (H + 6)) - 3;
        if (r % 257 == 0)
            x = INT32_MAX;
        if (r % 263 == 0)
            y = INT32_MIN;
        int expected = refblock((int)((uint32_t)x + 1), y) && refblock((int)((uint32_t)x - 1), y) &&
                       refblock(x, (int)((uint32_t)y + 1)) && refblock(x, (int)((uint32_t)y - 1));
        unsigned char frame[0x280], before[0x280];
        memset(frame, 0x5a, sizeof(frame));
        memcpy(before, frame, sizeof(frame));
        uint64_t args[] = {(uint32_t)x, (uint32_t)y, (uintptr_t)frame, 0};
        nav_test_entry(args);
        if (args[3]) {
            printf("NAV_ABI fail round=%u\n", r);
            return 2;
        }
        int actual = frame[0xf0] && frame[0x150] && frame[0x1b0] && frame[0x210];
        if (actual != expected) {
            printf("NAV_FLAGS fail round=%u x=%d y=%d got=%d expected=%d\n", r, x, y, actual, expected);
            return 1;
        }
        before[0xf0] = frame[0xf0];
        before[0x150] = frame[0x150];
        before[0x1b0] = frame[0x1b0];
        before[0x210] = frame[0x210];
        if (memcmp(frame, before, sizeof(frame))) {
            puts("NAV_WRITE_RANGE fail");
            return 3;
        }
    }
    puts("NAV_TEST passed=16384 boundary/object/damage/ABI cases");
    return 0;
}
