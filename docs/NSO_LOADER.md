# NSO module staging

The loader accepts the legacy NSO0 header (version 0, flags bits 0–5). It validates nonoverlapping file/memory ranges, stages .text/.rodata/.data into a bounded Java byte array, handles raw or raw LZ4 blocks, zero-fills BSS and checks SHA-256 when the corresponding flag is set. Checks are structural, not authenticity verification. No files are modified or saved, and the staged image is discarded after inspection. Max file 64 MiB, max image 96 MiB, reduced according to available Java heap. Larger modules are rejected rather than loaded.

Use NSO Module Loader -> Run synthetic loader test, then optionally inspect a single already accessible user-owned module via the system picker. There is no decryption or container extraction. No dependencies are resolved: ELF/MOD0 dynamic metadata, relocations, imports, permissions and native execution remain future work.

References: https://switchbrew.org/wiki/NSO0 and https://github.com/lz4/lz4/blob/dev/doc/lz4_Block_format.md. Original bounded decoder and artificial test fixture; no third-party implementation copied.

CI runs Java unit tests for compressed/raw staging, BSS, hash mismatch, bounds, overlap and invalid LZ4. Real Android device validation is still required.
