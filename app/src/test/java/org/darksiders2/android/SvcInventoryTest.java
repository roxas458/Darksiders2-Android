package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.io.IOException;

public class SvcInventoryTest {
    private NsoLoader.Image image(int offset,int size){
        byte[] bytes=new byte[32];ByteBuffer b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0,0xd4000001|(0x1e<<5));b.putInt(4,0xd4000001|(0x25<<5));
        b.putInt(8,0xd4000001|(0x21<<5));b.putInt(12,0xd4000001|(0xffff<<5));
        b.putInt(16,0xd4000002|(0x1e<<5));b.putInt(20,0xd65f03c0);
        b.putInt(24,0xd4000001|(0x16<<5));
        return new NsoLoader.Image(bytes,new NsoLoader.Segment[]{
            new NsoLoader.Segment(".text",offset,size,size,false,false),
            new NsoLoader.Segment(".rodata",24,4,4,false,false),
            new NsoLoader.Segment(".data",28,4,4,false,false)},"fixture",0);
    }
    @Test public void scanTextOnly()throws Exception{
        SvcInventory.Result r=SvcInventory.scan(image(0,24));
        assertEquals(6,r.scanned);assertEquals(2,r.known);assertEquals(1,r.ipc);assertEquals(1,r.unknown);
        assertFalse(r.counts.containsKey(0x16));assertEquals(Integer.valueOf(1),r.counts.get(0xffff));
    }
    @Test(expected=IOException.class) public void unaligned()throws Exception{SvcInventory.scan(image(1,20));}
    @Test(expected=IOException.class) public void overflow()throws Exception{SvcInventory.scan(image(0,33));}
}
