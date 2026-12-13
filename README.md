# Darksiders2-Android

Unofficial Android compatibility research project for Darksiders II: Deathinitive Edition.

## 0.15.0-native-preview — Native port direction

This project targets a standalone Android ARM64 port, not an emulator frontend.
The external Eden launcher experiment has been reverted. The APK remains a
diagnostic preview, not a playable native port.

Preferred path: build and adapt legally available game-engine source for Android.
If source is unavailable, investigate static recompilation / binary adaptation
of legally accessible original ARM64 modules. A feasibility audit must precede
any claim of native execution. Preserve the existing host Unicorn tools as
development diagnostics only; they are not shipped as the game's runtime.
Existing Vulkan, input, audio and native mapping fixtures remain independent.
No original engine execution, translated NVN rendering, or game boot is verified.

See docs/NATIVE_PORT_DIRECTION.md.

## Real-input boot validation (research path)

Stop adding speculative subsystem versions until a real-input report is available.
The latest alpha.11 Android APK remains diagnostic; the combined host runtime
supports partial CPU, IPC, filesystem and GPU command capture, but has not booted
the original game. Run the existing combined stack through one triage entry:

```powershell
py -3 -m pip install -r tools/requirements-cpu-probe.txt
py -3 tools/real_boot.py --exefs "C:\GameData\exefs" --romfs "C:\GameData\romfs" --out boot-report.json
```

On Windows, install Python 3.12, then double-click `RealBoot.cmd` and enter the directory containing exefs and romfs. Alternatively run `RealBoot.cmd --self-test` without game files. The launcher creates an isolated local environment, installs the pinned dependencies if necessary, and writes a timestamped JSON report under boot-reports. Game data and reports are not uploaded automatically.

Use only legally accessible, already unpacked files; no game data is included.
The report lists module build IDs, segment sizes, the first observed blocker,
guest PC/module offset and recent service diagnostics. It does not establish a
correct RTLD startup ABI or prove game boot. Output is diagnostic, not a save
file. CI uses synthetic inputs only. The next code change should target a real
observed blocker; if no legal game inputs are available, that is the current
validation dependency. Android CPU integration and real Maxwell-to-Vulkan
execution remain separate major milestones.

## 0.14.0-alpha.2 — Main Menu Integration: host CPU backend evaluation

A separate developer-only Python tool uses Unicorn 2.1.4 AArch64 emulation to probe the text start of one already accessible NSO, map validated segments and a synthetic stack, and stop on SVC, return sentinel, CPU/memory error or strict execution budget. No guest syscall is forwarded, no relocations applied, no menu rendered. The APK remains diagnostic; Unicorn is not linked or redistributed in it. The standalone host workflow tests a synthetic NSO and publishes JSON. See docs/HOST_CPU_BACKEND.md.

## 0.14.0-alpha.1 — Main Menu Integration preview (menu not reached)

Adds a unified host readiness and game data preflight screen, stronger gating of data preflight on successful temporary native binding and constructor planning, and a tiny instruction-level AArch64 interpreter for built-in fixtures that routes decoded SVC instructions into the Horizon model. This is a preparatory alpha, not original menu integration. No original executable or rendering backend is connected. Original Play remains disabled.

## 0.13.10 — Horizon Filesystem Compatibility (read-only diagnostic)

Adds a SAF-backed RomFS resource adapter, a project-local ds2:rom IPC service with file/directory sessions, 64-bit sizes and offsets, seek, sequential reads, directory snapshots and a restricted single A/B map-alias descriptor. Boot preflight probes a selected nonempty file through native IPC and verifies guest buffer bytes against direct SAF reads. No real fsp-srv, raw RomFS archive parsing, writes or guest execution. Android provider compatibility remains unverified.

## 0.13.9 — Horizon IPC & System Services (fixture subset)

Adds bounded HIPC/CMIF request and response framing, PID-special-header parsing, moved session handles, sm: fixture registration and GetServiceHandle. ConnectToNamedPort and SendSyncRequest now route modeled requests to project-local ds2:fs and ds2:sys services. The read-only filesystem fixture reads only the existing synthetic resource; no fsp-srv, real RomFS, descriptor buffers, domains, TIPC or game execution. Unsupported/malformed messages return explicit diagnostic statuses.

## 0.13.8 — Horizon Kernel Compatibility (fixture model)

Adds an 8 MiB bounded guest heap model, 4 KiB page permissions, memory queries and paired event handles. The fixture dispatcher models SetHeapSize, SetMemoryPermission, QueryMemory, CreateEvent, SignalEvent, ClearEvent, ResetSignal and event-only WaitSynchronization polling. No executable guest memory, blocking scheduler or actual guest SVC interception. Host and Android fixture tests use simulated guest addresses, not raw host pointers.

## 0.13.7 — Horizon ABI Integration (fixture foundation)

