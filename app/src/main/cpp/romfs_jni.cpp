#include <jni.h>
#include "romfs_probe.h"

namespace {
class JavaBackend final:public ds2::horizon::RomfsBackend{
    JNIEnv* env_;jobject object_;jmethodID stat_,read_,list_;
    void check(){if(env_->ExceptionCheck()){env_->ExceptionClear();throw std::runtime_error("SAF provider call failed");}}
    jbyteArray pathArray(const std::string& path){
        auto a=env_->NewByteArray(static_cast<jsize>(path.size()));check();
        if(!a)throw std::runtime_error("Path allocation");
        env_->SetByteArrayRegion(a,0,static_cast<jsize>(path.size()),reinterpret_cast<const jbyte*>(path.data()));check();return a;
    }
    std::vector<uint8_t> result(jbyteArray a){
        check();if(!a)throw std::runtime_error("Missing provider result");
        auto len=env_->GetArrayLength(a);
        if(len>65536){env_->DeleteLocalRef(a);throw std::runtime_error("Provider result budget");}
        std::vector<uint8_t> bytes(static_cast<size_t>(len));
        if(len)env_->GetByteArrayRegion(a,0,len,reinterpret_cast<jbyte*>(bytes.data()));
        env_->DeleteLocalRef(a);check();return bytes;
    }
public:
    JavaBackend(JNIEnv* env,jobject object):env_(env),object_(object){
        auto cls=env_->GetObjectClass(object);check();
        stat_=env_->GetMethodID(cls,"stat","([B)J");check();
        read_=env_->GetMethodID(cls,"read","([BJI)[B");check();
        list_=env_->GetMethodID(cls,"list","([B)[B");check();env_->DeleteLocalRef(cls);
    }
    int64_t stat(const std::string& path)override{
        auto a=pathArray(path);auto v=env_->CallLongMethod(object_,stat_,a);env_->DeleteLocalRef(a);check();return v;
    }
    std::vector<uint8_t> read(const std::string& path,uint64_t offset,uint32_t count)override{
        auto a=pathArray(path);auto v=static_cast<jbyteArray>(env_->CallObjectMethod(object_,read_,a,static_cast<jlong>(offset),static_cast<jint>(count)));env_->DeleteLocalRef(a);return result(v);
    }
    std::vector<uint8_t> list(const std::string& path)override{
        auto a=pathArray(path);auto v=static_cast<jbyteArray>(env_->CallObjectMethod(object_,list_,a));env_->DeleteLocalRef(a);return result(v);
    }
};
}
extern "C" JNIEXPORT jstring JNICALL Java_org_darksiders2_android_RomfsAccess_probeNative(JNIEnv* env,jclass,jobject backend,jbyteArray path){
    try{
        if(!backend||!path||env->GetArrayLength(path)>1024)throw std::runtime_error("Invalid probe input");
        std::string name(static_cast<size_t>(env->GetArrayLength(path)),'\0');
        env->GetByteArrayRegion(path,0,static_cast<jsize>(name.size()),reinterpret_cast<jbyte*>(name.data()));
        if(env->ExceptionCheck())return nullptr;
        JavaBackend b(env,backend);auto report=ds2::horizon::probeRomfs(b,name);return env->NewStringUTF(report.c_str());
    }catch(const std::exception& e){auto report=std::string("ROMFS IPC PROBE: FAIL\n")+e.what();return env->NewStringUTF(report.c_str());}
}
