#include <jni.h>
#include <sys/mman.h>
#include <unistd.h>
#include <cerrno>
#include <cstring>
#include <string>
#include <stdexcept>
#include <cstdint>
#include "module_relocations.h"
#include "runtime_checks.h"

#if defined(__aarch64__)
extern "C" const unsigned char ds2_fixture_start[], ds2_fixture_end[];
namespace {
class Mapping {
    size_t size_;
    void* ptr_;
public:
    explicit Mapping(size_t size):size_(size),ptr_(mmap(nullptr,size,PROT_READ|PROT_WRITE,MAP_PRIVATE|MAP_ANONYMOUS,-1,0)) {
        if(ptr_==MAP_FAILED)throw std::runtime_error("mmap failed: "+std::to_string(errno));
    }
    ~Mapping(){munmap(ptr_,size_);}
    Mapping(const Mapping&)=delete;
    Mapping& operator=(const Mapping&)=delete;
    uint8_t* bytes(){return static_cast<uint8_t*>(ptr_);}
    void protect(size_t offset,size_t size,int flags) {
        if(offset>size_ || size>size_-offset || mprotect(bytes()+offset,size,flags)!=0)
            throw std::runtime_error("mprotect failed: "+std::to_string(errno));
    }
};
uint64_t fixtureAdd(uint64_t a,uint64_t b){return a+b;}
uintptr_t resolve(std::string_view name){
    return name=="fixture_add_v1"?reinterpret_cast<uintptr_t>(&fixtureAdd):0;
}
struct Context { uint64_t callback,argument,payload; };
static_assert(sizeof(Context)==24 && offsetof(Context,payload)==16);
std::string run(){
    long sysPage=sysconf(_SC_PAGESIZE);
    if(sysPage<4096 || sysPage>65536)throw std::runtime_error("Unsupported page size");
    const size_t page=static_cast<size_t>(sysPage);
    const uintptr_t start=reinterpret_cast<uintptr_t>(ds2_fixture_start);
    const uintptr_t end=reinterpret_cast<uintptr_t>(ds2_fixture_end);
    if(end<=start || end-start>page)throw std::runtime_error("Fixture text bounds");
    const size_t textSize=end-start;
    Mapping map(page*3);
    auto* data=map.bytes();
    std::memcpy(data,ds2_fixture_start,textSize);
    const uint64_t payload=37;
    std::memcpy(data+page,&payload,sizeof(payload));
    const Context ctx{0,5,0};
    std::memcpy(data+2*page,&ctx,sizeof(ctx));
    ds2::applyRelocation(data,page*3,2*page,{2*page,ds2::RelocationKind::HostImport64,0,"fixture_add_v1"},resolve);
    ds2::applyRelocation(data,page*3,2*page,{2*page+16,ds2::RelocationKind::Relative64,page,""},resolve);
    __builtin___clear_cache(reinterpret_cast<char*>(data),reinterpret_cast<char*>(data+textSize));
    map.protect(page,page,PROT_READ);
    map.protect(0,page,PROT_READ|PROT_EXEC);
    using Entry=uint64_t(*)(const void*);
    auto entry=reinterpret_cast<Entry>(data);
    const uint64_t result=entry(data+2*page);
    if(result!=42)throw std::runtime_error("Fixture result mismatch: "+std::to_string(result));
    return "Trusted ARM64 execution: PASS\nMapped original fixture: PASS\nText RX | constants R | context RW\nRelative relocation: PASS\nHost import fixture_add_v1: PASS\nEntry result: 42\nPage bytes: "+std::to_string(page)+"\nImported NSO execution: disabled\nSwitch ABI: not implemented";
}
}
#endif
ds2::Check ds2::checkExecution(){
#if defined(__aarch64__)
    try{return {true,run()};}catch(const std::exception& e){return {false,std::string("Trusted execution test failed: ")+e.what()};}
#else
    return {false,"Trusted execution test requires ARM64"};
#endif
}
extern "C" JNIEXPORT jstring JNICALL Java_org_darksiders2_android_ModuleActivity_runExecutionFixture(JNIEnv* env,jclass){
    auto r=ds2::checkExecution();return env->NewStringUTF(r.detail.c_str());
}
