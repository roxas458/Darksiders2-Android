#!/usr/bin/env python3
"""Single-thread host Horizon process model and explicit initializer execution."""
import argparse
import json
import struct
import time
from pathlib import Path
from unicorn import UC_PROT_READ, UC_PROT_WRITE, UcError
from unicorn import arm64_const as R
from guest_runtime import Guest, STACK, STACK_SIZE, TLS, synthetic_nso
from auto_link import Module, fixture, link, require
from nso_cpu_probe import parse_nso, MAX_FILE, PAGE

HEAP = 0x7400000000
HEAP_LIMIT = 64*1024*1024
HEAP_STEP = 2*1024*1024
CURRENT_THREAD = 0xffff8000
CURRENT_PROCESS = 0xffff8001
THREAD_HANDLE = 1
REGS = [getattr(R,"UC_ARM64_REG_X"+str(i)) for i in range(31)]
INVALID_SIZE = 0xca01
INVALID_ADDRESS = 0xcc01
INVALID_HANDLE = 0xe401
INVALID_STATE = 0xd401
INVALID_PERMISSION = 0xd801

class Process(Guest):
    def __init__(self):
        super().__init__()
        self.heap_size=0
        self.handles={THREAD_HANDLE:"main_thread"}
        self.closed=False
        self.reset_registers()

    def reset_registers(self, x0=0, x1=0):
        for reg in REGS:
            self.uc.reg_write(reg,0)
        self.uc.reg_write(R.UC_ARM64_REG_NZCV,0)
        self.uc.reg_write(R.UC_ARM64_REG_SP,STACK+STACK_SIZE-16)
        self.uc.reg_write(R.UC_ARM64_REG_TPIDRRO_EL0,TLS)
        self.uc.reg_write(REGS[0],x0)
        self.uc.reg_write(REGS[1],x1)

    def reg(self,i):
        return self.uc.reg_read(REGS[i])

    def reply(self,status,value=None):
        self.uc.reg_write(REGS[0],status)
        if value is not None:
            self.uc.reg_write(REGS[1],value)
        return "resume"

    def spans(self):
        return sorted((lo,hi+1,perm) for lo,hi,perm in self.uc.mem_regions())

    def writable(self,addr,size):
        end=addr+size
        cursor=addr
        for lo,hi,perm in self.spans():
            if lo<=cursor<hi and perm&UC_PROT_WRITE:
                cursor=min(end,hi)
                if cursor==end:
                    return True
        return False

    def heap_resize(self,size):
        if size%HEAP_STEP:
            return INVALID_SIZE
        if size>HEAP_LIMIT:
            return 0xd001
        try:
            if size>self.heap_size:
                self.uc.mem_map(HEAP+self.heap_size,size-self.heap_size,
                                UC_PROT_READ|UC_PROT_WRITE)
            elif size<self.heap_size:
                self.uc.mem_unmap(HEAP+size,self.heap_size-size)
        except UcError:
            return INVALID_STATE
        self.heap_size=size
        return 0

    def memory_info(self,addr):
        spans=self.spans()
        for lo,hi,perm in spans:
            if lo<=addr<hi:
                # Horizon states are a limited model, not firmware-exact flags.
                if HEAP<=lo<HEAP+HEAP_LIMIT:
                    state=5
                elif STACK<=lo<STACK+STACK_SIZE:
                    state=11
                elif TLS<=lo<TLS+PAGE:
                    state=12
                else:
                    state=3 if perm&4 else 4
                return struct.pack("<QQIIIIII",lo,hi-lo,state,0,perm,0,0,0)
        limit=1<<39
        if addr>=limit:
            return None
        lo=max([0]+[hi for _,hi,_ in spans if hi<=addr])
        hi=min([limit]+[lo for lo,_,_ in spans if lo>addr])
        return struct.pack("<QQIIIIII",lo,hi-lo,0,0,0,0,0,0)

    def dispatch_svc(self,svc):
        a,b,c=self.reg(0),self.reg(1),self.reg(2)
        if svc==0x01:
            status=self.heap_resize(b)
            return self.reply(status,HEAP if not status else 0)
        if svc==0x02:
            if a%PAGE:
                return self.reply(INVALID_ADDRESS)
            if not b or b%PAGE:
                return self.reply(INVALID_SIZE)
            if c not in (0,1,3):
                return self.reply(INVALID_PERMISSION)
            if not HEAP<=a or a+b>HEAP+self.heap_size:
                return self.reply(INVALID_STATE)
            try:
                self.uc.mem_protect(a,b,c)
            except UcError:
                return self.reply(INVALID_STATE)
            return self.reply(0)
        if svc==0x06:
            info=self.memory_info(c)
            if info is None or not self.writable(a,len(info)):
                return self.reply(INVALID_ADDRESS,0)
            self.uc.mem_write(a,info)
            return self.reply(0,0)
        if svc==0x24:
            return self.reply(0,1) if b==CURRENT_PROCESS else self.reply(INVALID_HANDLE,0)
        if svc==0x25:
            valid=b==CURRENT_THREAD or self.handles.get(b)=="main_thread"
            return self.reply(0,1) if valid else self.reply(INVALID_HANDLE,0)
        if svc==0x16:
            if a not in self.handles:
                return self.reply(INVALID_HANDLE)
            del self.handles[a]
            return self.reply(0)
        if svc==0x07:
            self.closed=True
        return super().dispatch_svc(svc)

    def run(self,*args,**kwargs):
        require(not self.closed,"Process already exited")
        return super().run(*args,**kwargs)

