#!/usr/bin/env python3
"""Bounded single-core Horizon guest scheduler, running actual AArch64 slices."""
import argparse
import json
import struct
import time
from dataclasses import dataclass
from pathlib import Path
from unicorn import UC_HOOK_CODE, UC_PROT_READ, UC_PROT_WRITE, UcError
from unicorn import arm64_const as R
from horizon_process import (Process, REGS, THREAD_HANDLE, CURRENT_THREAD,
    INVALID_HANDLE, INVALID_STATE, INVALID_SIZE, INVALID_ADDRESS, HEAP, HEAP_STEP)
from guest_runtime import TLS, synthetic_nso
from auto_link import Module, require
from nso_cpu_probe import PAGE, MAX_FILE, parse_nso

MAX_THREADS=32
MAX_HANDLES=128
TLS_BASE=0x7500000000
TIMEOUT=0xea01
RESOURCE_LIMIT=0xce01

def signed(v,bits=64):
    v &= (1<<bits)-1
    return v-(1<<bits) if v&(1<<(bits-1)) else v

@dataclass
class Thread:
    tid: int
    context: object
    tls: int
    priority: int
    state: str="created"
    deadline: object=None
    waiting: tuple=()
    wake: object=None

@dataclass
class Event:
    signaled: bool=False

