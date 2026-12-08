#pragma once
#include "horizon_abi.h"
#include <vector>
#include <cstdint>
#include <stdexcept>
#include <string>

namespace ds2::horizon {
struct CpuRun {size_t steps=0,svc=0;};
// Bounded interpreter for project-owned test words only.
inline CpuRun executeFixture(const std::vector<uint32_t>& code,KernelFixture& kernel,Thread& thread,size_t limit=256){
    if(code.empty()||code.size()>1024||!limit||limit>4096)throw std::runtime_error("CPU fixture budget");
    auto& regs=thread.regs;regs.pc=0;CpuRun result;
    auto read=[&](uint32_t r){return r==31?uint64_t(0):regs.x[r];};
    auto write=[&](uint32_t r,uint64_t value){if(r!=31)regs.x[r]=value;};
    for(;result.steps<limit;){
        if(regs.pc%4||regs.pc>=code.size()*4)throw std::runtime_error("CPU fetch outside fixture");
        uint32_t w=code[regs.pc/4];++result.steps;
        if(w==0xd65f03c0u)return result; // RET terminates this fixture, not a general return.
        if((w&0xffe0001fu)==0xd4000001u){
            ++result.svc;
            if(kernel.dispatch(static_cast<uint16_t>((w>>5)&0xffff),thread)!=Dispatch::Handled)
                throw std::runtime_error("CPU fixture SVC unsupported");
        }else if((w&0xff800000u)==0xd2800000u||(w&0xff800000u)==0xf2800000u){
            unsigned shift=((w>>21)&3)*16,rd=w&31;
            uint64_t imm=uint64_t((w>>5)&0xffff)<<shift;
            if((w&0xff800000u)==0xf2800000u)imm|=read(rd)&~(uint64_t(0xffff)<<shift);
            write(rd,imm);
        }else if((w&0xffc00000u)==0x91000000u){
            unsigned rn=(w>>5)&31,rd=w&31;
            if(rn==31||rd==31)throw std::runtime_error("SP add not modeled");
            write(rd,read(rn)+((w>>10)&0xfff));
        }else if((w&0xffc00000u)==0xf9000000u||(w&0xffc00000u)==0xf9400000u){
            unsigned rn=(w>>5)&31,rt=w&31;
            if(rn==31)throw std::runtime_error("SP memory not modeled");
            uint64_t off=uint64_t((w>>10)&0xfff)*8,addr=read(rn);
            if(addr>UINT64_MAX-off)throw std::runtime_error("CPU address overflow");
            addr+=off;uint8_t bytes[8]{};
            if((w&0xffc00000u)==0xf9000000u){
                uint64_t v=read(rt);for(unsigned i=0;i<8;i++)bytes[i]=static_cast<uint8_t>(v>>(8*i));
                if(!kernel.memory().write(addr,bytes,8))throw std::runtime_error("CPU store rejected");
            }else{
                if(!kernel.memory().read(addr,bytes,8))throw std::runtime_error("CPU load rejected");
                uint64_t v=0;for(unsigned i=0;i<8;i++)v|=uint64_t(bytes[i])<<(8*i);write(rt,v);
            }
        }else if((w&0xfc000000u)==0x14000000u){
            int64_t imm=w&0x03ffffffu;if(imm&(1LL<<25))imm-=1LL<<26;
            int64_t next=static_cast<int64_t>(regs.pc)+imm*4;
            if(next<0||next%4||static_cast<uint64_t>(next)>=code.size()*4)throw std::runtime_error("CPU branch outside fixture");
            regs.pc=static_cast<uint64_t>(next);continue;
        }else if(w!=0xd503201fu)throw std::runtime_error("CPU instruction unsupported");
        regs.pc+=4;
    }
    throw std::runtime_error("CPU fixture step limit");
}
inline std::string runCpuFixture(){
    KernelFixture kernel;Thread thread(77);
    const std::vector<uint32_t> code={
        0xd2a00401u, // MOVZ X1,#0x20,LSL #16
        0xd4000021u, // SVC #1
        0xd2800542u, // MOVZ X2,#42
        0xf9000022u, // STR X2,[X1]
        0xf9400023u, // LDR X3,[X1]
        0x91000464u, // ADD X4,X3,#1
        0xd2900001u, // MOVZ X1,#0x8000
        0xf2bfffe1u, // MOVK X1,#0xffff,LSL #16
        0xd40004a1u, // SVC #0x25
        0xd65f03c0u};
    auto report=executeFixture(code,kernel,thread);
    if(report.steps!=10||report.svc!=2||thread.regs.x[0]!=0||thread.regs.x[1]!=77||thread.regs.x[3]!=42||thread.regs.x[4]!=43)
        throw std::runtime_error("CPU/kernel fixture mismatch");
    return "Instruction-level fixture: PASS\n10 interpreted AArch64 words; 2 dispatched Horizon SVCs\nHeap store/load: 42; ADD: 43; guest thread ID: 77\nOnly built-in test words; no original game code.";
}
}
