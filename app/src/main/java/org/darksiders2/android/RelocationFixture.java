package org.darksiders2.android;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class RelocationFixture {
    // Diagnostic simulated addresses, never executable pointers.
    static byte[] apply(byte[] data,long base,List<ElfLinkAnalysis.Reloc> records,long[] resolved)throws IOException{
        byte[] copy=data.clone();ByteBuffer b=ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN);
        Set<Long> targets=new HashSet<>();
        for(ElfLinkAnalysis.Reloc r:records){
            if(r.type==0)continue;
            ElfLinkAnalysis.require(r.target>=0&&r.target<=copy.length-8&&(r.target&7)==0&&targets.add(r.target),"Invalid fixture target");
            long value;
            try{
                if(r.type==1027){
                    ElfLinkAnalysis.require(r.symbol==0&&r.addend>=0&&r.addend<copy.length,"Invalid relative fixture");
                    value=Math.addExact(base,r.addend);
                }else if(r.type==257||r.type==1025||r.type==1026){
                    ElfLinkAnalysis.require(r.symbol>0&&r.symbol<resolved.length&&resolved[r.symbol]!=0,"Unresolved fixture symbol");
                    value=Math.addExact(resolved[r.symbol],r.addend);
                }else throw new IOException("Unsupported fixture relocation");
            }catch(ArithmeticException e){throw new IOException("Fixture relocation overflow",e);}
            b.putLong((int)r.target,value);
        }
        return copy;
    }
    static String selfTest()throws IOException{
        byte[] original=new byte[64];long base=0x100000;
        byte[] patched=apply(original,base,java.util.Arrays.asList(
            new ElfLinkAnalysis.Reloc(0,32,0,1027),
            new ElfLinkAnalysis.Reloc(8,4,1,257),
            new ElfLinkAnalysis.Reloc(16,0,1,1025),
            new ElfLinkAnalysis.Reloc(24,0,1,1026)),new long[]{0,0x200000});
        ByteBuffer b=ByteBuffer.wrap(patched).order(ByteOrder.LITTLE_ENDIAN);
        ElfLinkAnalysis.require(b.getLong(0)==0x100020&&b.getLong(8)==0x200004&&b.getLong(16)==0x200000&&b.getLong(24)==0x200000,"Fixture result mismatch");
        ElfLinkAnalysis.require(ByteBuffer.wrap(original).getLong()==0,"Original fixture mutated");
        return "Synthetic relocation test: PASS\nRELATIVE / ABS64 / GLOB_DAT / JUMP_SLOT\n4 simulated 64-bit writes verified\nNo guest addresses or code execution.";
    }
}
