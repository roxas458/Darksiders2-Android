# Horizon Process Startup & Runtime Initialization — alpha.5

Host runtime only. Single main thread, synthetic process/thread handles, clean
integer registers and NZCV, guest SP, TPIDRRO_EL0 and zero-filled TLS mapping.
Guest SVCs support bounded heap resize (64 MiB cap; 2 MiB increments), heap page
permissions, QueryMemory, current process/thread IDs, CloseHandle, GetSystemTick
and ExitProcess. QueryMemory states are approximate; no scheduling, genuine
process metadata, IPC or complete kernel implementation. Unsupported calls stop.

Host initialization resolves the dependencies and validates all constructor
addresses before execution. DT_INIT and relocated DT_INIT_ARRAY pointers are
called dependency-first; cycles and unsupported metadata are rejected. Each
function must return to the sentinel, with a shared instruction/time budget.
No repeated initialization after failure. Prelinked constructor execution and
raw RTLD are deliberately separated. Raw RTLD receives a speculative x0=0,
x1=main thread handle startup candidate, not a confirmed commercial ABI.

Commands:
```
python tools/horizon_process.py --self-test
python tools/horizon_process.py --exefs /path/to/exefs --mode raw-rtld
python tools/horizon_process.py --exefs /path/to/modules-without-rtld --mode plan
```
Explicit --mode host-initialize runs constructors in the last example; default
plan does not. Use only legally accessible unpacked modules. No original title
tested, no Android CPU backend bundled, no verified menu. Tests cover synthetic
constructor memory side effects, dependency order, main entry execution and real
guest SVC instructions for heap allocation and QueryMemory.
ABI reference: https://switchbrew.org/wiki/SVC .
