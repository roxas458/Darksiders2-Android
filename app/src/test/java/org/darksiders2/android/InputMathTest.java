package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
public class InputMathTest {
    @Test public void deadzone(){assertArrayEquals(new float[]{0,0},InputMath.stick(.05f,.05f,.12f,1),.0001f);}
    @Test public void radialLimit(){float[] v=InputMath.stick(1,1,0,1);assertEquals(1,Math.hypot(v[0],v[1]),.0001);}
    @Test public void sensitivity(){assertEquals(.5f,InputMath.stick(.25f,0,0,2)[0],.0001f);}
    @Test public void finiteOnly(){assertArrayEquals(new float[]{0,0},InputMath.stick(Float.NaN,1,0,1),.0001f);}
}
