#!/usr/bin/env python3
"""Read-only expanded RomFS directory backend for the guest IPC scheduler."""
import argparse
import json
import os
import stat
import struct
import tempfile
from pathlib import Path
from dataclasses import dataclass
from horizon_ipc import (IpcScheduler, Session, Unsupported, COMMAND_SIZE, SFCI,
                         SFCO, align16, word, encode_response, make_request)
from horizon_threading import Thread, svc, MAX_HANDLES
from horizon_process import REGS, HEAP, HEAP_STEP, INVALID_ADDRESS, INVALID_HANDLE
from guest_runtime import TLS, synthetic_nso
from auto_link import require
from nso_cpu_probe import MAX_FILE, parse_nso

MAX_BUFFER=1024*1024
MAX_ENTRIES=4096
ENTRY_SIZE=0x310
NOT_FOUND=(1<<9)|2
INVALID_PATH=(6001<<9)|2
READ_ONLY=(6200<<9)|2
IO_ERROR=(6300<<9)|2

@dataclass(frozen=True)
class Buffer:
    kind:str
    address:int
    size:int

def decode(packet):
    h0,h1=word(packet,0),word(packet,4)
    if not h0>>16:
        from horizon_ipc import parse
        return parse(packet),None
    require(len(packet)==COMMAND_SIZE,"IPC buffer bounds")
    if h1&~0x3ff or (h0&0xffff)!=4:
        raise Unsupported("Combined special/receive-list descriptors")
    layout=h0>>16
    if layout==1:
        flags,lo=struct.unpack_from("<II",packet,8)
        if flags&63:
            raise Unsupported("Nonzero static descriptor index")
        buf=Buffer("send",lo|(((flags>>12)&15)<<32)|(((flags>>6)&63)<<36),flags>>16)
        raw=16
    elif layout in (0x10,0x100):
        size,lo,flags=struct.unpack_from("<III",packet,8)
        if flags&3:
            raise Unsupported("Map-alias mode")
        buf=Buffer("send" if layout==0x10 else "receive",
                   lo|(((flags>>28)&15)<<32)|(((flags>>2)&0x3fffff)<<36),
                   size|(((flags>>24)&15)<<32))
        raw=20
    else:
        raise Unsupported("Multiple or unsupported descriptors")
    require(0<buf.size<=MAX_BUFFER and buf.address+buf.size<=1<<39,"Descriptor range")
    length=(h1&0x3ff)*4
    start=align16(raw)
    require(32<=length<=COMMAND_SIZE-raw and start+16<=raw+length,"CMIF raw length")
    magic,version,cmd,token=struct.unpack_from("<IIII",packet,start)
    require(magic==SFCI,"Invalid SFCI")
    if version or token:
        raise Unsupported("CMIF version/token")
    end=start+16+length-32
    require(end<=raw+length,"Payload bounds")
    return (4,False,cmd,packet[start+16:end]),buf

def request_buffer(cmd,payload,kind,address,size):
    require(kind in ("send","receive") and 0<size<=MAX_BUFFER and 0<=address<1<<39,"Fixture descriptor")
    packet=bytearray(COMMAND_SIZE)
    struct.pack_into("<IIIII",packet,0,4|((0x10 if kind=="send" else 0x100)<<16),
        (32+len(payload))//4,size,address&0xffffffff,
        (((address>>32)&15)<<28)|((address>>36)<<2))
    struct.pack_into("<IIII",packet,32,SFCI,0,cmd,0)
    packet[48:48+len(payload)]=payload
    return bytes(packet)

