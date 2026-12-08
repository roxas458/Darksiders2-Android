package org.darksiders2.android;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

final class NsoLoader {
    static final int MAX_FILE=64*1024*1024;
    static final int MAX_IMAGE=96*1024*1024;
    static final class Segment {
        final String name;
        final int offset,size,stored;
        final boolean compressed,hashChecked;
        Segment(String name,int offset,int size,int stored,boolean compressed,boolean hashChecked){
            this.name=name;this.offset=offset;this.size=size;this.stored=stored;this.compressed=compressed;this.hashChecked=hashChecked;
        }
    }
    static final class Image {
        final byte[] bytes;
        final Segment[] segments;
        final String buildId;
        final int bssBytes;
        Image(byte[] bytes,Segment[] segments,String id,int bss){this.bytes=bytes;this.segments=segments;this.buildId=id;this.bssBytes=bss;}
        String summary(){
            StringBuilder s=new StringBuilder("NSO staged as non-executable data\nBuild ID: ").append(buildId)
                .append("\nImage bytes: ").append(bytes.length).append("\nBSS bytes: ").append(bssBytes);
            for(Segment seg:segments)s.append("\n").append(seg.name).append(": ").append(seg.size).append(" bytes @ 0x")
                .append(Integer.toHexString(seg.offset)).append(seg.compressed?" | LZ4":" | raw")
                .append(seg.hashChecked?" | SHA-256 verified":" | hash not required");
            return s.append("\nRelocations/imports: not resolved\nExecution: disabled").toString();
        }
    }
    private static long u32(ByteBuffer b,int off){return Integer.toUnsignedLong(b.getInt(off));}
    static Image load(byte[] file,int imageBudget) throws IOException {
        if(file.length>MAX_FILE)throw new IOException("Module exceeds file budget");
        NsoHeader.Result header=NsoHeader.inspect(file,file.length);
        if(!"header bounds plausible".equals(header.status))throw new IOException(header.status);
        if(header.imageBytes<=0 || header.imageBytes>Math.min(MAX_IMAGE,imageBudget))throw new IOException("Module exceeds image budget");
        ByteBuffer b=ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        int[] source=new int[3],memory=new int[3],size=new int[3],stored=new int[3];
        String[] names={".text",".rodata",".data"};
        for(int i=0;i<3;i++){
            int pos=16+i*16;
            long src=u32(b,pos),dst=u32(b,pos+4),len=u32(b,pos+8);
            boolean compressed=(header.flags&(1L<<i))!=0;
            long packed=compressed?u32(b,96+4*i):len;
            if(src>file.length || packed>file.length-src || dst>header.imageBytes || len>header.imageBytes-dst)
                throw new IOException("Segment bounds: "+names[i]);
            if(len==0 && packed!=0)throw new IOException("Nonempty encoding of empty segment");
            source[i]=(int)src;memory[i]=(int)dst;size[i]=(int)len;stored[i]=(int)packed;
        }
        int bss=(int)u32(b,60);
        byte[] image=new byte[(int)header.imageBytes];
        Segment[] result=new Segment[3];
        try {
            MessageDigest sha=MessageDigest.getInstance("SHA-256");
            for(int i=0;i<3;i++){
                if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("Cancelled");
                boolean compressed=(header.flags&(1L<<i))!=0;
                boolean check=(header.flags&(1L<<(i+3)))!=0;
                if(size[i]>0) {
                    if(compressed)Lz4Block.decode(file,source[i],stored[i],image,memory[i],size[i]);
                    else System.arraycopy(file,source[i],image,memory[i],size[i]);
                }
                if(check) {
                    sha.update(image,memory[i],size[i]);
                    if(!MessageDigest.isEqual(sha.digest(),Arrays.copyOfRange(file,160+32*i,192+32*i)))
                        throw new IOException("SHA-256 mismatch: "+names[i]);
                }
                result[i]=new Segment(names[i],memory[i],size[i],stored[i],compressed,check);
            }
        } catch(NoSuchAlgorithmException e){throw new IOException("SHA-256 unavailable",e);}
        return new Image(image,result,header.buildId,bss);
    }
}
