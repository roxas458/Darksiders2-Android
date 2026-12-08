package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import java.io.IOException;
import java.nio.*;

public class AdvancedRelocationTest {
    @Test public void bitmap()throws Exception{
        assertEquals(Arrays.asList(0L,8L,24L,512L),RelrTable.decode(new long[]{0,11,512},p->p<1024));
        assertEquals(Arrays.asList(0L,504L),RelrTable.decode(new long[]{0,Long.MIN_VALUE|1},p->p<1024));
    }
    @Test(expected=IOException.class) public void bitmapFirst()throws Exception{RelrTable.decode(new long[]{3},p->true);}
    @Test(expected=IOException.class) public void backwards()throws Exception{RelrTable.decode(new long[]{16,8},p->true);}
    @Test(expected=IOException.class) public void outOfRange()throws Exception{RelrTable.decode(new long[]{0,3},p->p==0);}
    @Test public void layout()throws Exception{
        ModuleLayout l=new ModuleLayout();ModuleLayout.Region a=l.reserve("a",1),b=l.reserve("b",65537);
        assertEquals(ModuleLayout.PAGE*2,b.base-a.base);assertEquals(131072,b.span);
    }
    @Test(expected=IOException.class) public void duplicate()throws Exception{ModuleLayout l=new ModuleLayout();l.reserve("a",64);l.reserve("a",64);}
    @Test public void integrated()throws Exception{assertTrue(CrossModuleFixture.selfTest().contains("PASS"));}
    @Test(expected=IOException.class) public void overlap()throws Exception{
        ModuleLayout.Region r=new ModuleLayout().reserve("a",64);
        CrossModuleFixture.apply(new byte[64],r,new long[]{0},Arrays.asList(new ElfLinkAnalysis.Reloc(0,8,0,1027)),new long[]{0},new boolean[]{false});
    }
    @Test public void unchangedAfterFailure()throws Exception{
        byte[] original=new byte[64];ModuleLayout.Region r=new ModuleLayout().reserve("a",64);
        try{CrossModuleFixture.apply(original,r,new long[]{0},Arrays.asList(new ElfLinkAnalysis.Reloc(8,0,1,1026)),new long[]{0,0},new boolean[]{false,false});fail();}
        catch(IOException expected){assertArrayEquals(new byte[64],original);}
    }
    @Test(expected=IOException.class) public void ambiguous()throws Exception{
        ModuleLayout l=new ModuleLayout();Map<String,List<CrossModuleFixture.Export>> e=new HashMap<>();
        e.put("api",Arrays.asList(new CrossModuleFixture.Export(l.reserve("a",64),0,false),new CrossModuleFixture.Export(l.reserve("b",64),0,false)));
        CrossModuleFixture.resolve("api",false,e);
    }
}
