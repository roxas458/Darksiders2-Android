#include <aaudio/AAudio.h>
#include <jni.h>
#include <memory>
#include <vector>
#include <string>
#include <stdexcept>
#include <cstdint>
#include "audio_pcm.h"

namespace {
void require(aaudio_result_t result,const char* operation) {
    if(result<0) throw std::runtime_error(std::string(operation)+": "+AAudio_convertResultToText(result));
}
struct Engine {
    AAudioStream* stream=nullptr;
    int32_t rate=0, channels=0, chunk=0;
    std::vector<int16_t> pcm;
    int32_t pending=0,offset=0;
    ds2::Tone tone;
    ~Engine() {
        if(stream) {
            AAudioStream_requestStop(stream);
            AAudioStream_close(stream);
        }
    }
    void open() {
        AAudioStreamBuilder* builder=nullptr;
        require(AAudio_createStreamBuilder(&builder),"create audio builder");
        std::unique_ptr<AAudioStreamBuilder,decltype(&AAudioStreamBuilder_delete)> guard(builder,AAudioStreamBuilder_delete);
        AAudioStreamBuilder_setDirection(builder,AAUDIO_DIRECTION_OUTPUT);
        AAudioStreamBuilder_setFormat(builder,AAUDIO_FORMAT_PCM_I16);
        AAudioStreamBuilder_setChannelCount(builder,2);
        AAudioStreamBuilder_setSharingMode(builder,AAUDIO_SHARING_MODE_SHARED);
        AAudioStreamBuilder_setPerformanceMode(builder,AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
        AAudioStreamBuilder_setUsage(builder,AAUDIO_USAGE_GAME);
        AAudioStreamBuilder_setContentType(builder,AAUDIO_CONTENT_TYPE_MUSIC);
        require(AAudioStreamBuilder_openStream(builder,&stream),"open audio stream");
        rate=AAudioStream_getSampleRate(stream);
        channels=AAudioStream_getChannelCount(stream);
        if(rate<=0 || channels<1 || channels>8 || AAudioStream_getFormat(stream)!=AAUDIO_FORMAT_PCM_I16)
            throw std::runtime_error("Unsupported negotiated PCM format");
        int32_t burst=AAudioStream_getFramesPerBurst(stream);
        chunk=std::clamp(burst,64,1024);
        int32_t capacity=AAudioStream_getBufferCapacityInFrames(stream);
        if(capacity>0) AAudioStream_setBufferSizeInFrames(stream,std::min(capacity,chunk*2));
        pcm.resize(static_cast<size_t>(chunk)*channels);
        require(AAudioStream_requestStart(stream),"start audio stream");
    }
    int32_t write(float volume) {
        if(!pending) {
            tone.fill(pcm.data(),chunk,channels,rate,volume);
            pending=chunk; offset=0;
        }
        auto n=AAudioStream_write(stream,pcm.data()+static_cast<size_t>(offset)*channels,pending,50000000);
        if(n==AAUDIO_ERROR_TIMEOUT || n==AAUDIO_ERROR_WOULD_BLOCK) return 0;
        require(n,"write audio");
        pending-=n; offset+=n;
        return n;
    }
    std::string info() const {
        return "AAudio PCM16 | "+std::to_string(rate)+" Hz | "+std::to_string(channels)+" channels\nBuffer: "+std::to_string(AAudioStream_getBufferSizeInFrames(stream))+" frames";
    }
};
Engine* get(jlong h) { return reinterpret_cast<Engine*>(static_cast<intptr_t>(h)); }
void fail(JNIEnv* env,const char* text) {
    jclass cls=env->FindClass("java/lang/IllegalStateException");
    if(cls) env->ThrowNew(cls,text);
}
}
extern "C" JNIEXPORT jlong JNICALL Java_org_darksiders2_android_MediaActivity_openAudio(JNIEnv* env,jclass) {
    try {
        auto engine=std::make_unique<Engine>();
        engine->open();
        return static_cast<jlong>(reinterpret_cast<intptr_t>(engine.release()));
    } catch(const std::exception& e) { fail(env,e.what()); return 0; }
}
extern "C" JNIEXPORT jint JNICALL Java_org_darksiders2_android_MediaActivity_writeAudio(JNIEnv* env,jclass,jlong handle,jfloat volume) {
    try { return get(handle)->write(volume); }
    catch(const std::exception& e) { fail(env,e.what()); return -1; }
}
extern "C" JNIEXPORT jstring JNICALL Java_org_darksiders2_android_MediaActivity_audioInfo(JNIEnv* env,jclass,jlong handle) {
    return env->NewStringUTF(get(handle)->info().c_str());
}
extern "C" JNIEXPORT void JNICALL Java_org_darksiders2_android_MediaActivity_closeAudio(JNIEnv*,jclass,jlong handle) { delete get(handle); }
