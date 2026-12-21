#pragma once
typedef unsigned char U1;
typedef signed char S1;
typedef unsigned short U2;
typedef unsigned int U4;
typedef int S4;
typedef unsigned long long U8;
typedef long long S8;
typedef __uint128_t U16;
typedef float F4;
typedef double F8;

typedef struct {
    U8 rax, rcx, rdx, rbx, rsp, rbp, rsi, rdi, r8, r9, r10, r11, r12, r13, r14, r15;
    U16 x[8];
    U8 fs;
} Cpu;

// Callback runs through guest RET, including popping its guest return address.
typedef void (*Dispatch)(Cpu *, U8);
void world_update(Cpu *, Dispatch);

#define MEMORY(n) typedef U##n Mem##n __attribute__((aligned(1), may_alias))
MEMORY(1);
MEMORY(2);
MEMORY(4);
MEMORY(8);
#define M1(a) (*(Mem1 *)(U8)(a))
#define M2(a) (*(Mem2 *)(U8)(a))
#define M4(a) (*(Mem4 *)(U8)(a))
#define M8(a) (*(Mem8 *)(U8)(a))

#define SCALAR(n) \
    static inline F##n as_f##n(U##n bits) { \
        return __builtin_bit_cast(F##n, bits); \
    } \
    static inline void set_f##n(U16 *dst, F##n value) { \
        *dst = (*dst & ~(U16)(U##n)-1) | __builtin_bit_cast(U##n, value); \
    }
SCALAR(4)
SCALAR(8)

static inline U4 trunc_i32(double d) {
    return d >= -2147483648. && d < 2147483648. ? (U4)(S4)d : 0x80000000u;
}
