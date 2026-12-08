#include "../../main/cpp/horizon_abi.h"
#include <cassert>
#include <iostream>
int main(){
    using namespace ds2::horizon;
    std::cout<<runTests()<<'\n';
    ThreadRegion r;r.putWord(0,4);r.putWord(4,62);
    assert(inspectIpc(r).rawWords==62);
    bool rejected=false;r.putWord(0,4|(1u<<16));
    try{inspectIpc(r);}catch(const std::runtime_error&){rejected=true;}assert(rejected);
    rejected=false;try{r.putWord(253,0);}catch(const std::runtime_error&){rejected=true;}assert(rejected);
    assert(ticksFromNs(500000000)==9600000);
}
