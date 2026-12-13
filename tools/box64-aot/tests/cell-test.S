.text
.globl cell_test_entry
.type cell_test_entry,%function
cell_test_entry:
    stp x29,x30,[sp,#-16]!
    stp x22,x23,[sp,#-16]!
    stp x24,x25,[sp,#-16]!
    mov x15,x0
    mov x23,x1
    mov x22,x2
    mov x25,x3
    mov x24,x4
    ldr x16,[x1,#8]
    add x16,x16,x3,lsl #3
    stp x0,x7,[sp,#-16]!
    stp x16,x17,[sp,#-16]!
    stp x5,x6,[sp,#-16]!
    bl pabox_neighbors
    ldp x5,x6,[sp],#16
    ldp x16,x17,[sp],#16
    ldp x0,x7,[sp],#16
    str x24,[x5]
    mov x0,x25
    mov x1,x10
    ldp x24,x25,[sp],#16
    ldp x22,x23,[sp],#16
    ldp x29,x30,[sp],#16
    ret
.size cell_test_entry,.-cell_test_entry
.section .note.GNU-stack,"",%progbits
