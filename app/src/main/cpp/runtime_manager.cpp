#include <jni.h>
#include "runtime_checks.h"
#include "host_services.h"
#include "guest_cpu_fixture.h"
#include "audio_pcm.h"
#include "input_state.h"
#include <array>
#include <stdexcept>
#include <exception>

namespace {
ds2::Check mediaInput(){
    ds2::InputState state;state.publish(.25f,-.5f,.5f,0,1);
    auto s=state.snapshot();
    if(s.moveX!=.25f||s.moveY!=-.5f||s.buttons!=1)throw std::runtime_error("Input state mismatch");
    ds2::Tone tone;std::array<int16_t,960> pcm{};
    tone.fill(pcm.data(),480,2,48000,s.moveX);
    bool nonzero=false;
    for(size_t i=0;i<pcm.size();i+=2){
        if(pcm[i]!=pcm[i+1])throw std::runtime_error("PCM channel mismatch");
        nonzero|=pcm[i]!=0;
    }
    state.reset();
    if(!nonzero||state.snapshot().buttons!=0)throw std::runtime_error("Input/PCM fixture mismatch");
    return {true,"Native input snapshot drove synthetic PCM gain.\nNo physical input or audio device playback tested."};
}
ds2::Check run(int phase){
    try{
        switch(phase){
            case 0:return ds2::checkExecution();
            case 1:return {true,ds2::host::runServiceTests()};
            case 2:return ds2::checkGraphics();
            case 3:return mediaInput();
            case 4:return {true,ds2::horizon::runTests()};
            case 5:return {true,ds2::horizon::runCpuFixture()};
            default:return {false,"Unknown runtime phase"};
        }
    }catch(const std::exception& e){return {false,e.what()};}
    catch(...){return {false,"Unknown native exception"};}
}
}
extern "C" JNIEXPORT jobjectArray JNICALL Java_org_darksiders2_android_RuntimeActivity_nativePhase(JNIEnv* env,jclass,jint phase){
    auto result=run(phase);
    jclass type=env->FindClass("java/lang/String");
    if(!type)return nullptr;
    auto values=env->NewObjectArray(2,type,nullptr);
    if(!values)return nullptr;
    jstring status=env->NewStringUTF(result.pass?"PASS":"FAIL");
    jstring detail=env->NewStringUTF(result.detail.c_str());
    if(status&&detail){env->SetObjectArrayElement(values,0,status);env->SetObjectArrayElement(values,1,detail);}
    return values;
}
