#pragma once
#include <cstdint>
#include <string>
#include <vector>
#include <stdexcept>

namespace ds2::horizon {
class RomfsBackend {
public:
    virtual ~RomfsBackend()=default;
    // -1 directory, nonnegative file size. Missing or unsupported entries throw.
    virtual int64_t stat(const std::string& path)=0;
    virtual std::vector<uint8_t> read(const std::string& path,uint64_t offset,uint32_t count)=0;
    virtual std::vector<uint8_t> list(const std::string& path)=0;
};
inline bool validRomfsPath(const std::string& path){
    if(path.empty()||path.size()>1024||path[0]!='/'||path.find('\0')!=std::string::npos||path.find('\\')!=std::string::npos)return false;
    if(path=="/")return true;
    size_t start=1;
    while(start<=path.size()){
        size_t end=path.find('/',start);if(end==std::string::npos)end=path.size();
        auto part=path.substr(start,end-start);
        if(part.empty()||part=="."||part=="..")return false;
        for(unsigned char c:part)if(c<32||c==127)return false;
        if(end==path.size())return true;
        start=end+1;
    }
    return false;
}
}
