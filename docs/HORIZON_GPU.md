# Horizon GPU & NVN Runtime Integration — alpha.10

Host-only NVIDIA service memory diagnostic. Adds nvdrv session initialization
with two copied handle descriptors and metadata-only transfer memory (SVC 0x15),
device fd open/close, paired A/B map-alias buffers, bounded nvmap Create, Alloc,
Param, GPU address-space MapBufferEx and UnmapBuffer. Maps guest backing memory
into a synthetic GPU VA table and checks GPU reads against live CPU permissions.
Supports a limited page-aligned automatic mapping mode only, not hardware GPU
memory allocation. No host device files opened, no host driver ioctls forwarded.
The paired buffer fixture is not the full libnx auto-select X/C + A/B protocol.
Unknown ioctls return NV NotImplemented and are logged. No successful graphics
submission is fabricated. Actual SDK init, transfer-memory page permissions,
GPU channels, syncpoints, fixed VA reservations, nvmap lifetime/free,
cache coherency, display/Binder, Maxwell command decoding and shader translation
remain unimplemented. Existing Android Vulkan probe remains independent.
No original NVN calls or game frame have been validated.

Run python tools/horizon_gpu.py --self-test or
python tools/horizon_gpu.py --exefs /path/to/exefs --romfs /path/to/romfs --out gpu-report.json.
CI tests NV registration/init, device open, memory allocation/mapping,
guest backing reads, actual AArch64 SendSyncRequest for Param and unmap rejection.
Original RTLD entry remains speculative. Only legally accessible unpacked files.

ABI references: https://switchbrew.org/wiki/NV_services ,
https://switchbrew.org/wiki/GPU ,
https://switchbrew.github.io/libnx/ioctl_8h_source.html .