def initialization_order(modules):
    aliases={}
    for m in modules:
        for name in (m.name,m.soname):
            require(name not in aliases or aliases[name] is m,"Duplicate module alias")
            aliases[name]=m
    order=[]
    active=set()
    done=set()
    def visit(m):
        require(m.name not in active,"Cyclic initialization graph unsupported")
        if m.name in done:
            return
        active.add(m.name)
        for n in m.needed:
            require(n in aliases,"Missing initializer dependency "+n)
            visit(aliases[n])
        active.remove(m.name)
        done.add(m.name)
        order.append(m)
    for m in modules:
        visit(m)
    return order

def initializer_plan(modules,p):
    require(not any(m.name=="rtld" for m in modules),
            "Do not mix original RTLD with host constructor execution")
    plan=[]
    for m in initialization_order(modules):
        require(not any(k in m.tags for k in (32,33,0x6ffffef6,0x6ffffef7)),
                "Preinit/TLS-specific initialization unsupported")
        meta=m.initializers
        if meta["init"]:
            plan.append((m.name,m.name,meta["init"],"DT_INIT"))
        size=meta["init_array_size"]
        require(size<=4096*8,"Initializer array budget")
        if size:
            addr=p.address(m.name,meta["init_array"],size,(".data",".rodata"))
            for (target,) in struct.iter_unpack("<Q",p.uc.mem_read(addr,size)):
                if target in (0,0xffffffffffffffff):
                    continue
                candidates=[(n,target-p.modules[n]) for n,k,lo,hi,*_ in p.regions
                            if k==".text" and lo<=target and target+4<=hi]
                require(len(candidates)==1 and target%4==0,"Invalid constructor pointer")
                owner,offset=candidates[0]
                plan.append((m.name,owner,offset,"DT_INIT_ARRAY"))
        require(len(plan)<=4096,"Initializer count budget")
    return plan

def initialize(p,plan,steps=100000,timeout_us=5000000):
    require(p.sealed,"Seal permissions before constructors")
    require(not getattr(p,"initialization_attempted",False),"Initialization cannot be repeated")
    p.initialization_attempted=True
    deadline=time.monotonic_ns()+timeout_us*1000
    reports=[]
    for declared,owner,offset,kind in plan:
        remaining=(deadline-time.monotonic_ns())//1000
        if steps<=0 or remaining<=0:
            return {"complete":False,"stop":"initializer_budget","calls":reports}
        p.reset_registers()
        report=p.run(owner,offset,steps=min(steps,100000),timeout_us=min(remaining,5000000))
        reports.append({"declared_by":declared,"owner":owner,"kind":kind,"result":report})
        steps-=report["instruction_count"]
        if report["stop"]!="returned_to_zero_sentinel":
            return {"complete":False,"stop":report["stop"],"calls":reports}
    p.reset_registers()
    return {"complete":True,"calls":reports}

def load_process(modules):
    p=Process()
    for m in modules:
        p.load(m.name,m.segments)
    return p

