package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
public class ConfigValuesTest {
    @Test public void defaults(){assertEquals(60,ConfigValues.fps(-1));assertEquals(100,ConfigValues.scale(42));}
    @Test public void ranges(){assertEquals(100,ConfigValues.volume(120));assertEquals(0,ConfigValues.volume(-1));assertEquals(1f,ConfigValues.sensitivity(Float.NaN),0);assertEquals(.25f,ConfigValues.opacity(0),0);}
    @Test public void sizes(){assertEquals(960,ConfigValues.scaledDimension(1920,50));assertEquals(810,ConfigValues.scaledDimension(1080,75));assertEquals(1,ConfigValues.scaledDimension(1,50));}
    @Test public void intervals(){assertEquals(0L,ConfigValues.frameInterval(0));assertEquals(33333333L,ConfigValues.frameInterval(30));assertEquals(16666666L,ConfigValues.frameInterval(60));}
}
