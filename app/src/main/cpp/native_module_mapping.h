#pragma once
#include <sys/mman.h>
#include <unistd.h>
#include <cstdint>
#include <cstddef>
#include <cstring>
#include <stdexcept>
#include <string>
#include <cerrno>

namespace ds2 {
// Fixed three-segment diagnostic mapping, with inaccessible guard pages.
// No imported game bytes are passed to this class by the Android JNI entry.
class NativeModuleMapping {
    size_t page_=0;
    uint8_t* reservation_=nullptr;
    bool sealed_=false, textStaged_=false;
    size_t textSize_=0;
    static void protect(void* p,size_t n,int flags){
        if(mprotect(p,n,flags)!=0)throw std::runtime_error("mprotect: "+std::to_string(errno));
    }
    void requireStaging() const {if(sealed_)throw std::runtime_error("Module already sealed");}
    void bounds(size_t off,size_t n) const {
        if(off>page_||n>page_-off)throw std::runtime_error("Segment range exceeded");
    }
    uint8_t* text() const{return reservation_+page_;}
    uint8_t* constants() const{return reservation_+2*page_;}
    uint8_t* data() const{return reservation_+3*page_;}
public:
    NativeModuleMapping(){
        long p=sysconf(_SC_PAGESIZE);
        if(p<4096||p>65536)throw std::runtime_error("Unsupported host page size");
        page_=static_cast<size_t>(p);
        void* v=mmap(nullptr,5*page_,PROT_NONE,MAP_PRIVATE|MAP_ANONYMOUS,-1,0);
        if(v==MAP_FAILED)throw std::runtime_error("mmap: "+std::to_string(errno));
        reservation_=static_cast<uint8_t*>(v);
        try{protect(text(),3*page_,PROT_READ|PROT_WRITE);}
        catch(...){munmap(reservation_,5*page_);reservation_=nullptr;throw;}
    }
    ~NativeModuleMapping(){if(reservation_)munmap(reservation_,5*page_);}
    NativeModuleMapping(const NativeModuleMapping&)=delete;
    NativeModuleMapping& operator=(const NativeModuleMapping&)=delete;
    size_t pageSize() const{return page_;}
    void stageText(const void* bytes,size_t n){
        requireStaging();bounds(0,n);
        if(!bytes||!n||textStaged_)throw std::runtime_error("Invalid fixture text");
        std::memcpy(text(),bytes,n);textSize_=n;textStaged_=true;
    }
    void stageConstant(size_t off,uint64_t v){
        requireStaging();bounds(off,sizeof(v));std::memcpy(constants()+off,&v,sizeof(v));
    }
    void patchData(size_t off,uint64_t v){
        requireStaging();bounds(off,sizeof(v));
        if(off%alignof(uint64_t))throw std::runtime_error("Unaligned data patch");
        std::memcpy(data()+off,&v,sizeof(v));
    }
    uint64_t readData(size_t off) const {
        bounds(off,sizeof(uint64_t));uint64_t v=0;std::memcpy(&v,data()+off,sizeof(v));return v;
    }
    uintptr_t constantAddress(size_t off) const {
        bounds(off,sizeof(uint64_t));return reinterpret_cast<uintptr_t>(constants()+off);
    }
    void seal(){
        requireStaging();
        if(!textStaged_)throw std::runtime_error("No fixture code staged");
        // Mark sealed first: a partial protection failure cannot be retried.
        sealed_=true;
        __builtin___clear_cache(reinterpret_cast<char*>(text()),reinterpret_cast<char*>(text()+textSize_));
        protect(constants(),page_,PROT_READ);
        protect(text(),page_,PROT_READ|PROT_EXEC);
        ready_=true;
    }
    uintptr_t entryAddress(size_t off) const{
        if(!ready_||off>=textSize_||off%4)throw std::runtime_error("Invalid fixture entry");
        return reinterpret_cast<uintptr_t>(text()+off);
    }
    void* writableContext() const {
        if(!ready_)throw std::runtime_error("Module not ready");
        return data();
    }
private:
    bool ready_=false;
};
}
