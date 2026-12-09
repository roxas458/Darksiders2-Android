#!/usr/bin/env python3
"""Horizon HIPC/CMIF service dispatch on the executing guest's TLS."""
import argparse
import json
import struct
from dataclasses import dataclass
from pathlib import Path
from horizon_sync import SyncScheduler
from horizon_threading import Thread, svc, MAX_HANDLES, RESOURCE_LIMIT
from horizon_process import REGS, INVALID_HANDLE, INVALID_ADDRESS
from guest_runtime import TLS, synthetic_nso
from auto_link import require
from nso_cpu_probe import PAGE, MAX_FILE, parse_nso

COMMAND_SIZE=256
SFCI=0x49434653
SFCO=0x4f434653
LANGUAGES=("en-US","en-GB","ja","fr","de","it","es","ru","ko","zh-CN","zh-TW")

class Unsupported(ValueError):
    pass

def align16(n):
    return (n+15)&~15

def word(data,off):
    require(0<=off<=len(data)-4,"IPC word bounds")
    return struct.unpack_from("<I",data,off)[0]

def parse(packet):
    require(len(packet)==COMMAND_SIZE,"TLS command buffer size")
    h0,h1=word(packet,0),word(packet,4)
    if h0>>16 or h1&~0x800003ff or (h0&0xffff) not in (4,5):
        raise Unsupported("HIPC descriptor or command type")
    raw=8
    pid=bool(h1&0x80000000)
    if pid:
        if word(packet,8)!=1:
            raise Unsupported("Only PID special header supported")
        raw=20
    length=(h1&0x3ff)*4
    start=align16(raw)
    require(32<=length<=COMMAND_SIZE-raw and start+16<=raw+length,"CMIF raw length")
    magic,version,command,token=struct.unpack_from("<IIII",packet,start)
    require(magic==SFCI,"Invalid SFCI magic")
    if version!=0 or token!=0:
        raise Unsupported("CMIF version or token")
    size=length-32
    require(start+16+size<=raw+length,"CMIF payload bounds")
    return h0&0xffff,pid,command,packet[start+16:start+16+size]

