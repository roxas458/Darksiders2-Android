#!/usr/bin/env python3
"""Bounded NV driver memory model and command capture; no GPU execution."""
import argparse
import json
import struct
import tempfile
from pathlib import Path
from dataclasses import dataclass, field
from horizon_filesystem import FilesystemScheduler, Buffer, MAX_BUFFER, decode
from horizon_ipc import (COMMAND_SIZE, SFCI, align16, word, encode_response,
                         make_request, Unsupported)
from horizon_threading import svc, MAX_HANDLES
from horizon_process import REGS, HEAP, HEAP_STEP, INVALID_ADDRESS, CURRENT_PROCESS
from guest_runtime import TLS, synthetic_nso
from auto_link import require
from nso_cpu_probe import PAGE, MAX_FILE, parse_nso

CREATE=0xc0080101
ALLOC=0xc0200104
PARAM=0xc00c0109
MAP=0xc0284106
UNMAP=0xc0084105
MAX_OBJECTS=128
MAX_GPU_BYTES=64*1024*1024
GPU_BASE=0x100000000
GPU_LIMIT=1<<40
BAD_PARAMETER=4
NOT_IMPLEMENTED=1

@dataclass
class Transfer:
    address:int
    size:int

@dataclass
class NvObject:
    size:int
    address:int=0
    alignment:int=0
    kind:int=0

@dataclass
class Device:
    name:str
    mappings:dict=field(default_factory=dict)

def map_descriptor(packet,offset,kind):
    size,lo,flags=struct.unpack_from("<III",packet,offset)
    require(flags&3==0,"Unsupported alias mode")
    address=lo|(((flags>>28)&15)<<32)|(((flags>>2)&0x3fffff)<<36)
    size|=((flags>>24)&15)<<32
    require(0<size<=MAX_BUFFER and address+size<=1<<39,"NV buffer bounds")
    return Buffer(kind,address,size)

def parse_nv(packet):
    h0,h1=word(packet,0),word(packet,4)
    layout=h0>>16
    if layout==0x110:
        require(h0&0xffff==4 and not h1&~0x3ff,"Paired alias header")
        buffers=(map_descriptor(packet,8,"send"),map_descriptor(packet,20,"receive"))
        raw=32
    elif layout==0 and h1&0x80000000 and word(packet,8)==4:
        # Special header: two copied handles, no PID or moved handles.
        require(h0&0xffff==4 and not h1&~0x800003ff,"NV special header")
        buffers=("copied",word(packet,12),word(packet,16))
        raw=20
    else:
        return decode(packet)
    length=(h1&0x3ff)*4
    start=align16(raw)
    require(32<=length<=COMMAND_SIZE-raw and start+16<=raw+length,"NV CMIF bounds")
    magic,version,cmd,token=struct.unpack_from("<IIII",packet,start)
    require(magic==SFCI and version==0 and token==0,"NV CMIF header")
    end=start+16+length-32
    require(end<=raw+length,"NV CMIF payload")
    return (4,False,cmd,packet[start+16:end]),buffers

