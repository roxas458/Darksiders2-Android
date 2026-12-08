# 0.9.0 native module execution fixture

Open NSO Module Loader -> Run trusted ARM64 execution test. The app builds its own small position-independent assembly function into the native library. It copies only that fixed code into a three-page anonymous mapping, sets up constant and writable context pages, resolves the built-in fixture_add_v1 import and applies a relative pointer relocation. Final page permissions are RX/R/RW, never RWX. It invalidates the instruction cache and invokes the built-in entry. The expected result is 42. The mapping is released after the call.

The custom relocation records are not a Nintendo Switch dynamic linker. No external file, NSO image, user-controlled address or symbol is accepted by the execution JNI entry. Java NSO staging is independent and non-executable. No generic export/import resolution, MOD0 parsing, game ABI, TLS, system services or game boot. Android executable-memory policy/driver/device behavior may reject the test. Native CPU faults are not caught by C++ exceptions; this is a fixed fixture, not a guest sandbox.

CI checks valid relative/import relocations and rejects non-writable, misaligned, out-of-bounds, invalid addend and unresolved targets. Real-device test: run twice, verify PASS and result 42, then return to launcher. Build success is not proof of actual execution.
