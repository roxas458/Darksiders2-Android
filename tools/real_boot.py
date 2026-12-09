#!/usr/bin/env python3
"""Real-input boot triage using the existing most complete host runtime."""
import argparse
import json
import struct
import tempfile
from pathlib import Path
from unicorn import arm64_const as R
from maxwell_fifo import MaxwellScheduler
from nso_cpu_probe import parse_nso, MAX_FILE
from horizon_process import REGS
from horizon_threading import svc

NAMES=("rtld","main","subsdk0","subsdk1","subsdk2","subsdk3","subsdk4","sdk")
REQUIRED=("rtld","main","sdk")

def audit(exefs,romfs,steps=100000):
    report={"original_game_booted":False,"original_menu_reached":False,
            "rtld_startup_contract_confirmed":False,"modules":[],
            "runtime_attempted":False,"first_blocker":None}
    def stop(stage,reason,**details):
        report["first_blocker"]={"stage":stage,"reason":reason,**details}
        return report
    if not exefs.is_dir() or not romfs.is_dir():
        return stop("input","Expanded ExeFS and RomFS directories required")
    missing=[n for n in REQUIRED if not (exefs/n).is_file()]
    if missing:
        return stop("input","Missing expected NSO modules",missing=missing)
    extras=sorted(p.name for p in exefs.iterdir() if p.is_file() and p.name.startswith("subsdk") and p.name not in NAMES)
    if extras:
        return stop("input","Additional subsdk modules exceed current loader layout",modules=extras)
    try:
        p=MaxwellScheduler(romfs)
    except Exception as exc:
        return stop("runtime_setup",type(exc).__name__)
    try:
        entry=None
        for name in NAMES:
            file=exefs/name
            if not file.is_file():
                continue
            try:
                with file.open("rb") as stream:
                    raw=stream.read(MAX_FILE+1)
                segments=parse_nso(raw)
                p.load(name,segments)
                report["modules"].append({"name":name,"build_id":raw[64:96].hex(),
                    "segments":[{"kind":k,"offset":o,"bytes":len(b),"bss":z} for k,o,b,z in segments]})
                if name=="rtld":
                    entry=segments[0][1]
                    code=segments[0][2]
                    first=struct.unpack_from("<I",code)[0]
                    if first&0xfc000000!=0x14000000:
                        return stop("rtld_entry","Expected initial branch candidate",offset=entry)
                    delta=first&0x3ffffff
                    if delta&0x2000000:
                        delta-=0x4000000
                    if not 0<=delta*4<=len(code)-4:
                        return stop("rtld_entry","Branch target outside text")
            except Exception as exc:
                return stop("nso_load",str(exc) if isinstance(exc,ValueError) else type(exc).__name__,module=name)
        p.seal()
        p.uc.reg_write(REGS[1],1)
        report["runtime_attempted"]=True
        result=p.run_scheduled("rtld",entry,steps=steps)
        report["runtime"]=result
        pc=p.uc.reg_read(R.UC_ARM64_REG_PC)
        location=next(({"module":n,"offset":hex(pc-p.modules[n])}
                       for n,k,lo,hi,*_ in p.regions if lo<=pc<hi),None)
        reason=result["stop"]
        stage="execution"
        if reason in ("unsupported_ipc","malformed_ipc","unsupported_named_port"):
            stage="ipc"
        elif reason=="unsupported_horizon_svc":
            stage="horizon_svc"
        elif reason in ("cpu_or_memory_error","outside_text"):
            stage="cpu_memory"
        elif reason=="budget_or_timeout":
            stage="execution_budget"
        return stop(stage,reason,pc=hex(pc),location=location,
                    last_svc=result.get("svc_calls",[])[-1:] or None,
                    last_ipc=result.get("ipc",[])[-1:] or None,
                    last_gpu=result.get("gpu",[])[-1:] or None)
    except Exception as exc:
        return stop("runtime_exception",type(exc).__name__)
    finally:
        p.close_files()

def self_test():
    with tempfile.TemporaryDirectory() as tmp:
        root=Path(tmp)
        exefs=root/"exefs"
        romfs=root/"romfs"
        exefs.mkdir()
        romfs.mkdir()
        assert audit(exefs,romfs)["first_blocker"]["stage"]=="input"
        def nso(words):
            text=struct.pack("<"+"I"*len(words),*words)
            raw=bytearray(256+len(text))
            raw[:4]=b"NSO0"
            struct.pack_into("<III",raw,16,256,0,len(text))
            raw[256:]=text
            return raw
        for n in REQUIRED:
            (exefs/n).write_bytes(nso([0x14000001,svc(0x7f)]))
        result=audit(exefs,romfs,32)
        assert result["runtime_attempted"] and result["first_blocker"]["stage"]=="horizon_svc",result
        assert result["first_blocker"]["last_svc"][0]["svc"]=="0x7f",result
        (exefs/"main").write_bytes(b"bad")
        bad=audit(exefs,romfs,32)
        assert bad["first_blocker"]["stage"]=="nso_load" and bad["first_blocker"]["module"]=="main",bad
        return {"self_test":"PASS","synthetic_only":True,"unknown_svc_triage":result,"bad_input":bad}

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--exefs",type=Path)
    parser.add_argument("--romfs",type=Path)
    parser.add_argument("--steps",type=int,default=100000)
    parser.add_argument("--out",type=Path)
    a=parser.parse_args()
    if (not a.self_test and not (a.exefs and a.romfs)) or (a.self_test and (a.exefs or a.romfs)) or not 1<=a.steps<=100000:
        parser.error("Choose --self-test or --exefs and --romfs; steps 1..100000")
    result=self_test() if a.self_test else audit(a.exefs,a.romfs,a.steps)
    output=json.dumps(result,indent=2)
    if a.out:
        with a.out.open("x",encoding="utf-8") as f:
            f.write(output+"\n")
    print(output)

if __name__=="__main__":
    main()
