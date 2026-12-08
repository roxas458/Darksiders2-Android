package org.darksiders2.android;

import android.content.Context;
import android.content.SharedPreferences;

final class AppSettings {
    private final SharedPreferences general,input;
    AppSettings(Context context) {
        general=context.getSharedPreferences("app_settings",Context.MODE_PRIVATE);
        input=context.getSharedPreferences("input_settings",Context.MODE_PRIVATE);
    }
    private static int integer(SharedPreferences p,String k,int fallback) {
        try{return p.getInt(k,fallback);}catch(ClassCastException e){return fallback;}
    }
    private static float decimal(SharedPreferences p,String k,float fallback) {
        try{return p.getFloat(k,fallback);}catch(ClassCastException e){return fallback;}
    }
    int fps(){return ConfigValues.fps(integer(general,"fps",60));}
    int scale(){return ConfigValues.scale(integer(general,"scale",100));}
    int volume(){return ConfigValues.volume(integer(general,"volume",25));}
    float sensitivity(){return ConfigValues.sensitivity(decimal(input,"sensitivity",1));}
    float opacity(){return ConfigValues.opacity(decimal(input,"opacity",.75f));}
    void fps(int v){general.edit().putInt("fps",ConfigValues.fps(v)).apply();}
    void scale(int v){general.edit().putInt("scale",ConfigValues.scale(v)).apply();}
    void volume(int v){general.edit().putInt("volume",ConfigValues.volume(v)).apply();}
    void sensitivity(float v){input.edit().putFloat("sensitivity",ConfigValues.sensitivity(v)).apply();}
    void opacity(float v){input.edit().putFloat("opacity",ConfigValues.opacity(v)).apply();}
    void reset(){general.edit().remove("fps").remove("scale").remove("volume").apply();input.edit().remove("sensitivity").remove("opacity").apply();}
    String summary(){return "Frame cap: "+(fps()==0?"Display sync":fps()+" FPS")+
        " | Surface: "+scale()+"% | Volume: "+volume()+"%\nLook: "+Math.round(sensitivity()*100)+"% | Opacity: "+Math.round(opacity()*100)+"%";}
}
