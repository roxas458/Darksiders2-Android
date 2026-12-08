#include <jni.h>
#include "horizon_abi.h"
#include <exception>
extern "C" JNIEXPORT jstring JNICALL Java_org_darksiders2_android_ModuleActivity_runHorizonFixture(JNIEnv* env,jclass){
    std::string report;
    try{report=ds2::horizon::runTests();}
    catch(const std::exception& e){report=std::string("Horizon ABI fixture failed: ")+e.what();}
    catch(...){report="Horizon ABI fixture failed: unknown exception";}
    return env->NewStringUTF(report.c_str());
}
