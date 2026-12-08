#!/usr/bin/env python3
"""Automatic bounded NSO/MOD0 linking for the host guest runtime."""
import argparse
import json
import struct
from pathlib import Path
from guest_runtime import Guest, synthetic_nso, MAX_MODULES
from nso_cpu_probe import parse_nso, MAX_FILE

MAX_SYMBOLS = 262144
MAX_RELOCS = 524288

def require(ok, msg):
    if not ok:
        raise ValueError(msg)

class Module:
    def __init__(self, name, segments):
        self.name, self.segments = name, segments
        self.tags, self.needed, self.symbols, self.relocs = {}, [], [], []
        self.soname = name
        text = segments[0][1]
        mod = text + self.unpack("<i", text+4)[0]
        require(self.read(mod,28)[:4] == b"MOD0", name+": missing MOD0")
        dyn = mod + self.unpack("<i",mod+4)[0]
        require(dyn % 8 == 0, "Unaligned dynamic table")
        needed = []
        for i in range(4096):
            tag,val = self.unpack("<qQ",dyn+16*i)
            if tag == 0:
                break
            if tag == 1:
                needed.append(val)
            elif tag not in (0x7ffffffd,0x7fffffff):
                require(tag not in self.tags or self.tags[tag]==val,"Conflicting tag")
                self.tags[tag]=val
        else:
            raise ValueError("Missing DT_NULL")
        t=self.tags
        require(not any(k in t for k in (17,18,0x6000000f,0x60000011,0x6fffe000,0x6fffe001,0x6ffffff0,0x6ffffffc,0x6ffffffe,16,22)),
                "Unsupported REL/packed/versioned/symbolic/text relocation metadata")
        self.strings=self.read(t[5],t[10])
        require(t.get(11)==24,"Invalid symbol entry size")
        if 14 in t:
            self.soname=self.string(t[14])
        self.needed=[self.string(n) for n in needed]
        count=self.symbol_count()
        table=self.read(t[6],count*24)
        for i in range(count):
            n,info,vis,section,value,size=struct.unpack_from("<IBBHQQ",table,24*i)
            self.symbols.append((self.string(n),info>>4,info&15,vis&3,section,value,size))
        seen=set()
        def add(offset,typ,index,addend):
            if typ==0:
                return
            require(typ in (257,1025,1026,1027),"Unsupported AArch64 relocation "+str(typ))
            require(offset%8==0 and offset not in seen and len(seen)<MAX_RELOCS,"Duplicate/unaligned/excess relocation")
            require(self.contains(offset,8,(".data",".rodata")), "Relocation outside data")
            require(index<len(self.symbols) and (index==0 if typ==1027 else index!=0),"Invalid relocation symbol")
            seen.add(offset)
            self.relocs.append((offset,typ,index,addend))
        ranges=[]
        for addr,size in ((7,8),(23,2)):
            n=t.get(size,0)
            if not n:
                continue
            require(n%24==0 and n//24<=MAX_RELOCS,"Invalid RELA size")
            require(t.get(9)==24 if addr==7 else t.get(20)==7,"Invalid RELA encoding")
            p=t[addr]
            require(not any(p<b and a<p+n for a,b in ranges),"Overlapping relocation tables")
            ranges.append((p,p+n))
            for offset,info,addend in struct.iter_unpack("<QQq",self.read(p,n)):
                add(offset,info&0xffffffff,info>>32,addend)
        n=t.get(35,0)
        if n:
            require(n%8==0 and n//8<=MAX_RELOCS and t.get(37)==8,"Invalid RELR")
            p=t[36]
            require(not any(p<b and a<p+n for a,b in ranges),"Overlapping RELR table")
            cursor=None
            for (word,) in struct.iter_unpack("<Q",self.read(p,n)):
                if word&1==0:
                    require(cursor is None or word>=cursor,"Unordered RELR address")
                    offsets=[word]
                    cursor=word+8
                else:
                    require(cursor is not None,"RELR bitmap before address")
                    offsets=[cursor+8*i for i in range(63) if word&(2<<i)]
                    cursor+=63*8
                for offset in offsets:
                    add(offset,1027,0,self.unpack("<Q",offset,True)[0])
        self.initializers={"init":t.get(12,0),"init_array":t.get(25,0),
                           "init_array_size":t.get(27,0)}
        if self.initializers["init"]:
            require(self.contains(t[12],4,(".text",)) and t[12]%4==0,"Invalid DT_INIT")
        if t.get(27,0):
            require(t[27]%8==0 and self.contains(t[25],t[27],(".data",".rodata")),"Invalid DT_INIT_ARRAY")
        self.entry=text
        first=self.unpack("<I",text)[0]
        self.entry_branch=bool(first&0xfc000000==0x14000000)
        if self.entry_branch:
            imm=first&0x3ffffff
            if imm&0x2000000:
                imm-=0x4000000
            self.entry_branch=self.contains(text+4*imm,4,(".text",))

    def contains(self,off,n,kinds=None):
        return off>=0 and n>=0 and any((kinds is None or k in kinds) and
            start<=off and off+n<=start+len(raw)+bss for k,start,raw,bss in self.segments)

    def read(self,off,n,zero=False):
        require(off>=0 and 0<=n<=64*1024*1024,"Invalid read range")
        for _,start,raw,bss in self.segments:
            if start<=off and off+n<=start+len(raw)+(bss if zero else 0):
                data=raw[off-start:off-start+n]
                return data+b"\0"*(n-len(data))
        raise ValueError(self.name+": unbacked metadata at "+hex(off))

    def unpack(self,fmt,off,zero=False):
        return struct.unpack(fmt,self.read(off,struct.calcsize(fmt),zero))

    def string(self,off):
        require(0<=off<len(self.strings),"Invalid string index")
        end=self.strings.find(b"\0",off,min(len(self.strings),off+4097))
        require(end>=0,"Unterminated dynamic string")
        return self.strings[off:end].decode("utf-8","strict")

    def symbol_count(self):
        t=self.tags
        if 4 in t:
            p=t[4]
            buckets,count=self.unpack("<II",p)
            require(0<buckets<=MAX_SYMBOLS and 0<count<=MAX_SYMBOLS,"Invalid SysV hash")
            self.read(p,8+4*(buckets+count))
            return count
        p=t[0x6ffffef5]
        buckets,first,bloom,_=self.unpack("<IIII",p)
        require(0<buckets<=MAX_SYMBOLS and 0<first<=MAX_SYMBOLS and 0<bloom<=MAX_SYMBOLS,"Invalid GNU hash")
        b=p+16+8*bloom
        values=struct.unpack("<"+"I"*buckets,self.read(b,4*buckets))
        require(all(v==0 or first<=v<MAX_SYMBOLS for v in values),"Invalid GNU bucket")
        highest=max(values)
        if not highest:
            return first
        for i in range(highest,MAX_SYMBOLS):
            if self.unpack("<I",b+4*buckets+4*(i-first))[0]&1:
                return i+1
        raise ValueError("GNU hash chain budget")

def link(modules,guest):
    aliases={}
    for m in modules:
        for name in (m.name,m.soname):
            require(name not in aliases or aliases[name] is m,"Duplicate module alias")
            aliases[name]=m
    for m in modules:
        for n in m.needed:
            require(n in aliases,"Missing DT_NEEDED: "+n)
    exports={}
    for m in modules:
        for name,bind,typ,vis,section,value,size in m.symbols:
            if name and bind in (1,2) and typ in (0,1,2) and vis in (0,3) and 0<section<0xff00:
                exports.setdefault(name,[]).append((m,bind,value))
    writes=[]
    for m in modules:
        base=guest.modules[m.name]
        for offset,typ,index,addend in m.relocs:
            dest=guest.address(m.name,offset,8,(".data",".rodata"))
            if typ==1027:
                value=guest.address(m.name,addend)
            else:
                name,bind,stype,vis,section,svalue,size=m.symbols[index]
                require(bind in (0,1,2) and stype in (0,1,2),"Unsupported symbol type/binding")
                if section:
                    require(section<0xff00,"Special symbol section unsupported")
                    value=guest.address(m.name,svalue+addend)
                else:
                    require(bind in (1,2) and vis==0,"Invalid undefined symbol")
                    matches=exports.get(name,[])
                    strong=[x for x in matches if x[1]==1]
                    candidates=strong or matches
                    require(len(candidates)<=1,"Ambiguous symbol: "+name)
                    if candidates:
                        owner,_,sv=candidates[0]
                        value=guest.address(owner.name,sv+addend)
                    elif bind==2:
                        value=addend
                    else:
                        raise ValueError("Unresolved strong symbol: "+name)
            require(0<=value<1<<64,"Relocation overflow")
            writes.append((dest,value))
    for dest,value in writes:
        guest.uc.mem_write(dest,struct.pack("<Q",value))
    return len(writes)

def prepare(modules):
    g=Guest()
    for m in modules:
        g.load(m.name,m.segments)
    return g

def fixture(name,provider=False,weak=False):
    data=bytearray(0x600)
    def put(off,fmt,*args):
        struct.pack_into(fmt,data,off-0x1000,*args)
    strings=b"\0answer\0sdk\0"
    put(0x1000,"<4siiiiii",b"MOD0",0x20,0,0,0,0,0)
    tags=[(5,0x1200),(10,len(strings)),(6,0x1240),(11,24),(4,0x1280)]
    if not provider:
        tags += [(1,8),(7,0x12c0),(8,24),(9,24),(23,0x12d8),(2,24),(20,7),
                 (36,0x1300),(35,16),(37,8)]
    else:
        tags += [(14,8)]
    for i,(tag,val) in enumerate(tags+[(0,0)]):
        put(0x1020+16*i,"<qQ",tag,val)
    data[0x200:0x200+len(strings)]=strings
    put(0x1258,"<IBBHQQ",1,0x22 if weak else 0x12,0,1 if provider else 0,8 if provider else 0,0)
    put(0x1280,"<IIIII",1,2,1,0,0)
    if not provider:
        put(0x12c0,"<QQq",0x1408,1027,0x1400)
        put(0x12d8,"<QQq",0x1400,(1<<32)|1026,0)
        put(0x1300,"<QQ",0x1410,3)
        put(0x1410,"<QQ",0x1400,0x1408)
    ldr=0x58000010|(((0x1400-8)//4)<<5)
    words=[0x14000002,0x1000]+([0xd2800540,0xd65f03c0] if provider else [ldr,0xd63f0200,0xd40000e1])
    return Module(name,synthetic_nso(words,data))

def self_test():
    main,sdk=fixture("main"),fixture("sdk",True)
    g=prepare([main,sdk])
    assert link([main,sdk],g)==4
    b=g.modules["main"]
    assert struct.unpack("<QQQ",g.uc.mem_read(b+0x1408,24))==(b+0x1400,b+0x1400,b+0x1408)
    g.seal()
    result=g.run("main",main.entry)
    assert result["stop"]=="guest_exit_process" and result["x0"]=="0x2a",result
    missing=prepare([main])
    try:
        link([main],missing)
    except ValueError as exc:
        assert "Missing DT_NEEDED" in str(exc)
    else:
        raise AssertionError("Missing dependency accepted")
    assert bytes(missing.uc.mem_read(missing.modules["main"]+0x1400,8))==bytes(8)
    assert main.entry_branch
    return {"self_test":"PASS","automatic_relocations":4,"execution":result,
            "missing_dependency_rejected":True,"entry_branch_validated":True}

def inspect_directory(path,entry,steps,execute):
    files=[p for p in (path/n for n in ("rtld","main","subsdk0","subsdk1","subsdk2","subsdk3","subsdk4","sdk")) if p.is_file()]
    require(0<len(files)<=MAX_MODULES,"No supported module files")
    modules=[]
    for p in files:
        with p.open("rb") as f:
            modules.append(Module(p.name,parse_nso(f.read(MAX_FILE+1))))
    g=prepare(modules)
    report={"modules":[{"name":m.name,"soname":m.soname,"needed":m.needed,
        "symbols":len(m.symbols),"relocations":len(m.relocs),"initializers":m.initializers,
        "entry_candidate":hex(g.modules[m.name]+m.entry),"entry_branch":m.entry_branch} for m in modules],
        "original_game_booted":False,"original_menu_reached":False,
        "rtld_startup_contract_confirmed":False}
    selected=next((m for m in modules if m.name==entry),None)
    require(selected is not None,"Entry module missing")
    if execute=="raw-rtld":
        require(entry=="rtld" and selected.entry_branch,"Unverified RTLD entry candidate")
        g.seal()
        report["mode"]="unrelocated_rtld_probe"
        report["execution"]=g.run(entry,selected.entry,steps)
    else:
        report["mode"]="host_prelink"
        report["applied_relocations"]=link(modules,g)
        g.seal()
        if execute=="prelinked":
            require(entry!="rtld" and selected.entry_branch,"Do not execute RTLD after host prelink")
            report["execution"]=g.run(entry,selected.entry,steps)
    return report

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--self-test",action="store_true")
    p.add_argument("--exefs",type=Path)
    p.add_argument("--entry",default="main")
    p.add_argument("--execute",choices=["prelinked","raw-rtld"])
    p.add_argument("--steps",type=int,default=4096)
    p.add_argument("--out",type=Path)
    a=p.parse_args()
    if a.self_test==bool(a.exefs):
        p.error("Choose --self-test or --exefs")
    result=self_test() if a.self_test else inspect_directory(a.exefs,a.entry,a.steps,a.execute)
    text=json.dumps(result,indent=2)
    if a.out:
        with a.out.open("x",encoding="utf-8") as f:
            f.write(text+"\n")
    print(text)

if __name__=="__main__":
    main()
