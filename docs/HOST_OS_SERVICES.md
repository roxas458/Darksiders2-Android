# 0.10.0 — host service foundation

Module Lab -> Run host OS service tests. The same C++ fixture suite runs on the Linux CI host and can run through JNI on ARM64 Android.

Implemented: typed project-local requests, service registry (fixture.fs and fixture.memory), nonreused handles with a 64-object limit, read-only in-memory fixture file with read/seek/EOF, 1 MiB zero-filled memory buffer budget, bounded reads/writes, host std::thread and thread_local value tests, monotonic nanoseconds, manual-reset condition-variable event, and POSIX error to project status translation. The filesystem cannot access host paths or imported game data. No external input is passed to the test dispatcher. No guest code executes.

Limitations: not Horizon syscall numbers, not actual Nintendo Result encodings, no HIPC/CMIF, no guest handle table/VM map semantics, no guest thread creation, no guest TLS layout, no kernel object rights or scheduling, no service protocol or real RomFS integration. All operations are synchronous project-local calls except the host thread/event test. The next steps require research and validation of guest ABI, actual module imports, and graphics compatibility.

CI checks success and rejection paths, memory and handle budgets, invalid offsets, stale handles, read-only file, service lookup, TLS isolation, event timeout and monotonic time. The Android run is not yet verified.
