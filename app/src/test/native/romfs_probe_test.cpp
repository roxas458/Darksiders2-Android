#include "../../main/cpp/romfs_probe.h"
#include <cassert>
class MemoryBackend:public ds2::horizon::RomfsBackend{
    std::vector<uint8_t> data_=std::vector<uint8_t>(130,42);
public:
    int64_t stat(const std::string& path)override{
        if(path=="/")return -1;
        if(path=="/file")return data_.size();
        throw std::runtime_error("Not found");
    }
    std::vector<uint8_t> read(const std::string& path,uint64_t off,uint32_t count)override{
        if(path!="/file"||off>data_.size()||count>data_.size()-off)throw std::runtime_error("Range");
        return {data_.begin()+off,data_.begin()+off+count};
    }
    std::vector<uint8_t> list(const std::string& path)override{
        if(path!="/")throw std::runtime_error("Not directory");
        return {0,4,0,'f','i','l','e'};
    }
};
int main(){
    using namespace ds2::horizon;
    MemoryBackend b;assert(probeRomfs(b,"/file").find("PASS")!=std::string::npos);
    assert(!validRomfsPath("/../file")&&!validRomfsPath("/a//b")&&!validRomfsPath("/a/")&&!validRomfsPath("file"));
    ThreadRegion t;cmif::requestMap(t,1,{},GuestMemory::Base,64,true);
    auto r=cmif::parse(t);assert(r.buffer.present&&r.buffer.receive&&r.buffer.size==64);
    t.putWord(16,1);bool rejected=false;try{cmif::parse(t);}catch(const std::runtime_error&){rejected=true;}assert(rejected);
}