class GpuScheduler(FilesystemScheduler):
    def __init__(self,root):
        super().__init__(root)
        self.nv_objects={}
        self.devices={}
        self.next_object=1
        self.next_fd=1
        self.gpu_next=GPU_BASE
        self.gpu_log=[]

    def service_available(self,name):
        return name=="nvdrv" or super().service_available(name)

    def parse_request(self,packet):
        return parse_nv(packet)

    def nv_result(self,error=0,fd=None):
        data=struct.pack("<I",error) if fd is None else struct.pack("<II",fd,error)
        return encode_response(0,data)

    def dispatch_svc(self,n):
        if n==0x15:
            # Transfer-memory metadata only; no physical pages or host handles.
            addr,size,perm=(self.reg(i) for i in (1,2,3))
            if not size or size>MAX_GPU_BYTES or addr%PAGE or size%PAGE or perm!=0 or not self.writable(addr,size):
                return self.reply(INVALID_ADDRESS,0)
            if len(self.handles)>=MAX_HANDLES:
                return self.reply(0xce01,0)
            return self.reply(0,self.handle("transfer",Transfer(addr,size)))
        return super().dispatch_svc(n)

    def supports_ioctl(self,request):
        return request in (CREATE,ALLOC,PARAM,MAP,UNMAP)

    def ioctl(self,device,request,data):
        if device.name=="/dev/nvmap":
            if request==CREATE:
                size,_=struct.unpack("<II",data)
                if not size or size%PAGE or len(self.nv_objects)>=MAX_OBJECTS or sum(o.size for o in self.nv_objects.values())+size>MAX_GPU_BYTES:
                    return BAD_PARAMETER,data
                h=self.next_object
                self.next_object+=1
                self.nv_objects[h]=NvObject(size)
                return 0,struct.pack("<II",size,h)
            if request==ALLOC:
                h,heap,flags,align,kind,addr=struct.unpack("<IIIIB7xQ",data)
                o=self.nv_objects.get(h)
                if not o or o.address or not addr or align<PAGE or align&(align-1) or addr%align or not self.readable(addr,o.size) or not self.writable(addr,o.size):
                    return BAD_PARAMETER,data
                o.address,o.alignment,o.kind=addr,align,kind
                return 0,data
            if request==PARAM:
                h,param,_=struct.unpack("<III",data)
                o=self.nv_objects.get(h)
                if not o or param not in (1,2,5):
                    return BAD_PARAMETER,data
                return 0,struct.pack("<III",h,param,{1:o.size,2:o.alignment,5:o.kind}[param])
        if device.name=="/dev/nvhost-as-gpu":
            if request==MAP:
                flags,kind,h,page,off,size,va=struct.unpack("<IIIIQQQ",data)
                o=self.nv_objects.get(h)
                if not o or not o.address or flags&~4 or page not in (0,PAGE) or off%PAGE:
                    return BAD_PARAMETER,data
                size=size or o.size-off
                if not size or size%PAGE or off+size>o.size or self.gpu_next+size>GPU_LIMIT:
                    return BAD_PARAMETER,data
                va=self.gpu_next
                self.gpu_next+=size
                device.mappings[va]=(h,off,size)
                return 0,struct.pack("<IIIIQQQ",flags,kind,h,PAGE,off,size,va)
            if request==UNMAP:
                va,=struct.unpack("<Q",data)
                if va not in device.mappings:
                    return BAD_PARAMETER,data
                del device.mappings[va]
                return 0,data
        return NOT_IMPLEMENTED,data

    def gpu_read(self,fd,va,size):
        require(0<size<=MAX_BUFFER,"GPU read budget")
        dev=self.devices.get(fd)
        require(dev is not None,"Unknown GPU address space")
        for base,(h,off,length) in dev.mappings.items():
            if base<=va and va+size<=base+length:
                obj=self.nv_objects[h]
                addr=obj.address+off+va-base
                require(self.readable(addr,size),"GPU backing no longer readable")
                return bytes(self.uc.mem_read(addr,size))
        raise ValueError("Unmapped GPU address")

    def dispatch_packet(self,session,request,buf):
        if session.name!="nvdrv":
            if isinstance(buf,tuple):
                raise Unsupported("NV-only descriptor combination")
            return super().dispatch_packet(session,request,buf)
        kind,pid,cmd,data=request
        if kind==5:
            return super().dispatch_packet(session,request,buf)
        require(not pid,"Unexpected NV PID header")
        if cmd==3:
            require(isinstance(buf,tuple) and len(buf)==3 and buf[0]=="copied" and len(data)==4,"NV Initialize handles")
            transfer=self.lookup(buf[2],"transfer")
            require(buf[1]==CURRENT_PROCESS and isinstance(transfer,Transfer) and word(data,0)==transfer.size,"Invalid transfer memory")
            session.registered=True
            self.gpu_log.append({"operation":"initialize","mode":"metadata_only"})
            return self.nv_result()
        if not session.registered:
            raise Unsupported("NV session not initialized")
        if cmd==0:
            require(isinstance(buf,Buffer) and buf.kind=="send" and not data and buf.size<=128 and self.readable(buf.address,buf.size),"NV device path")
            name=bytes(self.uc.mem_read(buf.address,buf.size)).rstrip(b"\0").decode("ascii")
            if name not in ("/dev/nvmap","/dev/nvhost-as-gpu","/dev/nvhost-gpu","/dev/nvhost-ctrl-gpu","/dev/nvhost-ctrl"):
                return self.nv_result(NOT_IMPLEMENTED,0xffffffff)
            require(len(self.devices)<32,"NV fd budget")
            fd=self.next_fd
            self.next_fd+=1
            self.devices[fd]=Device(name)
            self.gpu_log.append({"operation":"open","device":name,"fd":fd})
            return self.nv_result(0,fd)
        if cmd==2:
            require(buf is None and len(data)==4,"NV Close arguments")
            fd=word(data,0)
            if fd not in self.devices:
                return self.nv_result(BAD_PARAMETER)
            del self.devices[fd]
            return self.nv_result()
        if cmd==1:
            require(len(data)==8,"NV ioctl arguments")
            fd,req=struct.unpack("<II",data)
            dev=self.devices.get(fd)
            if not dev:
                return self.nv_result(BAD_PARAMETER)
            log={"operation":"ioctl","device":dev.name,"request":hex(req)}
            self.gpu_log.append(log)
            if not self.supports_ioctl(req):
                log["status"]="unsupported"
                # Never report successful GPU command execution.
                return self.nv_result(NOT_IMPLEMENTED)
            require(isinstance(buf,tuple) and len(buf)==2,"NV ioctl paired buffers")
            src,dst=buf
            n=(req>>16)&0x1fff
            require(src.size==dst.size==n and self.readable(src.address,n),"NV ioctl input size")
            self.output(dst,n)
            arg=bytes(self.uc.mem_read(src.address,n))
            error,out=self.ioctl(dev,req,arg)
            if not error:
                self.uc.mem_write(dst.address,bytes(out))
            log["status"]=error
            return self.nv_result(error)
        raise Unsupported("NV service command "+str(cmd))

    def run_scheduled(self,*args,**kwargs):
        result=super().run_scheduled(*args,**kwargs)
        result["gpu"]=self.gpu_log
        result["gpu_execution"]=False
        result["nvn_rendering"]=False
        return result

