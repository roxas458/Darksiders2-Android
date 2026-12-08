#include "../../main/cpp/audio_pcm.h"
#include <cassert>
#include <cmath>
#include <cstdint>
int main() {
    ds2::Tone a,b;
    int16_t whole[960], split[960], silent[960];
    a.fill(whole,480,2,48000,1);
    b.fill(split,240,2,48000,1);
    b.fill(split+480,240,2,48000,1);
    bool nonzero=false;
    for(int i=0;i<960;i+=2) {
        assert(whole[i]==whole[i+1]);
        assert(std::abs(static_cast<int>(whole[i]))<=3277);
        nonzero|=whole[i]!=0;
        assert(whole[i]==split[i] && whole[i+1]==split[i+1]);
    }
    assert(nonzero);
    a.fill(silent,480,2,48000,0);
    for(auto v:silent) assert(v==0);
}
