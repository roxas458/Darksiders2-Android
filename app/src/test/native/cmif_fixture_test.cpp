#include "../../main/cpp/horizon_abi.h"
#include <cassert>
int main(){
    using namespace ds2::horizon;
    ThreadRegion r;r.bytes[256]=42;
    cmif::request(r,1,{'d','s','2',':','f','s',0,0});
    auto request=cmif::parse(r);assert(request.command==1&&!request.pid&&cmif::serviceName(request.payload)=="ds2:fs");
    cmif::reply(r,0,{},77);assert(r.word(12)==77&&r.word(16)==cmif::OutMagic&&r.bytes[256]==42);
    cmif::request(r,0,std::vector<uint8_t>(8),true);assert(cmif::parse(r).pid);
    bool rejected=false;r.putWord(8,3);
    try{cmif::parse(r);}catch(const std::runtime_error&){rejected=true;}assert(rejected);
    cmif::request(r,0);r.putWord(0,4|(1u<<16));rejected=false;
    try{cmif::parse(r);}catch(const std::runtime_error&){rejected=true;}assert(rejected);
    assert(cmif::serviceName({'x',0,'y',0,0,0,0,0}).empty());
    runIpcTests();
}
