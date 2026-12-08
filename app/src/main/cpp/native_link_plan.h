#pragma once
#include "native_nso_image.h"
#include <memory>
#include <limits>

namespace ds2 {
using BindingRow=std::vector<std::array<int64_t,4>>;
inline size_t linkDataImages(const std::vector<std::unique_ptr<NativeNsoImage>>& images,
                            const std::vector<BindingRow>& rows){
    if(images.empty()||images.size()!=rows.size()||images.size()>32)
        throw std::runtime_error("Invalid module set");
    std::vector<std::vector<std::array<uint64_t,2>>> writes(images.size());
    size_t total=0;
    for(size_t i=0;i<images.size();i++){
        if(rows[i].size()>262144-total)throw std::runtime_error("Aggregate binding budget");
        total+=rows[i].size();
        for(auto r:rows[i]){
            if(r[0]<0||r[2]<0||r[1]<-1||r[1]>=static_cast<int64_t>(images.size()))
                throw std::runtime_error("Invalid binding record");
            uint64_t value=0;
            if(r[1]==-1){
                if(r[2]||r[3])throw std::runtime_error("Invalid weak zero binding");
            }else{
                auto& provider=*images[static_cast<size_t>(r[1])];
                provider.checkedAddress(static_cast<uint64_t>(r[2]));
                int64_t offset;
                if(__builtin_add_overflow(r[2],r[3],&offset)||offset<0)
                    throw std::runtime_error("Binding addend overflow");
                value=provider.checkedAddress(static_cast<uint64_t>(offset));
            }
            writes[i].push_back({static_cast<uint64_t>(r[0]),value});
        }
        images[i]->validateWrites(writes[i]);
    }
    for(size_t i=0;i<images.size();i++)images[i]->commitWrites(writes[i]);
    for(auto& image:images)image->seal();
    return total;
}
}
