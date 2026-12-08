#include "../../main/cpp/input_state.h"
#include <cassert>
#include <limits>
int main(){
    ds2::InputState state;
    state.publish(2,-2,.25f,std::numeric_limits<float>::quiet_NaN(),0xffffu);
    auto s=state.snapshot();
    assert(s.moveX==1 && s.moveY==-1 && s.lookX==.25f && s.lookY==0);
    assert(s.buttons==0xfffu && s.sequence==1);
    state.reset();s=state.snapshot();
    assert(s.moveX==0 && s.moveY==0 && s.lookX==0 && s.lookY==0 && s.buttons==0 && s.sequence==2);
}
