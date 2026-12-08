package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import java.io.IOException;
import java.nio.*;

public class InitializationPlanTest {
    private List<NativeLinkPlan.Unit> units(){return NativeLinkBridge.fixture();}
    private BootGraph.Result order(){
        BootGraph.Result r=new BootGraph.Result();r.order.add("sdk_fixture");r.order.add("main_fixture");return r;
    }
    @Test public void dependencyAndArray()throws Exception{
        List<NativeLinkPlan.Unit> u=units();
        u.get(1).meta.initAddress=4;
        u.get(0).meta.initAddress=4;
        u.get(0).meta.initArrayAddress=8200;u.get(0).meta.initArraySize=32;
        InitializationPlan.Result r=InitializationPlan.build(u,NativeLinkPlan.build(u),order());
        assertEquals(5,r.calls.size());assertEquals(1,r.emptySlots);
        assertEquals("sdk_fixture",r.calls.get(0).owner);
        assertEquals("DT_INIT_ARRAY",r.calls.get(2).kind);
        assertEquals("sdk_fixture",r.calls.get(2).target);assertEquals(4,r.calls.get(2).offset);
    }
    @Test(expected=IOException.class) public void dataNotCode()throws Exception{
        List<NativeLinkPlan.Unit> u=units();u.get(0).meta.initAddress=8192;
        InitializationPlan.build(u,NativeLinkPlan.build(u),order());
    }
    @Test(expected=IOException.class) public void preinitRejected()throws Exception{
        List<NativeLinkPlan.Unit> u=units();u.get(0).meta.preinitPresent=true;
        InitializationPlan.build(u,NativeLinkPlan.build(u),order());
    }
    @Test(expected=IOException.class) public void rawPointerRejected()throws Exception{
        List<NativeLinkPlan.Unit> u=units();u.get(0).meta.initArrayAddress=8232;u.get(0).meta.initArraySize=8;
        ByteBuffer.wrap(u.get(0).image.bytes).order(ByteOrder.LITTLE_ENDIAN).putLong(8232,4);
        InitializationPlan.build(u,NativeLinkPlan.build(u),order());
    }
    @Test(expected=IOException.class) public void incompleteGraph()throws Exception{
        List<NativeLinkPlan.Unit> u=units();BootGraph.Result r=order();r.issues.add("missing");
        InitializationPlan.build(u,NativeLinkPlan.build(u),r);
    }
}