class RomFS:
    def __init__(self,root):
        self.root=Path(root).resolve(strict=True)
        require(self.root.is_dir(),"RomFS must be an expanded directory")

    def parts(self,raw):
        require(0<len(raw)<=0x301 and b"\0" in raw,"Invalid FspPath")
        name=raw.split(b"\0",1)[0].decode("utf-8","strict")
        require(name.startswith("/") and not any(c in name for c in ("\\",":")),"Absolute guest path required")
        parts=name[1:].split("/") if name!="/" else []
        require(all(p not in ("",".","..") and not p.endswith((" ",".")) for p in parts),"Invalid path component")
        return parts

    def path(self,parts):
        # The selected tree must be trusted and unchanged during execution.
        # Reject symbolic links and Windows reparse points, including junctions.
        path=self.root
        for part in parts:
            path=path/part
            info=path.lstat()
            require(not stat.S_ISLNK(info.st_mode) and not (getattr(info,"st_file_attributes",0)&0x400),
                    "Linked paths not supported")
        require(path.resolve(strict=True).is_relative_to(self.root),"Path outside RomFS")
        return path

    def open(self,parts):
        path=self.path(parts)
        require(stat.S_ISREG(path.stat().st_mode),"Not a regular file")
        if os.name=="posix":
            # Traverse using directory descriptors; never follow guest-controlled links.
            fd=os.open(self.root,os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW)
            try:
                for part in parts[:-1]:
                    child=os.open(part,os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW,dir_fd=fd)
                    os.close(fd)
                    fd=child
                require(bool(parts),"Cannot open root as file")
                child=os.open(parts[-1],os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK,dir_fd=fd)
                try:
                    require(stat.S_ISREG(os.fstat(child).st_mode),"Not a regular file")
                    result=os.fdopen(child,"rb")
                except BaseException:
                    os.close(child)
                    raise
                return result
            finally:
                os.close(fd)
        return path.open("rb")

    def directory(self,parts,mode):
        path=self.path(parts)
        require(path.is_dir(),"Not a directory")
        entries=[]
        with os.scandir(path) as iterator:
            for i,entry in enumerate(iterator):
                require(i<MAX_ENTRIES,"Directory entry budget")
                info=entry.stat(follow_symlinks=False)
                if stat.S_ISLNK(info.st_mode) or getattr(info,"st_file_attributes",0)&0x400:
                    continue
                isdir=stat.S_ISDIR(info.st_mode)
                if not isdir and not stat.S_ISREG(info.st_mode):
                    continue
                if not mode&(1 if isdir else 2):
                    continue
                name=entry.name.encode("utf-8")
                require(len(name)<0x301,"Directory name budget")
                data=bytearray(ENTRY_SIZE)
                data[:len(name)]=name
                struct.pack_into("<B",data,0x304,0 if isdir else 1)
                struct.pack_into("<q",data,0x308,0 if isdir else info.st_size)
                entries.append((name,bytes(data)))
        return [data for _,data in sorted(entries)]

@dataclass
class FsSession(Session):
    file:object=None
    entries:object=None
    cursor:int=0

