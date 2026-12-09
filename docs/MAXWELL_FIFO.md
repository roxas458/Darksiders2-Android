# Maxwell GPU Command Processing — alpha.11

Extends the host nvdrv model with channel-to-address-space binding, nvmap fd
association and a limited legacy GPFIFO allocation. Reads legacy inline GPFIFO
submission entries through the existing guest IPC and GPU VA mappings.
The decoder supports incrementing, non-incrementing, immediate and one-increment
packets, plus a restricted end marker. Captures ordered method writes,
SetObject class bindings and last observed method values, not actual hardware
register semantics. Records requested fence IDs/values but never signals a
completion. The submit intentionally returns NotImplemented after diagnostic
capture. Malformed or unmapped input returns BadParameter; capture is bounded.
No shader/macro execution, real GPU syncpoints, newer submit ioctl2, rendering,
Vulkan translation or Android CPU integration. Original RTLD ABI and game boot
are unverified. Only legally accessible expanded files.

Run python tools/maxwell_fifo.py --self-test or
python tools/maxwell_fifo.py --exefs /path/to/exefs --romfs /path/to/romfs --out maxwell-report.json.
CI includes synthetic packet decoding, invalid input, channel binding,
actual guest SendSyncRequest submission capture and unchanged output fence.
References: https://switchbrew.org/wiki/GPU ,
https://switchbrew.org/wiki/NV_services ,
https://switchbrew.github.io/libnx/ioctl_8h_source.html .
