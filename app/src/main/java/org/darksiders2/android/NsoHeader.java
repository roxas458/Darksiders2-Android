package org.darksiders2.android;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Read-only structural inspection. No decompression, relocation or execution. */
final class NsoHeader {
    static final int HEADER_SIZE = 256;
    static final class Result {
        final String status;
        final long version, flags, imageBytes;
        final String buildId;
        Result(String status,long version,long flags,long imageBytes,String buildId) {
            this.status=status; this.version=version; this.flags=flags;
            this.imageBytes=imageBytes; this.buildId=buildId;
        }
    }
    private static long u32(ByteBuffer b,int off) {
        return Integer.toUnsignedLong(b.getInt(off));
    }
    static Result inspect(byte[] header,long fileSize) {
        if(header.length<HEADER_SIZE || header[0]!='N'||header[1]!='S'||header[2]!='O'||header[3]!='0')
            return new Result("invalid header",0,0,0,"");
        ByteBuffer b=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        long version=u32(b,4), flags=u32(b,12), end=0;
        StringBuilder id=new StringBuilder(64);
        final char[] hex="0123456789abcdef".toCharArray();
        for(int i=64;i<96;i++) { int v=header[i]&255; id.append(hex[v>>>4]).append(hex[v&15]); }
        if(version!=0 || (flags & ~63L)!=0)
            return new Result("unsupported header flags/version",version,flags,0,id.toString());
        long[] fs=new long[3], fe=new long[3], ms=new long[3], me=new long[3];
        for(int i=0;i<3;i++) {
            int p=16+i*16;
            long file=u32(b,p), mem=u32(b,p+4), size=u32(b,p+8);
            long stored=(flags & (1L<<i))!=0 ? u32(b,96+4*i) : size;
            long bss=i==2?u32(b,60):0;
            fs[i]=file; fe[i]=file+stored; ms[i]=mem; me[i]=mem+size+bss;
            if((i==0 && size==0) || (size>0 && (stored==0 || file<HEADER_SIZE))
                || (fileSize>=0 && stored>0 && fe[i]>fileSize)
                || me[i]>0x100000000L)
                return new Result("invalid segment bounds",version,flags,0,id.toString());
            end=Math.max(end,me[i]);
            for(int j=0;j<i;j++) {
                if(overlap(fs[i],fe[i],fs[j],fe[j]) || overlap(ms[i],me[i],ms[j],me[j]))
                    return new Result("overlapping segments",version,flags,0,id.toString());
            }
        }
        return new Result(fileSize<0?"header plausible; file size unknown":"header bounds plausible",version,flags,end,id.toString());
    }
    private static boolean overlap(long a,long b,long c,long d) {
        return a<b && c<d && a<d && c<b;
    }
}
