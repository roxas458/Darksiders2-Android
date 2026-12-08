// Trusted built-in lifecycle fixture functions, AArch64 only.
#if defined(__aarch64__)
    .text
    .p2align 2
    .global ds2_init_start
    .hidden ds2_init_start
    .type ds2_init_start,%function
ds2_init_start:
    hint #34
    ldr x1,[x0]
    add x1,x1,#1
    str x1,[x0]
    ret
    .size ds2_init_start,.-ds2_init_start
    .p2align 2
    .global ds2_init_array
    .hidden ds2_init_array
    .type ds2_init_array,%function
ds2_init_array:
    hint #34
    ldr x1,[x0]
    mov x2,#10
    madd x1,x1,x2,xzr
    add x1,x1,#2
    str x1,[x0]
    ret
    .size ds2_init_array,.-ds2_init_array
    .p2align 2
    .global ds2_init_fini
    .hidden ds2_init_fini
    .type ds2_init_fini,%function
ds2_init_fini:
    hint #34
    mov x1,#0
    str x1,[x0]
    ret
    .size ds2_init_fini,.-ds2_init_fini
    .global ds2_init_end
    .hidden ds2_init_end
ds2_init_end:
#endif
    .section .note.GNU-stack,"",%progbits
