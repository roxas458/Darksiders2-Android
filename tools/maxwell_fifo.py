#!/usr/bin/env python3
"""Maxwell PFIFO diagnostic capture; no hardware command execution."""
import argparse
import hashlib
import json
import struct
import tempfile
from dataclasses import dataclass, field
from pathlib import Path
from horizon_gpu import (GpuScheduler, Device, NvObject, BAD_PARAMETER,
    NOT_IMPLEMENTED, GPU_BASE, pair_request)
from horizon_ipc import COMMAND_SIZE, word
from horizon_threading import svc
from horizon_process import REGS, HEAP, HEAP_STEP
from guest_runtime import TLS, synthetic_nso
from auto_link import require
from nso_cpu_probe import PAGE, MAX_FILE, parse_nso

BIND_CHANNEL=0x40044101
SET_NVMAP=0x40044801
ALLOC_GPFIFO=0x40084805
MAX_ENTRIES=128
MAX_WORDS=65536
MAX_WRITES=65536
MAX_CAPTURES=64
KNOWN_CLASSES={0x902d,0xb197,0xb1c0,0xb06f,0xa140,0xb0b5}

@dataclass
class Channel:
    address_space:int=0
    nvmap:int=0
    capacity:int=0
    classes:dict=field(default_factory=dict)
    registers:dict=field(default_factory=dict)

def decode_words(words):
    """Expand ordinary methods into ordered (subchannel, method, value) tuples."""
    require(len(words)<=MAX_WORDS,"Pushbuffer word budget")
    out=[]
    i=0
    while i<len(words):
        header=words[i]
        i+=1
        op=header>>29
        method=header&0xfff
        sub=(header>>13)&7
        count=(header>>16)&0x1fff
        require(not header&0x1000,"Reserved method address bit")
        if op==7:
            require(header==0xe0000000 and i==len(words),"Unsupported end marker")
            break
        if op==4:
            out.append((sub,method,count))
            continue
        require(op in (1,3,5),"Unsupported PFIFO secondary opcode "+str(op))
        require(count<=len(words)-i,"Truncated method arguments")
        for j in range(count):
            m=method+(j if op==1 else min(j,1) if op==5 else 0)
            require(m<=0xfff,"Method address overflow")
            out.append((sub,m,words[i+j]))
        i+=count
        require(len(out)<=MAX_WRITES,"Method write budget")
    return out

def decode_entry(raw):
    address=raw&((1<<40)-1)
    count=(raw>>42)&0x1fffff
    # Bit 63 is a prefetch flag, bit 41 is NOT_MAIN; bit 40 is
    # unsupported here. No zero-length control entries.
    require(address%4==0 and not raw&(1<<40) and 0<count<=MAX_WORDS,
            "Unsupported GPFIFO entry")
    return address,count

