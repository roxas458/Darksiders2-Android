# Horizon Threading & Synchronization — alpha.6

Host-only scheduler extends the alpha.5 Process model. One Unicorn instance
shares mapped guest memory between up to 32 guest threads. Each thread saves
a Unicorn CPU context and has a separate zero-filled TLS page; CreateThread
accepts a guest-provided aligned writable stack pointer. Handles are typed
and bounded. Round-robin instruction slices and SVC boundaries allow other
ready threads to run. No host threads execute guest instructions in parallel.

Implemented subset: CreateThread, StartThread, ExitThread, SleepThread/yield,
Get/SetThreadPriority (stored metadata, not priority scheduling), GetThreadId,
CreateEvent, SignalEvent, ClearEvent, ResetSignal, CloseHandle and
WaitSynchronization for readable events and exited threads. Timeout uses
deterministic virtual time (100 ns per intercepted instruction); when no
thread is ready, it advances to the next finite deadline. Infinite waits
without runnable producers are reported as deadlock/external wait. The
global instruction and real-time budgets still apply.

```
python tools/horizon_threading.py --self-test
python tools/horizon_threading.py --exefs /path/to/exefs --out threading-report.json
```

The optional raw RTLD probe starts at the conventional offset zero, with
speculative initial registers; it does not prelink or execute host constructors.
Only accessible legally obtained NSOs are supported. Actual RTLD ABI, multicore,
mutex/condition-variable arbitration, atomic exclusive monitor behavior, scheduler
priorities, SDK TLS layout, IPC, constructor integration with the scheduler and
Android backend remain unverified or unimplemented. Tests exercise real guest
SVC instructions for thread creation/start, sleep, event wait/signal, finite
timeout and deadlock. No original title or menu has been verified.
ABI reference: https://switchbrew.org/wiki/SVC
