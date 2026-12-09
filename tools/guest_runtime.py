#!/usr/bin/env python3
"""Bounded host guest runtime for legally accessible, unpacked NSO modules.
Explicit entry and relocation plan; not an automatic Switch loader.
"""
import argparse
import json
import struct
import time
from pathlib import Path
from unicorn import (Uc, UcError, UC_ARCH_ARM64, UC_MODE_ARM, UC_HOOK_CODE,
                     UC_PROT_READ, UC_PROT_WRITE, UC_PROT_EXEC)
from unicorn.arm64_const import (UC_ARM64_REG_PC, UC_ARM64_REG_SP,
    UC_ARM64_REG_X0, UC_ARM64_REG_X1, UC_ARM64_REG_X2, UC_ARM64_REG_X3,
    UC_ARM64_REG_X30, UC_ARM64_REG_TPIDRRO_EL0)
from nso_cpu_probe import parse_nso, round_up, MAX_FILE, MAX_IMAGE, PAGE, BASE

SLOT = 0x10000000
STACK = 0x7300000000
STACK_SIZE = 0x100000
TLS = STACK + STACK_SIZE + PAGE
MAX_MODULES = 8

class Guest:
    def __init__(self):
        self.uc = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
        self.modules = {}
        self.regions = []
        self.sealed = False
        self.uc.mem_map(STACK, STACK_SIZE, UC_PROT_READ | UC_PROT_WRITE)
        self.uc.mem_map(TLS, PAGE, UC_PROT_READ | UC_PROT_WRITE)
        self.uc.reg_write(UC_ARM64_REG_SP, STACK + STACK_SIZE - 16)
        self.uc.reg_write(UC_ARM64_REG_TPIDRRO_EL0, TLS)
        self.uc.reg_write(UC_ARM64_REG_X30, 0)
        self.epoch = time.monotonic_ns()

    def load(self, name, segments):
        if self.sealed or name in self.modules or len(self.modules) >= MAX_MODULES:
            raise ValueError("Invalid module registration")
        base = BASE + len(self.modules) * SLOT
        ranges = []
        for kind, offset, raw, bss in segments:
            end = offset + len(raw) + bss
            if offset < 0 or end > MAX_IMAGE:
                raise ValueError("Module extent outside slot")
            if end == offset:
                continue
            start = offset & ~(PAGE - 1)
            last = round_up(end)
            if any(start < b and a < last for a, b in ranges):
                raise ValueError("Overlapping segment pages")
            ranges.append((start, last))
            self.uc.mem_map(base + start, last - start, UC_PROT_READ | UC_PROT_WRITE)
            if raw:
                self.uc.mem_write(base + offset, bytes(raw))
            prot = UC_PROT_READ | (UC_PROT_EXEC if kind == ".text" else
                                   UC_PROT_WRITE if kind == ".data" else 0)
            self.regions.append((name, kind, base + offset, base + end,
                                 base + start, last - start, prot))
        self.modules[name] = base

    def address(self, name, offset, size=1, kinds=None):
        if name not in self.modules or type(offset) is not int or offset < 0 or size < 1:
            raise ValueError("Invalid guest address")
        addr = self.modules[name] + offset
        if not any(n == name and lo <= addr and addr + size <= hi and
                   (kinds is None or k in kinds)
                   for n, k, lo, hi, *_ in self.regions):
            raise ValueError("Guest address outside declared segment")
        return addr

    def relocate(self, module, offset, kind, target=None, target_offset=0, addend=0):
        if self.sealed or offset % 8:
            raise ValueError("Invalid relocation destination")
        dest = self.address(module, offset, 8, (".data", ".rodata"))
        if kind == "RELATIVE":
            if target is not None:
                raise ValueError("RELATIVE cannot name another module")
            value = self.address(module, addend)
        elif kind in ("ABS64", "GLOB_DAT", "JUMP_SLOT"):
            value = self.address(target, target_offset + addend)
        else:
            raise ValueError("Unsupported relocation " + kind)
        self.uc.mem_write(dest, struct.pack("<Q", value))

    def seal(self):
        for _, _, _, _, page, size, prot in self.regions:
            self.uc.mem_protect(page, size, prot)
        self.sealed = True

    def dispatch_svc(self, svc):
        if svc == 0x1e:
            ticks = (time.monotonic_ns()-self.epoch)*19200000//1000000000
            self.uc.reg_write(UC_ARM64_REG_X0, ticks)
        elif svc == 0x25 and self.uc.reg_read(UC_ARM64_REG_X1) == 0xffff8000:
            self.uc.reg_write(UC_ARM64_REG_X0, 0)
            self.uc.reg_write(UC_ARM64_REG_X1, 1)
        elif svc == 0x07:
            return "guest_exit_process"
        else:
            return "unsupported_horizon_svc"
        return "resume"

    def run(self, module, offset, steps=4096, timeout_us=2000000):
        if not self.sealed or not 1 <= steps <= 100000 or not 1 <= timeout_us <= 5000000:
            raise ValueError("Invalid execution configuration")
        entry = self.address(module, offset, 4, (".text",))
        if entry % 4:
            raise ValueError("Unaligned entry")
        deadline = time.monotonic_ns() + timeout_us * 1000
        report = {"backend": "Unicorn AArch64", "modules": {n: hex(b) for n,b in self.modules.items()},
                  "entry": hex(entry), "instruction_count": 0, "svc_calls": [],
                  "stop": "budget_or_timeout", "original_game_booted": False,
                  "original_menu_reached": False}
        pending = []
        def hook(engine, address, size, _):
            if time.monotonic_ns() >= deadline or report["instruction_count"] >= steps:
                engine.emu_stop()
                return
            if size != 4 or not any(k == ".text" and lo <= address and address+4 <= hi
                                   for _, k, lo, hi, *_ in self.regions):
                report["stop"] = "outside_text"
                engine.emu_stop()
                return
            word = struct.unpack("<I", engine.mem_read(address, 4))[0]
            report["instruction_count"] += 1
            if word & 0xFFE0001F == 0xD4000001:
                pending.append((address, (word >> 5) & 0xFFFF))
                engine.emu_stop()
            elif word == 0xD65F03C0 and engine.reg_read(UC_ARM64_REG_X30) == 0:
                report["stop"] = "returned_to_zero_sentinel"
                engine.emu_stop()
        handle = self.uc.hook_add(UC_HOOK_CODE, hook)
        pc = entry
        try:
            while report["instruction_count"] < steps:
                remaining = (deadline-time.monotonic_ns())//1000
                if remaining <= 0:
                    break
                pending.clear()
                self.uc.emu_start(pc, 0, timeout=remaining,
                                  count=steps-report["instruction_count"])
                if not pending:
                    break
                pc, svc = pending[0]
                call = {"pc": hex(pc), "svc": hex(svc), "handled": False}
                report["svc_calls"].append(call)
                action = self.dispatch_svc(svc)
                if action != "resume":
                    call["handled"] = action == "guest_exit_process"
                    report["stop"] = action
                    break
                call["handled"] = True
                pc += 4
                self.uc.reg_write(UC_ARM64_REG_PC, pc)
        except UcError as exc:
            report["stop"] = "cpu_or_memory_error"
            report["error"] = str(exc)
        finally:
            self.uc.hook_del(handle)
        for label, reg in (("pc", UC_ARM64_REG_PC), ("x0", UC_ARM64_REG_X0),
                           ("x1", UC_ARM64_REG_X1), ("x2", UC_ARM64_REG_X2),
                           ("x3", UC_ARM64_REG_X3)):
            report[label] = hex(self.uc.reg_read(reg))
        return report

