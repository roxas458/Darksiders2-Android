# 0.12.0 runtime manager

Run integrated fixture suite: sequentially stage original synthetic NSO bytes, execute the built-in ARM64 fixture, run host OS services, perform Vulkan GPU transfer verification and connect a synthetic native input snapshot to PCM gain. Each phase reports typed pass/fail, and original game readiness stays blocked regardless of fixture results. The native execution/graphics checks are shared with Module Lab. Audio device playback, touch/gamepad hardware and actual game binding are not part of this suite. Native faults or stalled GPU cleanup can still terminate/block the process; cancel discards results and interrupts between checks, not arbitrary native calls.

Check selected game folder performs a fresh read-only inventory using the existing persisted SAF permission. It reports NSO header status and estimated image sizes, not authenticity, full module validation or dependencies. Module Lab parses selected staged NSO MOD0 metadata: signed relative header/dynamic offsets, bounded ELF64 dynamic records and file-backed DT_STRTAB strings, up to 128 DT_NEEDED names, SONAME and RELA/PLT/RELR size tags. Missing or unsupported metadata is reported, not treated as an empty dependency graph. No imports resolved, no relocation table applied. Some modules omit DT_NEEDED and use platform-specific linking; the metadata is not a full dependency graph.

References: https://switchbrew.org/wiki/MOD and https://switchbrew.org/wiki/Rtld. No game assets or proprietary code included.

Next blockers: real guest dynamic linking, Horizon ABI/SVC/IPC, NVN/Maxwell translation, game resource integration and on-device validation. No playable build. CI tests metadata fixtures and verifies that passing the diagnostic suite never enables game launch.
