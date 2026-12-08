#include "../../main/cpp/guest_cpu_fixture.h"
#include <cassert>
template<class F> void reject(F fn){bool caught=false;try{fn();}catch(const std::runtime_error&){caught=true;}assert(caught);}
int main(){
    using namespace ds2::horizon;
    assert(runCpuFixture().find("PASS")!=std::string::npos);
    KernelFixture k;Thread t(9);
    reject([&]{executeFixture({0xffffffffu},k,t);});
    reject([&]{executeFixture({0xd41fffe1u},k,t);});
    reject([&]{executeFixture({0x14000000u},k,t,4);});
    reject([&]{executeFixture({0x14000002u,0xd65f03c0u},k,t);});
    reject([&]{executeFixture({0xf9000002u,0xd65f03c0u},k,t);});
    auto r=executeFixture({0x14000002u,0xffffffffu,0xd65f03c0u},k,t);
    assert(r.steps==2);
}
