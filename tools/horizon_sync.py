#!/usr/bin/env python3
"""Single-core Horizon mutex and condition-variable arbitration subset."""
import struct
import json
import argparse
from collections import defaultdict, deque
from pathlib import Path
from horizon_threading import Scheduler, Thread, signed, svc, TIMEOUT
from horizon_process import REGS, INVALID_HANDLE, INVALID_STATE, INVALID_ADDRESS, HEAP, HEAP_STEP
from guest_runtime import TLS, synthetic_nso
from auto_link import require
from nso_cpu_probe import MAX_FILE, parse_nso

WAITERS=0x40000000
CANCELLED=0xec01

class SyncScheduler(Scheduler):
    def __init__(self):
        super().__init__()
        self.mutex_waiters=defaultdict(deque)
        self.condition_waiters=defaultdict(deque)
        self.cancel_pending=set()

    def word_ok(self,addr):
        return addr%4==0 and self.readable(addr,4) and self.writable(addr,4)

    def word(self,addr):
        return struct.unpack("<I",self.uc.mem_read(addr,4))[0]

    def put(self,addr,value):
        self.uc.mem_write(addr,struct.pack("<I",value))

    def owner(self,tag):
        item=self.handles.get(tag)
        return item[1] if item and item[0]=="thread" else None

    def wake_thread(self,t,result):
        t.state="ready"
        t.deadline=None
        t.waiting=()
        t.wake=(result,None)

    def release(self,addr,t):
        if not self.word_ok(addr):
            return INVALID_ADDRESS
        if self.owner(self.word(addr)&~WAITERS) is not t:
            return INVALID_STATE
        q=self.mutex_waiters.get(addr)
        if q:
            child,tag,result=q.popleft()
            self.put(addr,tag|(WAITERS if q else 0))
            self.wake_thread(child,result)
            if not q:
                del self.mutex_waiters[addr]
        else:
            self.put(addr,0)
        return 0

    def reacquire(self,t,addr,tag,result):
        t.deadline=None
        if not self.word_ok(addr):
            self.wake_thread(t,INVALID_ADDRESS)
            return
        word=self.word(addr)
        if word==0:
            self.put(addr,tag)
            self.wake_thread(t,result)
        elif self.owner(word&~WAITERS) is None:
            self.wake_thread(t,INVALID_STATE)
        else:
            self.put(addr,word|WAITERS)
            t.state="mutex_wait"
            self.mutex_waiters[addr].append((t,tag,result))

    def update_waiters(self):
        super().update_waiters()
        for key in list(self.condition_waiters):
            q=self.condition_waiters[key]
            remaining=deque()
            while q:
                t,addr,tag=q.popleft()
                if t.deadline is not None and self.clock>=t.deadline:
                    self.reacquire(t,addr,tag,TIMEOUT)
                else:
                    remaining.append((t,addr,tag))
            if remaining:
                self.condition_waiters[key]=remaining
            else:
                del self.condition_waiters[key]
                if self.word_ok(key):
                    self.put(key,0)

    def dispatch_svc(self,n):
        a,b,c,d=(self.reg(i) for i in range(4))
        t=self.current
        tag=c&0xffffffff
        if n==0x19:
            target=self.owner(a&0xffffffff)
            if target is None:
                return self.reply(INVALID_HANDLE)
            if target.state=="waiting":
                self.wake_thread(target,CANCELLED)
            else:
                self.cancel_pending.add(target.tid)
            return self.reply(0)
        if n==0x18 and t.tid in self.cancel_pending:
            self.cancel_pending.remove(t.tid)
            return self.reply(CANCELLED)
        if n==0x1a:
            owner=a&0xffffffff
            if not self.word_ok(b):
                return self.reply(INVALID_ADDRESS)
            if self.owner(tag) is not t or self.owner(owner) is None or owner==tag:
                return self.reply(INVALID_HANDLE)
            # Userspace sets the waiter bit before making this SVC.
            if self.word(b)!=(owner|WAITERS):
                return self.reply(0)
            t.state="mutex_wait"
            self.mutex_waiters[b].append((t,tag,0))
            return "wait"
        if n==0x1b:
            return self.reply(self.release(a,t))
        if n==0x1c:
            if a==b or not self.word_ok(a) or not self.word_ok(b):
                return self.reply(INVALID_ADDRESS)
            if self.owner(tag) is not t:
                return self.reply(INVALID_HANDLE)
            status=self.release(a,t)
            if status:
                return self.reply(status)
            ns=signed(d)
            if ns==0:
                self.reacquire(t,a,tag,TIMEOUT)
            else:
                self.put(b,1)
                t.state="condition_wait"
                t.deadline=None if ns<0 else self.clock+ns
                self.condition_waiters[b].append((t,a,tag))
            return "wait"
        if n==0x1d:
            if not self.word_ok(a):
                return "invalid_condition_key"
            count=signed(b,32)
            q=self.condition_waiters.get(a)
            if q:
                remaining=len(q) if count<=0 else min(count,len(q))
                for _ in range(remaining):
                    waiter,addr,wt=q.popleft()
                    self.reacquire(waiter,addr,wt,0)
                if not q:
                    del self.condition_waiters[a]
                    self.put(a,0)
            # void SVC: do not synthesize a return value.
            return "resume"
        return super().dispatch_svc(n)

