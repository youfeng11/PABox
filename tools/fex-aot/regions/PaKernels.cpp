// SPDX-License-Identifier: MIT
// Local AArch64 kernels ported from the PABox Box64 specialization.
// Called by JIT code with a scalar-only ABI. No allocation or guest callbacks.
#include <stddef.h>
#include <stdint.h>

static constexpr uint32_t NAV_BROKEN_BITS = 0x3f333333u;

static inline uintptr_t material(uintptr_t base, int32_t index, int32_t count,
                                 unsigned stride) {
  return index >= 0 && index < count ? base + (uint64_t)(uint32_t)index * stride
                                     : base;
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
  return a != -1 && b != -1 && (int32_t)id != -1 && a == (int32_t)id &&
                 b == slot
             ? p
             : 0;
}
/* Ordered binary32 >= a known positive finite threshold, including NaNs. */
static inline int broken(uint32_t value) {
  return !(value >> 31) && (value & 0x7fffffff) <= 0x7f800000u &&
         value >= NAV_BROKEN_BITS;
}
__attribute__((always_inline)) static inline int
blocked(uintptr_t world, int32_t x, int32_t y, uintptr_t floorbase,
        int32_t floorcount, uintptr_t defs, int32_t defcount, uintptr_t dummy) {
  uintptr_t cell = dummy;
  int32_t width = *(int32_t *)(world + 0x60),
          height = *(int32_t *)(world + 0x64);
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
          uintptr_t cm =
              material(defs, *(int32_t *)(carrier + 0x40), defcount, 408);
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
static void nav_group(uintptr_t world, int32_t x, int32_t y, uintptr_t stack,
                      uintptr_t floors, int32_t nf, uintptr_t defs, int32_t nd,
                      uintptr_t dummy) {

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
  /* Only the conjunction is live in the pinned caller after these four calls.
   */
  *(uint8_t *)(stack + 0xf0) = all;
  *(uint8_t *)(stack + 0x150) = 1;
  *(uint8_t *)(stack + 0x1b0) = 1;
  *(uint8_t *)(stack + 0x210) = 1;
}
// World, floor library and object definitions belong to The Jailhouse 1.02.
extern "C" void PaNavigation(uintptr_t x, uintptr_t y, uintptr_t stack) {
  uintptr_t app = *(uintptr_t *)0x14c9fc0, world = *(uintptr_t *)(app + 0x198);
  nav_group(world, (int32_t)x, (int32_t)y, stack, *(uintptr_t *)0x1563260,
            *(int32_t *)0x156321c, *(uintptr_t *)0x1563250,
            *(int32_t *)0x157deec, 0x157dae0);
}

// Each occupied cell contributes IDs in order. Return to the guest for list
// growth, leaving the first unconsumed object at the original append call.
typedef struct {
  uint64_t *data;
  int32_t capacity, count;
} Output;
typedef struct {
  int32_t capacity, count;
  uint64_t *data;
  uint8_t *used;
} Slots;
// R14 and R15 advance together in the pinned loop. Return the last
// consumed index. Bit 32 asks the original x86 append path to grow the list
// for the first valid entry when the output is already full.
extern "C" uint64_t PaScanCell(uintptr_t world, const void *input, void *output,
                               uint64_t begin) {
  const auto *list = static_cast<const Slots *>(input);
  auto *out = static_cast<Output *>(output);
  uint64_t k = begin;
  const int32_t count = list->count;
  if (count <= 0 || begin >= (uint32_t)count)
    return begin;
  for (; k < (uint32_t)count; ++k) {
    if (k != begin && !list->used[k])
      continue;
    uint64_t id = list->data[k];
    if (!object(world, id))
      continue;
    int32_t n = out->count;
    if (n < 0 || n >= out->capacity || !out->data) {
      if (k == begin)
        return begin | (1ULL << 32);
      break;
    }
    out->count = n + 1;
    out->data[n] = id;
  }
  return k - 1;
}

// The scalar-only kernel receives the guest's rounded binary32 endpoints.
// Use floor (including negative fractions) for the inclusive upper bound.
// Beyond the exact integer range the guest converts each index back to
// float, so defer those queries, as well as infinities and NaNs.
static inline bool upperCell(uint32_t bits, int32_t &result) {
  const unsigned magnitude = bits & 0x7fffffffU;
  const unsigned exp = magnitude >> 23;
  if (exp > 149) return false;
  if (exp < 127) {
    result = (bits >> 31) && magnitude ? -1 : 0;
    return true;
  }
  const unsigned shift = 150 - exp;
  const unsigned significand = (bits & 0x7fffff) | 0x800000;
  const int32_t whole = significand >> shift;
  result = bits >> 31 ? -whole - ((significand & ((1U << shift) - 1)) != 0) : whole;
  return true;
}

// At the row-entry NOP, EBX is the first column and [RSP+0x1c] the row.
// Resume the guest at an unconsumed cell. It owns growth, the final cell,
// both loop latches and the entire function epilogue.
extern "C" uint64_t PaScanRect(uintptr_t world, void *output, uintptr_t sp, uint64_t column) {
  auto *out = static_cast<Output *>(output);
  const int32_t firstX = static_cast<int32_t>(column);
  const int32_t firstY = *reinterpret_cast<const int32_t *>(sp + 0x1c);
  int32_t endX, endY;
  if (!upperCell(*reinterpret_cast<const uint32_t *>(sp + 0x18), endX) ||
      !upperCell(*reinterpret_cast<const uint32_t *>(sp + 0x2c), endY) ||
      firstX > endX || firstY > endY || firstX < -8388608 || firstY < -8388608)
    return column;

  auto resume = [sp](int32_t x, int32_t y) -> uint64_t {
    *reinterpret_cast<int32_t *>(sp + 0x1c) = y;
    *reinterpret_cast<uint32_t *>(sp) = y < 0;
    return static_cast<uint32_t>(x);
  };
  if (endX < 0 || endY < 0) return resume(endX, endY);
  const int32_t width = *reinterpret_cast<const int32_t *>(world + 0x60);
  const int32_t height = *reinterpret_cast<const int32_t *>(world + 0x64);
  if (width <= 0 || height <= 0 || width > INT32_MAX / height) return column;
  const int32_t left = firstX < 0 ? 0 : firstX;
  const int32_t top = firstY < 0 ? 0 : firstY;
  const int32_t bottom = endY < height ? endY : height - 1;
  if (left >= width || top > bottom) return resume(endX, endY);

  const int32_t kind = *reinterpret_cast<const int32_t *>(sp + 0x20);
  const unsigned offset = kind == 109 ? 0x78 : kind == 111 ? 0x98 : 0x58;
  const uintptr_t grid = *reinterpret_cast<const uintptr_t *>(world + 0x4b18);
  for (int32_t y = top; y <= bottom; ++y) {
    const int32_t stop = endX >= width ? width : endX + (y != endY);
    uintptr_t address = grid + static_cast<uintptr_t>(y * width + left) * 224 + offset;
    for (int32_t x = left; x < stop; ++x, address += 224) {
      const auto *list = reinterpret_cast<const Slots *>(address);
      const int32_t n = list->count;
      if (n <= 0) continue;
      // Reserve nothing and never partially append a cell. If even the
      // worst case fits, no call back to the guest allocator is necessary.
      int32_t used = out->count;
      if (used < 0 || used > out->capacity || n > out->capacity - used || !out->data)
        return resume(x, y);
      for (int32_t i = 0; i < n; ++i) {
        if (!list->used[i]) continue;
        const uint64_t id = list->data[i];
        if (object(world, id)) out->data[used++] = id;
      }
      out->count = used;
    }
  }
  return resume(endX, endY);
}

// A roster is stable only during one ListPotentialStudents traversal. Start a
// new scope at its first call, before any filtering or early return. Nested
// traversals with a different stack leave the outer one on the linear path.
namespace {
// Both lookup paths read the same guest records. A full index must still
// have vacant slots so a missing ObjectId always terminates its probe.
constexpr unsigned IndexSize = 512;
constexpr unsigned IndexMask = IndexSize - 1;
constexpr int MaxStudents = IndexSize / 2;
static_assert((IndexSize & IndexMask) == 0);

constexpr unsigned ProgramList = 0x30;
constexpr unsigned ProgramCount = 0x3c;
constexpr unsigned StudentList = 0x88;
constexpr unsigned StudentCount = 0x94;

struct CourseEntry {
  uint64_t id;
  uintptr_t program;
};
struct CourseIndex {
  uintptr_t scope, manager;
  bool usable;
  CourseEntry entries[IndexSize];
};
// JIT helpers must not enter libc (in particular __tls_get_addr).
static thread_local __attribute__((tls_model("initial-exec"))) CourseIndex courses;

static inline uint64_t student(uintptr_t p) {
  return *(const uint32_t *)p | ((uint64_t)*(const uint32_t *)(p + 4) << 32);
}

static inline CourseEntry &findStudent(CourseIndex &index, uint64_t id) {
  unsigned i = (uint32_t)(id >> 32) & IndexMask;
  while (index.entries[i].program && index.entries[i].id != id)
    i = (i + 1) & IndexMask;
  return index.entries[i];
}

static bool buildIndex(CourseIndex &index, uintptr_t manager) {
  for (auto &e : index.entries) e.program = 0;
  int remaining = MaxStudents;
  int count = *(int32_t *)(manager + ProgramCount);
  auto list = *(uintptr_t **)(manager + ProgramList);
  for (int i = 0; i < count; ++i) {
    uintptr_t program = list[i];
    int n = *(int32_t *)(program + StudentCount);
    if (n <= 0) continue;
    if (n > remaining) return false;
    remaining -= n;
    auto ids = *(uintptr_t *)(program + StudentList);
    for (int j = 0; j < n; ++j) {
      uint64_t id = student(ids + 8ULL * j);
      auto &e = findStudent(index, id);
      if (!e.program) e = {id, program}; // First matching program wins.
    }
  }
  return true;
}
} // namespace

extern "C" uintptr_t PaEnrolled(uintptr_t manager, uintptr_t arg, uintptr_t scope) {
  if (!manager) {
    courses.scope = scope;
    courses.manager = 0;
    return 0;
  }
  const uint64_t key = student(arg);
  if ((uint32_t)key == UINT32_MAX || (key >> 32) == UINT32_MAX) return 0;
  if (scope && courses.scope == scope) {
    if (courses.manager != manager) {
      courses.usable = buildIndex(courses, manager);
      courses.manager = manager;
    }
    if (courses.usable) return findStudent(courses, key).program;
  }
  // Live lookup outside the filter or above the bounded index capacity.
  int count = *(int32_t *)(manager + ProgramCount);
  auto list = *(uintptr_t **)(manager + ProgramList);
  for (int i = 0; i < count; ++i) {
    uintptr_t program = list[i];
    int n = *(int32_t *)(program + StudentCount);
    auto ids = *(uintptr_t *)(program + StudentList);
    for (int j = 0; j < n; ++j)
      if (student(ids + 8ULL * j) == key) return program;
  }
  return 0;
}

// Fuse GetCell(x,y) and GetSector(id). Read the live grid, including the
// game's shared out-of-bounds cell, on every query.
extern "C" uintptr_t PaSector(uintptr_t manager, int32_t x, int32_t y) {
  uintptr_t grid = *(uintptr_t *)(manager + 0x38);
  uintptr_t cell = 0x14bd9e0;
  if (grid && x >= 0 && y >= 0) {
    auto world = *(uintptr_t *)(*(uintptr_t *)0x14c9fc0 + 0x198);
    int32_t width = *(int32_t *)(world + 0x60);
    if (x < width && y < *(int32_t *)(world + 0x64)) {
      int32_t idx = (int32_t)((uint32_t)y * width + x);
      cell = grid + (int64_t)idx * 20;
    }
  }
  int32_t id = *(int32_t *)cell;
  if (id < 0 || id >= *(int32_t *)(manager + 0x234) ||
      !(*(uint8_t **)(manager + 0x240))[id]) return 0;
  return (*(uintptr_t **)(manager + 0x238))[id];
}
