#!/usr/bin/env python3
"""Read-only, bounded host CPU probe for an accessible, already unpacked NSO.
Not a Switch emulator, loader, decrypter, or game boot. No guest syscalls run.
"""
import argparse
import hashlib
import json
import struct
import sys
from pathlib import Path

PAGE = 4096
BASE = 0x7100000000
STACK = 0x7200000000
STACK_SIZE = 0x100000
MAX_FILE = 64 * 1024 * 1024
MAX_IMAGE = 96 * 1024 * 1024


def u32(data, off):
    return struct.unpack_from("<I", data, off)[0]


def round_up(n):
    return (n + PAGE - 1) & ~(PAGE - 1)


def parse_nso(data):
    import lz4.block
    if not 256 <= len(data) <= MAX_FILE or data[:4] != b"NSO0":
        raise ValueError("Expected bounded, accessible NSO0 file")
    flags = u32(data, 12)
    if flags & ~0x3f:
        raise ValueError("Unsupported NSO flags")
    segments = []
    used = []
    for i, name in enumerate((".text", ".rodata", ".data")):
        src, dst, size = struct.unpack_from("<III", data, 16 + i * 16)
        stored = u32(data, 96 + i * 4) if flags & (1 << i) else size
        bss = u32(data, 60) if i == 2 else 0
        if dst + size + bss > MAX_IMAGE or src > len(data) or stored > len(data) - src:
            raise ValueError("Segment range or image budget: " + name)
        if stored and src < 256:
            raise ValueError("Segment overlaps header")
        if size == 0 and stored:
            raise ValueError("Unexpected empty segment encoding")
        raw = bytes(data[src:src + stored])
        if flags & (1 << i) and size:
            raw = lz4.block.decompress(raw, uncompressed_size=size)
        if len(raw) != size:
            raise ValueError("Decompressed size mismatch: " + name)
        if flags & (1 << (3 + i)):
            if hashlib.sha256(raw).digest() != data[160 + i * 32:192 + i * 32]:
                raise ValueError("Hash mismatch: " + name)
        extent = size + bss
        if extent:
            start, end = dst & ~(PAGE - 1), round_up(dst + extent)
            if any(start < prev_end and prev_start < end for prev_start, prev_end in used):
                raise ValueError("Segments share guest pages; diagnostic rejects this layout")
            used.append((start, end))
        segments.append((name, dst, raw, bss))
    if len(segments[0][2]) < 4 or segments[0][1] % 4:
        raise ValueError("Invalid text candidate")
    return segments


