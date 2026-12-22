// Freestanding x86-64 fixture. Use the same guest records and syscalls as
// check.c.
#define _start unused_query_start
#include "check.c"
#undef _start
typedef struct {
  int capacity, count;
  Id *ids;
  U8 *used;
} Slots;
typedef struct {
  Id *ids;
  int capacity, count;
} Output;
extern void fnda9030(void *, int, int, float, Output *, int);
extern int navigate(int, int);
extern U32 fndc9580(void);
U8 empty[128],
    application[4096] __attribute__((section(".application"), aligned(8)));
static U8 app[512], w[0x4c00], grid[64][224], objs[256][192], floors[8][584],
    tls[128];
static U64 pool[2048];
static U32 cursor, state = 192;
void *allocate(U64 bytes) {
  U32 old = cursor;
  cursor += (bytes + 7) / 8;
  CHECK(cursor <= 2048);
  return pool + old;
}
static U32 random32(void) {
  state = 1664525 * state + 1013904223;
  return state;
}
#define FIELD(t, p, n) (*(t *)((U8 *)(p) + (n)))
// The guest computes the corners in binary32. The reference scans the
// clipped cells in row-major order, including repeated IDs and holes.
static Id nearbyIds[64][3][5];
static U8 nearbyUsed[64][3][5];
static U64 exerciseRectangles(U64 digest) {
  const int kinds[] = {0, 109, 111, -1, 110};
  const float radii[] = {0.0f, 0.25f,  1.0f,  1.75f, 3.5f,
                         7.0f, 13.25f, -1.0f, -0.0f};
  for (int trial = 0; trial < 4096; ++trial) {
    cursor = 0;
    if (trial % 8 == 0) {
      for (int j = 0; j < 64; ++j) {
        for (int a = 0; a < 3; ++a) {
          Slots *s = &FIELD(Slots, grid[j], 88 + 32 * a);
          *s = (Slots){5, (int)(random32() % 6), nearbyIds[j][a],
                       nearbyUsed[j][a]};
          for (int k = 0; k < s->count; k++) {
            U32 bits = random32();
            int index = (bits >> 24);
            s->used[k] = !!(bits & 0x60);
            s->ids[k] = (Id){index + 11 + !!(bits & 0x100), index};
            if (bits & 0x800)
              s->ids[k].index = (bits & 0x400) ? -1 : 256;
          }
        }
      }
    }
    int x = (int)(random32() % 19) - 6, y = (int)(random32() % 19) - 6;
    float radius = radii[trial % 9];
    int kind = kinds[trial % 5], a = kind == 109 ? 1 : kind == 111 ? 2 : 0;
    int prefix = trial % 4;
    Id data[324], expected[324];
    Output out = {data, trial % 2 ? 324 : prefix + (trial % 11), prefix};
    if (trial % 44 == 0)
      out.ids = 0;
    int n = 0;
    for (; n < prefix; ++n)
      expected[n] = data[n] = (Id){-1, n};
    for (int j = (int)(y - radius); (float)j <= y + radius; ++j) {
      for (int i = (int)(x - radius); (float)i <= x + radius; ++i) {
        if (i < 0 || i >= 8 || j < 0 || j >= 8)
          continue;
        const Slots *s = &FIELD(Slots, grid[j * 8 + i], 88 + 32 * a);
        for (int k = 0; k < s->count; k++) {
          Id id = s->ids[k];
          if (s->used[k] && (U32)id.index < 256 &&
              id.generation == id.index + 11)
            expected[n++] = id;
        }
      }
    }
    fnda9030(w, x, y, radius, &out, kind);
    CHECK(out.count == n);
    digest = digest * 37 + n;
    for (int i = 0; i < n; ++i) {
      CHECK(out.ids[i].index == expected[i].index &&
            out.ids[i].generation == expected[i].generation);
      digest = digest * 37 + out.ids[i].index;
    }
  }
  return digest;
}

static void timeRectangles(void) {
  Id data[324];
  U64 sum = 0;
  for (int run = 0; run < 5; run++) {
    U64 start = now();
    for (int i = 0; i < 20000; i++) {
      Output out = {data, 324, 0};
      fnda9030(w, i % 8, (i / 8) % 8, 5.5f, &out, i % 2 ? 109 : 111);
      sum += out.count;
    }
    U64 elapsed = now() - start;
    sys(1, 1, (long)"RECT_NS ", 8);
    print(elapsed);
  }
  CHECK(sum > 0);
}

