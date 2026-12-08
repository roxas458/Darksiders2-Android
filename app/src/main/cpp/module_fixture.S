// Original, self-contained AArch64 fixture. No imported game instructions.
#if defined(__aarch64__)
    .text
    .p2align 2
    .global ds2_fixture_start
    .hidden ds2_fixture_start
    .type ds2_fixture_start, %function
ds2_fixture_start:
    hint #34
    stp x29, x30, [sp, #-16]!
    mov x29, sp
    // x0 points to the fixture context, not a Nintendo Switch ABI object.
    ldr x16, [x0, #0]
    ldr x1, [x0, #16]
    ldr x1, [x1]
    ldr x0, [x0, #8]
    blr x16
    ldp x29, x30, [sp], #16
    ret
    .global ds2_fixture_end
    .hidden ds2_fixture_end
ds2_fixture_end:
    .size ds2_fixture_start, ds2_fixture_end-ds2_fixture_start
#endif
    .section .note.GNU-stack,"",%progbits
