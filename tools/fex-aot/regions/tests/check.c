// Local FEX fixture. Only Linux syscalls are used, no Steam or game session.
typedef unsigned char U8;
typedef unsigned int U32;
typedef unsigned long U64;
typedef struct {
  int generation, index;
} Id;
typedef struct {
  U8 padding[56];
  Id id;
} Object;
typedef struct {
  U8 padding[0x46a4];
  int count;
  Object **slots;
  U8 *active;
} World;
extern Object *fnd9d670(World *, Id *);
extern U8 *fnbf79c0(int);
extern U8 *fnbf7930(int);
U8 globals[0x1b000] __attribute__((section(".globals"), aligned(8)));
static U8 materials[408 * 8], gear[144 * 8], fields[65544];
static Object objects[256], *slots[256];
static U8 active[256];
static World world;

static inline long sys(long n, long a, long b, long c) {
  asm volatile("syscall"
               : "+a"(n)
               : "D"(a), "S"(b), "d"(c)
               : "memory", "rcx", "r11");
  return n;
}
static U64 now(void) {
  long t[2];
  sys(228, 3, (long)t, 0);
  return t[0] * 1000000000UL + t[1];
}
static void print(U64 v) {
  char line[24];
  int n = 23;
  line[n] = '\n';
  do {
    line[--n] = '0' + v % 10;
    v /= 10;
  } while (v);
  sys(1, 1, (long)(line + n), 24 - n);
}
static void fail(int line) {
  print(line);
  sys(60, 1, 0, 0);
  __builtin_unreachable();
}
#define CHECK(x)                                                               \
  do {                                                                         \
    if (!(x))                                                                  \
      fail(__LINE__);                                                          \
  } while (0)
#define CHECK_LOAD(fn, off, T)                                                 \
  do {                                                                         \
    extern U64 fn(void *);                                                     \
    T expected;                                                                \
    __builtin_memcpy(&expected, fields + (off), sizeof(T));                    \
    U64 result = fn(fields);                                                   \
    CHECK(result == expected);                                                 \
  } while (0);
#define CHECK_PROP(fn, bit)                                                    \
  do {                                                                         \
    extern U64 fn(int);                                                        \
    CHECK(fn(id) == ((flags >> (bit)) & 1));                                   \
  } while (0);

static __attribute__((noinline)) void tables(int id, U64 flags) {
  int index = id >= 0 && id < 8 ? id : 0;
  *(U64 *)(materials + index * 408 + 152) = flags;
  CHECK(fnbf79c0(id) == materials + index * 408);
  CHECK(fnbf7930(id) == gear + index * 144);
#include "checks.inc"
}
static __attribute__((noinline)) void run(void) {
  *(U32 *)(globals + 0x1aeec) = 8;
  *(U32 *)(globals + 0x1fc) = 8;
  *(U8 **)(globals + 0x250) = materials;
  *(U8 **)(globals + 0x230) = gear;
  for (int i = 0; i < 65544; i++)
    fields[i] = (i * 37 + 173) & 255;
  for (int i = -2; i < 14; i++)
    tables(i, 0x9876543210abcdefUL * (i + 3));
  tables(-2147483647 - 1, 0);
  tables(2147483647, ~0UL);
  world.slots = slots;
  world.active = active;
  world.count = 256;
  for (int i = 0; i < 256; i++) {
    slots[i] = objects + i;
    active[i] = 1;
    objects[i].id = (Id){i + 3, i};
  }
  for (int i = 0; i < 65536; i++) {
    int j = i & 255;
    Id key = {j + 3, j};
    active[j] = 1;
    slots[j] = objects + j;
    objects[j].id = key;
    switch ((i >> 8) % 10) {
    case 1:
      key.index = -1;
      break;
    case 2:
      key.index = 256;
      break;
    case 3:
      key.generation = -1;
      break;
    case 4:
      active[j] = 0;
      break;
    case 5:
      slots[j] = 0;
      break;
    case 6:
      objects[j].id.index = -1;
      break;
    case 7:
      objects[j].id.generation = -1;
      break;
    case 8:
      key.generation++;
      break;
    case 9:
      objects[j].id.index++;
      break;
    }
    CHECK(fnd9d670(&world, &key) == (((i >> 8) % 10) == 0 ? objects + j : 0));
    objects[j].id = (Id){j + 3, j};
    slots[j] = objects + j;
    active[j] = 1;
  }
  for (int k = 0; k < 6; k++) {
    U64 begin = now(), total = 0;
    for (int i = 0; i < 1000000; i++) {
      int j = i & 255;
      Id id = {j + 3 + (i % 8 == 0), j};
      total += fnd9d670(&world, &id) != 0;
      total += fnbf79c0(i & 7) == materials + (i & 7) * 408;
    }
    CHECK(total == 1875000);
    print(now() - begin);
  }
  sys(60, 0, 0, 0);
}
__attribute__((force_align_arg_pointer)) void _start(void) { run(); }
