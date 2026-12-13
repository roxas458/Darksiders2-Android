# Accelerated Runtime Integration (0.15.0)

This release adds an original Android launcher adapter to an independently
installed Eden emulator, not an embedded CPU/GPU engine. Upstream is
https://git.eden-emu.dev/eden-emu/eden/ (GPL-3.0-or-later). No upstream code or
binary, firmware, keys or game assets are bundled or fetched by this project.
No affiliation with upstream is implied. The diagnostic runtime remains intact.

The adapter checks the exported EmulationActivity in supported Eden mainline,
legacy and nightly packages. The upstream Android manifest declares ACTION_VIEW
for content URIs with application/octet-stream; the upstream Gradle configuration
defines the package IDs. The mirror reference is
https://github.com/eden-emulator/mirror/tree/master/src/android/app .
When the user explicitly selects a local document, the adapter forwards only its
content URI using temporary read access, an explicit component, and ClipData.
No storage-wide permission, persistent URI grant, uploads or automatic downloads.
The installed app must be trusted by the user; this adapter does not validate its
signing certificate. File extension validation does not establish game identity.
Eden handles actual configuration, controls, rendering and saves independently.
No settings are synchronized. Missing or incompatible backend is reported.

## Verification
- Android CI compiles the adapter and runs pure Java contract tests.
- On a device with no Eden installed, the backend screen must display unavailable
  and disable both launch actions.
- On a configured device, confirm Open installed Eden and select a legally
  accessible local file (or open homebrew NRO) to test the URI hand-off.
- Record actual boot/menu/rendering only after observing them on a device.
  Successful startActivity is not a game boot result.
- Darksiders II has not been tested; no standalone playable APK is claimed.
  Embedded integration would be a separate GPL-compliant engineering project.
