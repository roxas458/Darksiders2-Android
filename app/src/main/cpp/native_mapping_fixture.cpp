#include <jni.h>
#include "native_module_mapping.h"
#include <string>
#include <stdexcept>
#include <cstdint>

#if defined(__aarch64__)
extern "C" const unsigned char ds2_fixture_start[],ds2_fixture_end[];
extern "C" const unsigned char ds2_sdk_fixture_start[],ds2_sdk_fixture_init[],ds2_sdk_fixture_end[];
namespace {
size_t distance(const unsigned char* a,const unsigned char* b){
    auto start=reinterpret_cast<uintptr_t>(a),end=reinterpret_cast<uintptr_t>(b);
    if(end<start||end-start>65536)throw std::runtime_error("Fixture symbol bounds");
    return static_cast<size_t>(end-start);
}
std::string run(){
    ds2::NativeModuleMapping sdk;
    sdk.stageText(ds2_sdk_fixture_start,distance(ds2_sdk_fixture_start,ds2_sdk_fixture_end));
    if(sdk.readData(0)!=0)throw std::runtime_error("SDK BSS not zero");
    sdk.seal();
    using Init=void(*)(void*);
    auto init=reinterpret_cast<Init>(sdk.entryAddress(distance(ds2_sdk_fixture_start,ds2_sdk_fixture_init)));
    init(sdk.writableContext());
    if(sdk.readData(0)!=123)throw std::runtime_error("SDK initializer mismatch");
    ds2::NativeModuleMapping main;
    main.stageText(ds2_fixture_start,distance(ds2_fixture_start,ds2_fixture_end));
    main.stageConstant(0,37);
    if(main.readData(0)!=0)throw std::runtime_error("Main BSS not zero");
    // Fixed fixture GOT slot, argument and relative pointer to constant.
    main.patchData(0,sdk.entryAddress(0));
    main.patchData(8,5);
    main.patchData(16,main.constantAddress(0));
    main.seal();
    using Entry=uint64_t(*)(const void*);
    auto entry=reinterpret_cast<Entry>(main.entryAddress(0));
    const auto first=entry(main.writableContext()),second=entry(main.writableContext());
    if(first!=42||second!=42)throw std::runtime_error("Native cross-module result mismatch");
    return "NATIVE TWO-MODULE FIXTURE: PASS\nTwo independent mappings: PASS\nRX / R / RW + guard pages\nZero-initialized data: PASS\nSDK initializer: 123\nNative import pointer: PASS\nRelative constant pointer: PASS\nCross-module call (twice): 42 / 42\nHost page bytes: "+std::to_string(main.pageSize())+"\nMappings released on scope exit.\nImported NSO execution: disabled";
}
}
#endif
extern "C" JNIEXPORT jstring JNICALL Java_org_darksiders2_android_ModuleActivity_runNativeMappingFixture(JNIEnv* env,jclass){
    std::string report;
#if defined(__aarch64__)
    try{report=run();}catch(const std::exception& e){report=std::string("Native mapping fixture failed: ")+e.what();}
#else
    report="Native mapping fixture requires ARM64";
#endif
    return env->NewStringUTF(report.c_str());
}
