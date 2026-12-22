// Standalone AArch64 test. Uses address hints only, never replaces existing
// mappings.
#ifdef NDEBUG
#error This test requires assertions
#endif
#include <cassert>
#include <cstdint>
#include <cstdio>
#include <initializer_list>
#include <sys/mman.h>
#include <unistd.h>

extern "C" uintptr_t PaEnrolled(uintptr_t, uintptr_t, uintptr_t);
extern "C" uintptr_t PaSector(uintptr_t, int32_t, int32_t);

namespace {
template <class T> T &field(uintptr_t address, unsigned offset) {
  return *reinterpret_cast<T *>(address + offset);
}

uint32_t nextRandom() {
  static uint32_t state = 91;
  return state = state * 1664525u + 1013904223u;
}

void checkCourses() {
  alignas(8) unsigned char programs[29][160]{}, manager[64]{};
  uintptr_t list[29]{}, ids[29][13]{};
  unsigned checks = 0;
  const auto m = (uintptr_t)manager;
  field<uintptr_t>(m, 0x30) = (uintptr_t)list;
  for (int i = 0; i < 29; i++) {
    list[i] = (uintptr_t)programs[i];
    field<uintptr_t>(list[i], 0x88) = (uintptr_t)ids[i];
  }
  for (int iter = 0; iter < 2048; iter++) {
    int count = iter == 0 ? 0 : 29;
    field<int>(m, 0x3c) = count;
    for (int i = 0; i < count; i++) {
      field<int>(list[i], 0x94) = iter % 5 ? 5 : 11;
      // Force hash collisions while changing both halves of the ObjectId.
      for (auto &id : ids[i])
        id =
            ((uintptr_t)(nextRandom() % 100) * 512 << 32) | (nextRandom() % 21);
    }
    ids[3][1] = ids[0][0];
    ids[2][1] = 0xffffffffUL;
    ids[6][1] = 0xffffffff00000000UL;
    // Reuse the stack address with a new roster, including equal-size
    // replacements.
    PaEnrolled(0, 0, 1234);
    for (int j = 0; j < 196; j++) {
      auto key = j % 2 ? ids[j % 29][j % 5] : nextRandom();
      uintptr_t expected = 0;
      if ((uint32_t)key != UINT32_MAX && key >> 32 != UINT32_MAX)
        for (int i = 0; i < count && !expected; i++)
          for (int k = 0; k < field<int>(list[i], 0x94); k++)
            if (ids[i][k] == key)
              expected = list[i];
      for (auto scope : {0, 1234, 5678}) {
        assert(PaEnrolled(m, (uintptr_t)&key, scope) == expected);
        ++checks;
      }
    }
  }
  printf("OK %u course queries\n", checks);
}

void checkSectors() {
  alignas(8) unsigned char manager[640]{}, app[512]{}, world[256]{};
  uintptr_t sectors[12]{};
  unsigned char active[12]{};
  int grid[12][5]{};
  const auto m = (uintptr_t)manager;
  unsigned checks = 0;
  const auto page = (uintptr_t)sysconf(_SC_PAGESIZE);
  for (uintptr_t addr : {0x14bd9e0UL, 0x14c9fc0UL}) {
    void *p = (void *)(addr & -page);
    void *mapped = mmap(p, page, PROT_READ | PROT_WRITE,
                        MAP_ANONYMOUS | MAP_PRIVATE, -1, 0);
    assert(mapped == p);
  }
  field<uintptr_t>(0x14c9fc0, 0) = (uintptr_t)app;
  field<uintptr_t>((uintptr_t)app, 0x198) = (uintptr_t)world;
  field<int>((uintptr_t)world, 0x60) = 4;
  field<int>((uintptr_t)world, 0x64) = 3;
  field<uintptr_t>(m, 0x240) = (uintptr_t)active;
  field<uintptr_t>(m, 0x238) = (uintptr_t)sectors;
  for (int i = 0; i < 12; i++)
    sectors[i] = i + 1;
  for (int k = 0; k < 4096; k++) {
    int n = nextRandom() % 13;
    field<int>(m, 0x234) = n;
    field<uintptr_t>(m, 0x38) = k % 3 ? (uintptr_t)grid : 0;
    for (int i = 0; i < 12; i++) {
      active[i] = nextRandom() % 3;
      grid[i][0] = int(nextRandom() % 17) - 2;
    }
    int fallback = int(nextRandom() % 15) - 1;
    field<int>(0x14bd9e0, 0) = fallback;
    for (int x = -1; x <= 4; x++)
      for (int y = -1; y <= 3; y++) {
        int id = k % 3 && x >= 0 && y >= 0 && x < 4 && y < 3
                     ? grid[y * 4 + x][0]
                     : fallback;
        assert(PaSector(m, x, y) ==
               (id >= 0 && id < n && active[id] ? sectors[id] : 0));
        ++checks;
      }
  }
  printf("OK %u sector queries\n", checks);
}
} // namespace

int main() {
  checkCourses();
  checkSectors();
}