def self_test():
    p=SyncScheduler()
    p.load("main",synthetic_nso([svc(0x1b),svc(7)]))
    p.seal()
    assert p.heap_resize(HEAP_STEP)==0
    a,b=HEAP,HEAP+4
    # Exercise contended mutex transfer and condition wait/reacquire.
    t1=Thread(1,p.uc.context_save(),TLS,44,"ready")
    t2=Thread(2,p.uc.context_save(),TLS+4096,44,"ready")
    p.threads={1:t1,2:t2}
    p.handles={1:("thread",t1),2:("thread",t2)}
    def call(t,n,*args):
        p.current=t
        for i,v in enumerate(args):
            p.uc.reg_write(REGS[i],v)
        return p.dispatch_svc(n)
    p.put(a,1|WAITERS)
    assert call(t2,0x1a,1,a,2)=="wait"
    assert t2.state=="mutex_wait"
    assert call(t1,0x1b,a)=="resume" and p.word(a)==2
    assert t2.state=="ready" and t2.wake==(0,None)
    assert call(t2,0x1c,a,b,2,(1<<64)-1)=="wait"
    assert p.word(a)==0 and p.word(b)==1
    p.put(a,1)
    assert call(t1,0x1d,b,1)=="resume"
    assert t2.state=="mutex_wait" and p.word(a)==(1|WAITERS)
    assert call(t1,0x1b,a)=="resume" and p.word(a)==2
    assert t2.wake==(0,None)
    # Timeout while unlocked: reacquire before returning.
    assert call(t2,0x1c,a,b,2,100)=="wait"
    p.clock+=100
    p.update_waiters()
    assert p.word(a)==2 and p.word(b)==0 and t2.wake==(TIMEOUT,None)
    # Pending and active cancellation of synchronization waits.
    assert call(t1,0x19,2)=="resume"
    assert call(t2,0x18,0,0,0,0)=="resume" and p.reg(0)==CANCELLED
    t2.state="waiting"
    t2.deadline=None
    assert call(t1,0x19,2)=="resume" and t2.wake==(CANCELLED,None)
    # Execute real guest ArbitrateUnlock and ExitProcess.
    g=SyncScheduler()
    g.load("main",synthetic_nso([svc(0x1b),svc(7)]))
    g.seal()
    assert g.heap_resize(HEAP_STEP)==0
    g.put(HEAP,1)
    g.uc.reg_write(REGS[0],HEAP)
    report=g.run_scheduled("main",0,steps=32)
    assert report["stop"]=="guest_exit_process" and g.word(HEAP)==0 and g.reg(0)==0,report
    return {"self_test":"PASS","mutex_handoff":True,"condition_reacquire":True,
            "condition_timeout":True,"active_and_pending_cancel":True,
            "guest_execution":report}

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
        p=SyncScheduler()
        for name in ("rtld","main","subsdk0","subsdk1","subsdk2","subsdk3","subsdk4","sdk"):
            file=a.exefs/name
            if file.is_file():
                with file.open("rb") as f:
                    p.load(name,parse_nso(f.read(MAX_FILE+1)))
        require("rtld" in p.modules and "main" in p.modules,"RTLD and main required")
        p.seal()
        p.uc.reg_write(REGS[1],1)
        result=p.run_scheduled("rtld",0,steps=a.steps)
        result["rtld_startup_contract_confirmed"]=False
    output=json.dumps(result,indent=2)
    if a.out:
        with a.out.open("x",encoding="utf-8") as f:
            f.write(output+"\n")
    print(output)

if __name__=="__main__":
    main()
