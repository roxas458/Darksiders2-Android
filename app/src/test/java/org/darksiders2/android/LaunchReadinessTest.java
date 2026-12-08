package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
public class LaunchReadinessTest {
    @Test public void allFixturesNotGameReady(){
        LaunchReadiness r=new LaunchReadiness();
        assertFalse(r.fixturesPassed());
        for(int i=0;i<LaunchReadiness.FIXTURES.length;i++)r.record(i,new String[]{"PASS","fixture"});
        assertTrue(r.fixturesPassed());assertTrue(r.summary().contains("Original menu: NOT REACHED"));
        assertTrue(r.summary().contains("Original game execution: BLOCKED"));
    }
    @Test public void malformedAndSkipped(){
        LaunchReadiness r=new LaunchReadiness();r.record(0,null);r.unavailable("missing");
        assertFalse(r.fixturesPassed());assertTrue(r.summary().contains("FAIL"));assertTrue(r.summary().contains("SKIPPED"));
    }
}
