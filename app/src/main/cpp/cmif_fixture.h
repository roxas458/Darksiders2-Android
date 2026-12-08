#pragma once
#include <cstdint>
#include <cstddef>
#include <algorithm>
#include <stdexcept>
#include <string>
#include <vector>

namespace ds2::horizon::cmif {
constexpr uint32_t InMagic=0x49434653,OutMagic=0x4f434653;
struct Request {
    uint32_t command=0,version=0,token=0;
    bool pid=false;
    struct Buffer {uint32_t address=0,size=0;bool receive=false,present=false;} buffer;
    std::vector<uint8_t> payload;
};
inline uint32_t word(const std::vector<uint8_t>& bytes,size_t off){
    if(off>bytes.size()||bytes.size()-off<4)throw std::runtime_error("CMIF payload bounds");
    uint32_t v=0;for(size_t i=0;i<4;i++)v|=uint32_t(bytes[off+i])<<(8*i);return v;
}
inline void append(std::vector<uint8_t>& out,uint32_t v){
    for(size_t i=0;i<4;i++)out.push_back(static_cast<uint8_t>(v>>(8*i)));
}
inline size_t align16(size_t n){return (n+15)&~size_t(15);}
template<class Region> Request parse(const Region& local){
    uint32_t h0=local.word(0),h1=local.word(4);
    if((h0&0xffffu)!=4||(h1&~0x800003ffu))throw std::runtime_error("Unsupported HIPC request type/descriptors");
    Request r;size_t raw=8;
    if(h1&0x80000000u){
        if(local.word(8)!=1)throw std::runtime_error("Only PID special header supported");
        r.pid=true;raw=20;
    }
    uint32_t descriptorBits=h0>>16;
    if(descriptorBits!=0){
        if(r.pid||(descriptorBits!=0x10&&descriptorBits!=0x100))throw std::runtime_error("Unsupported HIPC descriptors");
        // Restricted map-alias descriptor: low 32-bit address and size, all high/attribute bits zero.
        if(local.word(raw+8)!=0)throw std::runtime_error("Unsupported map-alias high bits/attributes");
        r.buffer={local.word(raw+4),local.word(raw),descriptorBits==0x100,true};raw+=12;
        if(!r.buffer.size||r.buffer.size>65536)throw std::runtime_error("Map-alias size budget");
    }
    const size_t len=4u*(h1&0x3ffu),start=align16(raw);
    if(len<32||len>256-raw||start+16>raw+len)throw std::runtime_error("Invalid CMIF raw length");
    if(local.word(start)!=InMagic)throw std::runtime_error("Missing SFCI");
    r.version=local.word(start+4);r.command=local.word(start+8);r.token=local.word(start+12);
    if(r.version>1||(r.version==0&&r.token!=0))throw std::runtime_error("Unsupported CMIF version/token");
    size_t payload=len-32;
    if(start+16+payload>raw+len)throw std::runtime_error("CMIF payload bounds");
    r.payload.assign(local.bytes.begin()+start+16,local.bytes.begin()+start+16+payload);
    return r;
}
template<class Region> void reply(Region& local,uint32_t status,const std::vector<uint8_t>& payload={},uint32_t moved=0){
    if(payload.size()%4||payload.size()>208)throw std::runtime_error("CMIF reply budget");
    size_t raw=moved?16:8,start=align16(raw),len=32+payload.size();
    if(raw+len>256)throw std::runtime_error("HIPC reply bounds");
    Region response=local;
    std::fill_n(response.bytes.begin(),256,0);
    response.putWord(0,0);
    response.putWord(4,static_cast<uint32_t>(len/4)|(moved?0x80000000u:0));
    if(moved){response.putWord(8,1u<<5);response.putWord(12,moved);}
    response.putWord(start,OutMagic);response.putWord(start+8,status);
    std::copy(payload.begin(),payload.end(),response.bytes.begin()+start+16);
    local=response;
}
template<class Region> void request(Region& local,uint32_t command,const std::vector<uint8_t>& payload={},bool pid=false){
    if(payload.size()%4||payload.size()>204)throw std::runtime_error("Fixture request budget");
    size_t raw=pid?20:8,start=align16(raw),len=32+payload.size();
    if(raw+len>256)throw std::runtime_error("Fixture request bounds");
    std::fill_n(local.bytes.begin(),256,0);
    local.putWord(0,4);local.putWord(4,static_cast<uint32_t>(len/4)|(pid?0x80000000u:0));
    if(pid)local.putWord(8,1);
    local.putWord(start,InMagic);local.putWord(start+8,command);
    std::copy(payload.begin(),payload.end(),local.bytes.begin()+start+16);
}
template<class Region> void requestMap(Region& local,uint32_t command,const std::vector<uint8_t>& payload,uint32_t address,uint32_t size,bool receive){
    if(payload.size()%4||payload.size()>192||!size||size>65536)throw std::runtime_error("Fixture buffer budget");
    std::fill_n(local.bytes.begin(),256,0);
    local.putWord(0,4u|(receive?(1u<<24):(1u<<20)));
    local.putWord(4,static_cast<uint32_t>((32+payload.size())/4));
    local.putWord(8,size);local.putWord(12,address);local.putWord(16,0);
    local.putWord(32,InMagic);local.putWord(40,command);
    std::copy(payload.begin(),payload.end(),local.bytes.begin()+48);
}
inline std::string serviceName(const std::vector<uint8_t>& bytes){
    if(bytes.size()!=8)return {};
    std::string s;bool ended=false;
    for(uint8_t c:bytes){
        if(!c){ended=true;continue;}
        if(ended||c<33||c>126)return {};
        s.push_back(static_cast<char>(c));
    }
    return s;
}
}