def self_test():
    main=fixture("main")
    old=fixture("sdk",True)
    data=bytearray(old.segments[2][2])
    # Provider dynamic tags: five base entries, SONAME, then NULL.
    struct.pack_into("<qQ",data,0x20+6*16,12,16)
    struct.pack_into("<qQ",data,0x20+7*16,0,0)
    # Constructor writes 42 to SDK data at offset 0x1500.
    sdk=Module("sdk",synthetic_nso([0x14000002,0x1000,0xd2800540,0xd65f03c0,
        0xb0000001,0xd2800540,0xf9028020,0xd65f03c0],data))
    p=load_process([main,sdk])
    assert link([main,sdk],p)==4
    plan=initializer_plan([main,sdk],p)
    assert plan==[("sdk","sdk",16,"DT_INIT")],plan
    assert [m.name for m in initialization_order([main,sdk])]==["sdk","main"]
    p.seal()
    init=initialize(p,plan)
    assert init["complete"],init
    assert struct.unpack("<Q",p.uc.mem_read(p.modules["sdk"]+0x1500,8))[0]==42
    result=p.run("main",main.entry)
    assert result["stop"]=="guest_exit_process" and result["x0"]=="0x2a",result
    # MOVZ X1,#0x20,LSL#16; SVC 1; MOV X2,X1; MOV X0,SP;
    # SVC 6; SVC 7. Query guest heap into guest stack.
    k=Process()
    k.load("kernel",synthetic_nso([0xd2a00401,0xd4000021,0xaa0103e2,
        0x910003e0,0xd40000c1,0xd40000e1]))
    k.seal()
    # Reserve 64 bytes instead of the default 16 for MemoryInfo.
    k.uc.reg_write(R.UC_ARM64_REG_SP,STACK+STACK_SIZE-64)
    kernel=k.run("kernel",0)
    assert kernel["stop"]=="guest_exit_process" and kernel["x0"]=="0x0",kernel
    assert k.heap_size==HEAP_STEP
    info=struct.unpack("<QQIIIIII",k.uc.mem_read(STACK+STACK_SIZE-64,40))
    assert info[:5]==(HEAP,HEAP_STEP,5,0,3),info
    assert k.heap_resize(1)==INVALID_SIZE
    assert k.heap_resize(HEAP_LIMIT+HEAP_STEP)==0xd001
    k.uc.mem_write(HEAP,b"abc")
    assert k.heap_resize(0)==0 and k.heap_resize(HEAP_STEP)==0
    assert bytes(k.uc.mem_read(HEAP,3))==bytes(3)
    return {"self_test":"PASS","constructor_initialization":init,"entry_execution":result,
            "kernel_execution":kernel,"heap_resize_and_zero_fill":True}

def run_directory(path,mode,steps):
    modules=[]
    for name in ("rtld","main","subsdk0","subsdk1","subsdk2","subsdk3","subsdk4","sdk"):
        file=path/name
        if file.is_file():
            with file.open("rb") as f:
                modules.append(Module(name,parse_nso(f.read(MAX_FILE+1))))
    require(any(m.name=="main" for m in modules),"main missing")
    p=load_process(modules)
    report={"mode":mode,"original_game_booted":False,"original_menu_reached":False,
            "rtld_startup_contract_confirmed":False,"single_thread":True}
    if mode=="raw-rtld":
        rtld=next((m for m in modules if m.name=="rtld"),None)
        require(rtld is not None and rtld.entry_branch,"RTLD branch candidate unavailable")
        p.seal()
        # Explicit candidate only: actual commercial process entry ABI unverified.
        p.reset_registers(0,THREAD_HANDLE)
        report["execution"]=p.run("rtld",rtld.entry,steps)
    else:
        require(not any(m.name=="rtld" for m in modules),
                "Host initialization needs a separate directory without rtld")
        report["relocations"]=link(modules,p)
        plan=initializer_plan(modules,p)
        report["initializers"]=[list(x) for x in plan]
        p.seal()
        if mode=="host-initialize":
            report["initialization"]=initialize(p,plan,steps)
    return report

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--exefs",type=Path)
    parser.add_argument("--mode",choices=["plan","host-initialize","raw-rtld"],default="plan")
    parser.add_argument("--steps",type=int,default=100000)
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    if args.self_test==bool(args.exefs) or not 1<=args.steps<=100000:
        parser.error("Choose --self-test or --exefs and a valid step budget")
    report=self_test() if args.self_test else run_directory(args.exefs,args.mode,args.steps)
    output=json.dumps(report,indent=2)
    if args.out:
        with args.out.open("x",encoding="utf-8") as f:
            f.write(output+"\n")
    print(output)

if __name__=="__main__":
    main()
