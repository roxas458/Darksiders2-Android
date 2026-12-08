# 0.13.8 Horizon Kernel Compatibility

The extended fixture shares the existing KernelFixture handle table. GuestMemory uses an isolated byte vector, fixed simulated base, 8 MiB cap, 2 MiB heap resize granularity and 4 KiB guest pages. Read/write helpers validate the full range and permissions; shrink/regrow zeroes removed bytes. QueryMemory serializes a 40-byte little-endian MemoryInfo into checked guest memory. Queries outside the modeled arena fail; only heap/free states are modeled. No real process mappings, stack aliases, code execution or full Horizon VM semantics.

SVC model: 01 SetHeapSize, 02 SetMemoryPermission, 06 QueryMemory, 11 SignalEvent, 12 ClearEvent, 17 ResetSignal, 18 WaitSynchronization (readable event handles, immediate success or zero-timeout polling), 45 CreateEvent. Events share a signal state across separate read/write handles and are discarded when both close. Wait on unsignaled events with a nonzero timeout returns an explicit out-of-band unsupported status. The model is single-dispatch-thread only, not a scheduler, and does not implement cancellation, mutex arbitration or actual blocking waits. Results and register conventions are partial; some validation codes approximate real kernel behavior. No raw host pointers exposed.

Module Lab -> Run Horizon kernel fixture; CI runs the same native tests and extra range/permission tests. Android runtime and original game inputs remain unverified. Imported game instructions are neither executed nor intercepted. IPC service implementation, actual guest CPU/TLS/scheduler, full linking and graphics remain blockers.

References: https://switchbrew.org/wiki/SVC and https://switchbrew.org/wiki/Error_codes.
