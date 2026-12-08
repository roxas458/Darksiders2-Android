package org.darksiders2.android;

final class InputMath {
    private InputMath() {}
    static float clamp(float x,float low,float high) {
        return Float.isFinite(x)?Math.max(low,Math.min(high,x)):0f;
    }
    static float[] stick(float x,float y,float deadzone,float sensitivity) {
        if(!Float.isFinite(x)||!Float.isFinite(y)) return new float[]{0,0};
        double length=Math.hypot(x,y);
        float dz=clamp(deadzone,0,0.95f);
        if(length<=dz) return new float[]{0,0};
        float strength=clamp((float)((Math.min(length,1)-dz)/(1-dz))*clamp(sensitivity,0,3),0,1);
        return new float[]{(float)(x/length*strength),(float)(y/length*strength)};
    }
}
