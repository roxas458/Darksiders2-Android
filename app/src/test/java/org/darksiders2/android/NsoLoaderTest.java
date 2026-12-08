package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
public class NsoLoaderTest {
    @Test public void loadsCompressedAndRaw() throws Exception{
        NsoLoader.Image m=NsoLoader.load(NsoFixture.create(),10000);
        assertEquals(8226,m.bytes.length);
        assertEquals(16,m.bytes[15]);assertEquals(42,m.bytes[4096]);assertEquals(7,m.bytes[8192]);
        assertEquals(0,m.bytes[8225]);assertTrue(m.segments[0].compressed);
        for(NsoLoader.Segment s:m.segments)assertTrue(s.hashChecked);
    }
    @Test(expected=IOException.class) public void rejectsHashMismatch() throws Exception{
        byte[] f=NsoFixture.create();f[258]^=1;NsoLoader.load(f,10000);
    }
    @Test(expected=IOException.class) public void rejectsBudget() throws Exception{NsoLoader.load(NsoFixture.create(),100);}
    @Test(expected=IOException.class) public void rejectsTruncated() throws Exception{NsoLoader.load(java.util.Arrays.copyOf(NsoFixture.create(),276),10000);}
    @Test(expected=IOException.class) public void rejectsOverlap() throws Exception{
        byte[] f=NsoFixture.create();ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).putInt(36,1);NsoLoader.load(f,10000);
    }
    @Test public void lz4OverlappingMatch() throws Exception{
        byte[] in={0x13,'a',1,0,0x50,'b','c','d','e','f'};
        byte[] out=new byte[13];Lz4Block.decode(in,0,in.length,out,0,out.length);
        assertEquals("aaaaaaaabcdef",new String(out,java.nio.charset.StandardCharsets.US_ASCII));
    }
    @Test(expected=IOException.class) public void rejectsZeroOffset() throws Exception{
        byte[] in={0x10,'a',0,0,0};Lz4Block.decode(in,0,in.length,new byte[5],0,5);
    }
    @Test(expected=IOException.class) public void rejectsOutputOverflow() throws Exception{
        byte[] in={0x20,1,2};Lz4Block.decode(in,0,in.length,new byte[1],0,1);
    }
}
