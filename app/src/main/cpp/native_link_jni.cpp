#include <jni.h>
#include "native_link_plan.h"
#include <exception>

namespace {
struct PendingJava {};
void checkJava(JNIEnv* e){if(e->ExceptionCheck())throw PendingJava{};}
template<class T> struct Local {
    JNIEnv* env;T ref;
    ~Local(){if(ref)env->DeleteLocalRef(ref);}
};
}
extern "C" JNIEXPORT jstring JNICALL Java_org_darksiders2_android_NativeLinkBridge_linkNative(
    JNIEnv* env,jclass,jobjectArray bytes,jobjectArray layouts,jintArray bss,jobjectArray plans){
    try{
        if(!bytes||!layouts||!bss||!plans)throw std::runtime_error("Null linker input");
        jsize n=env->GetArrayLength(bytes);
        if(n<1||n>32||env->GetArrayLength(layouts)!=n||env->GetArrayLength(bss)!=n||env->GetArrayLength(plans)!=n)
            throw std::runtime_error("Invalid linker array count");
        std::vector<jint> bssValues(static_cast<size_t>(n));env->GetIntArrayRegion(bss,0,n,bssValues.data());checkJava(env);
        std::vector<std::unique_ptr<ds2::NativeNsoImage>> images;
        std::vector<ds2::BindingRow> rows;
        size_t totalBytes=0,totalRecords=0;
        std::array<uint8_t,65536> chunk{};
        for(jsize i=0;i<n;i++){
            Local<jbyteArray> data{env,static_cast<jbyteArray>(env->GetObjectArrayElement(bytes,i))};checkJava(env);
            Local<jintArray> layout{env,static_cast<jintArray>(env->GetObjectArrayElement(layouts,i))};checkJava(env);
            Local<jlongArray> plan{env,static_cast<jlongArray>(env->GetObjectArrayElement(plans,i))};checkJava(env);
            if(!data.ref||!layout.ref||!plan.ref||env->GetArrayLength(layout.ref)!=6||bssValues[i]<0)
                throw std::runtime_error("Invalid module description");
            size_t len=static_cast<size_t>(env->GetArrayLength(data.ref));
            if(len>64u*1024u*1024u-totalBytes)throw std::runtime_error("Native aggregate image budget");
            totalBytes+=len;
            jint desc[6];env->GetIntArrayRegion(layout.ref,0,6,desc);checkJava(env);
            std::array<ds2::NsoRange,3> ranges{};
            for(int j=0;j<3;j++){
                if(desc[j*2]<0||desc[j*2+1]<0)throw std::runtime_error("Negative segment");
                ranges[j]={static_cast<size_t>(desc[j*2]),static_cast<size_t>(desc[j*2+1])};
            }
            auto image=std::make_unique<ds2::NativeNsoImage>(len,ranges,static_cast<size_t>(bssValues[i]));
            for(auto r:ranges)for(size_t done=0;done<r.length;){
                size_t size=std::min(chunk.size(),r.length-done);
                env->GetByteArrayRegion(data.ref,static_cast<jsize>(r.offset+done),static_cast<jsize>(size),reinterpret_cast<jbyte*>(chunk.data()));checkJava(env);
                image->stage(r.offset+done,chunk.data(),size);done+=size;
            }
            if(!image->zeroBss())throw std::runtime_error("BSS not zero");
            jsize words=env->GetArrayLength(plan.ref);
            if(words%4||static_cast<size_t>(words/4)>262144-totalRecords)throw std::runtime_error("Native binding budget");
            totalRecords+=static_cast<size_t>(words/4);
            std::vector<jlong> packed(static_cast<size_t>(words));
            if(words)env->GetLongArrayRegion(plan.ref,0,words,packed.data());
            checkJava(env);
            ds2::BindingRow row;row.reserve(static_cast<size_t>(words/4));
            for(jsize j=0;j<words;j+=4)row.push_back({packed[j],packed[j+1],packed[j+2],packed[j+3]});
            rows.push_back(std::move(row));images.push_back(std::move(image));
        }
        size_t count=ds2::linkDataImages(images,rows);
        std::string report="NATIVE DATA LINK: PASS\nMapped modules: "+std::to_string(images.size())+
            "\nVerified native relocation writes: "+std::to_string(count)+
            "\nMapped images sealed read-only; no executable permission or entry call.\nAll mappings released on return.";
        return env->NewStringUTF(report.c_str());
    }catch(const PendingJava&){return nullptr;}
    catch(const std::exception& e){std::string report=std::string("NATIVE DATA LINK: FAIL\n")+e.what();return env->NewStringUTF(report.c_str());}
    catch(...){return env->NewStringUTF("NATIVE DATA LINK: FAIL\nUnknown error");}
}