class FilesystemScheduler(IpcScheduler):
    def __init__(self,root):
        super().__init__()
        self.romfs=RomFS(root)

    def service_available(self,name):
        return name=="fsp-srv" or super().service_available(name)

    def parse_request(self,packet):
        return decode(packet)

    def moved(self,name,**kwargs):
        if len(self.handles)>=MAX_HANDLES:
            return encode_response((3<<9)|21)
        return encode_response(0,moved=self.handle("ipc",FsSession(name,**kwargs)))

    def input_path(self,buf):
        require(buf is not None and buf.kind=="send" and buf.size<=0x301 and
                self.readable(buf.address,buf.size),"Invalid path buffer")
        return self.romfs.parts(bytes(self.uc.mem_read(buf.address,buf.size)))

    def output(self,buf,size):
        require(buf is not None and buf.kind=="receive" and size<=buf.size and
                self.writable(buf.address,buf.size),"Invalid output buffer")
        start=self.current.tls
        require(buf.address+buf.size<=start or buf.address>=start+COMMAND_SIZE,
                "Output overlaps IPC command buffer")

    def dispatch_packet(self,session,request,buf):
        kind,pid,cmd,data=request
        if session.name not in ("fsp-srv","IFileSystem","IFile","IDirectory"):
            return super().dispatch_packet(session,request,buf)
        if kind==5:
            require(buf is None,"Control descriptor")
            return super().dispatch_packet(session,request,buf)
        try:
            if session.name=="fsp-srv":
                if cmd==1:
                    require(pid and len(data)==8 and buf is None,"Invalid SetCurrentProcess")
                    session.registered=True
                    return encode_response(0)
                if cmd==2:
                    require(not pid and not data and buf is None and session.registered,"FSP not initialized")
                    return self.moved("IFileSystem")
            elif session.name=="IFileSystem":
                require(not pid,"Unexpected PID")
                if cmd in (7,8,9):
                    parts=self.input_path(buf)
                    if cmd==7:
                        require(not data,"GetEntryType input")
                        path=self.romfs.path(parts)
                        info=path.stat()
                        require(stat.S_ISDIR(info.st_mode) or stat.S_ISREG(info.st_mode),"Unsupported entry type")
                        return encode_response(0,struct.pack("<I",0 if path.is_dir() else 1))
                    require(len(data)==4,"Open mode size")
                    mode=word(data,0)
                    if cmd==8:
                        if mode!=1:
                            return encode_response(READ_ONLY)
                        if len(self.handles)>=MAX_HANDLES:
                            return encode_response((3<<9)|21)
                        file=self.romfs.open(parts)
                        return self.moved("IFile",file=file)
                    require(mode in (1,2,3),"Directory mode")
                    return self.moved("IDirectory",entries=self.romfs.directory(parts,mode))
                if cmd in (0,1,2,3,4,5,6):
                    return encode_response(READ_ONLY)
            elif session.name=="IFile":
                require(not pid,"Unexpected PID")
                if cmd==4:
                    require(not data and buf is None,"GetSize input")
                    return encode_response(0,struct.pack("<q",os.fstat(session.file.fileno()).st_size))
                if cmd==0:
                    require(len(data)==24,"Read arguments")
                    option,pad,offset,count=struct.unpack("<IIqQ",data)
                    require(option==0 and pad==0 and offset>=0 and count<=MAX_BUFFER,"Read range")
                    self.output(buf,count)
                    session.file.seek(offset)
                    content=session.file.read(count)
                    if content:
                        self.uc.mem_write(buf.address,bytes(content))
                    return encode_response(0,struct.pack("<Q",len(content)))
                if cmd in (1,2,3):
                    return encode_response(READ_ONLY)
            elif session.name=="IDirectory":
                require(not pid and not data,"Directory arguments")
                if cmd==1:
                    require(buf is None,"GetEntryCount descriptor")
                    return encode_response(0,struct.pack("<q",len(session.entries)))
                if cmd==0:
                    require(buf is not None and buf.size%ENTRY_SIZE==0,"Directory output size")
                    self.output(buf,buf.size)
                    entries=session.entries[session.cursor:session.cursor+buf.size//ENTRY_SIZE]
                    if entries:
                        self.uc.mem_write(buf.address,b"".join(entries))
                    session.cursor+=len(entries)
                    return encode_response(0,struct.pack("<q",len(entries)))
        except FileNotFoundError:
            return encode_response(NOT_FOUND)
        except (OSError,OverflowError):
            return encode_response(IO_ERROR)
        except UnicodeError:
            return encode_response(INVALID_PATH)
        raise Unsupported(session.name+" command "+str(cmd))

    def dispatch_svc(self,n):
        if n==0x16:
            session=self.lookup(self.reg(0)&0xffffffff,"ipc")
            if isinstance(session,FsSession) and session.file is not None:
                session.file.close()
        return super().dispatch_svc(n)

    def close_files(self):
        for kind,session in self.handles.values():
            if kind=="ipc" and isinstance(session,FsSession) and session.file is not None:
                session.file.close()

def self_test():
    with tempfile.TemporaryDirectory() as temp:
        root=Path(temp)/"romfs"
        root.mkdir()
        (root/"asset.bin").write_bytes(b"DS2-test-data")
        (root/"folder").mkdir()
        p=FilesystemScheduler(root)
        p.load("main",synthetic_nso([svc(0x21),svc(7)]))
        p.seal()
        assert p.heap_resize(HEAP_STEP)==0
        p.current=Thread(1,p.uc.context_save(),TLS,44,"ready")
        sm=p.session("sm:")
        def send(h,packet):
            p.uc.mem_write(TLS,bytes(packet))
            p.uc.reg_write(REGS[0],h)
            action=p.dispatch_svc(0x21)
            return action,bytes(p.uc.mem_read(TLS,COMMAND_SIZE))
        def ok(h,packet):
            action,response=send(h,packet)
            assert action=="resume" and word(response,24)==0,(action,p.ipc_log[-1])
            return response
        ok(sm,make_request(0,bytes(8),True))
        fsp=word(ok(sm,make_request(1,b"fsp-srv\0")),12)
        ok(fsp,make_request(1,bytes(8),True))
        fs=word(ok(fsp,make_request(2)),12)
        addr=HEAP+0x1000
        out=HEAP+0x2000
        path=b"/asset.bin\0"
        p.uc.mem_write(addr,path)
        file=word(ok(fs,request_buffer(8,struct.pack("<I",1),"send",addr,len(path))),12)
        assert struct.unpack_from("<Q",ok(file,make_request(4)),32)[0]==13
        def read(off,n):
            return request_buffer(0,struct.pack("<IIqQ",0,0,off,n),"receive",out,n or 1)
        assert struct.unpack_from("<Q",ok(file,read(4,32)),32)[0]==9
        assert bytes(p.uc.mem_read(out,9))==b"test-data"
        assert struct.unpack_from("<Q",ok(file,read(13,1)),32)[0]==0
        p.uc.mem_write(addr,b"/\0")
        directory=word(ok(fs,request_buffer(9,struct.pack("<I",3),"send",addr,2)),12)
        assert struct.unpack_from("<Q",ok(directory,make_request(1)),32)[0]==2
        packet=request_buffer(0,b"","receive",out,2*ENTRY_SIZE)
        assert struct.unpack_from("<Q",ok(directory,packet),32)[0]==2
        assert bytes(p.uc.mem_read(out,10))==b"asset.bin\0"
        assert struct.unpack_from("<Q",ok(directory,packet),32)[0]==0
        p.uc.mem_write(addr,b"/../secret\0")
        assert send(fs,request_buffer(8,struct.pack("<I",1),"send",addr,11))[0]=="malformed_ipc"
        if os.name=="posix":
            (root/"link").symlink_to(Path(temp)/"secret")
            p.uc.mem_write(addr,b"/link\0")
            assert send(fs,request_buffer(8,struct.pack("<I",1),"send",addr,6))[0]=="malformed_ipc"
        # Run actual AArch64 SendSyncRequest to read the opened file into guest memory.
        p.current=None
        p.uc.mem_write(TLS,read(0,13))
        p.uc.reg_write(REGS[0],file)
        result=p.run_scheduled("main",0,steps=32)
        assert result["stop"]=="guest_exit_process",result
        assert bytes(p.uc.mem_read(out,13))==b"DS2-test-data"
        p.uc.reg_write(REGS[0],file)
        assert p.dispatch_svc(0x16)=="resume"
        assert send(file,make_request(4))[0]=="resume" and p.reg(0)==INVALID_HANDLE
        p.close_files()
        return {"self_test":"PASS","guest_file_read":result,"directory_entries":2,
                "eof":True,"path_traversal_rejected":True,"closed_handle_rejected":True}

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
        p=FilesystemScheduler(a.romfs)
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