class Scheduler(Process):
    def __init__(self):
        super().__init__()
        self.threads={}
        self.handles={}
        self.next_handle=2
        self.current=None
        self.clock=0
        self.blank=self.uc.context_save()

    def handle(self,kind,obj):
        require(len(self.handles)<MAX_HANDLES,"Handle table exhausted")
        h=self.next_handle
        self.next_handle+=1
        self.handles[h]=(kind,obj)
        return h

    def lookup(self,h,kind):
        if h==CURRENT_THREAD and kind=="thread":
            return self.current
        item=self.handles.get(h)
        return item[1] if item and item[0]==kind else None

    def executable(self,pc):
        return pc%4==0 and any(k==".text" and lo<=pc and pc+4<=hi
                              for _,k,lo,hi,*_ in self.regions)

    def readable(self,addr,size):
        end=addr+size
        cursor=addr
        for lo,hi,perm in self.spans():
            if lo<=cursor<hi and perm&UC_PROT_READ:
                cursor=min(end,hi)
                if cursor==end:
                    return True
        return False

    def create_thread(self,entry,arg,sp,priority,core):
        if not self.executable(entry) or sp<16 or sp%16 or not self.writable(sp-16,16):
            return INVALID_ADDRESS,0
        if not 0<=priority<=63 or core not in (-2,0,1,2,3):
            return INVALID_SIZE,0
        if len(self.threads)>=MAX_THREADS or len(self.handles)>=MAX_HANDLES:
            return RESOURCE_LIMIT,0
        tid=len(self.threads)+1
        tls=TLS_BASE+tid*PAGE
        saved=self.uc.context_save()
        try:
            self.uc.mem_map(tls,PAGE,UC_PROT_READ|UC_PROT_WRITE)
            self.uc.context_restore(self.blank)
            self.uc.reg_write(R.UC_ARM64_REG_PC,entry)
            self.uc.reg_write(R.UC_ARM64_REG_SP,sp)
            self.uc.reg_write(R.UC_ARM64_REG_TPIDRRO_EL0,tls)
            self.uc.reg_write(REGS[0],arg)
            t=Thread(tid,self.uc.context_save(),tls,priority)
        finally:
            self.uc.context_restore(saved)
            if self.current:
                self.uc.reg_write(R.UC_ARM64_REG_TPIDRRO_EL0,self.current.tls)
        self.threads[tid]=t
        return 0,self.handle("thread",t)

    def create_event(self):
        if len(self.handles)>MAX_HANDLES-2:
            return None
        e=Event()
        return self.handle("write_event",e),self.handle("read_event",e)

    def signaled(self,obj):
        return obj.signaled if isinstance(obj,Event) else obj.state=="exited"

    def update_waiters(self):
        for t in self.threads.values():
            if t.state=="waiting":
                idx=next((i for i,o in enumerate(t.waiting) if self.signaled(o)),None)
                if idx is not None:
                    t.wake=(0,idx)
                elif t.deadline is not None and self.clock>=t.deadline:
                    t.wake=(TIMEOUT,0)
                else:
                    continue
                t.waiting=()
                t.deadline=None
                t.state="ready"
            elif t.state=="sleeping" and self.clock>=t.deadline:
                t.deadline=None
                t.state="ready"

    def dispatch_svc(self,svc):
        a,b,c,d,e,f=(self.reg(i) for i in range(6))
        a32=a&0xffffffff
        t=self.current
        if svc==8:
            status,h=self.create_thread(b,c,d,signed(e,32),signed(f,32))
            return self.reply(status,h)
        if svc==9:
            child=self.lookup(a32,"thread")
            if child is None:
                return self.reply(INVALID_HANDLE)
            if child.state!="created":
                return self.reply(INVALID_STATE)
            child.state="ready"
            return self.reply(0)
        if svc==10:
            t.state="exited"
            return "thread_exit"
        if svc==11:
            ns=signed(a)
            if ns>0:
                t.state="sleeping"
                t.deadline=self.clock+ns
            return "yield"
        if svc==12:
            target=self.lookup(b&0xffffffff,"thread")
            return self.reply(0,target.priority) if target else self.reply(INVALID_HANDLE,0)
        if svc==13:
            target=self.lookup(a32,"thread")
            priority=signed(b,32)
            if not target:
                return self.reply(INVALID_HANDLE)
            if not 0<=priority<=63:
                return self.reply(INVALID_SIZE)
            target.priority=priority
            return self.reply(0)
        if svc==0x25:
            target=self.lookup(b&0xffffffff,"thread")
            return self.reply(0,target.tid) if target else self.reply(INVALID_HANDLE,0)
        if svc==0x45:
            pair=self.create_event()
            if pair is None:
                return self.reply(RESOURCE_LIMIT,0)
            self.uc.reg_write(REGS[2],pair[1])
            return self.reply(0,pair[0])
        if svc in (0x11,0x12,0x17):
            event=self.lookup(a32,"write_event") if svc!=0x17 else None
            if svc!=0x11 and event is None:
                event=self.lookup(a32,"read_event")
            if event is None:
                return self.reply(INVALID_HANDLE)
            if svc==0x17 and not event.signaled:
                return self.reply(INVALID_STATE)
            event.signaled=svc==0x11
            self.update_waiters()
            return self.reply(0)
        if svc==0x16:
            if a32 not in self.handles:
                return self.reply(INVALID_HANDLE)
            del self.handles[a32]
            return self.reply(0)
        if svc==0x18:
            count=signed(c,32)
            if not 0<=count<=64:
                return self.reply(INVALID_SIZE,0)
            if count and not self.readable(b,count*4):
                return self.reply(INVALID_ADDRESS,0)
            handles=struct.unpack("<"+"I"*count,self.uc.mem_read(b,count*4)) if count else ()
            objects=[]
            for h in handles:
                obj=self.lookup(h,"read_event")
                if obj is None:
                    obj=self.lookup(h,"thread")
                if obj is None:
                    return self.reply(INVALID_HANDLE,0)
                objects.append(obj)
            for i,obj in enumerate(objects):
                if self.signaled(obj):
                    return self.reply(0,i)
            ns=signed(d)
            if ns==0:
                return self.reply(TIMEOUT,0)
            t.waiting=tuple(objects)
            t.deadline=None if ns<0 else self.clock+ns
            t.state="waiting"
            return "wait"
        if svc==0x1e:
            self.uc.reg_write(REGS[0],self.clock*19200000//1000000000)
            return "resume"
        return super().dispatch_svc(svc)

    def run_scheduled(self,module,offset,steps=100000,quantum=128,timeout_us=5000000):
        require(self.sealed and not self.threads and not self.closed,"Invalid process startup")
        require(1<=steps<=100000 and 1<=quantum<=4096 and 1<=timeout_us<=5000000,"Invalid budget")
        entry=self.address(module,offset,4,(".text",))
        require(self.executable(entry),"Invalid entry")
        self.uc.reg_write(R.UC_ARM64_REG_PC,entry)
        main=Thread(1,self.uc.context_save(),TLS,44,"ready")
        self.threads[1]=main
        self.handles[THREAD_HANDLE]=("thread",main)
        deadline=time.monotonic_ns()+timeout_us*1000
        report={"stop":"budget_or_timeout","instruction_count":0,"switches":0,
                "svc_calls":[],"original_game_booted":False,"original_menu_reached":False}
        pending=[]
        fault=[]
        last=0
        def hook(engine,pc,size,_):
            if time.monotonic_ns()>=deadline:
                engine.emu_stop()
                return
            if size!=4 or not self.executable(pc):
                fault.append("outside_text")
                engine.emu_stop()
                return
            report["instruction_count"]+=1
            self.clock+=100
            word=struct.unpack("<I",engine.mem_read(pc,4))[0]
            if word&0xffe0001f==0xd4000001:
                pending.append((pc,(word>>5)&0xffff))
                engine.emu_stop()
            elif word==0xd65f03c0 and engine.reg_read(REGS[30])==0:
                pending.append((pc,None))
                engine.emu_stop()
        hook_id=self.uc.hook_add(UC_HOOK_CODE,hook)
        try:
            while report["instruction_count"]<steps and time.monotonic_ns()<deadline:
                self.update_waiters()
                ready=[t for t in self.threads.values() if t.state=="ready"]
                if not ready:
                    times=[t.deadline for t in self.threads.values() if t.deadline is not None]
                    if times:
                        self.clock=max(self.clock,min(times))
                        continue
                    report["stop"]="all_threads_exited" if all(t.state in ("created","exited") for t in self.threads.values()) else "deadlock_or_external_wait"
                    break
                t=next((t for t in ready if t.tid>last),ready[0])
                self.current=t
                last=t.tid
                report["switches"]+=1
                self.uc.context_restore(t.context)
                self.uc.reg_write(R.UC_ARM64_REG_TPIDRRO_EL0,t.tls)
                if t.wake is not None:
                    self.reply(*t.wake)
                    t.wake=None
                pc=self.uc.reg_read(R.UC_ARM64_REG_PC)
                pending.clear()
                fault.clear()
                self.uc.emu_start(pc,0,timeout=max(1,(deadline-time.monotonic_ns())//1000),
                                  count=min(quantum,steps-report["instruction_count"]))
                if fault:
                    report["stop"]=fault[0]
                    break
                if pending:
                    pc,svc=pending[0]
                    if svc is None:
                        t.state="exited"
                    else:
                        action=self.dispatch_svc(svc)
                        report["svc_calls"].append({"thread":t.tid,"svc":hex(svc),"action":action})
                        if action=="guest_exit_process":
                            report["stop"]=action
                            break
                        if action not in ("resume","wait","yield","thread_exit"):
                            report["stop"]=action
                            break
                        self.uc.reg_write(R.UC_ARM64_REG_PC,pc+4)
                t.context=self.uc.context_save()
        except UcError as exc:
            report["stop"]="cpu_or_memory_error"
            report["error"]=str(exc)
        finally:
            if self.current is not None:
                self.current.context=self.uc.context_save()
            self.uc.hook_del(hook_id)
        report["threads"]=[{"id":t.tid,"state":t.state,"tls":hex(t.tls),
                           "priority":t.priority} for t in self.threads.values()]
        report["virtual_ns"]=self.clock
        return report

def svc(n):
    return 0xd4000001|(n<<5)

def self_test():
    p=Scheduler()
    # main: create worker, start, wait on event, exit process.
    p.load("main",synthetic_nso([svc(8),0xaa0103e0,svc(9),0xaa1303e1,
        0xd2800022,0x92800003,svc(0x18),svc(7)]))
    # worker preserves argument, sleeps, signals event, reads its TLS, exits.
    p.load("worker",synthetic_nso([0xaa0003f4,0xd284e200,svc(11),0xaa1403e0,
        svc(0x11),0xd53bd062,svc(10)]))
    p.seal()
    assert p.heap_resize(HEAP_STEP)==0
    # Reserve handle 1 for main; create events after main registration by
    # using the next available handles (main is registered on startup).
    write,read=p.create_event()
    p.uc.mem_write(HEAP,struct.pack("<I",read))
    for i,v in {1:p.modules["worker"],2:write,3:HEAP+HEAP_STEP,4:44,5:0,
                19:HEAP}.items():
        p.uc.reg_write(REGS[i],v)
    result=p.run_scheduled("main",0,steps=512,quantum=16)
    assert result["stop"]=="guest_exit_process",result
    calls=result["svc_calls"]
    assert any(c["svc"]=="0x18" and c["action"]=="wait" for c in calls),result
    assert any(c["thread"]==2 and c["svc"]=="0x11" for c in calls),result
    assert len(result["threads"])==2 and result["threads"][0]["tls"]!=result["threads"][1]["tls"]
    assert p.reg(0)==0 and p.reg(1)==0
    # Isolated finite and infinite waits on an unsignaled event.
    def wait_probe(infinite):
        k=Scheduler()
        k.load("main",synthetic_nso([svc(0x18),svc(7)]))
        k.seal()
        assert k.heap_resize(HEAP_STEP)==0
        _,rd=k.create_event()
        k.uc.mem_write(HEAP,struct.pack("<I",rd))
        for i,v in {1:HEAP,2:1,3:(1<<64)-1 if infinite else 1000}.items():
            k.uc.reg_write(REGS[i],v)
        r=k.run_scheduled("main",0,steps=32)
        assert r["stop"]==("deadlock_or_external_wait" if infinite else "guest_exit_process"),r
        if not infinite:
            assert k.reg(0)==TIMEOUT
        return r
    return {"self_test":"PASS","thread_event":result,"timeout":wait_probe(False),
            "deadlock":wait_probe(True)}

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--exefs",type=Path)
    parser.add_argument("--steps",type=int,default=100000)
    parser.add_argument("--out",type=Path)
    a=parser.parse_args()
    if a.self_test==bool(a.exefs):
        parser.error("Choose --self-test or --exefs")
    if a.self_test:
        result=self_test()
    else:
        p=Scheduler()
        for name in ("rtld","main","subsdk0","subsdk1","subsdk2","subsdk3","subsdk4","sdk"):
            file=a.exefs/name
            if file.is_file():
                with file.open("rb") as f:
                    segments=parse_nso(f.read(MAX_FILE+1))
                p.load(name,segments)
        require("rtld" in p.modules and "main" in p.modules,"RTLD and main required")
        p.seal()
        p.uc.reg_write(REGS[1],THREAD_HANDLE)
        result=p.run_scheduled("rtld",0,steps=a.steps)
        result["rtld_startup_contract_confirmed"]=False
    output=json.dumps(result,indent=2)
    if a.out:
        with a.out.open("x",encoding="utf-8") as f:
            f.write(output+"\n")
    print(output)

if __name__=="__main__":
    main()
