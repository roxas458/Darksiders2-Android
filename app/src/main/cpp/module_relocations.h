#pragma once
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <limits>
#include <stdexcept>
#include <string_view>

namespace ds2 {
enum class RelocationKind { Relative64, HostImport64 };
struct Relocation {
    size_t target;
    RelocationKind kind;
    size_t addend;
    std::string_view symbol;
};
using Resolve = uintptr_t(*)(std::string_view);

inline void applyRelocation(uint8_t* image,size_t imageSize,size_t writableStart,
                            const Relocation& r,Resolve resolve) {
    if(!image || writableStart>imageSize || r.target<writableStart ||
       r.target>imageSize || imageSize-r.target<sizeof(uint64_t) ||
       r.target%alignof(uint64_t)!=0)
        throw std::runtime_error("Invalid relocation target");
    uintptr_t value=0;
    switch(r.kind) {
        case RelocationKind::Relative64: {
            uintptr_t base=reinterpret_cast<uintptr_t>(image);
            if(r.addend>=imageSize || r.addend>std::numeric_limits<uintptr_t>::max()-base)
                throw std::runtime_error("Invalid relative addend");
            value=base+r.addend;
            break;
        }
        case RelocationKind::HostImport64:
            if(r.addend!=0 || !resolve || !(value=resolve(r.symbol)))
                throw std::runtime_error("Unresolved fixture import");
            break;
        default: throw std::runtime_error("Unsupported relocation");
    }
    uint64_t word=static_cast<uint64_t>(value);
    std::memcpy(image+r.target,&word,sizeof(word));
}
}
