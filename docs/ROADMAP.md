# Roadmap

0.1.0–0.13.0: Android diagnostic foundation, NSO staging, trusted execution fixtures, host services, Vulkan resource checks, MOD0 metadata and read-only boot preflight. Original game execution remains blocked.

Milestone history and conditional next steps:
- 0.8.0 NSO Module Loader: validate and stage modules, test synthetic fixtures.
- 0.9.0 Native Module Execution: demonstrate execution of an owned test module.
- 0.10.0 Switch OS Compatibility: ABI and services.
- 0.11.0 NVN Graphics Compatibility: evaluate graphics translation.
- 0.12.0 Game Runtime Integration.
- 0.13.0 Game Boot preflight (not game execution).
- 0.13.1 ELF64 symbol/RELA analysis and synthetic relocations (not a guest linker).
- 0.13.2 Standard RELR analysis, simulated module layout and two-module relocation fixture.
- 0.13.3 Real native mappings and cross-module calls for fixed original ARM64 fixtures.
- 0.13.4 JNI NSO staging in real non-executable mappings and relative-only relocation diagnostics.
- 0.13.5 Multi-module native data binding, bounded symbol registry and relocation validation.
- 0.13.6 Constructor planning and trusted module lifecycle fixture.
- 0.13.7 Horizon ABI fixture dispatcher, thread-region model and read-only SVC inventory.
- 0.13.8 Bounded guest heap and event polling model, extended fixture SVCs.
- 0.13.9 HIPC/CMIF framing, SM fixture registry and read-only service sessions.
- 0.13.10 SAF RomFS adapter, project-local file/directory sessions and A/B-buffer probe.
- Before main menu: verify real game data, implement guest dynamic linking, Horizon ABI and graphics translation, and validate original entry point.
- 0.14.0-alpha.1 Main Menu Integration preview: integrated readiness and instruction-level fixture; original menu not reached.
- 0.14.0-alpha.2 Separate Unicorn host CPU backend evaluation with bounded real-NSO text-start probe; Android backend not integrated.
- 0.14.0 Main Menu Integration: original game boot, original first menu frame and input response verified on Android. Do not mark complete based on fixtures.
- 0.15.0 Native Gameplay.
- 0.16.0 Performance Optimization.
- 0.17.0 Stability.
- 0.18.0 Release Candidate.
- 1.0.0 Android Release only after actual game and device validation.

Milestone versions indicate scope, not percentage completion. External runtime licensing and access to legally obtained game data must be resolved. No guaranteed playable release.