def encode_response(status,payload=b"",moved=None):
    raw=16 if moved is not None else 8
    length=32+len(payload)
    require(len(payload)%4==0 and raw+length<=COMMAND_SIZE,"Reply bounds")
    data=bytearray(COMMAND_SIZE)
    struct.pack_into("<II",data,0,0,(length//4)|(0x80000000 if moved is not None else 0))
    if moved is not None:
        struct.pack_into("<II",data,8,1<<5,moved)
    start=align16(raw)
    struct.pack_into("<IIII",data,start,SFCO,0,status,0)
    data[start+16:start+16+len(payload)]=payload
    return bytes(data)

def make_request(command,payload=b"",pid=False,kind=4):
    raw=20 if pid else 8
    start=align16(raw)
    length=32+len(payload)
    require(len(payload)%4==0 and raw+length<=COMMAND_SIZE,"Request bounds")
    data=bytearray(COMMAND_SIZE)
    struct.pack_into("<II",data,0,kind,(length//4)|(0x80000000 if pid else 0))
    if pid:
        struct.pack_into("<I",data,8,1)
    struct.pack_into("<IIII",data,start,SFCI,0,command,0)
    data[start+16:start+16+len(payload)]=payload
    return bytes(data)

@dataclass
class Session:
    name:str
    registered:bool=False

class IpcScheduler(SyncScheduler):
    def __init__(self,language="en-US"):
        super().__init__()
        require(language in LANGUAGES,"Unsupported language")
        self.language=language
        self.ipc_log=[]

    def session(self,name):
        return self.handle("ipc",Session(name))

    def service_available(self,name):
        return name in ("set","ds2:sys")

    def parse_request(self,packet):
        return parse(packet),None

    def dispatch_packet(self,session,request,buffer):
        if buffer is not None:
            raise Unsupported("Unexpected descriptor")
        return self.dispatch_request(session,*request)

    def dispatch_request(self,session,kind,pid,command,payload):
        if kind==5:
            if pid or payload or command!=3:
                raise Unsupported("CMIF control command")
            # QueryPointerBufferSize: no pointer-buffer transport yet.
            return encode_response(0,struct.pack("<I",0))
        if session.name=="sm:":
            if command==0:
                require(pid and payload==bytes(8),"Invalid SM RegisterClient")
                session.registered=True
                return encode_response(0)
            if command!=1:
                raise Unsupported("SM command "+str(command))
            require(not pid and len(payload)==8,"Invalid service name payload")
            if not session.registered:
                return encode_response((2<<9)|21)
            name,sep,tail=payload.partition(b"\0")
            require(name and not any(tail) and all(33<=x<=126 for x in name),
                    "Invalid service name")
            name=name.decode("ascii")
            if not self.service_available(name):
                raise Unsupported("Unimplemented service "+name)
            if len(self.handles)>=MAX_HANDLES:
                return encode_response((3<<9)|21)
            return encode_response(0,moved=self.session(name))
        require(not pid and not payload,"Unexpected service input")
        if session.name=="set" and command==0:
            # Settings server GetLanguageCode, configured by the host.
            return encode_response(0,self.language.encode("ascii").ljust(8,b"\0"))
        if session.name=="ds2:sys" and command==0:
            # Explicitly project-local version service, not a Nintendo service.
            return encode_response(0,struct.pack("<I",1))
        raise Unsupported(session.name+" command "+str(command))

    def dispatch_svc(self,n):
        if n==0x1f:
            ptr=self.reg(1)
            if not self.readable(ptr,4):
                return self.reply(INVALID_ADDRESS,0)
            if bytes(self.uc.mem_read(ptr,4))!=b"sm:\0":
                self.ipc_log.append({"stop":"unsupported_named_port"})
                return "unsupported_named_port"
            if len(self.handles)>=MAX_HANDLES:
                return self.reply(RESOURCE_LIMIT,0)
            return self.reply(0,self.session("sm:"))
        if n==0x21:
            h=self.reg(0)&0xffffffff
            session=self.lookup(h,"ipc")
            if session is None:
                return self.reply(INVALID_HANDLE)
            addr=self.current.tls
            if not self.readable(addr,COMMAND_SIZE) or not self.writable(addr,COMMAND_SIZE):
                return self.reply(INVALID_ADDRESS)
            packet=bytes(self.uc.mem_read(addr,COMMAND_SIZE))
            log={"thread":self.current.tid,"session":h,"service":session.name}
            self.ipc_log.append(log)
            try:
                request,buffer=self.parse_request(packet)
                log["command"]=request[2]
                response=self.dispatch_packet(session,request,buffer)
            except Unsupported as exc:
                log["stop"]=str(exc)
                return "unsupported_ipc"
            except ValueError as exc:
                log["stop"]=str(exc)
                return "malformed_ipc"
            self.uc.mem_write(addr,response)
            log["service_result"]=word(response,24)
            return self.reply(0)
        return super().dispatch_svc(n)

    def run_scheduled(self,*args,**kwargs):
        result=super().run_scheduled(*args,**kwargs)
        result["ipc"]=self.ipc_log
        return result

def self_test():
    p=IpcScheduler("ru")
    p.load("main",synthetic_nso([svc(0x1f),0xaa0103e0,svc(0x21),svc(7)],b"sm:\0"))
    p.seal()
    p.uc.reg_write(REGS[1],p.modules["main"]+0x1000)
    p.uc.mem_write(TLS,make_request(0,bytes(8),True))
    report=p.run_scheduled("main",0,steps=32)
    assert report["stop"]=="guest_exit_process",report
    assert len(report["ipc"])==1 and report["ipc"][0]["service_result"]==0,report
    sm=report["ipc"][0]["session"]
    assert p.lookup(sm,"ipc").registered
    # Exercise full session exchange using the same TLS dispatcher.
    # This portion is a dispatcher unit test, not a resumed exited process.
    def send(handle,request):
        p.uc.mem_write(TLS,bytes(request))
        p.uc.reg_write(REGS[0],handle)
        action=p.dispatch_svc(0x21)
        return action,bytes(p.uc.mem_read(TLS,COMMAND_SIZE))
    action,out=send(sm,make_request(1,b"set\0\0\0\0\0"))
    assert action=="resume" and word(out,8)==32 and word(out,16)==SFCO and word(out,24)==0
    handle=word(out,12)
    action,out=send(handle,make_request(0))
    assert action=="resume" and out[32:40]==b"ru\0\0\0\0\0\0"
    action,out=send(handle,make_request(3,kind=5))
    assert action=="resume" and word(out,32)==0
    req=make_request(999)
    action,out=send(handle,req)
    assert action=="unsupported_ipc" and out==req
    req=bytearray(make_request(0))
    struct.pack_into("<I",req,4,0x3ff)
    action,out=send(handle,req)
    assert action=="malformed_ipc" and out==req
    # A separate thread's TLS receives its own reply; main TLS is untouched.
    tls2=TLS+2*PAGE
    p.uc.mem_map(tls2,PAGE,3)
    p.current=Thread(2,p.uc.context_save(),tls2,44,"ready")
    p.uc.mem_write(tls2,make_request(0))
    p.uc.reg_write(REGS[0],handle)
    assert p.dispatch_svc(0x21)=="resume"
    assert bytes(p.uc.mem_read(tls2+32,8))==b"ru\0\0\0\0\0\0"
    assert bytes(p.uc.mem_read(TLS,COMMAND_SIZE))==req
    p.uc.reg_write(REGS[0],handle)
    assert p.dispatch_svc(0x16)=="resume"
    p.uc.reg_write(REGS[0],handle)
    assert p.dispatch_svc(0x21)=="resume" and p.reg(0)==INVALID_HANDLE
    return {"self_test":"PASS","guest_connect_and_register":report,
            "moved_session_handle":True,"settings_language":True,
            "unknown_and_malformed_rejected":True,"thread_tls_isolation":True,
            "closed_handle_rejected":True}

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--exefs",type=Path)
    parser.add_argument("--language",choices=LANGUAGES,default="en-US")
    parser.add_argument("--steps",type=int,default=100000)
    parser.add_argument("--out",type=Path)
    a=parser.parse_args()
    if a.self_test==bool(a.exefs):
        parser.error("Choose --self-test or --exefs")
    if a.self_test:
        result=self_test()
    else:
        p=IpcScheduler(a.language)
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
