.text
.globl slot_test_entry
.type slot_test_entry,%function
slot_test_entry:
    stp x29,x30,[sp,#-16]!
    stp x23,x24,[sp,#-16]!
    str x25,[sp,#-16]!
    stp x1,x2,[sp,#-16]!
    str x3,[sp,#-16]!
    mov x23,x1
    mov x10,x2
    mov x24,xzr
    mov x25,xzr
    blr x0
    ldr x3,[sp],#16
    ldp x1,x2,[sp],#16
    cmp x23,x1
    cset x4,ne
    cmp x10,x2
    cinc x4,x4,ne
    stp x24,x25,[x3]
    str x4,[x3,#16]
    ldr x25,[sp],#16
    ldp x23,x24,[sp],#16
    ldp x29,x30,[sp],#16
    ret
.size slot_test_entry,.-slot_test_entry
.section .note.GNU-stack,"",%progbits
