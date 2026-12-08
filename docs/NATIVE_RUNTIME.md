# 0.3.0 runtime foundation

The NSO0 inspector reads a 256-byte header and reports format version, flags, build ID, segment bounds and estimated memory extent. It checks bounds and overlaps, not contents, signatures, hashes, game identity or compatibility. Reference: https://switchbrew.org/wiki/NSO0. Unsupported flags/versions are reported, not loaded.

The Android NDK self-test runs only our compiled C++ code. A private anonymous page is allocated RW, populated, then made read-only; a versioned internal host callback is invoked. No executable page or guest code is created. Failure is reported without launching a game.

Remaining: evaluate upstream runtime availability/licensing, module loading and relocation, guest ABI/services, graphics, and real-device validation. No game code execution is claimed.
