#include "../../main/cpp/native_link_plan.h"
#include <cassert>
template<class F> void reject(F f){bool caught=false;try{f();}catch(const std::runtime_error&){caught=true;}assert(caught);}
int main(){
    std::array<ds2::NsoRange,3> ranges={{{0,16},{4096,16},{8192,64}}};
    std::vector<std::unique_ptr<ds2::NativeNsoImage>> m;
    for(int i=0;i<2;i++)m.push_back(std::make_unique<ds2::NativeNsoImage>(8256,ranges,0));
    std::vector<ds2::BindingRow> rows={{{8192,0,4096,0},{8200,1,0,4},{8208,-1,0,0}},{{0,0,0,0}}};
    reject([&]{ds2::linkDataImages(m,rows);});assert(m[0]->readDataWord(8192)==0);
    rows[1].clear();
    auto invalid=rows;invalid[0].push_back({8216,1,0,32});
    reject([&]{ds2::linkDataImages(m,invalid);});assert(m[0]->readDataWord(8200)==0);
    assert(ds2::linkDataImages(m,rows)==3);
    assert(m[0]->readDataWord(8192)==m[0]->checkedAddress(4096));
    assert(m[0]->readDataWord(8200)==m[1]->checkedAddress(4));
    assert(m[0]->readDataWord(8208)==0);
    reject([&]{ds2::linkDataImages(m,rows);});
}