static void exercise(void) {
  CHECK(sys(158, 0x1002, (long)tls, 0) == 0);
  FIELD(U8 *, application, 0xfc0) = app;
  FIELD(U8 *, app, 0x198) = w;
  FIELD(int, w, 0x60) = 8;
  FIELD(int, w, 0x64) = 8;
  FIELD(void *, w, 0x4b18) = grid;
  FIELD(int, w, 0x46a4) = 256;
  FIELD(void *, w, 0x46a8) = slots;
  FIELD(void *, w, 0x46b0) = active;
  FIELD(void *, globals, 0x260) = floors;
  FIELD(int, globals, 0x21c) = 8;
  FIELD(int, globals, 0x1aeec) = 8;
  FIELD(void *, globals, 0x250) = materials;
  CHECK(fndc9580() == 8);
  for (int i = 0; i < 256; i++) {
    slots[i] = (Object *)objs[i];
    active[i] = 1;
    slots[i]->id = (Id){i + 11, i};
    FIELD(int, objs[i], 64) = i % 8;
  }
  Id ids[256], expected[256], dest[256];
  U8 occupied[256];
  Slots list = {256, 0, ids, occupied};
  Output out = {dest, 256, 0};
  U64 hash = 0;
  for (int trial = 0; trial < 4096; trial++) {
    cursor = 0;
    list.count = trial % 257;
    out = (Output){dest, trial % 32, 0};
    int n = 0;
    for (int j = 0; j < list.count; j++) {
      U32 r = random32();
      int i = r >> 24;
      occupied[j] = trial % 8 != 0 && (r & 0x400) && (trial % 7 || j >= 64);
      ids[j] = (Id){i + 11 + (int)((r >> 12) & 1), i};
      if (occupied[j] && ids[j].generation == i + 11)
        expected[n++] = ids[j];
    }
    FIELD(Slots, grid[0], 88) = list;
    fnda9030(w, 0, 0, 0.0f, &out, 0);
    CHECK(out.count == n);
    for (int i = 0; i < n; i++) {
      CHECK(out.ids[i].generation == expected[i].generation &&
            out.ids[i].index == expected[i].index);
      hash = hash * 37 + out.ids[i].index;
    }
  }
  hash = exerciseRectangles(hash);
  static Id cellIds[65][5];
  static U8 seen[65][5];
  const U32 damage[] = {0,          0x3f333332, 0x3f333333, 0x3f333334,
                        0x7f800000, 0x7fc00000, 0x80000000, 0xff800000};
  int yes = 0;
  for (int trial = 0; trial < 128; trial++) {
    for (int j = 0; j < 8; j++) {
      floors[j][72] = (random32() >> 30) == 0;
      FIELD(U64, materials + j * 408, 152) = (random32() >> 16) & 0x82;
    }
    for (int j = 0; j < 256; j++) {
      U32 r = random32();
      active[j] = (r & 0x180) != 0;
      FIELD(U32, objs[j], 0x68) = damage[r >> 29];
      FIELD(U32, objs[j], 0xa8) = (r >> 8) & 1;
      FIELD(Id, objs[j], 0x98) = slots[(r >> 17) & 255]->id;
    }
    for (int i = 0; i < 65; i++) {
      U8 *c = i == 64 ? globals + 0x1aae0 : grid[i];
      FIELD(int, c, 24) = (int)(random32() % 11) - 1;
      FIELD(Slots, c, 88) =
          (Slots){5, (int)(random32() % 6), cellIds[i], seen[i]};
      for (int j = 0; j < 5; j++) {
        U32 r = random32();
        seen[i][j] = (r & 0x60) != 0;
        cellIds[i][j] = slots[r >> 24]->id;
        if (r & 0x800)
          cellIds[i][j].generation++;
      }
    }
    for (int y = -1; y <= 8; y++)
      for (int x = -1; x <= 8; x++) {
        int blocked = navigate(x, y);
        CHECK(blocked == 0 || blocked == 1);
        yes += blocked;
        hash = hash * 37 + blocked;
      }
  }
  CHECK(yes > 0 && yes < 12800);
  print(hash);
  print(yes);
  timeRectangles();
  sys(60, 0, 0, 0);
}
__attribute__((force_align_arg_pointer)) void _start(void) { exercise(); }
