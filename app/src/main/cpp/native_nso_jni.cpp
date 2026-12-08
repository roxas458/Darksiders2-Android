#include <jni.h>
#include "native_nso_image.h"
#include <array>
#include <vector>
#include <exception>

extern "C" JNIEXPORT jstring JNICALL Java_org_darksiders2_android_NativeNsoBridge_inspectNative(
    JNIEnv* env,jclass,jbyteArray bytes,jintArray layout,jint bss,jlongArray relative){
    std::string report;
    try{
        if(!bytes||!layout||!relative||env->GetArrayLength(layout)!=6||bss<0)
            throw std::runtime_error("Invalid bridge arguments");
        jint desc[6];env->GetIntArrayRegion(layout,0,6,desc);
        if(env->ExceptionCheck())return nullptr;
        std::array<ds2::NsoRange,3> segments{};
        for(int i=0;i<3;i++){
            if(desc[i*2]<0||desc[i*2+1]<0)throw std::runtime_error("Negative segment");
            segments[i]={static_cast<size_t>(desc[i*2]),static_cast<size_t>(desc[i*2+1])};
        }
        ds2::NativeNsoImage image(static_cast<size_t>(env->GetArrayLength(bytes)),segments,static_cast<size_t>(bss));
        std::array<uint8_t,65536> chunk{};
        size_t transferred=0;
        for(auto s:segments)for(size_t done=0;done<s.length;){
            size_t n=std::min(chunk.size(),s.length-done);
            env->GetByteArrayRegion(bytes,static_cast<jsize>(s.offset+done),static_cast<jsize>(n),reinterpret_cast<jbyte*>(chunk.data()));
            if(env->ExceptionCheck())return nullptr;
            image.stage(s.offset+done,chunk.data(),n);done+=n;transferred+=n;
        }
        if(!image.zeroBss())throw std::runtime_error("BSS not zero");
        jsize count=env->GetArrayLength(relative);
        if(count%2||count>524288)throw std::runtime_error("Relative plan size");
        std::vector<jlong> words(static_cast<size_t>(count));
        if(count)env->GetLongArrayRegion(relative,0,count,words.data());
        if(env->ExceptionCheck())return nullptr;
        std::vector<std::array<uint64_t,2>> plan;
        plan.reserve(static_cast<size_t>(count/2));
        for(jsize i=0;i<count;i+=2){
            if(words[i]<0||words[i+1]<0)throw std::runtime_error("Negative relative entry");
            plan.push_back({static_cast<uint64_t>(words[i]),static_cast<uint64_t>(words[i+1])});
        }
        std::string relocation;
        try{image.applyRelative(plan);relocation="Native relative writes verified: "+std::to_string(plan.size());}
        catch(const std::exception& e){relocation=std::string("Relative plan rejected: ")+e.what();}
        image.seal();
        report="Native NSO staging: PASS\nTransferred and compared bytes: "+std::to_string(transferred)+
            "\nZero-filled BSS before relocation: PASS\nHost page bytes: "+std::to_string(image.pageSize())+
            "\nMapped pages: "+std::to_string(image.mappedPages())+
            "\nPages shared by segments: "+std::to_string(image.sharedPages())+
            "\n"+relocation+"\nAll mapped pages read-only, gaps/guards inaccessible; no executable permission.\nTemporary mapping released; original bytes unchanged.";
    }catch(const std::exception& e){report=std::string("Native NSO staging failed: ")+e.what();}
    catch(...){report="Native NSO staging failed: unknown error";}
    return env->NewStringUTF(report.c_str());
}