def synthetic_nso(words, data=b""):
    code = struct.pack("<" + "I"*len(words), *words)
    raw = bytearray(256 + len(code) + len(data))
    raw[:4] = b"NSO0"
    struct.pack_into("<III", raw, 16, 256, 0, len(code))
    if data:
        struct.pack_into("<III", raw, 48, 256+len(code), 0x1000, len(data))
    raw[256:256+len(code)] = code
    raw[256+len(code):] = data
    return parse_nso(raw)

def self_test():
    g = Guest()
    # LDR X16,[PC+0x1000]; BLR X16; MOV X2,X0; SVC 0x1e;
    # MRS X3,TPIDRRO_EL0; SVC 7. Callee returns 42.
    g.load("main", synthetic_nso([0x58008010,0xd63f0200,0xaa0003e2,
        0xd40003c1,0xd53bd063,0xd40000e1], bytes(16)))
    g.load("sdk", synthetic_nso([0xd2800540,0xd65f03c0]))
    g.relocate("main",0x1000,"JUMP_SLOT","sdk")
    g.relocate("main",0x1008,"RELATIVE",addend=0x1000)
    assert struct.unpack("<Q",g.uc.mem_read(BASE+0x1008,8))[0] == BASE+0x1000
    g.seal()
    result = g.run("main",0)
    assert result["stop"] == "guest_exit_process", result
    assert result["x2"] == "0x2a" and result["x3"] == hex(TLS), result
    assert [c["svc"] for c in result["svc_calls"]] == ["0x1e","0x7"], result
    u = Guest()
    u.load("unknown",synthetic_nso([0xd41fffe1]))
    u.seal()
    unknown = u.run("unknown",0)
    assert unknown["stop"] == "unsupported_horizon_svc", unknown
    loop = Guest()
    loop.load("loop",synthetic_nso([0x14000000]))
    loop.seal()
    bounded = loop.run("loop",0,steps=8)
    assert bounded["instruction_count"] == 8, bounded
    return {"self_test":"PASS","cross_module":result,"unknown_svc":unknown,"bounded_loop":bounded}

def run_manifest(path, steps):
    manifest = json.loads(path.read_text(encoding="utf-8"))
    g = Guest()
    for module in manifest["modules"]:
        with (path.parent / module["file"]).open("rb") as stream:
            g.load(module["name"],parse_nso(stream.read(MAX_FILE+1)))
    for relocation in manifest["relocations"]:
        g.relocate(**relocation)
    g.seal()
    return g.run(manifest["entry"]["module"],manifest["entry"]["offset"],steps)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--manifest",type=Path)
    parser.add_argument("--steps",type=int,default=4096)
    parser.add_argument("--out",type=Path)
    args = parser.parse_args()
    if args.self_test == bool(args.manifest):
        parser.error("Choose --self-test or --manifest")
    report = self_test() if args.self_test else run_manifest(args.manifest,args.steps)
    output = json.dumps(report,indent=2)
    if args.out:
        with args.out.open("x",encoding="utf-8") as stream:
            stream.write(output+"\n")
    print(output)

if __name__ == "__main__":
    main()
