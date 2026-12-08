#include <jni.h>
#include "host_services.h"
#include <exception>
extern "C" JNIEXPORT jstring JNICALL Java_org_darksiders2_android_ModuleActivity_runServiceFixture(JNIEnv* env,jclass){
    std::string report;
    try{report=ds2::host::runServiceTests();}
    catch(const std::exception& e){report=std::string("Host service test failed: ")+e.what();}
    catch(...){report="Host service test failed: unknown exception";}
    return env->NewStringUTF(report.c_str());
}
