#include <jni.h>
#include <sys/mman.h>
#include <unistd.h>
#include <cstdint>
#include <cstring>
#include <string>
#include <cerrno>

namespace {
class Mapping {
public:
    explicit Mapping(size_t size): size_(size), ptr_(mmap(nullptr,size,PROT_READ|PROT_WRITE,MAP_PRIVATE|MAP_ANONYMOUS,-1,0)) {}
    ~Mapping() { if (valid()) munmap(ptr_,size_); }
    Mapping(const Mapping&) = delete;
    Mapping& operator=(const Mapping&) = delete;
    bool valid() const { return ptr_ != MAP_FAILED; }
    void* data() const { return ptr_; }
    bool readonly() const { return mprotect(ptr_,size_,PROT_READ)==0; }
private:
    size_t size_;
    void* ptr_;
};
struct HostApi {
    uint32_t version;
    uint64_t (*combine)(uint64_t,uint64_t);
};
uint64_t combine(uint64_t a,uint64_t b) { return (a ^ b) + 7; }
uint64_t test_entry(const HostApi& api, uint64_t value) {
    return api.version==1 ? api.combine(value,0x55) : 0;
}
std::string selftest() {
#if !defined(__aarch64__)
    return "Runtime self-test: unsupported architecture";
#else
    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0) return "Runtime self-test: page-size query failed";
    Mapping mem(static_cast<size_t>(page));
    if (!mem.valid()) return "Runtime self-test: mapping failed ("+std::to_string(errno)+")";
    const uint64_t value=0x1234;
    std::memcpy(mem.data(),&value,sizeof(value));
    if (!mem.readonly()) return "Runtime self-test: protection change failed";
    uint64_t loaded=0;
    std::memcpy(&loaded,mem.data(),sizeof(loaded));
    if (loaded!=value) return "Runtime self-test: memory verification failed";
    HostApi api{1,combine};
    const uint64_t actual=test_entry(api,loaded);
    if (actual!=((value^0x55)+7)) return "Runtime self-test: host ABI mismatch";
    return "Runtime self-test: PASS\nARM64 compiled test entry: PASS\nMemory RW -> R: PASS\nHost API v1 callback: PASS\nPage bytes: "+std::to_string(page)+"\nGame code execution: NOT IMPLEMENTED";
#endif
}
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_darksiders2_android_MainActivity_runRuntimeSelfTest(JNIEnv* env,jclass) {
    const std::string result=selftest();
    return env->NewStringUTF(result.c_str());
}
