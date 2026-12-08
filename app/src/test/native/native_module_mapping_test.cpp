#include "../../main/cpp/native_module_mapping.h"
#include <cassert>
#include <stdexcept>
template<class F> void reject(F f){
    bool caught=false;try{f();}catch(const std::runtime_error&){caught=true;}assert(caught);
}
int main(){
    ds2::NativeModuleMapping a,b;
    unsigned char fixture[8]={};
    assert(a.readData(0)==0);
    reject([&]{a.entryAddress(0);});
    reject([&]{a.writableContext();});
    reject([&]{a.seal();});
    reject([&]{a.patchData(a.pageSize(),1);});
    reject([&]{a.patchData(1,1);});
    a.stageText(fixture,sizeof(fixture));
    reject([&]{a.stageText(fixture,sizeof(fixture));});
    a.stageConstant(0,37);
    a.patchData(0,a.constantAddress(0));
    assert(a.readData(0)==a.constantAddress(0));
    a.seal();
    b.stageText(fixture,sizeof(fixture));b.patchData(0,a.entryAddress(0));b.seal();
    assert(a.entryAddress(0)!=b.entryAddress(0));
    assert(b.readData(0)==a.entryAddress(0));
    reject([&]{a.patchData(0,1);});
    reject([&]{a.stageConstant(0,1);});
    reject([&]{a.entryAddress(8);});
    reject([&]{a.entryAddress(1);});
    reject([&]{a.seal();});
    // Host test checks real mappings and lifecycle, never executes fixture bytes.
}