def run_probe(segments, steps=4096, timeout_us=2000000):
    from unicorn import (Uc, UcError, UC_ARCH_ARM64, UC_MODE_ARM,
                         UC_PROT_READ, UC_PROT_WRITE, UC_PROT_EXEC, UC_HOOK_CODE)
    from unicorn.arm64_const import UC_ARM64_REG_PC, UC_ARM64_REG_SP, UC_ARM64_REG_X30, UC_ARM64_REG_X0
    if not 1 <= steps <= 100000 or not 1 <= timeout_us <= 5000000:
        raise ValueError("Invalid CPU probe budget")
    uc = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
    text = segments[0]
    entry = BASE + text[1]
    end_text = entry + len(text[2])
    for name, dst, raw, bss in segments:
        if not raw and not bss:
            continue
        start = dst & ~(PAGE - 1)
        extent = round_up(dst + len(raw) + bss) - start
        uc.mem_map(BASE + start, extent, UC_PROT_READ | UC_PROT_WRITE)
        if raw:
            uc.mem_write(BASE + dst, bytes(raw))
        prot = UC_PROT_READ
        if name == ".text":
            prot |= UC_PROT_EXEC
        elif name == ".data":
            prot |= UC_PROT_WRITE
        uc.mem_protect(BASE + start, extent, prot)
    uc.mem_map(STACK, STACK_SIZE, UC_PROT_READ | UC_PROT_WRITE)
    uc.reg_write(UC_ARM64_REG_SP, STACK + STACK_SIZE - 16)
    uc.reg_write(UC_ARM64_REG_X30, 0)
    report = {"backend": "Unicorn AArch64", "entry_offset": text[1],
              "instruction_count": 0, "last_offset": None,
              "stop": "budget_or_timeout", "svc": None,
              "original_game_booted": False, "original_menu_reached": False,
              "relocations_applied": False, "guest_syscalls_executed": 0}
    def on_code(engine, address, size, _):
        # The hook runs before execution. Stop at system calls; never forward to host.
        if size != 4 or address < entry or address + 4 > end_text:
            report["stop"] = "outside_text"
            engine.emu_stop()
            return
        word = struct.unpack("<I", engine.mem_read(address, 4))[0]
        report["last_offset"] = address - BASE
        report["instruction_count"] += 1
        if word & 0xFFE0001F == 0xD4000001:
            report["stop"] = "horizon_svc_unimplemented"
            report["svc"] = (word >> 5) & 0xFFFF
            engine.emu_stop()
        elif word == 0xD65F03C0 and engine.reg_read(UC_ARM64_REG_X30) == 0:
            report["stop"] = "returned_to_zero_sentinel"
            engine.emu_stop()
    uc.hook_add(UC_HOOK_CODE, on_code)
    try:
        uc.emu_start(entry, 0, timeout=timeout_us, count=steps)
    except UcError as exc:
        report["stop"] = "cpu_or_memory_error"
        report["error"] = str(exc)
    report["pc"] = hex(uc.reg_read(UC_ARM64_REG_PC))
    report["x0"] = hex(uc.reg_read(UC_ARM64_REG_X0))
    return report


def self_test():
    # Entirely original synthetic NSO: MOVZ X0,#42; SVC #0x1e; RET.
    code = struct.pack("<III", 0xD2800540, 0xD40003C1, 0xD65F03C0)
    data = bytearray(256 + len(code))
    data[:4] = b"NSO0"
    struct.pack_into("<I", data, 12, 8)
    struct.pack_into("<III", data, 16, 256, 0, len(code))
    data[160:192] = hashlib.sha256(code).digest()
    data[256:] = code
    segments = parse_nso(data)
    report = run_probe(segments)
    assert report["stop"] == "horizon_svc_unimplemented", report
    assert report["svc"] == 0x1e and report["x0"] == "0x2a", report
    assert report["instruction_count"] == 2 and not report["original_menu_reached"], report
    bad = bytearray(data)
    bad[-1] ^= 1
    try:
        parse_nso(bad)
    except ValueError:
        pass
    else:
        raise AssertionError("Corrupt hash accepted")
    loop = [(".text", 0, struct.pack("<I", 0x14000000), 0)]
    limited = run_probe(loop, steps=8)
    assert limited["instruction_count"] <= 8 and limited["stop"] == "budget_or_timeout", limited
    return {"self_test": "PASS", "probe": report, "bounded_loop": limited}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("nso", nargs="?", type=Path)
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--steps", type=int, default=4096)
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()
    if args.self_test == bool(args.nso):
        parser.error("Choose --self-test or one accessible NSO")
    try:
        if args.self_test:
            report = self_test()
        else:
            with args.nso.open("rb") as stream:
                raw = stream.read(MAX_FILE + 1)
            report = run_probe(parse_nso(raw), args.steps)
            report["build_id"] = raw[64:96].hex()
            report["note"] = "Speculative text-start probe; no rtld startup contract, relocations, SDK, TLS, Horizon services or NVN."
        text = json.dumps(report, indent=2)
        if args.out:
            if args.nso and args.out.resolve() == args.nso.resolve():
                raise ValueError("Output must not overwrite input")
            with args.out.open("x", encoding="utf-8") as stream:
                stream.write(text + "\n")
        print(text)
        return 0
    except Exception as exc:
        if args.self_test:
            import traceback
            traceback.print_exc()
        print(json.dumps({"probe_error": str(exc), "original_menu_reached": False}), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
