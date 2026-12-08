#include "host_services.h"
#include <algorithm>
#include <cerrno>
#include <limits>
#include <stdexcept>
#include <thread>
#include <utility>
#include <atomic>

namespace ds2::host {
thread_local uint64_t Services::tls_=0;
Status fromErrno(int error){
    switch(error){
        case 0:return Status::Ok;
        case EINVAL:return Status::InvalidArgument;
        case ENOENT:return Status::NotFound;
        case EBADF:return Status::BadHandle;
        case ENOMEM:case ENOSPC:return Status::Limit;
        case EROFS:return Status::ReadOnly;
        case ETIMEDOUT:return Status::TimedOut;
        case ENOSYS:return Status::Unsupported;
        default:return Status::Internal;
    }
}
const char* statusName(Status s){
    switch(s){
        case Status::Ok:return "OK";
        case Status::InvalidArgument:return "INVALID_ARGUMENT";
        case Status::NotFound:return "NOT_FOUND";
        case Status::BadHandle:return "BAD_HANDLE";
        case Status::Limit:return "LIMIT";
        case Status::ReadOnly:return "READ_ONLY";
        case Status::TimedOut:return "TIMED_OUT";
        case Status::Unsupported:return "UNSUPPORTED";
        default:return "INTERNAL";
    }
}
Response Services::insert(Object object){
    if(objects_.size()>=handleLimit || next_==0)return {Status::Limit,0,{}};
    uint32_t handle=next_;
    objects_.emplace(handle,std::move(object));++next_;
    return {Status::Ok,handle,{}};
}
Response Services::call(const Request& r){
    std::lock_guard<std::mutex> guard(mutex_);
    auto err=[](Status s){return Response{s,0,{}};};
    auto ok=[](uint64_t value=0){return Response{Status::Ok,value,{}};};
    switch(r.op){
        case Op::Time:{
            auto elapsed=std::chrono::steady_clock::now().time_since_epoch();
            return ok(static_cast<uint64_t>(std::chrono::duration_cast<std::chrono::nanoseconds>(elapsed).count()));
        }
        case Op::TlsSet:tls_=r.value;return ok();
        case Op::TlsGet:return ok(tls_);
        case Op::OpenService:
            if(r.name!="fixture.fs" && r.name!="fixture.memory")return err(Status::NotFound);
            return insert({Kind::Service,r.name,0,{}});
        case Op::OpenFile:{
            auto it=objects_.find(r.handle);
            if(it==objects_.end() || it->second.kind!=Kind::Service || it->second.name!="fixture.fs")return err(Status::BadHandle);
            if(r.name!="romfs:/fixture.txt")return err(Status::NotFound);
            return insert({Kind::File,r.name,0,{'D','S','2','-','O','S','\n'}});
        }
        case Op::Allocate:{
            auto it=objects_.find(r.handle);
            if(it==objects_.end() || it->second.kind!=Kind::Service || it->second.name!="fixture.memory")return err(Status::BadHandle);
            if(r.value==0)return err(Status::InvalidArgument);
            if(r.value>memoryLimit-memory_ || objects_.size()>=handleLimit)return err(Status::Limit);
            const size_t size=static_cast<size_t>(r.value);
            try{
                auto response=insert({Kind::Memory,"",0,std::vector<uint8_t>(size,0)});
                if(response.status==Status::Ok)memory_+=size;
                return response;
            }catch(const std::bad_alloc&){return err(Status::Limit);}
        }
        case Op::Close:{
            auto it=objects_.find(r.handle);
            if(it==objects_.end())return err(Status::BadHandle);
            if(it->second.kind==Kind::Memory)memory_-=it->second.bytes.size();
            objects_.erase(it);return ok();
        }
        case Op::ReadFile:case Op::SeekFile:case Op::ReadMemory:case Op::WriteMemory:{
            auto it=objects_.find(r.handle);
            if(it==objects_.end())return err(Status::BadHandle);
            Object& o=it->second;
            if(r.op==Op::ReadFile || r.op==Op::SeekFile){
                if(o.kind!=Kind::File)return err(Status::BadHandle);
                if(r.op==Op::SeekFile){
                    if(r.value>o.bytes.size())return err(Status::InvalidArgument);
                    o.cursor=static_cast<size_t>(r.value);return ok(o.cursor);
                }
                if(r.value>ioLimit)return err(Status::Limit);
                size_t size=std::min(static_cast<size_t>(r.value),o.bytes.size()-o.cursor);
                std::vector<uint8_t> result(o.bytes.begin()+o.cursor,o.bytes.begin()+o.cursor+size);
                o.cursor+=size;return {Status::Ok,size,std::move(result)};
            }
            if(o.kind==Kind::File && r.op==Op::WriteMemory)return err(Status::ReadOnly);
            if(o.kind!=Kind::Memory)return err(Status::BadHandle);
            uint64_t size=r.op==Op::WriteMemory?r.bytes.size():r.value;
            if(size>ioLimit)return err(Status::Limit);
            if(r.offset>o.bytes.size() || size>o.bytes.size()-r.offset)return err(Status::InvalidArgument);
            size_t start=static_cast<size_t>(r.offset),len=static_cast<size_t>(size);
            if(r.op==Op::WriteMemory){
                std::copy(r.bytes.begin(),r.bytes.end(),o.bytes.begin()+start);return ok(len);
            }
            return {Status::Ok,len,std::vector<uint8_t>(o.bytes.begin()+start,o.bytes.begin()+start+len)};
        }
        default:return err(Status::Unsupported);
    }
}
void Event::signal(){std::lock_guard<std::mutex> guard(mutex_);signaled_=true;cv_.notify_all();}
bool Event::wait(std::chrono::milliseconds timeout){
    std::unique_lock<std::mutex> lock(mutex_);
    return cv_.wait_for(lock,timeout,[this]{return signaled_;});
}
void Event::reset(){std::lock_guard<std::mutex> guard(mutex_);signaled_=false;}
namespace {
void require(bool condition,const char* name){if(!condition)throw std::runtime_error(name);}
Request req(Op op,uint32_t h=0,uint64_t value=0,uint64_t offset=0,std::string name={},std::vector<uint8_t> data={}){
    return {op,h,value,offset,std::move(name),std::move(data)};
}
uint32_t handle(Response r){require(r.status==Status::Ok && r.value>0 && r.value<=UINT32_MAX,"handle allocation");return static_cast<uint32_t>(r.value);}
}
std::string runServiceTests(){
    Services s;
    std::string report;
    auto pass=[&](const char* label){report+=label;report+=": PASS\n";};
    auto fs=handle(s.call(req(Op::OpenService,0,0,0,"fixture.fs")));
    auto mem=handle(s.call(req(Op::OpenService,0,0,0,"fixture.memory")));
    require(s.call(req(Op::OpenService,0,0,0,"unknown")).status==Status::NotFound,"unknown service");
    require(s.call(req(Op::OpenFile,mem,0,0,"romfs:/fixture.txt")).status==Status::BadHandle,"wrong service");
    pass("Service registry");
    auto file=handle(s.call(req(Op::OpenFile,fs,0,0,"romfs:/fixture.txt")));
    auto read=s.call(req(Op::ReadFile,file,3));
    require(read.status==Status::Ok && read.bytes==std::vector<uint8_t>({'D','S','2'}),"file read");
    require(s.call(req(Op::SeekFile,file,0)).status==Status::Ok,"seek");
    require(s.call(req(Op::ReadFile,file,99)).value==7,"EOF read");
    require(s.call(req(Op::ReadFile,file,1)).value==0,"EOF");
    require(s.call(req(Op::OpenFile,fs,0,0,"romfs:/../fixture.txt")).status==Status::NotFound,"path rejection");
    require(s.call(req(Op::WriteMemory,file,0,0,"",{1})).status==Status::ReadOnly,"readonly file");
    require(s.call(req(Op::Close,file)).status==Status::Ok,"close file");
    require(s.call(req(Op::ReadFile,file,1)).status==Status::BadHandle,"stale handle");
    pass("Virtual read-only filesystem");
    auto buffer=handle(s.call(req(Op::Allocate,mem,128)));
    require(s.call(req(Op::ReadMemory,buffer,2)).bytes==std::vector<uint8_t>({0,0}),"zero initialization");
    require(s.call(req(Op::WriteMemory,buffer,0,4,"",{4,2})).status==Status::Ok,"memory write");
    require(s.call(req(Op::ReadMemory,buffer,2,4)).bytes==std::vector<uint8_t>({4,2}),"memory read");
    require(s.call(req(Op::ReadMemory,buffer,2,127)).status==Status::InvalidArgument,"memory bounds");
    require(s.call(req(Op::Allocate,mem,Services::memoryLimit)).status==Status::Limit,"budget");
    require(s.call(req(Op::Close,buffer)).status==Status::Ok,"close buffer");
    auto large=handle(s.call(req(Op::Allocate,mem,Services::memoryLimit)));
    require(s.call(req(Op::Close,large)).status==Status::Ok,"memory budget released");
    std::vector<uint32_t> handles;
    for(size_t i=2;i<Services::handleLimit;i++)handles.push_back(handle(s.call(req(Op::OpenService,0,0,0,"fixture.fs"))));
    require(s.call(req(Op::OpenService,0,0,0,"fixture.fs")).status==Status::Limit,"handle budget");
    for(auto h:handles)require(s.call(req(Op::Close,h)).status==Status::Ok,"handle cleanup");
    pass("Bounded memory and handles");
    const auto t1=s.call(req(Op::Time)).value;
    require(s.call(req(Op::Time)).value>=t1,"monotonic time");
    require(s.call(req(Op::TlsSet,0,17)).status==Status::Ok,"main TLS");
    Event event;std::atomic<bool> workerOk{false};
    std::thread worker([&]{
        try{
            workerOk=s.call(req(Op::TlsGet)).value==0 &&
                s.call(req(Op::TlsSet,0,42)).status==Status::Ok &&
                s.call(req(Op::TlsGet)).value==42;
        }catch(...){workerOk=false;}
        event.signal();
    });
    bool signaled=event.wait(std::chrono::milliseconds(2000));worker.join();
    require(signaled && workerOk && s.call(req(Op::TlsGet)).value==17,"thread TLS/event");
    s.call(req(Op::TlsSet,0,0));
    pass("Host thread and TLS");
    require(event.wait(std::chrono::milliseconds(0)),"manual reset signal");
    event.reset();require(!event.wait(std::chrono::milliseconds(1)),"event timeout");
    pass("Event synchronization");
    pass("Monotonic clock");
    require(fromErrno(ENOENT)==Status::NotFound && fromErrno(EBADF)==Status::BadHandle &&
            fromErrno(ETIMEDOUT)==Status::TimedOut && fromErrno(EINVAL)==Status::InvalidArgument,"error mapping");
    require(s.call(req(static_cast<Op>(999))).status==Status::Unsupported,"unknown op");
    require(s.call(req(Op::Close,fs)).status==Status::Ok && s.call(req(Op::Close,mem)).status==Status::Ok,"service cleanup");
    pass("Error translation and dispatcher");
    return "HOST OS SERVICE TESTS\n"+report+"All fixture checks passed.\nHorizon SVC/IPC ABI: not implemented\nGame execution: disabled";
}
}
