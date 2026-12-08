#include "../../main/cpp/graphics_plan.h"
#include <cassert>
using namespace ds2::gfx;
template<class F> void reject(F fn){bool caught=false;try{fn();}catch(const std::runtime_error&){caught=true;}assert(caught);}
int main(){
    auto plan=fixturePlan();validate(plan);assert(imageBytes(4,4,Format::RGBA8)==64);
    reject([]{imageBytes(0,4,Format::RGBA8);});
    reject([]{imageBytes(4,4,static_cast<Format>(999));});
    auto bad=plan;bad.width=4096;bad.height=4096;reject([&]{validate(bad);});
    bad=plan;bad.commands.erase(bad.commands.begin());reject([&]{validate(bad);});
    bad=plan;bad.commands.pop_back();reject([&]{validate(bad);});
    bad=plan;bad.commands.push_back({Op::ClearTarget});reject([&]{validate(bad);});
    bad=plan;bad.commands[1].op=static_cast<Op>(999);reject([&]{validate(bad);});
}
