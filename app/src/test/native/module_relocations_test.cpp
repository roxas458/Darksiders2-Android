#include "../../main/cpp/module_relocations.h"
#include <cassert>
#include <array>
using namespace ds2;
uintptr_t resolve(std::string_view n){return n=="fixture_add_v1"?123:0;}
uint64_t read(const uint8_t* p){uint64_t v=0;std::memcpy(&v,p,sizeof(v));return v;}
template<class Fn> void rejects(Fn fn){bool failed=false;try{fn();}catch(const std::runtime_error&){failed=true;}assert(failed);}
int main(){
    std::array<uint8_t,96> img{};
    applyRelocation(img.data(),img.size(),64,{64,RelocationKind::Relative64,32,""},resolve);
    assert(read(img.data()+64)==reinterpret_cast<uintptr_t>(img.data()+32));
    applyRelocation(img.data(),img.size(),64,{72,RelocationKind::HostImport64,0,"fixture_add_v1"},resolve);
    assert(read(img.data()+72)==123);
    rejects([&]{applyRelocation(img.data(),img.size(),64,{0,RelocationKind::Relative64,32,""},resolve);});
    rejects([&]{applyRelocation(img.data(),img.size(),64,{96,RelocationKind::Relative64,32,""},resolve);});
    rejects([&]{applyRelocation(img.data(),img.size(),64,{65,RelocationKind::Relative64,32,""},resolve);});
    rejects([&]{applyRelocation(img.data(),img.size(),64,{80,RelocationKind::Relative64,96,""},resolve);});
    rejects([&]{applyRelocation(img.data(),img.size(),64,{80,RelocationKind::HostImport64,0,"missing"},resolve);});
    assert(read(img.data()+80)==0);
}
