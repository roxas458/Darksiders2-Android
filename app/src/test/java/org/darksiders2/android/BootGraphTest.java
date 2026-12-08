package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
public class BootGraphTest {
    private BootGraph.Module m(String file,String soname,String... deps){return new BootGraph.Module(file,soname,Arrays.asList(deps),true);}
    @Test public void order(){BootGraph.Result r=BootGraph.analyze(Arrays.asList(m("main","","lib.so"),m("sdk","lib.so")));assertTrue(r.complete());assertEquals(Arrays.asList("sdk","main"),r.order);assertEquals(1,r.resolvedEdges);}
    @Test public void missing(){BootGraph.Result r=BootGraph.analyze(Arrays.asList(m("main","","missing")));assertFalse(r.complete());assertTrue(r.order.isEmpty());}
    @Test public void ambiguous(){assertFalse(BootGraph.analyze(Arrays.asList(m("a","lib"),m("b","lib"),m("main","","lib"))).complete());}
    @Test public void cycle(){assertFalse(BootGraph.analyze(Arrays.asList(m("a","","b"),m("b","","a"))).complete());}
    @Test public void absentMetadata(){assertFalse(BootGraph.analyze(Arrays.asList(new BootGraph.Module("main","",Collections.emptyList(),false))).complete());}
    @Test public void empty(){assertFalse(BootGraph.analyze(Collections.emptyList()).complete());}
}