Adds an aligned SVC encoding inventory for staged NSO text, a modeled AArch64 register context and isolated 0x200-byte thread-local regions. A limited fixture dispatcher models GetSystemTick, GetThreadId and CloseHandle using documented register conventions, a 19.2 MHz derived clock and InvalidHandle results. Fixture service handles connect to the existing host registry; SendSyncRequest validates a descriptor-free HIPC header only and explicitly remains unimplemented. No guest SVC interception, CPU TLS switching, real IPC services or original execution.

## 0.13.6 — Native Module Initialization

Adds a read-only constructor plan using DT_INIT and relocated DT_INIT_ARRAY candidates, dependency ordering, code-range checks and bounded arrays. A separate trusted ARM64 fixture tests dependency-first initialization, ordered callbacks, once-only behavior, reverse cleanup and host TLS isolation. No original constructor invocation or guest TLS ABI. Imported NSO images remain non-executable; game boot is blocked.

## 0.13.5 — Native Symbol Resolution (data-only)

Adds a bounded multi-module name registry and binding planner for ordinary ELF64 symbols, unique strong/weak matching, local/protected definitions, missing weak zero and ABS64/GLOB_DAT/JUMP_SLOT plus relative records. JNI stages all admitted images simultaneously, validates target/provider ranges, writes actual native data addresses, verifies values and seals read-only. Boot preflight attempts the plan only on a complete admitted set within 64 MiB image budget. No executable mapping, guest lookup scope/version semantics, TLS, initializers or game entry. Diagnostic linking is not proof of correct guest linking.

## 0.13.4 — Native NSO Integration (non-executable)

Connects staged NSO segments to a bounded JNI native mapping with guard pages, host page-size handling, byte-for-byte transfer verification and BSS zero checks. The analyzed RELA RELATIVE and standard RELR entries can be applied to the temporary non-executable native image using its actual mapped base, with range/duplicate validation. All mapped pages are sealed read-only and unmapped. No guest symbol-dependent relocation, initializers, executable permissions or original game execution. Shared host pages are reported, not treated as executable segment permission compatibility. Device and game inputs remain unverified.

## 0.13.3 — Native Module Mapping

Adds a native mapping class for fixed trusted fixtures, with OS page-size awareness, guard pages, separate text/constants/data and zero initialization. Two built-in AArch64 modules are staged in real independent mappings, linked via a native import pointer and relative constant pointer, sealed RX/R/RW and called. The SDK fixture initializer writes 123; the expected cross-module result is 42 twice. Host CI checks mapping lifecycle and bounds without executing fixture bytes. Android execution is unverified. Imported NSO files remain data-only; no generic guest mapping/linking or game boot.

## 0.13.2 — Advanced Module Relocation

Adds standard ELF64 RELR direct/bitmap decoding and read-only target validation, a simulated page-aligned address plan, DT_INIT/DT_INIT_ARRAY bounds diagnostics, and a two-module synthetic relocation fixture with strong/weak matching and transactional data-only GOT/RELA/RELR writes. Imported NSO bytes remain unchanged and non-executable. No actual guest mapping, symbol scope/version semantics, initialization or game execution.

## 0.13.1 — Advanced Dynamic Linking (analysis and synthetic relocation fixture)

Adds bounded ELF64 dynamic symbol and RELA/PLT table analysis using SysV/GNU hash-derived symbol counts. Boot preflight reports import/export name candidates and missing or ambiguous symbols across successfully analyzed modules. A separate original data-only fixture tests AArch64 RELATIVE, ABS64, GLOB_DAT and JUMP_SLOT arithmetic with simulated addresses. Actual guest linking, symbol version/scope semantics, RELR, initializers, Horizon ABI and game execution remain unsupported.

## 0.13.0 — Game Boot (read-only preflight)

Adds a boot preflight screen that discovers exefs/romfs under the selected folder, stages individual bounded NSO candidates, reads MOD0 metadata, matches declared dependencies by filename/SONAME, detects missing or ambiguous dependencies and cycles, and probes a readable RomFS resource through SAF. Saves a local boot log. No guest dynamic linker, real RomFS mount, SVC/IPC, NVN translation or game entry invocation. Game launch remains blocked; passing preflight is not game boot.

## 0.12.0 — Game Runtime Integration (diagnostic coordinator)

Adds a runtime manager that sequences NSO staging, trusted ARM64 execution, host services, Vulkan resource checks and a native input/PCM fixture. Native check functions are shared with the existing module lab. Fresh read-only game folder preflight reports plausible NSO headers, and selected module inspection now reads MOD0 dynamic metadata (DT_NEEDED/SONAME and relocation sizes). These are diagnostic results, not a linked guest runtime. Original game execution remains blocked even when every fixture passes.

## 0.11.0 — NVN Graphics Compatibility (Vulkan resource foundation)

