#pragma once
#include "host_services.h"
#include "guest_memory.h"
#include "cmif_fixture.h"
#include "romfs_backend.h"
#include <memory>
#include <limits>
#include <array>
#include <cstdint>
#include <cstring>
#include <stdexcept>
#include <unordered_map>
#include <chrono>
#include <string>

namespace ds2::horizon {
// Diagnostic register model, not an actual saved CPU context or kernel ABI trampoline.
constexpr uint32_t result(uint32_t module,uint32_t description){
    return (module&0x1ffu)|((description&0x1fffu)<<9);
}
constexpr uint32_t InvalidHandle=result(1,114);
constexpr uint32_t CurrentThread=0xffff8000u;
constexpr uint32_t CurrentProcess=0xffff8001u;
struct Context {
    std::array<uint64_t,31> x{};
    uint64_t sp=0,pc=0;
    uint32_t nzcv=0;
};
struct ThreadRegion {
    std::array<uint8_t,0x200> bytes{};
    uint32_t word(size_t offset)const{
        if(offset>0x100-4)throw std::runtime_error("IPC word out of bounds");
        return uint32_t(bytes[offset])|(uint32_t(bytes[offset+1])<<8)|
            (uint32_t(bytes[offset+2])<<16)|(uint32_t(bytes[offset+3])<<24);
    }
    void putWord(size_t offset,uint32_t value){
        if(offset>0x100-4)throw std::runtime_error("IPC word out of bounds");
        for(size_t i=0;i<4;i++)bytes[offset+i]=static_cast<uint8_t>(value>>(8*i));
    }
};
struct Thread {
    uint64_t id;
    Context regs{};
    ThreadRegion local{};
    explicit Thread(uint64_t i):id(i){}
};
struct IpcHeader {
    uint16_t type;
    uint16_t rawWords;
    size_t rawOffset;
};
// Only descriptor-free HIPC header validation; no CMIF or actual service invocation.
inline IpcHeader inspectIpc(const ThreadRegion& local){
    const uint32_t h0=local.word(0),h1=local.word(4);
    if((h0>>16)!=0||(h1&~0x3ffu)!=0)
        throw std::runtime_error("Unsupported HIPC descriptors/flags");
    uint16_t words=static_cast<uint16_t>(h1&0x3ffu);
    if(words>(0x100-8)/4)throw std::runtime_error("HIPC raw data exceeds command buffer");
    return {static_cast<uint16_t>(h0&0xffffu),words,8};
}
inline uint64_t ticksFromNs(uint64_t ns){
    // Avoid overflowing the multiplication for large monotonic timestamps.
    return (ns/1000000000ULL)*19200000ULL+
        ((ns%1000000000ULL)*19200000ULL)/1000000000ULL;
}
enum class Dispatch { Handled, Unsupported, IpcNotImplemented, IpcMalformed, WaitNotImplemented };
class KernelFixture {
    struct Handle { enum class Kind{Thread,Service,IpcSession,ReadableEvent,WritableEvent};Kind kind;uint64_t object; };
    host::Services services_;
    std::unordered_map<uint32_t,Handle> handles_;
    std::unordered_map<uint64_t,bool> events_;
    enum class ServiceKind { Manager, FileFixture, SystemFixture, RomfsRoot, RomfsFile, RomfsDirectory };
    struct Session {ServiceKind kind;bool registered=false;std::string path;uint64_t cursor=0;uint64_t length=0;std::vector<uint8_t> listing;};
    RomfsBackend* romfs_=nullptr;
    std::unordered_map<uint32_t,Session> sessions_;
    GuestMemory memory_;
    uint32_t newSession(ServiceKind kind){
        uint32_t h=add({Handle::Kind::IpcSession,0});
        try{sessions_.emplace(h,Session{kind,false,{},0,0,{}});}
        catch(...){handles_.erase(h);throw;}
        return h;
    }
    Dispatch serviceCall(uint32_t handle,Thread& thread){
        cmif::Request r;
        try{r=cmif::parse(thread.local);}catch(const std::runtime_error&){return Dispatch::IpcMalformed;}
        auto& session=sessions_.at(handle);
        auto send=[&](uint32_t status,const std::vector<uint8_t>& bytes=std::vector<uint8_t>{},uint32_t moved=0){
            cmif::reply(thread.local,status,bytes,moved);thread.regs.x[0]=0;return Dispatch::Handled;
        };
        if(session.kind==ServiceKind::RomfsRoot||session.kind==ServiceKind::RomfsFile||session.kind==ServiceKind::RomfsDirectory)
            return romfsCall(handle,thread,r);
        if(r.buffer.present)return Dispatch::IpcNotImplemented;
        if(session.kind==ServiceKind::Manager){
            if(r.command==0){
                if(!r.pid||r.payload.size()!=8||cmif::word(r.payload,0)||cmif::word(r.payload,4))return Dispatch::IpcMalformed;
                session.registered=true;return send(0);
            }
            if(r.command!=1)return Dispatch::IpcNotImplemented;
            if(r.pid||r.payload.size()!=8)return Dispatch::IpcMalformed;
            if(!session.registered)return send(result(21,2));
            auto name=cmif::serviceName(r.payload);
            if(name.empty())return send(result(21,6));
            ServiceKind kind;
            if(name=="ds2:fs")kind=ServiceKind::FileFixture;
            else if(name=="ds2:sys")kind=ServiceKind::SystemFixture;
            else if(name=="ds2:rom"&&romfs_)kind=ServiceKind::RomfsRoot;
            else return send(result(21,7));
            if(handles_.size()>=64)return send(result(21,3));
            return send(0,{},newSession(kind));
        }
        if(r.pid)return Dispatch::IpcMalformed;
        if(session.kind==ServiceKind::SystemFixture){
            if(r.command!=0)return Dispatch::IpcNotImplemented;
            if(!r.payload.empty())return Dispatch::IpcMalformed;
            std::vector<uint8_t> bytes;cmif::append(bytes,1);return send(0,bytes);
        }
        // Project-local read-only fixture protocol, not fsp-srv.
        if(r.command>1)return Dispatch::IpcNotImplemented;
        if((r.command==0&&!r.payload.empty())||(r.command==1&&r.payload.size()!=8))return Dispatch::IpcMalformed;
        uint32_t offset=r.command==1?cmif::word(r.payload,0):0;
        uint32_t count=r.command==1?cmif::word(r.payload,4):0;
        if(offset>7||count>128)return send(InvalidSize);
        struct Lease {
            host::Services& services;uint32_t handle=0;
            ~Lease(){if(handle){host::Request r{};r.op=host::Op::Close;r.handle=handle;services.call(r);}}
        };
        Lease service{services_},file{services_};
        host::Request req{};req.op=host::Op::OpenService;req.name="fixture.fs";
        auto response=services_.call(req);
        if(response.status!=host::Status::Ok)return send(ResourceLimit);
        service.handle=static_cast<uint32_t>(response.value);
        req={};req.op=host::Op::OpenFile;req.handle=service.handle;req.name="romfs:/fixture.txt";
        response=services_.call(req);
        if(response.status!=host::Status::Ok)return send(ResourceLimit);
        file.handle=static_cast<uint32_t>(response.value);
        std::vector<uint8_t> bytes;
        if(r.command==0){cmif::append(bytes,7);return send(0,bytes);}
        req={};req.op=host::Op::SeekFile;req.handle=file.handle;req.value=offset;
        if(services_.call(req).status!=host::Status::Ok)return send(InvalidSize);
        req={};req.op=host::Op::ReadFile;req.handle=file.handle;req.value=count;
        response=services_.call(req);
        if(response.status!=host::Status::Ok)return send(ResourceLimit);
        cmif::append(bytes,static_cast<uint32_t>(response.bytes.size()));
        bytes.insert(bytes.end(),response.bytes.begin(),response.bytes.end());
        while(bytes.size()%4)bytes.push_back(0);
        return send(0,bytes);
    }
    Dispatch romfsCall(uint32_t handle,Thread& thread,const cmif::Request& r){
        if(r.pid||!romfs_)return Dispatch::IpcMalformed;
        auto& s=sessions_.at(handle);
        auto send=[&](uint32_t status,const std::vector<uint8_t>& payload=std::vector<uint8_t>{},uint32_t moved=0){
            cmif::reply(thread.local,status,payload,moved);thread.regs.x[0]=0;return Dispatch::Handled;
        };
        auto u64=[](const std::vector<uint8_t>& b,size_t p){return uint64_t(cmif::word(b,p))|(uint64_t(cmif::word(b,p+4))<<32);};
        auto number=[](uint64_t value){std::vector<uint8_t> b;cmif::append(b,static_cast<uint32_t>(value));cmif::append(b,static_cast<uint32_t>(value>>32));return b;};
        constexpr uint32_t IoFailure=0x20001; // project diagnostic result, not a documented FS error
        try{
            if(s.kind==ServiceKind::RomfsRoot){
                if(r.command>1)return Dispatch::IpcNotImplemented;
                if(!r.payload.empty()||!r.buffer.present||r.buffer.receive||r.buffer.size>1025)return Dispatch::IpcMalformed;
                std::vector<uint8_t> bytes(r.buffer.size);
                if(!memory_.read(r.buffer.address,bytes.data(),bytes.size()))return send(InvalidAddress);
                if(bytes.empty()||bytes.back()!=0)return send(InvalidSize);
                std::string path(bytes.begin(),bytes.end()-1);
                if(!validRomfsPath(path))return send(InvalidSize);
                auto size=romfs_->stat(path);
                if((r.command==0&&size<0)||(r.command==1&&size!=-1))return send(InvalidState);
                if(handles_.size()>=64)return send(ResourceLimit);
                auto listing=r.command==1?romfs_->list(path):std::vector<uint8_t>{};
                if(listing.size()>65536)return send(ResourceLimit);
                uint32_t next=newSession(r.command==0?ServiceKind::RomfsFile:ServiceKind::RomfsDirectory);
                auto& n=sessions_.at(next);n.path=std::move(path);n.length=r.command==0?static_cast<uint64_t>(size):listing.size();n.listing=std::move(listing);
                return send(0,{},next);
            }
            if(r.command==0){
                if(r.buffer.present||!r.payload.empty())return Dispatch::IpcMalformed;
                return send(0,number(s.length));
            }
            if(r.command==2){
                if(r.buffer.present||r.payload.size()!=8)return Dispatch::IpcMalformed;
                auto offset=u64(r.payload,0);
                if(offset>s.length)return send(InvalidSize);
                s.cursor=offset;return send(0);
            }
            if(r.command!=1&&r.command!=3)return Dispatch::IpcNotImplemented;
            if(!r.buffer.present||!r.buffer.receive||r.payload.size()!=(r.command==1?8u:0u))return Dispatch::IpcMalformed;
            uint64_t offset=r.command==1?u64(r.payload,0):s.cursor;
            if(offset>s.length)return send(InvalidSize);
            if(!memory_.writable(r.buffer.address,r.buffer.size))return send(InvalidAddress);
            uint32_t count=static_cast<uint32_t>(std::min<uint64_t>(s.length-offset,r.buffer.size));
            std::vector<uint8_t> bytes;
            if(s.kind==ServiceKind::RomfsFile){
                if(count)bytes=romfs_->read(s.path,offset,count);
            }else bytes.assign(s.listing.begin()+offset,s.listing.begin()+offset+count);
            if(bytes.size()>count||(count&&bytes.empty()))return send(IoFailure);
            if(!memory_.write(r.buffer.address,bytes.data(),bytes.size()))return send(InvalidAddress);
            if(r.command==3)s.cursor+=bytes.size();
            return send(0,number(bytes.size()));
        }catch(const std::exception&){return send(IoFailure);}
    }
    uint64_t nextEvent_=1;
    uint32_t next_=1;
    uint32_t add(Handle h){
        if(handles_.size()>=64||next_==0||next_>=CurrentThread)throw std::runtime_error("Fixture handle limit");
        uint32_t id=next_++;handles_.emplace(id,h);return id;
    }
public:
    explicit KernelFixture(RomfsBackend* romfs=nullptr):romfs_(romfs){}
    GuestMemory& memory(){return memory_;}
    uint32_t registerThread(uint64_t threadId){return add({Handle::Kind::Thread,threadId});}
    uint32_t openFixtureService(const std::string& name){
        if(handles_.size()>=64)throw std::runtime_error("Fixture handle limit");
        host::Request request{};request.op=host::Op::OpenService;request.name=name;
        auto response=services_.call(request);
        if(response.status!=host::Status::Ok)throw std::runtime_error("Unknown fixture service");
        try{return add({Handle::Kind::Service,response.value});}
        catch(...){host::Request close{};close.op=host::Op::Close;close.handle=static_cast<uint32_t>(response.value);services_.call(close);throw;}
    }
    Dispatch dispatch(uint16_t svc,Thread& thread){
        auto& x=thread.regs.x;
        switch(svc){
            case 0x1f:{
                std::array<char,4> name{};
                if(!memory_.read(x[1],name.data(),name.size())){x[0]=InvalidAddress;x[1]=0;return Dispatch::Handled;}
                if(name!=std::array<char,4>{'s','m',':','\0'})return Dispatch::Unsupported;
                if(handles_.size()>=64){x[0]=ResourceLimit;x[1]=0;return Dispatch::Handled;}
                x[1]=newSession(ServiceKind::Manager);x[0]=0;return Dispatch::Handled;
            }
            case 0x01:{
                uint32_t status=memory_.resize(x[1]);x[0]=status;x[1]=status?0:GuestMemory::Base;return Dispatch::Handled;
            }
            case 0x02:{
                x[0]=memory_.protect(x[0],x[1],static_cast<uint32_t>(x[2]));return Dispatch::Handled;
            }
            case 0x06:{
                x[0]=memory_.queryTo(x[0],x[2])?0:InvalidAddress;x[1]=0;return Dispatch::Handled;
            }
            case 0x45:{
                if(handles_.size()>62){x[0]=ResourceLimit;x[1]=x[2]=0;return Dispatch::Handled;}
                uint64_t id=nextEvent_++;events_.emplace(id,false);
                uint32_t writable=0;
                try{writable=add({Handle::Kind::WritableEvent,id});x[2]=add({Handle::Kind::ReadableEvent,id});}
                catch(...){if(writable)handles_.erase(writable);events_.erase(id);throw;}
                x[1]=writable;x[0]=0;return Dispatch::Handled;
            }
            case 0x11:case 0x12:case 0x17:{
                auto it=handles_.find(static_cast<uint32_t>(x[0]));
                if(it==handles_.end()){x[0]=InvalidHandle;return Dispatch::Handled;}
                auto kind=it->second.kind;
                bool allowed=svc==0x11?kind==Handle::Kind::WritableEvent:
                    svc==0x17?kind==Handle::Kind::ReadableEvent:
                    (kind==Handle::Kind::ReadableEvent||kind==Handle::Kind::WritableEvent);
                if(!allowed){x[0]=InvalidHandle;return Dispatch::Handled;}
                auto& signal=events_.at(it->second.object);
                if(svc==0x17&&!signal){x[0]=InvalidState;return Dispatch::Handled;}
                signal=svc==0x11;x[0]=0;return Dispatch::Handled;
            }
            case 0x18:{
                // WaitSynchronization: bounded event-only polling; no blocking scheduler.
                uint32_t count=static_cast<uint32_t>(x[2]);
                if(!count||count>64){x[0]=InvalidSize;return Dispatch::Handled;}
                std::array<uint8_t,256> raw{};
                if(!memory_.read(x[1],raw.data(),count*4)){x[0]=InvalidAddress;return Dispatch::Handled;}
                int first=-1;
                for(uint32_t i=0;i<count;i++){
                    uint32_t h=0;for(size_t j=0;j<4;j++)h|=uint32_t(raw[4*i+j])<<(8*j);
                    auto it=handles_.find(h);
                    if(it==handles_.end()||it->second.kind!=Handle::Kind::ReadableEvent){x[0]=InvalidHandle;return Dispatch::Handled;}
                    if(first<0&&events_.at(it->second.object))first=static_cast<int>(i);
                }
                if(first>=0){x[0]=0;x[1]=static_cast<uint32_t>(first);return Dispatch::Handled;}
                if(x[3]==0){x[0]=0xea01;return Dispatch::Handled;}
                return Dispatch::WaitNotImplemented;
            }
            case 0x1e:{
                auto d=std::chrono::steady_clock::now().time_since_epoch();
                x[0]=ticksFromNs(static_cast<uint64_t>(std::chrono::duration_cast<std::chrono::nanoseconds>(d).count()));
                return Dispatch::Handled;
            }
            case 0x25:{
                uint32_t handle=static_cast<uint32_t>(x[1]);
                if(handle==CurrentThread){x[0]=0;x[1]=thread.id;return Dispatch::Handled;}
                auto it=handles_.find(handle);
                if(it==handles_.end()||it->second.kind!=Handle::Kind::Thread){x[0]=InvalidHandle;x[1]=0;return Dispatch::Handled;}
                x[0]=0;x[1]=it->second.object;return Dispatch::Handled;
            }
            case 0x16:{
                auto it=handles_.find(static_cast<uint32_t>(x[0]));
                if(it==handles_.end()){x[0]=InvalidHandle;return Dispatch::Handled;}
                if(it->second.kind==Handle::Kind::Service){
                    host::Request request{};request.op=host::Op::Close;request.handle=static_cast<uint32_t>(it->second.object);
                    if(services_.call(request).status!=host::Status::Ok)throw std::runtime_error("Fixture service close failed");
                }
                auto kind=it->second.kind;uint64_t object=it->second.object;
                if(kind==Handle::Kind::IpcSession)sessions_.erase(it->first);
                handles_.erase(it);
                if(kind==Handle::Kind::ReadableEvent||kind==Handle::Kind::WritableEvent){
                    bool retained=false;
                    for(auto& h:handles_)if(h.second.object==object&&(h.second.kind==Handle::Kind::ReadableEvent||h.second.kind==Handle::Kind::WritableEvent)){retained=true;break;}
                    if(!retained)events_.erase(object);
                }
                x[0]=0;return Dispatch::Handled;
            }
            case 0x21:{
                auto it=handles_.find(static_cast<uint32_t>(x[0]));
                if(it==handles_.end()){x[0]=InvalidHandle;return Dispatch::Handled;}
                if(it->second.kind==Handle::Kind::IpcSession)return serviceCall(it->first,thread);
                if(it->second.kind!=Handle::Kind::Service){x[0]=InvalidHandle;return Dispatch::Handled;}
                inspectIpc(thread.local);
                // No fabricated success or kernel error for unimplemented service dispatch.
                return Dispatch::IpcNotImplemented;
            }
            default:return Dispatch::Unsupported;
        }
    }
};
inline void runKernelTests(){
    auto require=[](bool ok,const char* msg){if(!ok)throw std::runtime_error(msg);};
    KernelFixture k;Thread t(1);auto& x=t.regs.x;
    x[1]=GuestMemory::HeapStep;k.dispatch(1,t);require(x[0]==0&&x[1]==GuestMemory::Base,"Heap allocation");
    auto addr=GuestMemory::Base;
    uint8_t sample=91,out=0;
    require(k.memory().write(addr,&sample,1)&&k.memory().read(addr,&out,1)&&out==91,"Guest memory access");
    x[0]=addr;x[1]=4096;x[2]=1;k.dispatch(2,t);
    require(x[0]==0&&!k.memory().write(addr,&sample,1)&&k.memory().read(addr,&out,1),"Read-only permission");
    x[0]=addr+4096;x[2]=addr;k.dispatch(6,t);
    uint8_t info[40]{};require(x[0]==0&&k.memory().read(addr+4096,info,40)&&info[16]==5&&info[24]==1,"Memory query");
    x[0]=addr;x[1]=4096;x[2]=4;k.dispatch(2,t);require(x[0]==InvalidPermission,"Reject executable permission");
    x[1]=1;k.dispatch(1,t);require(x[0]==InvalidSize,"Heap alignment");
    k.dispatch(0x45,t);uint32_t wr=static_cast<uint32_t>(x[1]),rd=static_cast<uint32_t>(x[2]);
    require(x[0]==0&&wr!=rd,"Event pair");
    uint8_t handles[4];for(size_t i=0;i<4;i++)handles[i]=static_cast<uint8_t>(rd>>(8*i));
    require(k.memory().write(addr+4096,handles,4),"Guest handle list");
    auto poll=[&](uint64_t timeout){x[1]=addr+4096;x[2]=1;x[3]=timeout;return k.dispatch(0x18,t);};
    poll(0);require(x[0]==0xea01,"Unsignaled timeout");
    require(poll(100)==Dispatch::WaitNotImplemented,"Blocking wait unsupported");
    x[0]=rd;k.dispatch(0x11,t);require(x[0]==InvalidHandle,"Wrong event endpoint");
    x[0]=wr;k.dispatch(0x11,t);require(x[0]==0,"Signal event");
    poll(0);require(x[0]==0&&x[1]==0,"Wait signaled event");
    x[0]=rd;k.dispatch(0x17,t);require(x[0]==0,"Reset signal");
    poll(0);require(x[0]==0xea01,"Reset poll");
    x[0]=wr;k.dispatch(0x16,t);require(x[0]==0,"Close writable endpoint");
    x[0]=rd;k.dispatch(0x16,t);require(x[0]==0,"Close readable endpoint");
    poll(0);require(x[0]==InvalidHandle,"Stale event");
    x[1]=0;k.dispatch(1,t);require(x[0]==0&&!k.memory().read(addr,&out,1),"Heap release");
    x[1]=GuestMemory::HeapStep;k.dispatch(1,t);require(x[0]==0&&k.memory().read(addr,&out,1)&&out==0,"Heap zero after regrow");
}
inline void runIpcTests(){
    auto require=[](bool ok,const char* msg){if(!ok)throw std::runtime_error(msg);};
    KernelFixture k;Thread t(101);auto& x=t.regs.x;
    x[1]=GuestMemory::HeapStep;k.dispatch(1,t);
    const char port[]="sm:";require(k.memory().write(GuestMemory::Base,port,sizeof(port)),"Port name");
    x[1]=GuestMemory::Base;require(k.dispatch(0x1f,t)==Dispatch::Handled&&x[0]==0,"Connect named port");
    auto manager=static_cast<uint32_t>(x[1]);
    auto call=[&](uint32_t h,uint32_t cmd,const std::vector<uint8_t>& args=std::vector<uint8_t>{},bool pid=false){
        cmif::request(t.local,cmd,args,pid);x[0]=h;return k.dispatch(0x21,t);
    };
    std::vector<uint8_t> name={'d','s','2',':','f','s',0,0};
    require(call(manager,1,name)==Dispatch::Handled&&t.local.word(16)==cmif::OutMagic&&t.local.word(24)==result(21,2),"Registration gate");
    require(call(manager,0,std::vector<uint8_t>(8),true)==Dispatch::Handled&&t.local.word(24)==0,"SM register fixture");
    auto missing=name;missing[4]='z';
    require(call(manager,1,missing)==Dispatch::Handled&&t.local.word(24)==result(21,7),"Unknown service");
    require(call(manager,1,name)==Dispatch::Handled&&t.local.word(4)==0x80000008u&&t.local.word(8)==32&&t.local.word(24)==0,"Moved service handle");
    auto fs=t.local.word(12);require(fs!=0&&fs!=manager,"Session identity");
    require(call(fs,0)==Dispatch::Handled&&t.local.word(32)==7,"Fixture file size");
    std::vector<uint8_t> args;cmif::append(args,0);cmif::append(args,7);
    require(call(fs,1,args)==Dispatch::Handled&&t.local.word(32)==7&&t.local.word(36)==0x2d325344&&t.local.word(40)==0x000a534f,"Fixture file read");
    require(call(fs,99)==Dispatch::IpcNotImplemented&&x[0]==fs&&t.local.word(16)==cmif::InMagic,"Unsupported command unchanged");
    cmif::request(t.local,0);t.local.putWord(4,1);x[0]=fs;
    require(k.dispatch(0x21,t)==Dispatch::IpcMalformed&&x[0]==fs,"Malformed packet");
    name={'d','s','2',':','s','y','s',0};
    require(call(manager,1,name)==Dispatch::Handled&&t.local.word(24)==0,"System session");
    auto sys=t.local.word(12);require(call(sys,0)==Dispatch::Handled&&t.local.word(32)==1,"System fixture version");
    x[0]=manager;k.dispatch(0x16,t);require(x[0]==0,"Manager close");
    require(call(fs,0)==Dispatch::Handled&&t.local.word(32)==7,"Independent service session");
    x[0]=fs;k.dispatch(0x16,t);require(x[0]==0,"FS close");
    x[0]=fs;require(k.dispatch(0x21,t)==Dispatch::Handled&&x[0]==InvalidHandle,"Stale session");
    x[0]=sys;k.dispatch(0x16,t);require(x[0]==0,"System close");
}
inline std::string runTests(){
    auto require=[](bool ok,const char* msg){if(!ok)throw std::runtime_error(msg);};
    require(InvalidHandle==0xe401&&ticksFromNs(1000000000)==19200000,"Result/tick encoding");
    KernelFixture kernel;Thread a(11),b(22);
    a.local.putWord(0,4);a.local.putWord(4,2);
    require(b.local.word(0)==0&&inspectIpc(a.local).rawWords==2,"TLS/IPC isolation");
    a.regs.x[1]=CurrentThread;require(kernel.dispatch(0x25,a)==Dispatch::Handled&&a.regs.x[0]==0&&a.regs.x[1]==11,"Current thread ABI");
    auto h=kernel.registerThread(b.id);a.regs.x[1]=h;
    kernel.dispatch(0x25,a);require(a.regs.x[1]==22&&a.regs.x[0]==0,"Thread handle ABI");
    a.regs.x[0]=h;kernel.dispatch(0x16,a);require(a.regs.x[0]==0,"CloseHandle");
    a.regs.x[1]=h;kernel.dispatch(0x25,a);require(a.regs.x[0]==InvalidHandle,"Stale handle");
    a.regs.x[0]=CurrentThread;kernel.dispatch(0x16,a);require(a.regs.x[0]==InvalidHandle,"Pseudo handle close");
    kernel.dispatch(0x1e,a);uint64_t tick=a.regs.x[0];kernel.dispatch(0x1e,a);require(a.regs.x[0]>=tick,"Monotonic ticks");
    auto service=kernel.openFixtureService("fixture.fs");a.regs.x[0]=service;
    require(kernel.dispatch(0x21,a)==Dispatch::IpcNotImplemented&&a.regs.x[0]==service,"IPC must not fabricate success");
    a.regs.x[0]=service;kernel.dispatch(0x16,a);require(a.regs.x[0]==0,"Service close");
    a.regs.x[0]=service;kernel.dispatch(0x21,a);require(a.regs.x[0]==InvalidHandle,"Closed session");
    a.regs.x[0]=99;require(kernel.dispatch(0xffff,a)==Dispatch::Unsupported&&a.regs.x[0]==99,"Unknown SVC");
    bool rejected=false;a.local.putWord(4,0x3ff);try{inspectIpc(a.local);}catch(const std::runtime_error&){rejected=true;}
    require(rejected,"IPC length rejection");
    runKernelTests();runIpcTests();
    return "HORIZON IPC / KERNEL FIXTURE: PASS\nAArch64 register model: PASS\n0x200-byte thread-local regions: PASS\nGetSystemTick / GetThreadId / CloseHandle: PASS\nInvalidHandle 0xE401: PASS\nFixture service handle and bounded HIPC header: PASS\nConnectToNamedPort / SM registration / GetServiceHandle: PASS\nCMIF requests, replies and moved handles: PASS\nRead-only file and system fixture sessions: PASS\nReal Nintendo service protocols: NOT IMPLEMENTED\nHeap / page permissions / QueryMemory: PASS\nEvent pair / signal / reset / zero-timeout wait: PASS\nBlocking wait and unknown calls explicitly unsupported\nNo guest instructions executed; no host TLS registers changed.";
}
}
