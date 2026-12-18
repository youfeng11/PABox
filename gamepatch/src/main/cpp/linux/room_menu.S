/* The Jailhouse 1.02, fixed-address ET_EXEC. Loaded into the last RX padding
 * at 0x12b6200. No symbols need relocating at install time. Only the menu
 * builder looks up the optional shim, once per rebuild, never per frame. */
.text
.set callbacks, 0x158fb48   /* one new zero-filled pointer at the end of .bss */
.set clear_tag, 0x5041524d  /* IconBoxItem user data, +0x14 */

.macro resume address
    mov $\address, %r11d
    jmp *%r11
.endm

/* Build_Designation, after sorting/filtering, before the AddIcon loop.
 * r13 = toolbar, stack + 8 = IconBox. The loop uses a 12-byte IconData. */
    xor %edi, %edi
    lea name(%rip), %rsi
    mov $0x668e70, %eax     /* dlsym@plt */
    call *%rax
    mov %rax, callbacks
    xor %ebp, %ebp
    xor %r12d, %r12d
    test %rax, %rax
    jz 1f
    mov %r13, %rdi
    mov 8(%rsp), %rsi
    call *(%rax)
    test %eax, %eax
    jz 1f
    inc %ebp
    mov $12, %r12d
1:  resume 0x7a27e0

/* BuildToolbar::RenderEvent, IconBoxItem branch only. */
.org 0x50
    cmpl $clear_tag, 0x14(%r12)
    jne 2f
    mov callbacks, %rax
    test %rax, %rax
    jz 2f
    mov %r15, %rdi
    mov %rbx, %rsi
    call *8(%rax)
    resume 0x7af50c
2:  resume 0x7af7a0

/* BuildToolbar::InputEvent, after native hit testing and LeftClick().
 * Skip room selection and analytics only for our synthetic item. */
.org 0xa0
    cmpl $clear_tag, 0x14(%rbx)
    jne 3f
    mov callbacks, %rax
    test %rax, %rax
    jz 3f
    call *16(%rax)
    resume 0x7afde6
3:  mov $0x7a4130, %eax     /* displaced SelectIcon */
    call *%rax
    resume 0x7afffd
name:
    .asciz "pabox_room_menu"