def pair_request(fd,req,src,dst,n):
    packet=bytearray(COMMAND_SIZE)
    struct.pack_into("<II",packet,0,4|(0x110<<16),10)
    for pos,addr in ((8,src),(20,dst)):
        struct.pack_into("<III",packet,pos,n,addr&0xffffffff,(((addr>>32)&15)<<28)|((addr>>36)<<2))
    struct.pack_into("<IIIIII",packet,32,SFCI,0,1,0,fd,req)
    return bytes(packet)

def self_test():
    from horizon_filesystem import request_buffer
    from horizon_threading import Thread
    with tempfile.TemporaryDirectory() as root:
        p=GpuScheduler(root)
        p.load("main",synthetic_nso([svc(0x21),svc(7)]))
        p.seal()
        assert p.heap_resize(HEAP_STEP)==0
        p.current=Thread(1,p.uc.context_save(),TLS,44,"ready")
        sm=p.session("sm:")
        def send(h,packet):
            p.uc.mem_write(TLS,bytes(packet))
            p.uc.reg_write(REGS[0],h)
            assert p.dispatch_svc(0x21)=="resume",p.ipc_log[-1]
            return bytes(p.uc.mem_read(TLS,COMMAND_SIZE))
        send(sm,make_request(0,bytes(8),True))
        nv=word(send(sm,make_request(1,b"nvdrv\0\0\0")),12)
        for i,v in {1:HEAP,2:PAGE,3:0}.items():
            p.uc.reg_write(REGS[i],v)
        assert p.dispatch_svc(0x15)=="resume" and p.reg(0)==0
        transfer=p.reg(1)
        init=bytearray(COMMAND_SIZE)
        struct.pack_into("<IIIII",init,0,4,0x80000009,4,CURRENT_PROCESS,transfer)
        struct.pack_into("<IIIII",init,32,SFCI,0,3,0,PAGE)
        assert word(send(nv,init),32)==0
        src,dst,back=HEAP+PAGE,HEAP+2*PAGE,HEAP+3*PAGE
        def open_dev(name):
            raw=name.encode()
            p.uc.mem_write(src,raw)
            r=send(nv,request_buffer(0,b"","send",src,len(raw)))
            assert word(r,36)==0
            return word(r,32)
        nvmap=open_dev("/dev/nvmap")
        asgpu=open_dev("/dev/nvhost-as-gpu")
        def ioctl(fd,req,arg):
            p.uc.mem_write(src,arg)
            packet=pair_request(fd,req,src,dst,len(arg))
            response=send(nv,packet)
            return word(response,32),bytes(p.uc.mem_read(dst,len(arg)))
        err,data=ioctl(nvmap,CREATE,struct.pack("<II",PAGE,0))
        assert err==0
        h=word(data,4)
        assert ioctl(nvmap,ALLOC,struct.pack("<IIIIB7xQ",h,0,0,PAGE,0,back))[0]==0
        p.uc.mem_write(back,b"DS2-GPU")
        err,data=ioctl(asgpu,MAP,struct.pack("<IIIIQQQ",0,0,h,PAGE,0,PAGE,0))
        assert err==0
        va=struct.unpack_from("<Q",data,32)[0]
        assert p.gpu_read(asgpu,va,7)==b"DS2-GPU"
        arg=struct.pack("<III",h,1,0)
        p.uc.mem_write(src,arg)
        p.uc.mem_write(TLS,pair_request(nvmap,PARAM,src,dst,len(arg)))
        p.uc.reg_write(REGS[0],nv)
        p.current=None
        report=p.run_scheduled("main",0,steps=32)
        assert report["stop"]=="guest_exit_process" and word(p.uc.mem_read(dst,12),8)==PAGE,report
        assert ioctl(asgpu,UNMAP,struct.pack("<Q",va))[0]==0
        try:
            p.gpu_read(asgpu,va,1)
        except ValueError:
            pass
        else:
            raise AssertionError("Unmapped GPU memory accessible")
        p.close_files()
        return {"self_test":"PASS","gpu_memory_mapping":True,"guest_ioctl":report,
                "gpu_execution":False,"nvn_rendering":False}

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
        p=GpuScheduler(a.romfs)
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
