#include <jni.h>
#include "input_state.h"
namespace { ds2::InputState state; }
extern "C" JNIEXPORT jlong JNICALL Java_org_darksiders2_android_InputActivity_publishInput(
    JNIEnv*,jclass,jfloat mx,jfloat my,jfloat lx,jfloat ly,jint buttons) {
    state.publish(mx,my,lx,ly,static_cast<uint32_t>(buttons));
    return static_cast<jlong>(state.snapshot().sequence);
}
extern "C" JNIEXPORT void JNICALL Java_org_darksiders2_android_InputActivity_resetInput(JNIEnv*,jclass) { state.reset(); }
extern "C" JNIEXPORT jfloatArray JNICALL Java_org_darksiders2_android_InputActivity_readInput(JNIEnv* env,jclass) {
    auto s=state.snapshot();
    jfloat values[]={s.moveX,s.moveY,s.lookX,s.lookY,static_cast<jfloat>(s.buttons)};
    jfloatArray out=env->NewFloatArray(5);
    if(out) env->SetFloatArrayRegion(out,0,5,values);
    return out;
}
