#include "../../main/cpp/guest_memory.h"
#include <cassert>
int main(){
    using namespace ds2::horizon;
    GuestMemory m;auto a=GuestMemory::Base;
    assert(m.resize(GuestMemory::HeapStep)==0);
    uint8_t bytes[2]={17,19},out[2]={};
    assert(m.write(a+4095,bytes,2));
    assert(m.protect(a+4096,4096,1)==0);
    assert(!m.write(a+4095,bytes,2));
    assert(m.read(a+4095,out,2)&&out[0]==17&&out[1]==19);
    assert(m.protect(a,4096,0)==0&&!m.read(a,out,1));
    GuestMemory::Info info{};
    assert(m.query(a,info)&&info.size==4096&&info.permission==0);
    assert(m.query(a+GuestMemory::HeapStep,info)&&info.state==0);
    assert(!m.query(UINT64_MAX,info));
    assert(m.protect(UINT64_MAX,4096,3)==InvalidAddress);
    assert(m.resize(GuestMemory::Capacity+GuestMemory::HeapStep)==ResourceLimit);
    assert(m.resize(0)==0&&m.resize(GuestMemory::HeapStep)==0);
    assert(m.read(a+4095,out,2)&&out[0]==0&&out[1]==0);
}
