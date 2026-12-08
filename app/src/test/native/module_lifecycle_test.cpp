#include "../../main/cpp/module_lifecycle.h"
#include <cassert>
#include <vector>
#include <string>
template<class F> void reject(F f){bool caught=false;try{f();}catch(const std::runtime_error&){caught=true;}assert(caught);}
int main(){
    using L=ds2::ModuleLifecycle;std::vector<int> trace;
    L l;l.add("main",{"sdk"},[&]{trace.push_back(2);},[&]{trace.push_back(3);});
    l.add("sdk",{},[&]{trace.push_back(1);},[&]{trace.push_back(4);});
    l.initialize("main");l.initialize("main");assert((trace==std::vector<int>{1,2}));
    l.shutdown();l.shutdown();assert((trace==std::vector<int>{1,2,3,4}));
    assert(l.state("sdk")==L::State::Released);reject([&]{l.initialize("main");});
    L cycle;cycle.add("a",{"b"},[]{},[]{});cycle.add("b",{"a"},[]{},[]{});
    reject([&]{cycle.initialize("a");});
    L fail;int cleaned=0;
    fail.add("sdk",{},[]{},[&]{cleaned++;});
    fail.add("main",{"sdk"},[]{throw std::runtime_error("fixture");},[]{});
    reject([&]{fail.initialize("main");});assert(fail.state("main")==L::State::Failed);
    reject([&]{fail.initialize("sdk");});fail.shutdown();assert(cleaned==1);
}
