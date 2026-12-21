// Isolated driver comparison, not a game FPS benchmark. External bodies
// use deterministic return values; no game session, files, accounts or save data are used.
#include "abi.h"
#include "constants.h"
extern void *mmap(void *, U8, int, int, int, long);
extern int printf(const char *, ...);
extern int fflush(void *);
extern int clock_gettime(int, long *);
extern void _exit(int) __attribute__((noreturn));

enum { N = 5635 };
static _Alignas(16) U1 world[0x5000], app[0x2000], table[408*400];
static _Alignas(16) U1 objects[N][8192], active[N], vt[4][512], totals[64];
static U8 slots[N];
static U8 now(void) {
    long t[2];
    if (clock_gettime(3, t)) _exit(80);
    return (U8)t[0]*1000000000 + t[1];
}
#ifdef __aarch64__
static _Alignas(16) U1 stack[16384], tls[128];
static Cpu cpu;
#ifdef COUNT_BOUNDARIES
// Separate binary so instrumentation never participates in the timing run.
static U8 calls, entries, nested;
static unsigned depth;
void cluster_enter(void) {
    if (depth++ == 0) ++entries;
}
void cluster_leave(void) {
    if (!depth) _exit(84);
    --depth;
}
static struct { U8 pc, total; } sites[1024];
static void record_site(U8 pc) {
    unsigned i = pc & 1023;
    for (unsigned n=0; n<1024; ++n, i=(i+1)&1023) {
        if (!sites[i].pc || sites[i].pc == pc) {
            sites[i].pc = pc;
            ++sites[i].total;
            return;
        }
    }
    _exit(83);
}
#endif
static void dispatch(Cpu *c, U8 target) {
#ifdef COUNT_BOUNDARIES
    ++calls;
    if (depth) ++nested;
    record_site(M8(c->rsp));
#endif
    if (target == 0x667410) _exit(81);
    if (target == 0xdd8530) c->x[0] = 0;
    c->rax = target == 0xce5e30 ? 0x1500000 : 0;
    c->rsp += 8;
}
static void tick(void) {
    cpu.rsp = (U8)(stack+sizeof(stack)-8);
    cpu.fs = (U8)tls;
    cpu.rdi = (U8)world;
    cpu.x[0] = 0x3d4ccccd;
    world_update(&cpu, dispatch);
}
#else
extern void original(void *, float);
static void tick(void) { original(world, .05f); }
#endif

static int bench(void) {
#ifdef __aarch64__
    // A hint, never MAP_FIXED: refuse to overwrite any existing mapping.
    void *base = (void *)0x1000000;
    if (mmap(base, 0x600000, 3, 0x22, -1, 0) != base) return 82;
#endif
    init_constants();
    M8(0x14c9fc0) = (U8)app;
    M8(app+0x198) = (U8)world;
    M8(0x157dac8) = (U8)world;
    M8(0x1563250) = (U8)table;
    M4(0x157deec) = 400;
    M4(world+0x8c) = 0x3f800000;
    M8(world+0x46a8) = (U8)slots;
    M8(world+0x46b0) = (U8)active;
    M8(world+0x1cf0) = (U8)totals;
    M1(world+0x4829) = 1;
    for (unsigned i=0; i<28; i++) M4(0x1576168+i*48) = 0x40000000;
    M4(0x1555fec) = 8;
    M8(0x1556000) = 0x1500000;
    for (unsigned i=0; i<8; i++) M1(0x1500064+i*112) = 4;
    for (unsigned j=0; j<4; ++j)
        for (unsigned i=0; i<512; i+=8)
            M8(vt[j]+i) = 0x650000;
    M8(vt[1]+0x20) = 0xc89460;
    M8(vt[2]+0x20) = 0xbd1ef0;
    for (int i=0; i<400; i++) {
        M8(table+408*i+0x98) = i%31 == 0 ? 4096 : 2;
    }
    for (int i=0; i<N; i++) {
        slots[i] = (U8)objects[i];
        active[i] = i%13 != 0;
        unsigned actor = i%5 == 0 ? 1 : (i%10 == 1 ? 2 : 0);
        M8(slots[i]) = (U8)vt[actor];
        M4(slots[i]+0x40) = i%5 == 0 ? 109 : (i%10 == 1 ? 107 : (i*71)%400);
        M4(slots[i]+0x68) = i%3 == 0 ? 0x3f000000 : 0;
        M4(slots[i]+0x338) = M4(slots[i]+0x33c) = (U4)-1;
        M4(slots[i]+0xa54) = i%9;
        M4(slots[i]+0xad0) = i%12;
        if (actor) {
            M8(slots[i]+0xbf8) = (U8)-1;
            U8 needs = slots[i] + (actor == 1 ? 0xdc0 : 0xa18);
            M8(needs) = (U8)vt[3];
            M8(needs+0x20) = slots[i];
            M8(needs+0x28) = slots[i]+0x1400;
            M4(needs+0x34) = 5;
            M4(needs+0x40) = i & 1;
            for (int k=1; k<5; ++k) {
                U8 item = slots[i]+0x1500+k*128;
                M8(slots[i]+0x1400+k*8) = item;
                M4(item+0x20) = k;
                M4(item+0x30) = 0x40000000;
            }
        }
    }
    for (int mode=0; mode<2; mode++) {
        M8(0x1583248) = mode ? (U8)app : 0;
        M4(world+0x46a4) = N;
        for (int i=0; i<48; i++) tick();
#ifdef COUNT_BOUNDARIES
        for (unsigned i=0; i<1024; ++i) sites[i].total = 0;
#endif
        for (int j=0; j<5; j++) {
#ifdef COUNT_BOUNDARIES
            calls = entries = nested = 0;
#endif
            U8 begin=now();
            for (int i=0; i<120; i++) tick();
            U8 dt=(now()-begin)/120;
#ifdef COUNT_BOUNDARIES
            if (depth) _exit(85);
            printf("BOUNDARY mode=%d entries=%llu nested=%llu\n", mode, entries, nested);
            printf("CALLS mode=%d total=%llu ticks=120\n", mode, calls);
#endif
            U4 check=0;
            for (int k=0x4894; k<=0x48cc; k+=4) check = check*31 + M4(world+k);
            for (int k=1; k<=4; k++) check = check*31 + M4(totals+4*k);
            for (int i=0; i<N; i+=5) check = check*31 + M4(slots[i]+0xdc0+0x3c);
            printf("WORLD mode=%d ns=%llu counts=%u time=%llx\n",mode,dt,check,M8(world+0x80));
        }
#ifdef COUNT_BOUNDARIES
        for (unsigned i=0; i<1024; ++i) {
            if (sites[i].total)
                printf("SITE mode=%d return=%llx total=%llu\n", mode, sites[i].pc, sites[i].total);
        }
#endif
    }
    fflush(0);
    return 0;
}
#ifdef __aarch64__
int main(void) { return bench(); }
#else
__attribute__((force_align_arg_pointer,noreturn)) void run(void) { _exit(bench()); }
#endif
