package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import java.nio.*;
import java.io.IOException;

public class ElfLinkAnalysisTest {
    private NsoLoader.Image image(){
        byte[] data=new byte[4096];ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(4,32);b.putInt(32,0x30444f4d);b.putInt(36,992);
        long[][] tags={{4,512},{5,640},{10,32},{6,704},{11,24},{7,832},{8,48},{9,24},{0,0}};
        for(int i=0;i<tags.length;i++){b.putLong(1024+16*i,tags[i][0]);b.putLong(1032+16*i,tags[i][1]);}
        b.putInt(512,1);b.putInt(516,3);b.putInt(520,1);
        byte[] names={0,'f','o','o',0,'b','a','r',0};System.arraycopy(names,0,data,640,names.length);
        b.putInt(728,1);b.put(732,(byte)0x12);
        b.putInt(752,5);b.put(756,(byte)0x12);b.putShort(758,(short)1);b.putLong(760,16);
        b.putLong(832,2048);b.putLong(840,1027);b.putLong(848,16);
        b.putLong(856,2056);b.putLong(864,(1L<<32)|1026);
        return new NsoLoader.Image(data,new NsoLoader.Segment[]{
            new NsoLoader.Segment(".text",0,64,64,false,false),
            new NsoLoader.Segment(".rodata",512,512,512,false,false),
            new NsoLoader.Segment(".data",1024,3072,3072,false,false),
        },"fixture",0);
    }
    private NsoLoader.Image valid(){
        NsoLoader.Image m=image();
        return m;
    }
    @Test public void parseSymbolsAndRelocs()throws Exception{
        ElfLinkAnalysis.Module m=ElfLinkAnalysis.parse("main",valid());
        assertEquals(3,m.symbols.size());assertEquals("foo",m.symbols.get(1).name);assertTrue(m.symbols.get(1).imported());assertTrue(m.symbols.get(2).exported());
        assertEquals(2,m.relocs.size());assertEquals(0,m.invalid);assertEquals(0,m.unsupported);
    }
    @Test public void rejectsBadHash()throws Exception{
        NsoLoader.Image m=valid();ByteBuffer.wrap(m.bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(516,999999);
        assertTrue(ElfLinkAnalysis.inspect("main",m).contains("unavailable"));
    }
    @Test public void invalidTarget()throws Exception{
        NsoLoader.Image m=valid();ByteBuffer.wrap(m.bytes).order(ByteOrder.LITTLE_ENDIAN).putLong(832,0);
        assertEquals(1,ElfLinkAnalysis.parse("main",m).invalid);
    }
    @Test public void fixture()throws Exception{assertTrue(RelocationFixture.selfTest().contains("PASS"));}
    @Test(expected=IOException.class) public void unresolved()throws Exception{
        RelocationFixture.apply(new byte[16],0x1000,Arrays.asList(new ElfLinkAnalysis.Reloc(0,0,1,1026)),new long[]{0,0});
    }
    @Test public void candidates()throws Exception{
        ElfLinkAnalysis.Module a=ElfLinkAnalysis.parse("main",valid());
        ElfLinkAnalysis.Symbol foo=new ElfLinkAnalysis.Symbol("foo",1,2,0,1,0,1);
        ElfLinkAnalysis.Module b=new ElfLinkAnalysis.Module("sdk",Arrays.asList(foo),Collections.emptyList(),new TreeMap<>(),0,0,false,false,false);
        assertEquals(1,LinkCandidates.analyze(Arrays.asList(a,b)).unique);
        assertEquals(1,LinkCandidates.analyze(Arrays.asList(a)).missingStrong);
        assertEquals(1,LinkCandidates.analyze(Arrays.asList(a,b,b)).ambiguous);
    }
}
