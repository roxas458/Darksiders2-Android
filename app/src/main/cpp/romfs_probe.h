#pragma once
#include "horizon_abi.h"

namespace ds2::horizon {
inline std::string probeRomfs(RomfsBackend& backend,const std::string& path){
    auto require=[](bool ok,const char* why){if(!ok)throw std::runtime_error(why);};
    require(validRomfsPath(path)&&path!="/","Invalid probe path");
    KernelFixture k(&backend);Thread t(5);auto& x=t.regs.x;
    x[1]=GuestMemory::HeapStep;k.dispatch(1,t);require(x[0]==0,"Heap");
    constexpr uint32_t addr=GuestMemory::Base,out=addr+4096;
    const char port[]="sm:";require(k.memory().write(addr,port,sizeof(port)),"Port memory");
    x[1]=addr;k.dispatch(0x1f,t);require(x[0]==0,"SM connect");
    uint32_t sm=static_cast<uint32_t>(x[1]);
    auto call=[&](uint32_t h){x[0]=h;require(k.dispatch(0x21,t)==Dispatch::Handled&&x[0]==0&&t.local.word(16)==cmif::OutMagic,"IPC dispatch");require(t.local.word(24)==0,"IPC service result");};
    cmif::request(t.local,0,std::vector<uint8_t>(8),true);call(sm);
    cmif::request(t.local,1,{'d','s','2',':','r','o','m',0});call(sm);
    auto root=t.local.word(12);
    auto open=[&](const std::string& name,uint32_t cmd){
        require(k.memory().write(addr,name.c_str(),name.size()+1),"Path memory");
        cmif::requestMap(t.local,cmd,{},addr,static_cast<uint32_t>(name.size()+1),false);call(root);return t.local.word(12);
    };
    auto file=open(path,0);
    cmif::request(t.local,0);call(file);
    uint64_t size=uint64_t(t.local.word(32))|(uint64_t(t.local.word(36))<<32);
    require(size>0,"Empty probe file");
    auto verify=[&](uint32_t cmd,uint64_t offset){
        uint32_t count=static_cast<uint32_t>(std::min<uint64_t>(64,size-offset));
        std::vector<uint8_t> args;
        if(cmd==1){cmif::append(args,static_cast<uint32_t>(offset));cmif::append(args,static_cast<uint32_t>(offset>>32));}
        cmif::requestMap(t.local,cmd,args,out,count,true);call(file);
        uint32_t actual=t.local.word(32);require(actual==count&&t.local.word(36)==0,"Short file read");
        auto expected=backend.read(path,offset,count);std::vector<uint8_t> copied(count);
        require(k.memory().read(out,copied.data(),count)&&copied==expected,"Guest buffer mismatch");
    };
    verify(1,0);
    uint64_t tail=size>64?size-64:0;
    std::vector<uint8_t> seek;cmif::append(seek,static_cast<uint32_t>(tail));cmif::append(seek,static_cast<uint32_t>(tail>>32));
    cmif::request(t.local,2,seek);call(file);verify(3,tail);
    cmif::requestMap(t.local,3,{},out,64,true);call(file);require(t.local.word(32)==0,"EOF");
    auto parent=path.substr(0,path.find_last_of('/'));if(parent.empty())parent="/";
    auto dir=open(parent,1);cmif::request(t.local,0);call(dir);
    uint32_t listing=t.local.word(32);require(listing&&listing<=65536,"Directory snapshot");
    cmif::requestMap(t.local,3,{},out,std::min<uint32_t>(listing,65536),true);call(dir);
    std::vector<uint8_t> names(listing);
    require(t.local.word(32)==listing&&k.memory().read(out,names.data(),listing)&&names==backend.list(parent),"Directory bytes mismatch");
    for(auto h:{file,dir,root,sm}){x[0]=h;k.dispatch(0x16,t);require(x[0]==0,"Close session");}
    return "ROMFS IPC PROBE: PASS\nFile size: "+std::to_string(size)+" bytes\nOffset read, seek, sequential read and EOF verified\nDirectory snapshot: "+std::to_string(listing)+" bytes\nA/B guest buffers and session cleanup verified\nProject-local ds2:rom protocol; no original game code executed.";
}
}