Adds a bounded internal graphics command plan and offscreen Vulkan fixture: RGBA8 texture and color-target images, staging buffers, memory allocation/binding, image layout transitions, upload/clear/copy/readback with byte-for-byte verification. CI tests command-plan validation; actual GPU execution requires a device. No NVN ABI, Maxwell shader translation, guest texture layouts, guest command stream decoding or original game graphics are implemented.

## 0.10.0 — Nintendo Switch OS Compatibility (host foundation)

Adds a C++ host-service dispatcher and fixture tests for service handles, bounded memory buffers, a synthetic read-only filesystem, host threads, thread-local values, monotonic time, manual-reset events and POSIX-to-project error mapping. The Android Module Lab can run the same suite as CI. This is a project-local ABI, not a Horizon kernel or IPC implementation; no SVC interception, guest TLS layout, actual RomFS mount or original game execution.

## 0.9.0 — Native Module Execution

Adds an isolated, built-in original AArch64 execution fixture. Copies its own position-independent instructions into a private mapping, stages constants and context, applies two fixture relocations (relative pointer and allowlisted host import), then applies RX/R/RW permissions and calls the entry point. Expected result is 42. CI tests relocation bounds and builds ARM64; execution must be validated on an Android device. No externally supplied bytecode is executed. Imported NSO modules remain data-only; Nintendo Switch ELF/MOD0 relocations, exports, dependencies, OS services and original game boot are not implemented.

## 0.8.0 — NSO Module Loader

Adds a bounded data-only NSO loader for a selected accessible module: raw/LZ4 segments, memory layout, zeroed BSS and header-requested SHA-256 checks. A synthetic fixture and unit tests exercise the loader. No executable memory, relocations, dependency resolution, Switch OS services or game execution. Module size limits are diagnostic, not full game compatibility.

## 0.7.0 — Interface & Settings

Adds a unified launcher/settings screen, persisted FPS cap (30/60/display sync), requested Vulkan surface scale (50/75/100%), media volume and touch settings. Preferences apply to the existing diagnostics; game launch is explicitly disabled. Shareable diagnostic summary excludes raw game-file paths. Device behavior remains unverified.

## 0.6.0 — Mobile Touch Controls

Adds a landscape input diagnostic with independent virtual movement/look sticks, pointer-ID multitouch tracking, twelve digital controls, physical Android gamepad axes/buttons, persisted sensitivity and opacity, and a synchronized C++ input snapshot via JNI. Input is reset on cancellation, focus loss, pause and device removal. The original game's input API is not integrated; device testing remains necessary.

## 0.5.0 — Audio & Cinematics

Adds a native AAudio PCM16 streaming diagnostic with a quiet three-second synthetic tone, negotiated sample rate and buffer reporting, volume and audio-focus handling. A separate local video diagnostic uses Android VideoView/MediaPlayer for platform-supported video/audio playback and synchronization. No game audio banks, proprietary cinematic formats or guest audio API are integrated. Device playback is unverified.

## 0.4.0 — Vulkan Rendering

Adds a separate native Vulkan graphics diagnostic: physical GPU selection, Android surface, FIFO swapchain, GLSL-to-SPIR-V shaders, graphics pipeline and rotating synthetic triangle. This is not a game renderer. No NVN translation, textures, depth buffers or game code integration. Device execution and performance are unverified.

## 0.3.0 — Native ARM64 Runtime

Adds read-only NSO header inspection and an NDK-compiled ARM64 self-test: anonymous memory allocation, RW-to-R protection, a versioned host callback and compiled test entry. No imported module is mapped or executed. No Switch OS ABI or graphics translation is implemented. The self-test must run on a real ARM64 Android device; build success alone does not establish runtime success.

## Game Data Integration

Diagnostic Android app, not a playable port. Android 13+, ARM64, JNI and Vulkan loader probe. The system folder picker grants read-only access to user-owned files. The app scans names, sizes and headers, optionally computes SHA-256 over full files, and saves an inventory locally. No files are copied or uploaded.

Choose a directory of already accessible, legally obtained game files. Container formats (NSP/XCI/NCA) are not supported. Platform detection is heuristic; identity and exact version are unverified. Hashes are an inventory baseline, not authenticity or completeness verification. No external runtime, proprietary file extraction, game execution or game rendering is implemented.

## Build
Install JDK 17, Gradle 8.9, Android SDK 35, NDK 27.2.12479018 and CMake 3.22.1.
Run `gradle :app:testDebugUnitTest :app:assembleDebug`.
APK: `app/build/outputs/apk/debug/app-debug.apk`.
GitHub Actions runs tests and uploads the debug APK.

## Device test
Install on an ARM64 Android device. Select a folder, scan, optionally hash, restart and verify the saved report. Forget the folder to revoke the app's persisted read permission and delete its local report.

No proprietary assets or keys are distributed. Dependency licensing and runtime feasibility remain to be verified.
