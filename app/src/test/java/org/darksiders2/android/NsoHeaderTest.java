package org.darksiders2.android;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;
import static org.junit.Assert.*;
public class NsoHeaderTest {
    private byte[] fixture() {
        byte[] h=new byte[256];
        h[0]='N'; h[1]='S'; h[2]='O'; h[3]='0';
        ByteBuffer b=ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<3;i++) {
            b.putInt(16+i*16,256+i*64);
            b.putInt(20+i*16,i*4096);
            b.putInt(24+i*16,64);
        }
        b.putInt(60,32);
        return h;
    }
    @Test public void plausibleHeader() {
        NsoHeader.Result r=NsoHeader.inspect(fixture(),448);
        assertEquals("header bounds plausible",r.status);
        assertEquals(8288,r.imageBytes);
    }
    @Test public void shortHeader() { assertEquals("invalid header",NsoHeader.inspect(new byte[8],8).status); }
    @Test public void truncatedFile() { assertEquals("invalid segment bounds",NsoHeader.inspect(fixture(),300).status); }
    @Test public void unknownSize() { assertEquals("header plausible; file size unknown",NsoHeader.inspect(fixture(),-1).status); }
    @Test public void overlappingMemory() {
        byte[] h=fixture(); ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).putInt(36,32);
        assertEquals("overlapping segments",NsoHeader.inspect(h,448).status);
    }
    @Test public void unsupportedFlags() {
        byte[] h=fixture(); ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).putInt(12,128);
        assertEquals("unsupported header flags/version",NsoHeader.inspect(h,448).status);
    }
}
