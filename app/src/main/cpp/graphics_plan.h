#pragma once
#include <cstdint>
#include <stdexcept>
#include <vector>

namespace ds2::gfx {
// Internal fixture commands, not NVN command packets.
enum class Format { RGBA8 };
enum class Op { UploadTexture, ClearTarget, CopyTextureToTarget, ReadTarget };
struct Command { Op op; };
struct Plan {
    uint32_t width,height;
    Format format;
    std::vector<Command> commands;
};
inline uint64_t imageBytes(uint32_t w,uint32_t h,Format format) {
    if(!w||!h||w>4096||h>4096||format!=Format::RGBA8)
        throw std::runtime_error("Unsupported image description");
    return static_cast<uint64_t>(w)*h*4;
}
inline void validate(const Plan& p) {
    if(imageBytes(p.width,p.height,p.format)>16*1024*1024)
        throw std::runtime_error("Image budget exceeded");
    if(p.commands.empty()||p.commands.size()>32)
        throw std::runtime_error("Command count invalid");
    bool uploaded=false,initialized=false,read=false;
    for(const auto& c:p.commands) {
        if(read)throw std::runtime_error("Commands after readback");
        switch(c.op) {
            case Op::UploadTexture:
                if(uploaded)throw std::runtime_error("Repeated upload");
                uploaded=true;break;
            case Op::ClearTarget:
                if(initialized)throw std::runtime_error("Repeated target initialization");
                initialized=true;break;
            case Op::CopyTextureToTarget:
                if(!uploaded||!initialized)throw std::runtime_error("Resource not initialized");
                break;
            case Op::ReadTarget:
                if(!initialized)throw std::runtime_error("Target not initialized");
                read=true;break;
            default:throw std::runtime_error("Unsupported command");
        }
    }
    if(!read)throw std::runtime_error("Missing readback");
}
inline Plan fixturePlan(){
    return {4,4,Format::RGBA8,{{Op::UploadTexture},{Op::ClearTarget},{Op::CopyTextureToTarget},{Op::ReadTarget}}};
}
}