class MaxwellScheduler(GpuScheduler):
    def __init__(self,root):
        super().__init__(root)
        self.channels={}
        self.captures=[]

    def supports_ioctl(self,req):
        return (super().supports_ioctl(req) or req in
                (BIND_CHANNEL,SET_NVMAP,ALLOC_GPFIFO) or
                (req&0xe000ffff)==0xc0004808)

    def fd_for(self,device):
        return next((fd for fd,obj in self.devices.items() if obj is device),None)

    def channel(self,fd):
        require(fd in self.devices and self.devices[fd].name=="/dev/nvhost-gpu",
                "Invalid GPU channel")
        return self.channels.setdefault(fd,Channel())

    def ioctl(self,device,request,data):
        fd=self.fd_for(device)
        if request==BIND_CHANNEL and device.name=="/dev/nvhost-as-gpu":
            child,=struct.unpack("<I",data)
            try:
                c=self.channel(child)
                require(not c.address_space or c.address_space==fd,"Channel already bound")
                c.address_space=fd
            except ValueError:
                return BAD_PARAMETER,data
            return 0,data
        if device.name=="/dev/nvhost-gpu":
            c=self.channel(fd)
            if request==SET_NVMAP:
                nvmap,=struct.unpack("<I",data)
                if nvmap not in self.devices or self.devices[nvmap].name!="/dev/nvmap":
                    return BAD_PARAMETER,data
                c.nvmap=nvmap
                return 0,data
            if request==ALLOC_GPFIFO:
                entries,flags=struct.unpack("<II",data)
                if not 1<=entries<=MAX_ENTRIES or flags or c.capacity:
                    return BAD_PARAMETER,data
                c.capacity=entries
                return 0,data
            if request&0xe000ffff==0xc0004808:
                # Legacy variable-size submit: header followed by inline entries.
                # Capture only. Never return success or update a guest fence.
                try:
                    self.capture(fd,data)
                except ValueError as exc:
                    self.gpu_log.append({"operation":"gpfifo_rejected","reason":str(exc)})
                    return BAD_PARAMETER,data
                return NOT_IMPLEMENTED,data
        return super().ioctl(device,request,data)

    def capture(self,fd,data):
        c=self.channel(fd)
        require(c.capacity and c.address_space in self.devices and c.nvmap in self.devices,
                "Channel missing allocation or binding")
        require(len(self.captures)<MAX_CAPTURES,"Capture budget")
        require(len(data)>=24,"Submit header truncated")
        pointer,count,flags,fence_id,fence_value=struct.unpack_from("<QIIII",data)
        require(0<count<=min(c.capacity,MAX_ENTRIES) and len(data)==24+count*8,
                "Inline entry count/size mismatch")
        streams=[]
        writes=[]
        total=0
        # Decode completely before mutating diagnostic state.
        for (raw,) in struct.iter_unpack("<Q",data[24:]):
            address,n=decode_entry(raw)
            total+=n
            require(total<=MAX_WORDS,"Submission word budget")
            stream=self.gpu_read(c.address_space,address,n*4)
            words=struct.unpack("<"+"I"*n,stream)
            decoded=decode_words(words)
            require(len(writes)+len(decoded)<=MAX_WRITES,"Submission method budget")
            writes.extend(decoded)
            streams.append({"address":hex(address),"words":n,"sha256":hashlib.sha256(stream).hexdigest()})
        classes=dict(c.classes)
        registers=dict(c.registers)
        events=[]
        unknown=set()
        macro_calls=0
        for sub,method,value in writes:
            if method==0:
                classes[sub]=value
                if value not in KNOWN_CLASSES:
                    unknown.add(value)
            else:
                cls=classes.get(sub)
                if method>=0xe00:
                    macro_calls+=1
                # Last observed method value, not hardware register semantics.
                registers[(sub,cls,method)]=value
            if len(events)<256:
                events.append({"subchannel":sub,"class":classes.get(sub),
                               "method_dword":method,"value":value})
        require(len(registers)<=MAX_WRITES,"Register trace budget")
        c.classes,c.registers=classes,registers
        report={"channel":fd,"streams":streams,"words":total,"method_writes":len(writes),
                "method_preview":events,"preview_truncated":len(writes)>len(events),
                "unknown_classes":sorted(unknown),"macro_method_count":macro_calls,
                "flags":flags,"requested_fence":{"id":fence_id,"value":fence_value},
                "completed_fence":False,"gpu_execution":False}
        self.captures.append(report)
        return report

    def dispatch_packet(self,session,request,buf):
        # Drop diagnostic channels after the underlying device fd closes.
        response=super().dispatch_packet(session,request,buf)
        for fd in list(self.channels):
            if fd not in self.devices:
                del self.channels[fd]
        return response

    def run_scheduled(self,*args,**kwargs):
        result=super().run_scheduled(*args,**kwargs)
        result["maxwell_captures"]=self.captures
        result["vulkan_translation"]=False
        return result

def header(op,sub,method,count):
    return (op<<29)|(sub<<13)|method|(count<<16)

