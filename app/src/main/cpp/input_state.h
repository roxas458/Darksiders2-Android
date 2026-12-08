#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <mutex>

namespace ds2 {
struct InputSnapshot {
    float moveX=0,moveY=0,lookX=0,lookY=0;
    uint32_t buttons=0;
    uint64_t sequence=0;
};
class InputState {
    mutable std::mutex mutex_;
    InputSnapshot state_;
    static float axis(float value) {
        return std::isfinite(value)?std::clamp(value,-1.0f,1.0f):0.0f;
    }
public:
    void publish(float mx,float my,float lx,float ly,uint32_t buttons) {
        std::lock_guard<std::mutex> lock(mutex_);
        state_={axis(mx),axis(my),axis(lx),axis(ly),buttons&0xfffu,state_.sequence+1};
    }
    InputSnapshot snapshot() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return state_;
    }
    void reset() { publish(0,0,0,0,0); }
};
}
