# Horizon Mutex & Advanced Synchronization — alpha.7

Host-only single-core extension of the alpha.6 scheduler. Implements a
conservative subset of ArbitrateLock, ArbitrateUnlock, WaitProcessWideKeyAtomic,
SignalProcessWideKey and CancelSynchronization. Guest mutex words store the
owner handle and 0x40000000 waiter flag. FIFO transfer, condition wait releases
the mutex and reacquires it before returning, finite virtual timeout and
pending/active WaitSynchronization cancellation are modeled. Guest addresses
are checked for alignment and read/write permissions. No host synchronization
primitive is passed to the guest.

Run python tools/horizon_sync.py --self-test or
python tools/horizon_sync.py --exefs /path/to/exefs --out sync-report.json.
Only legally accessible unpacked NSO data is supported. Tests cover dispatcher
state transitions and actual guest unlock/exit SVC execution. This is not a
firmware-exact kernel: priority inheritance, thread termination cleanup,
address arbitration, multicore memory ordering, LDAXR/STLXR exclusive monitor
isolation and SDK ABI validation remain missing. Condition-variable and mutex
handoff are atomic relative to the single scheduler, not hardware atomics.
No Android CPU integration or original game startup has been confirmed.
Reference: https://switchbrew.org/wiki/SVC and
https://switchbrew.github.io/libnx/svc_8h.html.
