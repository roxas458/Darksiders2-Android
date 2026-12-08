package org.darksiders2.android;

final class ConfigValues {
    private ConfigValues(){}
    static int fps(int value) { return value==30 || value==60 || value==0 ? value : 60; }
    static int scale(int value) { return value==50 || value==75 || value==100 ? value : 100; }
    static int volume(int value) { return Math.max(0,Math.min(100,value)); }
    static float sensitivity(float value) { return Float.isFinite(value)?Math.max(.5f,Math.min(2f,value)):1f; }
    static float opacity(float value) { return Float.isFinite(value)?Math.max(.25f,Math.min(1f,value)):.75f; }
    static int scaledDimension(int pixels,int percent) {
        return (int)Math.max(1,Math.min(Integer.MAX_VALUE,((long)Math.max(1,pixels)*scale(percent)+50)/100));
    }
    static long frameInterval(int fps) { int value=fps(fps); return value==0?0:1_000_000_000L/value; }
}
