#pragma once
#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <vector>
#include <new>

namespace ds2::horizon {
constexpr uint32_t InvalidSize=0xca01,InvalidAddress=0xcc01,InvalidState=0xd401,InvalidPermission=0xd801;
constexpr uint32_t ResourceLimit=0xce01;
class GuestMemory {
public:
    static constexpr uint64_t Base=0x10000000,Page=4096,HeapStep=2*1024*1024,Capacity=8*1024*1024;
    struct Info {uint64_t base,size;uint32_t state,permission;};
private:
    std::vector<uint8_t> data_;
    std::vector<uint8_t> permissions_;
    bool accessible(uint64_t addr,size_t size,uint8_t perm) const{
        if(addr<Base||addr-Base>data_.size()||size>data_.size()-(addr-Base))return false;
        if(!size)return true;
        size_t first=(addr-Base)/Page,last=(addr-Base+size-1)/Page;
        for(size_t p=first;p<=last;p++)if((permissions_[p]&perm)!=perm)return false;
        return true;
    }
public:
    uint32_t resize(uint64_t size){
        if(size%HeapStep)return InvalidSize;
        if(size>Capacity)return ResourceLimit;
        // Stage both allocations before replacing current state.
        try{
            auto nextData=data_;auto nextPerm=permissions_;
            nextData.resize(static_cast<size_t>(size),0);nextPerm.resize(static_cast<size_t>(size/Page),3);
            data_.swap(nextData);permissions_.swap(nextPerm);
        }catch(const std::bad_alloc&){return ResourceLimit;}
        return 0;
    }
    uint32_t protect(uint64_t addr,uint64_t size,uint32_t perm){
        if(addr%Page)return InvalidAddress;
        if(!size||size%Page)return InvalidSize;
        if(perm!=0&&perm!=1&&perm!=3)return InvalidPermission;
        if(addr<Base||addr-Base>data_.size()||size>data_.size()-(addr-Base))return InvalidState;
        size_t first=(addr-Base)/Page,count=size/Page;
        std::fill(permissions_.begin()+first,permissions_.begin()+first+count,static_cast<uint8_t>(perm));
        return 0;
    }
    bool readable(uint64_t addr,size_t size) const{return accessible(addr,size,1);}
    bool writable(uint64_t addr,size_t size) const{return accessible(addr,size,2);}
    bool read(uint64_t addr,void* out,size_t size) const{
        if(!accessible(addr,size,1)||(!out&&size))return false;
        if(size)std::copy_n(data_.data()+addr-Base,size,static_cast<uint8_t*>(out));
        return true;
    }
    bool write(uint64_t addr,const void* in,size_t size){
        if(!accessible(addr,size,2)||(!in&&size))return false;
        if(size)std::copy_n(static_cast<const uint8_t*>(in),size,data_.data()+addr-Base);
        return true;
    }
    bool query(uint64_t addr,Info& out)const{
        if(addr<Base||addr>=Base+Capacity)return false;
        if(addr>=Base+data_.size()){out={Base+data_.size(),Capacity-data_.size(),0,0};return true;}
        size_t page=(addr-Base)/Page,first=page,last=page+1;uint8_t perm=permissions_[page];
        while(first&&permissions_[first-1]==perm)--first;
        while(last<permissions_.size()&&permissions_[last]==perm)++last;
        out={Base+first*Page,(last-first)*Page,5,perm};return true;
    }
    bool queryTo(uint64_t target,uint64_t addr){
        Info info{};if(!query(addr,info))return false;
        // MemoryInfo AArch64 wire representation: 40 bytes, little endian.
        uint8_t out[40]{};
        auto encode=[&](size_t off,uint64_t value,size_t n){for(size_t i=0;i<n;i++)out[off+i]=static_cast<uint8_t>(value>>(i*8));};
        encode(0,info.base,8);encode(8,info.size,8);encode(16,info.state,4);encode(24,info.permission,4);
        return write(target,out,sizeof(out));
    }
};
}
