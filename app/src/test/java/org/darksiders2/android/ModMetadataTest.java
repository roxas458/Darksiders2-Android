package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

public class ModMetadataTest {
    private NsoLoader.Image image(){
        byte[] bytes=new byte[512];ByteBuffer b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(4,32);b.putInt(32,0x30444f4d);b.putInt(36,96);
        long[][] tags={{1,1},{5,256},{10,32},{14,8},{8,24},{2,48},{35,8},{0,0}};
        for(int i=0;i<tags.length;i++){b.putLong(128+16*i,tags[i][0]);b.putLong(136+16*i,tags[i][1]);}
        byte[] names={0,'l','i','b','.','s','o',0,'m','a','i','n',0};
        System.arraycopy(names,0,bytes,256,names.length);
        return new NsoLoader.Image(bytes,new NsoLoader.Segment[]{
            new NsoLoader.Segment(".text",0,64,64,false,false),
            new NsoLoader.Segment(".rodata",256,64,64,false,false),
            new NsoLoader.Segment(".data",128,128,128,false,false)},"fixture",0);
    }
    @Test public void metadata()throws Exception{
        ModMetadata.Result r=ModMetadata.parse(image());assertEquals(Arrays.asList("lib.so"),r.needed);assertEquals("main",r.soname);
        assertEquals(24,r.relaBytes);assertEquals(48,r.pltBytes);assertEquals(8,r.relrBytes);
    }
    @Test public void invalidStringTable(){
        NsoLoader.Image m=image();ByteBuffer.wrap(m.bytes).order(ByteOrder.LITTLE_ENDIAN).putLong(152,500);
        assertTrue(ModMetadata.inspect(m).state.startsWith("unavailable"));
    }
    @Test public void missingMod0()throws Exception{
        assertTrue(ModMetadata.inspect(NsoLoader.load(NsoFixture.create(),10000)).state.startsWith("unavailable"));
    }
    @Test public void suiteDoesNotUnlockGame(){
        RuntimeReport r=new RuntimeReport();for(int i=0;i<5;i++)r.record("fixture",true,"ok");
        assertTrue(r.fixturesPassed());assertTrue(r.summary().contains("Original game launch: BLOCKED"));
    }
}
