# Guest Runtime Integration — 0.14.0-alpha.3

Host-only, bounded runtime stage. Reuses the validated NSO parser and Unicorn 2.1.4.
Multiple modules share one guest address space, with separate fixed slots, RX/R/RW
pages, zero-filled BSS, a guest stack and mapped TPIDRRO_EL0 thread-local region.
Explicit relocation records bind guest addresses before permissions are sealed.
The SVC loop handles GetSystemTick, GetThreadId (current-thread pseudo-handle only)
and ExitProcess; unknown SVCs stop without forwarding to the host. This limited
Python dispatcher is not the full Android C++ Horizon kernel model.

```
python -m pip install -r tools/requirements-cpu-probe.txt
python tools/guest_runtime.py --self-test
python tools/guest_runtime.py --manifest local-plan.json --out runtime-report.json
```

Manifest example (illustrative offsets only, not a Darksiders II boot plan):
```json
{
  "modules": [{"name":"main","file":"exefs/main"},{"name":"sdk","file":"exefs/sdk"}],
  "relocations": [{"module":"main","offset":4096,"kind":"JUMP_SLOT","target":"sdk","target_offset":0}],
  "entry": {"module":"main","offset":0}
}
```
Offsets are decimal byte offsets in validated mapped segments. A RELATIVE record
takes addend instead of target. No automatic ELF symbol discovery, RELR decoding,
rtld startup, SDK TLS initialization, scheduling, IPC, NVN or game boot is claimed.
A wrong entry/relocation plan is not proof of game incompatibility. Do not commit
game data. Only use legally accessible unpacked NSO files.

The upstream Unicorn README documents Android support and GPLv2 licensing:
https://github.com/unicorn-engine/unicorn
The project has no verified LICENSE at this revision. No library is bundled in APK
and project licensing is unchanged. Before Android linking/distribution, obtain
maintainer approval of the applicable license and source-distribution obligations.
The host CI runs a synthetic two-module NSO test (cross-module call, RELATIVE,
TLS, SVC resume/exit, unsupported syscall, instruction budget).
Next: automatic MOD0/ELF relocation plan generation, rtld startup contract and
Android CPU integration after licensing review. Original game files remain necessary.
