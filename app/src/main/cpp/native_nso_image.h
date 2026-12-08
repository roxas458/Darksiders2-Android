#pragma once
#include <sys/mman.h>
#include <unistd.h>
#include <array>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <stdexcept>
#include <string>
#include <vector>
#include <unordered_set>
#include <cerrno>

namespace ds2 {
struct NsoRange { size_t offset,length; };
class NativeNsoImage {
    static constexpr size_t limit=96u*1024u*1024u;
    std::array<NsoRange,3> ranges_;
    size_t imageSize_,bss_,page_,rounded_,reservationSize_;
    uint8_t* reservation_=nullptr;
    std::vector<uint8_t> pages_;
    bool sealed_=false;
    uint8_t* image() const{return reservation_+page_;}
    void protect(size_t first,size_t count,int flags){
        if(mprotect(image()+first*page_,count*page_,flags)!=0)
            throw std::runtime_error("mprotect: "+std::to_string(errno));
    }
    template<class Fn> void runs(Fn fn){
        size_t first=0;
        while(first<pages_.size()){
            size_t end=first+1;while(end<pages_.size()&&bool(pages_[end])==bool(pages_[first]))++end;
            if(pages_[first])fn(first,end-first);
            first=end;
        }
    }
    static bool contains(NsoRange r,size_t off,size_t n){
        return off>=r.offset && off-r.offset<=r.length && n<=r.length-(off-r.offset);
    }
    NsoRange dataRange() const {return {ranges_[2].offset,ranges_[2].length+bss_};}
    bool covered(size_t off,size_t n) const {
        return contains(ranges_[0],off,n)||contains(ranges_[1],off,n)||contains(dataRange(),off,n);
    }
public:
    NativeNsoImage(size_t imageSize,std::array<NsoRange,3> ranges,size_t bss)
      :ranges_(ranges),imageSize_(imageSize),bss_(bss),page_(0),rounded_(0),reservationSize_(0){
        if(!imageSize_||imageSize_>limit||!ranges_[0].length)throw std::runtime_error("NSO image budget");
        for(auto r:ranges_)if(r.offset>imageSize_||r.length>imageSize_-r.offset)throw std::runtime_error("NSO segment bounds");
        if(bss_>imageSize_-ranges_[2].offset-ranges_[2].length)throw std::runtime_error("NSO BSS bounds");
        std::array<NsoRange,3> full={ranges_[0],ranges_[1],dataRange()};
        for(size_t i=0;i<3;i++)for(size_t j=0;j<i;j++)
            if(full[i].length&&full[j].length&&full[i].offset<full[j].offset+full[j].length&&full[j].offset<full[i].offset+full[i].length)
                throw std::runtime_error("Overlapping NSO segments");
        long p=sysconf(_SC_PAGESIZE);
        if(p<4096||p>65536||(p&(p-1)))throw std::runtime_error("Unsupported host page size");
        page_=static_cast<size_t>(p);
        rounded_=(imageSize_+page_-1)/page_*page_;
        reservationSize_=rounded_+2*page_;
        pages_.resize(rounded_/page_);
        for(size_t i=0;i<3;i++){
            auto r=full[i];if(!r.length)continue;
            for(size_t j=r.offset/page_;j<=(r.offset+r.length-1)/page_;j++)pages_[j]|=static_cast<uint8_t>(1u<<i);
        }
        void* v=mmap(nullptr,reservationSize_,PROT_NONE,MAP_PRIVATE|MAP_ANONYMOUS,-1,0);
        if(v==MAP_FAILED)throw std::runtime_error("mmap: "+std::to_string(errno));
        reservation_=static_cast<uint8_t*>(v);
        try{runs([&](size_t first,size_t count){protect(first,count,PROT_READ|PROT_WRITE);});}
        catch(...){munmap(reservation_,reservationSize_);reservation_=nullptr;throw;}
    }
    ~NativeNsoImage(){if(reservation_)munmap(reservation_,reservationSize_);}
    NativeNsoImage(const NativeNsoImage&)=delete;
    NativeNsoImage& operator=(const NativeNsoImage&)=delete;
    size_t pageSize() const{return page_;}
    size_t mappedPages() const{return std::count_if(pages_.begin(),pages_.end(),[](uint8_t v){return v!=0;});}
    size_t sharedPages() const{return std::count_if(pages_.begin(),pages_.end(),[](uint8_t v){return v&&(v&(v-1));});}
    void stage(size_t offset,const uint8_t* source,size_t size){
        if(sealed_||!covered(offset,size)||!source)throw std::runtime_error("Invalid stage range");
        std::memcpy(image()+offset,source,size);
        if(std::memcmp(image()+offset,source,size)!=0)throw std::runtime_error("Native transfer mismatch");
    }
    bool zeroBss() const{
        const size_t start=ranges_[2].offset+ranges_[2].length;
        for(size_t i=0;i<bss_;i++)if(image()[start+i])return false;
        return true;
    }
    void applyRelative(const std::vector<std::array<uint64_t,2>>& entries){
        if(sealed_||entries.size()>262144)throw std::runtime_error("Relative plan budget/state");
        std::unordered_set<size_t> seen;
        uintptr_t base=reinterpret_cast<uintptr_t>(image());
        for(auto e:entries){
            if(e[0]>imageSize_||e[1]>=imageSize_)throw std::runtime_error("Relative range");
            size_t target=static_cast<size_t>(e[0]),addend=static_cast<size_t>(e[1]);
            if((target&7)||!contains(dataRange(),target,8)||!covered(addend,1)||!seen.insert(target).second)
                throw std::runtime_error("Relative target/addend rejected");
            if(e[1]>UINTPTR_MAX-base)throw std::runtime_error("Relative address overflow");
        }
        for(auto e:entries){
            uint64_t value=base+e[1];std::memcpy(image()+e[0],&value,8);
            uint64_t check=0;std::memcpy(&check,image()+e[0],8);
            if(check!=value)throw std::runtime_error("Relative write mismatch");
        }
    }
    uintptr_t checkedAddress(uint64_t offset) const {
        if(offset>=imageSize_||!covered(static_cast<size_t>(offset),1))
            throw std::runtime_error("Symbol outside mapped segment");
        return reinterpret_cast<uintptr_t>(image()+offset);
    }
    void validateWrites(const std::vector<std::array<uint64_t,2>>& writes) const {
        if(sealed_||writes.size()>262144)throw std::runtime_error("Binding state or budget");
        std::unordered_set<size_t> seen;
        for(auto w:writes){
            if(w[0]>imageSize_||(w[0]&7)||!contains(dataRange(),static_cast<size_t>(w[0]),8)||
               !seen.insert(static_cast<size_t>(w[0])).second)
                throw std::runtime_error("Binding target rejected");
        }
    }
    void commitWrites(const std::vector<std::array<uint64_t,2>>& writes){
        validateWrites(writes);
        for(auto w:writes){
            std::memcpy(image()+w[0],&w[1],8);
            uint64_t check=0;std::memcpy(&check,image()+w[0],8);
            if(check!=w[1])throw std::runtime_error("Binding verification failed");
        }
    }
    uint64_t readDataWord(size_t off) const {
        if(!contains(dataRange(),off,8))throw std::runtime_error("Read outside data");
        uint64_t value=0;std::memcpy(&value,image()+off,8);return value;
    }
    void seal(){
        if(sealed_)throw std::runtime_error("Already sealed");
        sealed_=true;
        runs([&](size_t first,size_t count){protect(first,count,PROT_READ);});
    }
};
}
