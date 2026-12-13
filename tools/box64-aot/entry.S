// Only x0..x18 are caller-saved under AAPCS64. Keep Box64's emulator,
// x87 PC, guest GPRs and LR live. regions.c uses no vector registers.
.text
.macro save_guest
    stp x0, x7, [sp, #-96]!
    stp x10, x11, [sp, #16]
    stp x12, x13, [sp, #32]
    stp x14, x15, [sp, #48]
    stp x16, x17, [sp, #64]
    stp x18, x30, [sp, #80]
.endm
.macro restore_guest
    ldp x18, x30, [sp, #80]
    ldp x16, x17, [sp, #64]
    ldp x14, x15, [sp, #48]
    ldp x12, x13, [sp, #32]
    ldp x10, x11, [sp, #16]
    ldp x0, x7, [sp], #96
.endm

.global pabox_neighbors
.type pabox_neighbors,%function
pabox_neighbors:
    save_guest
    mov x0, x15
    mov x1, x23
    mov x2, x22
    mov w3, w25
    mov x4, x16
    mov x5, x24
    bl pabox_cell
    cmp x24, w25, uxtw
    csel x24, x0, x24, eq
    csel x25, x0, x25, eq
    str x1, [sp, #16]   // guest RAX
    restore_guest
    ret

.global pabox_navigate
.type pabox_navigate,%function
pabox_navigate:
    save_guest
    mov x0, x13
    mov x1, x15
    mov x2, x14
    bl pabox_navigation
    restore_guest
    ret

// The following fragments are copied into the dynarec block. All branches
// stay inside the fragment or go to the instruction immediately after it.
.section .rodata
.p2align 2

// Get material by signed type, falling back to definition zero.
.global pabox_material, pabox_material_end
pabox_material:
    mov w8, #0xdeec
    nop
    and x9, x17, #0xffffffff
    movk w8, #0x157, lsl #16
    mov w1, #0x198
    ldr w8, [x8]
    umull x9, w9, w1
    mov w1, #0x3250
    movk w1, #0x156, lsl #16
    cmp w8, w17
    mov w8, #-1
    ldr x1, [x1]
    ccmp w17, w8, #4, gt
    csel x8, x9, xzr, gt
    add x10, x8, x1
pabox_material_end:

// Read the live material count without changing flags.
.global pabox_count, pabox_count_end
pabox_count:
    mov w8, #0xdeec
    movk w8, #0x157, lsl #16
    ldr w10, [x8]
pabox_count_end:

// Validate the world slot, occupancy and serial number. x17 = world, x16 = ID.
.global pabox_object, pabox_object_end
pabox_object:
    nop
    mov x9, xzr
    ldr w8, [x16, #4]
    tbnz w8, #0x1f, .Lobject_92
    mov w1, #0x46a4
    ldr w1, [x17, x1]
    cmp w8, w1
    b.ge .Lobject_92
    ldr x9, [x17, #0x46b0]
    ldrb w9, [x9, x8]
    cbz w9, .Lobject_100
    ldr x9, [x17, #0x46a8]
    ldr x9, [x9, x8, lsl #3]
    cbz x9, .Lobject_92
    ldp w2, w3, [x9, #0x38]
    ldr w1, [x16]
    mov w4, #-1
    cmp w2, w1
    ccmp w1, w4, #4, eq
    ccmp w3, w4, #4, ne
    ccmp w2, w4, #4, ne
    ccmp w3, w8, #0, ne
    csel x9, x9, xzr, eq
.Lobject_92:
    mov x10, x9
    b .Lobject_108
.Lobject_100:
    mov x9, xzr
    mov x10, x9
.Lobject_108:
pabox_object_end:

// Skip initial empty slots, retaining the last slot for the original loop.
.global pabox_slot, pabox_slot_end
pabox_slot:
    nop
    tst x10, #0xfffffffe
    b.eq .Lslot_24
    ldr x2, [x23, #0x10]
    ldrb w8, [x2]
    cbz w8, .Lslot_28
.Lslot_24:
    b .Lslot_100
.Lslot_28:
    and x1, x10, #0xffffffff
    sub x8, x1, #1
    cmp x8, #1
    b.eq .Lslot_76
    mov x9, xzr
    sub x1, x1, #2
    add x2, x2, #1
.Lslot_56:
    ldrb w3, [x2, x9]
    cbnz w3, .Lslot_88
    add x9, x9, #1
    cmp x1, x9
    b.ne .Lslot_56
.Lslot_76:
    mov x24, x8
    mov x25, x8
    b .Lslot_100
.Lslot_88:
    add x8, x9, #1
    mov x24, x8
    mov x25, x8
.Lslot_100:
pabox_slot_end:
.section .note.GNU-stack,"",%progbits
