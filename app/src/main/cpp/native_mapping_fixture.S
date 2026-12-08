// Original AArch64 leaf functions; no game code.
#if defined(__aarch64__)
    .text
    .p2align 2
    .global ds2_sdk_fixture_start
    .hidden ds2_sdk_fixture_start
    .type ds2_sdk_fixture_start,%function
ds2_sdk_fixture_start:
    hint #34
    add x0,x0,x1
    ret
    .size ds2_sdk_fixture_start,.-ds2_sdk_fixture_start
    .p2align 2
    .global ds2_sdk_fixture_init
    .hidden ds2_sdk_fixture_init
    .type ds2_sdk_fixture_init,%function
ds2_sdk_fixture_init:
    hint #34
    mov x1,#123
    str x1,[x0]
    ret
    .size ds2_sdk_fixture_init,.-ds2_sdk_fixture_init
    .global ds2_sdk_fixture_end
    .hidden ds2_sdk_fixture_end
ds2_sdk_fixture_end:
#endif
    .section .note.GNU-stack,"",%progbits
