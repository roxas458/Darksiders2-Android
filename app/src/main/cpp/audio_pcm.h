#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>

namespace ds2 {
class Tone {
    double phase_=0;
public:
    void fill(int16_t* out,int frames,int channels,int rate,float volume) {
        const double gain=std::clamp(static_cast<double>(volume),0.0,1.0)*0.10;
        constexpr double tau=6.283185307179586;
        for(int i=0;i<frames;i++) {
            int16_t v=static_cast<int16_t>(std::sin(phase_)*gain*32767.0);
            for(int c=0;c<channels;c++) *out++=v;
            phase_+=tau*440.0/rate;
            if(phase_>=tau) phase_-=tau;
        }
    }
};
}