def self_test():
    words=[header(1,0,0,1),0xb197,header(1,0,0x100,2),11,22,
           header(3,0,0x102,2),33,44,header(4,0,0x103,55),
           header(5,0,0x104,3),66,77,88]
    decoded=decode_words(words)
    assert decoded==[(0,0,0xb197),(0,0x100,11),(0,0x101,22),
                     (0,0x102,33),(0,0x102,44),(0,0x103,55),
                     (0,0x104,66),(0,0x105,77),(0,0x105,88)]
    for invalid in ([header(1,0,0,2),1],[header(6,0,0,0)],
                    [header(1,0,0xfff,2),1,2]):
        try:
            decode_words(invalid)
        except ValueError:
            pass
        else:
            raise AssertionError("Malformed pushbuffer accepted")
    with tempfile.TemporaryDirectory() as root:
        p=MaxwellScheduler(root)
        p.load("main",synthetic_nso([svc(0x21),svc(7)]))
        p.seal()
        assert p.heap_resize(HEAP_STEP)==0
        p.devices={1:Device("/dev/nvmap"),2:Device("/dev/nvhost-as-gpu"),3:Device("/dev/nvhost-gpu")}
        p.nv_objects[1]=NvObject(PAGE,HEAP+3*PAGE,PAGE,0)
        p.devices[2].mappings[GPU_BASE]=(1,0,PAGE)
        assert p.ioctl(p.devices[2],BIND_CHANNEL,struct.pack("<I",3))[0]==0
        assert p.ioctl(p.devices[3],SET_NVMAP,struct.pack("<I",1))[0]==0
        assert p.ioctl(p.devices[3],ALLOC_GPFIFO,struct.pack("<II",8,0))[0]==0
        p.uc.mem_write(HEAP+3*PAGE,struct.pack("<"+"I"*len(words),*words))
        raw=GPU_BASE|(len(words)<<42)
        arg=struct.pack("<QIIIIQ",0,1,0,7,9,raw)
        request=0xc0004808|(len(arg)<<16)
        src,dst=HEAP+PAGE,HEAP+2*PAGE
        p.uc.mem_write(src,arg)
        p.uc.mem_write(dst,bytes([0xa5])*len(arg))
        nv=p.session("nvdrv")
        p.lookup(nv,"ipc").registered=True
        p.uc.mem_write(TLS,pair_request(3,request,src,dst,len(arg)))
        p.uc.reg_write(REGS[0],nv)
        result=p.run_scheduled("main",0,steps=32)
        assert result["stop"]=="guest_exit_process",result
        assert word(p.uc.mem_read(TLS,COMMAND_SIZE),32)==NOT_IMPLEMENTED
        assert bytes(p.uc.mem_read(dst,len(arg)))==bytes([0xa5])*len(arg)
        assert len(p.captures)==1 and p.captures[0]["method_writes"]==len(decoded)
        assert p.channels[3].registers[(0,0xb197,0x105)]==88
        assert p.captures[0]["completed_fence"] is False
        # A bad unmapped entry must not partially commit state.
        bad=struct.pack("<QIIIIQ",0,1,0,7,10,(GPU_BASE+PAGE)|(1<<42))
        assert p.ioctl(p.devices[3],request,bad)[0]==BAD_PARAMETER
        assert len(p.captures)==1
        p.close_files()
        return {"self_test":"PASS","decoder_modes":4,"malformed_packets_rejected":True,
                "guest_gpfifo_capture":result,"unmapped_rejected":True,
                "fence_not_signaled":True,"gpu_execution":False}

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--exefs",type=Path)
    parser.add_argument("--romfs",type=Path)
    parser.add_argument("--steps",type=int,default=100000)
    parser.add_argument("--out",type=Path)
    a=parser.parse_args()
    if a.self_test==bool(a.exefs) or (a.exefs and not a.romfs):
        parser.error("Choose --self-test or --exefs with --romfs")
    if a.self_test:
        result=self_test()
    else:
        p=MaxwellScheduler(a.romfs)
        try:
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
        finally:
            p.close_files()
    output=json.dumps(result,indent=2)
    if a.out:
        with a.out.open("x",encoding="utf-8") as f:
            f.write(output+"\n")
    print(output)

if __name__=="__main__":
    main()
