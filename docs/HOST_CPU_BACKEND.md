# Host CPU backend evaluation — 0.14.0-alpha.2

Unicorn 2.1.4 (https://github.com/unicorn-engine/unicorn) provides a general AArch64 CPU engine, including JIT-based execution. It does not provide Switch OS, NSO dynamic linking, NVN or device services. Its GPLv2 license requires a licensing decision before inclusion/distribution of a linked APK; this commit does not change project licensing and does not bundle Unicorn. The standalone developer tool uses separately installed Python packages. No keys or copyrighted game data are included.

Run from repository root with Python 3.12 or another supported version:
```
python -m pip install -r tools/requirements-cpu-probe.txt
python tools/nso_cpu_probe.py --self-test
python tools/nso_cpu_probe.py "C:\GameData\exefs\rtld" --out rtld-probe.json
```

The last command needs an already accessible legally obtained NSO file. It is not extraction/decryption and does not modify the source. A bounded diagnostic uses validated/decompressed segments, synthetic guest addresses and stack, and executes from the text start (not a confirmed entry point). Hashes checked when flagged. Stops before SVC, sentinel return, bad memory/instruction, or at count/time budget. Instruction count includes intercepted SVC. Registers and offsets in the report aid debugging. No relocations, RTLD startup contract, actual TLS, cross-module code, Horizon calls, filesystem or GPU. The result is not proof of game boot. Host-only synthetic CI validates backend execution, hash rejection and loop budget. Real NSO inputs and Android integration are unverified. Next decide licensing and integrate guest execution with the address-space/relocation and SVC model; evaluate a full compatible runtime instead of rebuilding every subsystem if feasible.
