# Automatic Dynamic Linking & RTLD Startup — alpha.4

The host tool automatically reads MOD0, ELF64 dynamic tags, SysV/GNU hashes,
symbols, DT_NEEDED, RELA, PLT and RELR. It validates all relocations before applying
writes, rejects unresolved strong symbols, maps unresolved weak symbols to zero
plus addend, and rejects ambiguous exports rather than guessing. The supported
AArch64 subset is ABS64, GLOB_DAT, JUMP_SLOT and RELATIVE. Unsupported symbol
versions, special symbol types, packed relocations and other ABI features fail
closed. Symbol lookup is a conservative subset, not the original RTLD algorithm.
Constructor metadata is reported, not invoked.

```
python tools/auto_link.py --self-test
python tools/auto_link.py --exefs /path/to/exefs --out link-report.json
python tools/auto_link.py --exefs /path/to/exefs --entry rtld --execute raw-rtld
```

Only already accessible legally obtained NSO files; no game data is bundled.
The default mode prelinks in guest memory without executing. The optional raw
RTLD diagnostic maps unrelocated modules and starts at a validated initial
branch candidate, with the synthetic stack/TLS from alpha.3. It does NOT
establish the real loader ABI or register/process startup contract, and does
not preapply relocations in that mode. The alternate prelinked execution mode
must not call rtld. All execution is instruction/time bounded. Module names
are restricted to a small conventional ExeFS set; larger layouts may require
an extension. No Android CPU integration or original game boot is claimed.

References: https://switchbrew.org/wiki/MOD and
https://github.com/ARM-software/abi-aa/blob/main/aaelf64/aaelf64.rst .
CI tests synthetic MOD0 modules with automatic dependency resolution,
RELA/PLT/RELR and cross-module execution, and rejection of missing dependency.
