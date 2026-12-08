package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.IOException;
import java.util.*;

public class NativeLinkPlanTest {
    @Test public void fixture()throws Exception{
        NativeLinkPlan.Result p=NativeLinkPlan.build(NativeLinkBridge.fixture());
        assertEquals(1,p.relative);assertEquals(4,p.bindings);assertEquals(1,p.weakZero);
        assertArrayEquals(new long[]{8192,0,4096,0,8200,1,0,4,8208,1,0,0,8216,1,0,0,8224,-1,0,0},p.rows[0]);
    }
    @Test(expected=IOException.class) public void missingStrong()throws Exception{
        NativeLinkPlan.build(NativeLinkBridge.fixture().subList(0,1));
    }
    @Test(expected=IOException.class) public void duplicate()throws Exception{
        List<NativeLinkPlan.Unit> u=NativeLinkBridge.fixture();u.add(u.get(1));NativeLinkPlan.build(u);
    }
    @Test(expected=IOException.class) public void unsupported()throws Exception{
        List<NativeLinkPlan.Unit> u=NativeLinkBridge.fixture();u.get(1).meta.otherRelocations=true;NativeLinkPlan.build(u);
    }
}
