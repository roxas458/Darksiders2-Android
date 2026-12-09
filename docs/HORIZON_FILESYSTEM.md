# Horizon Filesystem & RomFS Integration — alpha.9

Fixes alpha.8 CI: convert mutable request bytes to bytes before Unicorn
mem_write. Extends HIPC with a single X/static send or A/B map-alias buffer
including 39-bit guest addresses; other descriptor combinations are rejected.
Adds a read-only expanded directory backend for fsp-srv SetCurrentProcess,
OpenDataFileSystemByCurrentProcess, IFileSystem GetEntryType/OpenFile/
OpenDirectory, IFile Read/GetSize and IDirectory Read/GetEntryCount. Directory
entries use the 0x310-byte ABI layout. File reads use explicit 64-bit offsets,
report bytes read and EOF, and are bounded to 1 MiB per command. File sessions
close on CloseHandle or diagnostic termination. Guest paths are confined to
the selected RomFS root; traversal and symlinks/reparse points are rejected.
Use a trusted, unchanged directory tree; the Windows path backend and directory
enumeration do not protect against concurrent hostile host filesystem changes.
No writes, archive decryption, raw RomFS storage image, save data, domains,
TIPC, combined descriptors, or actual game startup. The kernel service result
subset is diagnostic, not firmware-exact. The SDK may require additional
commands and pointer/domain setup. No Android CPU backend is bundled.

```
python tools/horizon_filesystem.py --self-test
python tools/horizon_filesystem.py --exefs /path/to/exefs --romfs /path/to/romfs --out fs-report.json
```
Only legally accessible unpacked files. CI checks moved sessions, high guest
addresses, offset reads, EOF, directory entries, path rejection and actual
ARM64 SendSyncRequest reading a synthetic resource into guest memory.
References: https://switchbrew.org/wiki/Filesystem_services ,
https://switchbrew.github.io/libnx/hipc_8h_source.html .
