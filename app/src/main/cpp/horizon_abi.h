#pragma once
#include "host_services.h"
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
enum class Dispatch { Handled, Unsupported, IpcNotImplemented };
class KernelFixture {
    struct Handle { enum class Kind{Thread,Service};Kind kind;uint64_t object; };
    host::Services services_;
    std::unordered_map<uint32_t,Handle> handles_;
    uint32_t next_=1;
    uint32_t add(Handle h){
        if(handles_.size()>=64||next_==0||next_>=CurrentThread)throw std::runtime_error("Fixture handle limit");
        uint32_t id=next_++;handles_.emplace(id,h);return id;
    }
public:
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
                handles_.erase(it);x[0]=0;return Dispatch::Handled;
            }
            case 0x21:{
                auto it=handles_.find(static_cast<uint32_t>(x[0]));
                if(it==handles_.end()||it->second.kind!=Handle::Kind::Service){x[0]=InvalidHandle;return Dispatch::Handled;}
                inspectIpc(thread.local);
                // No fabricated success or kernel error for unimplemented service dispatch.
                return Dispatch::IpcNotImplemented;
            }
            default:return Dispatch::Unsupported;
        }
    }
};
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
    return "HORIZON ABI FIXTURE: PASS\nAArch64 register model: PASS\n0x200-byte thread-local regions: PASS\nGetSystemTick / GetThreadId / CloseHandle: PASS\nInvalidHandle 0xE401: PASS\nFixture service handle and bounded HIPC header: PASS\nSendSyncRequest service dispatch: NOT IMPLEMENTED\nUnknown calls explicitly unsupported\nNo guest instructions executed; no host TLS registers changed.";
}
}
