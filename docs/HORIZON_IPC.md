# Horizon IPC & System Services Integration — alpha.8

The host scheduler now implements ConnectToNamedPort (0x1f) and
SendSyncRequest (0x21) for the executing thread's 256-byte TLS command buffer.
It parses bounded descriptor-free HIPC/CMIF requests and PID-only special
headers, builds SFCO replies with optional moved session handles, and uses the
existing typed handle table and CloseHandle. SM legacy CMIF RegisterClient and
GetServiceHandle are implemented for the available service registry. The set
service implements GetLanguageCode using a configurable host value (default
en-US); ds2:sys is explicitly a local fixture. CMIF control QueryPointerBufferSize
reports zero because pointer buffers are not supported. Unknown ports/services/
commands and malformed packets stop with diagnostic information rather than
pretending success. No requests are forwarded to real host services.

Commands:
```
python tools/horizon_ipc.py --self-test
python tools/horizon_ipc.py --exefs /path/to/exefs --language ru --out ipc-report.json
```
Only legally accessible unpacked NSOs. The raw RTLD entry/register contract
is still speculative. No TIPC, domain objects, receive-list/map-alias/pointer
descriptors, copied handles, actual fsp-srv, applet, HID, audio or GPU services.
No Android CPU integration or game boot verified. CI exercises guest ARM64
connect/register SVCs and dispatcher tests for session transfer, settings,
malformed/unknown requests, TLS isolation, handle close. The report records
service/command/result and stops; no actual game files are bundled.
References: https://switchbrew.org/wiki/HIPC ,
https://switchbrew.org/wiki/Services_API ,
https://switchbrew.org/wiki/Settings_services .
