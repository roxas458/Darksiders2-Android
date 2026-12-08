# 0.13.7 Horizon ABI Integration

Module Lab -> Run Horizon ABI fixture. The same test runs on the Linux CI host. Context models X0-X30, SP, PC and NZCV, not a full architectural register save. Each modeled thread has a zero-filled 0x200-byte region; first 0x100 bytes are reserved for the IPC command buffer. No TPIDR changes, real guest TLS allocation, scheduling or thread execution.

The fixture dispatcher uses documented SVC IDs and register conventions for GetSystemTick (0x1e, X0, derived monotonic 19.2 MHz ticks), GetThreadId (0x25, W1 input, W0/X1 output) and CloseHandle (0x16, W0 input/result). Handle model supports registered thread IDs, current-thread pseudo handle and two existing fixture services, not Horizon kernel objects or permissions. InvalidHandle is 0xe401. SendSyncRequest (0x21) checks a fixture session and a bounded descriptor-free HIPC header; it returns an explicit out-of-band unimplemented status rather than inventing guest success. No descriptors, CMIF, domain sessions, service protocols or real IPC. Unsupported calls leave registers unchanged and return Unsupported.

NSO inspection and boot preflight count aligned instruction words matching AArch64 SVC encodings; this is a read-only linear scan, not control-flow disassembly and can match embedded data. No instructions patched, trapped or executed. Game boot remains blocked.

References: https://switchbrew.org/wiki/SVC , https://switchbrew.org/wiki/Thread_Local_Region , https://switchbrew.org/wiki/HIPC , https://switchbrew.org/wiki/Error_codes . CI covers ABI register values, handle lifecycle, tick conversion, local-region isolation, HIPC bounds and unsupported calls. Android execution and original game inputs are unverified.
