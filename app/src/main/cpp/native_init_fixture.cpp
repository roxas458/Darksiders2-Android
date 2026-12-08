#include <jni.h>
#include "native_module_mapping.h"
#include "module_lifecycle.h"
#include <thread>
#include <string>
#include <vector>
#include <stdexcept>
#include <cstdint>

#if defined(__aarch64__)
extern "C" const unsigned char ds2_init_start[],ds2_init_array[],ds2_init_fini[],ds2_init_end[];
namespace {
thread_local uint64_t fixtureTls=0;
size_t offset(const unsigned char* p){
    auto start=reinterpret_cast<uintptr_t>(ds2_init_start),end=reinterpret_cast<uintptr_t>(p);
    if(end<start||end-start>65536)throw std::runtime_error("Fixture code bounds");
    return static_cast<size_t>(end-start);
}
void stage(ds2::NativeModuleMapping& m){m.stageText(ds2_init_start,offset(ds2_init_end));m.seal();}
void invoke(ds2::NativeModuleMapping& m,const unsigned char* p){
    using Function=void(*)(void*);
    reinterpret_cast<Function>(m.entryAddress(offset(p)))(m.writableContext());
}
std::string run(){
    ds2::NativeModuleMapping sdk,main;stage(sdk);stage(main);
    ds2::ModuleLifecycle lifecycle;std::vector<std::string> trace;
    trace.reserve(4);
    lifecycle.add("main",{"sdk"},[&]{
        if(sdk.readData(0)!=12)throw std::runtime_error("Dependency not initialized");
        invoke(main,ds2_init_start);invoke(main,ds2_init_array);trace.push_back("main");
    },[&]{invoke(main,ds2_init_fini);trace.push_back("~main");});
    lifecycle.add("sdk",{},[&]{invoke(sdk,ds2_init_start);invoke(sdk,ds2_init_array);trace.push_back("sdk");},
        [&]{invoke(sdk,ds2_init_fini);trace.push_back("~sdk");});
    lifecycle.initialize("main");lifecycle.initialize("main");
    if(main.readData(0)!=12||sdk.readData(0)!=12||trace!=std::vector<std::string>{"sdk","main"})
        throw std::runtime_error("Initializer order or once-only check failed");
    fixtureTls=77;bool isolated=false;
    std::thread worker([&]{
        bool zero=fixtureTls==0;fixtureTls=29;isolated=zero&&fixtureTls==29;
    });
    worker.join();
    if(!isolated||fixtureTls!=77)throw std::runtime_error("Host TLS isolation failed");
    fixtureTls=0;
    lifecycle.shutdown();lifecycle.shutdown();
    if(main.readData(0)||sdk.readData(0)||trace!=std::vector<std::string>{"sdk","main","~main","~sdk"})
        throw std::runtime_error("Finalization order failed");
    return "NATIVE INITIALIZATION FIXTURE: PASS\nSDK -> main: dependency order verified\nDT_INIT-style -> array-style calls: 12 / 12\nRepeated initialization: no duplicate calls\nHost thread_local isolation: PASS\nFinalization: main -> SDK\nOriginal NSO constructors not called; guest TLS not implemented.";
}
}
#endif
extern "C" JNIEXPORT jstring JNICALL Java_org_darksiders2_android_ModuleActivity_runNativeInitFixture(JNIEnv* env,jclass){
    std::string report;
#if defined(__aarch64__)
    try{report=run();}catch(const std::exception& e){report=std::string("Native initialization fixture failed: ")+e.what();}
#else
    report="Native initialization fixture requires ARM64";
#endif
    return env->NewStringUTF(report.c_str());
}
