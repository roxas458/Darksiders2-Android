#include "../../main/cpp/native_nso_image.h"
#include <cassert>
#include <array>
template<class F> void reject(F f){bool caught=false;try{f();}catch(const std::runtime_error&){caught=true;}assert(caught);}
int main(){
    std::array<ds2::NsoRange,3> ranges={{{0,16},{4096,16},{8192,32}}};
    ds2::NativeNsoImage m(8256,ranges,32);
    std::array<uint8_t,16> bytes{};bytes[0]=42;
    m.stage(0,bytes.data(),bytes.size());m.stage(4096,bytes.data(),bytes.size());
    assert(m.zeroBss());assert(m.mappedPages()>=1);
    reject([&]{m.stage(16,bytes.data(),bytes.size());});
    reject([&]{m.applyRelative({{0,4096}});});
    reject([&]{m.applyRelative({{8192,64}});});
    reject([&]{m.applyRelative({{8192,4096},{8192,0}});});
    m.applyRelative({{8192,4096},{8200,0}});
    m.seal();reject([&]{m.stage(0,bytes.data(),bytes.size());});
    reject([&]{m.applyRelative({{8216,0}});});
    reject([&]{m.seal();});
    reject([&]{ds2::NativeNsoImage bad(8256,{{{0,4097},{4096,16},{8192,32}}},32);});
    reject([&]{ds2::NativeNsoImage bad(8256,ranges,33);});
}
