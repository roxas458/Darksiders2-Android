# Native Android port: scope and acceptance gates

Goal: standalone Android arm64-v8a execution of the original game engine,
using Android-compatible platform services and Vulkan rendering, without a
separately installed Switch emulator. No original copyrighted game content
is included.

1. Establish lawful access to engine source and build rights, or accessible
   original ARM64 executable modules for a static binary adaptation study.
   Neither is presently available to this project for real-input validation.
2. Determine ABI, relocations, imported services, TLS, executable code model
   and graphics dependencies from actual inputs. ARM64 alone does not ensure
   Android compatibility. Do not execute arbitrary imported modules directly
   in an Android app process.
3. Choose a feasible source-port or static adaptation architecture based on
   that audit. Reuse Android NDK, Vulkan, AAudio and input foundations where
   applicable. Existing CPU/IPC and GPU capture models are research tools,
   not a native game engine.
4. Validate the first original engine execution, then real menu rendering,
   gameplay, audio, input, saves and device performance. Each gate requires
   actual evidence, not synthetic tests alone.

The 0.15.0 external Eden experiment is reverted; no emulator launcher or
external Eden package requirement remains. The previous Android and host
research code is preserved. The Android versionCode increases to 36 so a
previous debug installation can be updated with the same signing key.
