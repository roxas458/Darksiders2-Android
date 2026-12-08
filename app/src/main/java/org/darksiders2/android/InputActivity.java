package org.darksiders2.android;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class InputActivity extends Activity implements InputManager.InputDeviceListener {
    private static native long publishInput(float mx,float my,float lx,float ly,int buttons);
    private static native float[] readInput();
    private static native void resetInput();
    private static final String[] LABELS={"A","B","X","Y","LB","RB","LT","RT","UP","DOWN","LEFT","RIGHT"};
    private final Map<Integer,Pad> pads=new HashMap<>();
    private boolean ready,active;
    private float sensitivity=1,opacity=.75f;
    private TextView status;
    private TouchView touch;
    private SharedPreferences prefs;
    private InputManager inputManager;
    private static class Pad {
        float mx,my,lx,ly;
        int keys,axes;
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=getSharedPreferences("input_settings",MODE_PRIVATE);
        sensitivity=InputMath.clamp(prefs.getFloat("sensitivity",1),.5f,2);
        opacity=InputMath.clamp(prefs.getFloat("opacity",.75f),.25f,1);
        try { System.loadLibrary("ds2runtime"); ready=true; }
        catch(LinkageError e) { ready=false; }
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(20,20,24));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets b=insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(b.left,b.top,b.right,b.bottom);return insets;
        });
        status=new TextView(this);
        status.setTextColor(Color.WHITE);
        root.addView(status);
        LinearLayout settings=new LinearLayout(this);
        settings.setOrientation(LinearLayout.HORIZONTAL);
        settings.addView(setting("Sensitivity",Math.round((sensitivity-.5f)*100),150,p->{
            sensitivity=.5f+p/100f; prefs.edit().putFloat("sensitivity",sensitivity).apply(); send();
        }),new LinearLayout.LayoutParams(0,-2,1));
        settings.addView(setting("Opacity",Math.round((opacity-.25f)*100),75,p->{
            opacity=.25f+p/100f; prefs.edit().putFloat("opacity",opacity).apply(); if(touch!=null) touch.invalidate();
        }),new LinearLayout.LayoutParams(0,-2,1));
        Button back=new Button(this);back.setText("Back");back.setOnClickListener(v->finish());
        settings.addView(back);root.addView(settings);
        touch=new TouchView();root.addView(touch,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);
        inputManager=getSystemService(InputManager.class);
        send();
    }
    interface Changed { void set(int p); }
    private LinearLayout setting(String title,int progress,int max,Changed changed) {
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        TextView label=new TextView(this);label.setText(title);label.setTextColor(Color.WHITE);box.addView(label);
        SeekBar bar=new SeekBar(this);bar.setMax(max);bar.setProgress(progress);bar.setContentDescription(title);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar s,int p,boolean user){if(user) changed.set(p);}
            @Override public void onStartTrackingTouch(SeekBar s){}
            @Override public void onStopTrackingTouch(SeekBar s){}
        });box.addView(bar);return box;
    }
    private void send() {
        float mx=0,my=0,lx=0,ly=0;int buttons=0;
        if(active && touch!=null) {
            float[] m=InputMath.stick(touch.mx,touch.my,.12f,1);
            float[] l=InputMath.stick(touch.lx,touch.ly,.12f,sensitivity);
            mx=m[0];my=m[1];lx=l[0];ly=l[1];buttons=touch.buttons();
            for(Pad p:pads.values()) {
                if(Math.hypot(p.mx,p.my)>Math.hypot(mx,my)){mx=p.mx;my=p.my;}
                if(Math.hypot(p.lx,p.ly)>Math.hypot(lx,ly)){lx=p.lx;ly=p.ly;}
                buttons|=p.keys|p.axes;
            }
        }
        if(!ready){status.setText("Native input library unavailable");return;}
        try {
            long seq=publishInput(mx,my,lx,ly,buttons);
            float[] v=readInput();
            if(v==null||v.length!=5) throw new IllegalStateException("Missing native snapshot");
            status.setText(String.format(Locale.ROOT,"0.6.0 | Native input #%d | Move %.2f %.2f | Look %.2f %.2f | Buttons %03X",
                seq,v[0],v[1],v[2],v[3],(int)v[4]));
        } catch(LinkageError|RuntimeException e){ready=false;status.setText("Native input failed: "+e.getMessage());}
    }
    private static float axis(MotionEvent e,int axis) {
        InputDevice device=e.getDevice();
        InputDevice.MotionRange range=device==null?null:device.getMotionRange(axis,e.getSource());
        if(range==null) return 0;
        float value=e.getAxisValue(axis);
        return Math.abs(value)<=range.getFlat()?0:InputMath.clamp(value,-1,1);
    }
    private static boolean hasAxis(MotionEvent e,int axis) {
        return e.getDevice()!=null && e.getDevice().getMotionRange(axis,e.getSource())!=null;
    }
    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if(active && (e.getSource()&InputDevice.SOURCE_JOYSTICK)==InputDevice.SOURCE_JOYSTICK && e.getAction()==MotionEvent.ACTION_MOVE) {
            Pad p=pads.computeIfAbsent(e.getDeviceId(),k->new Pad());
            float[] m=InputMath.stick(axis(e,MotionEvent.AXIS_X),axis(e,MotionEvent.AXIS_Y),.12f,1);
            float[] l=InputMath.stick(axis(e,hasAxis(e,MotionEvent.AXIS_Z)?MotionEvent.AXIS_Z:MotionEvent.AXIS_RX),
                axis(e,hasAxis(e,MotionEvent.AXIS_RZ)?MotionEvent.AXIS_RZ:MotionEvent.AXIS_RY),.12f,sensitivity);
            p.mx=m[0];p.my=m[1];p.lx=l[0];p.ly=l[1];
            float hx=axis(e,MotionEvent.AXIS_HAT_X),hy=axis(e,MotionEvent.AXIS_HAT_Y);
            p.axes=(Math.max(axis(e,MotionEvent.AXIS_LTRIGGER),axis(e,MotionEvent.AXIS_BRAKE))>.5f?64:0)
                |(Math.max(axis(e,MotionEvent.AXIS_RTRIGGER),axis(e,MotionEvent.AXIS_GAS))>.5f?128:0)
                |(hy<-.5f?256:hy>.5f?512:0)|(hx<-.5f?1024:hx>.5f?2048:0);
            send();return true;
        }
        return super.onGenericMotionEvent(e);
    }
    private static int buttonBit(int code) {
        switch(code) {
            case KeyEvent.KEYCODE_BUTTON_A:return 1;
            case KeyEvent.KEYCODE_BUTTON_B:return 2;
            case KeyEvent.KEYCODE_BUTTON_X:return 4;
            case KeyEvent.KEYCODE_BUTTON_Y:return 8;
            case KeyEvent.KEYCODE_BUTTON_L1:return 16;
            case KeyEvent.KEYCODE_BUTTON_R1:return 32;
            case KeyEvent.KEYCODE_BUTTON_L2:return 64;
            case KeyEvent.KEYCODE_BUTTON_R2:return 128;
            case KeyEvent.KEYCODE_DPAD_UP:return 256;
            case KeyEvent.KEYCODE_DPAD_DOWN:return 512;
            case KeyEvent.KEYCODE_DPAD_LEFT:return 1024;
            case KeyEvent.KEYCODE_DPAD_RIGHT:return 2048;
            default:return 0;
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int bit=buttonBit(event.getKeyCode());
        int source=event.getSource();
        if(active && bit!=0 && ((source&InputDevice.SOURCE_GAMEPAD)==InputDevice.SOURCE_GAMEPAD ||
            (source&InputDevice.SOURCE_DPAD)==InputDevice.SOURCE_DPAD)) {
            Pad p=pads.computeIfAbsent(event.getDeviceId(),k->new Pad());
            if(event.getAction()==KeyEvent.ACTION_DOWN)p.keys|=bit;
            else if(event.getAction()==KeyEvent.ACTION_UP)p.keys&=~bit;
            send();return true;
        }
        return super.dispatchKeyEvent(event);
    }
    private void clear() {
        pads.clear();if(touch!=null)touch.clear();
        if(ready) {try{resetInput();}catch(LinkageError e){ready=false;}}
        if(status!=null)send();
    }
    @Override protected void onResume(){super.onResume();active=true;inputManager.registerInputDeviceListener(this,null);clear();}
    @Override protected void onPause(){active=false;inputManager.unregisterInputDeviceListener(this);clear();super.onPause();}
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(!focus&&status!=null)clear();}
    @Override public void onInputDeviceAdded(int id){}
    @Override public void onInputDeviceChanged(int id){pads.remove(id);send();}
    @Override public void onInputDeviceRemoved(int id){pads.remove(id);send();}

    private final class TouchView extends View {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF[] targets=new RectF[12];
        private final Map<Integer,Integer> owners=new HashMap<>();
        float mx,my,lx,ly,r,leftX,rightX,centerY;
        TouchView(){super(InputActivity.this);setContentDescription("Dual virtual sticks and twelve gamepad buttons");}
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            clear();
            r=Math.max(1,Math.min(h*.29f,w*.115f));
            leftX=w*.20f;rightX=w*.80f;centerY=h*.72f;
            float size=Math.min(w/14f,h*.23f);
            for(int i=0;i<12;i++){
                float x=(i+.5f)*w/12f,y=h*.15f;
                targets[i]=new RectF(x-size/2,y-size/2,x+size/2,y+size/2);
            }
            send();
        }
        int buttons(){int mask=0;for(int owner:owners.values())if(owner>=0)mask|=1<<owner;return mask;}
        void clear(){owners.clear();mx=my=lx=ly=0;invalidate();}
        private void color(int rgb){p.setColor(rgb);p.setAlpha(Math.round(opacity*255));}
        private void text(Canvas c,String s,float x,float y,float size){color(Color.WHITE);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(size);c.drawText(s,x,y,p);}
        private void stick(Canvas c,float x,float ax,float ay,String name){
            color(Color.rgb(62,67,81));c.drawCircle(x,centerY,r,p);
            color(Color.rgb(154,168,190));c.drawCircle(x+ax*r*.7f,centerY+ay*r*.7f,r*.34f,p);
            text(c,name,x,centerY-r-8,Math.min(r*.25f,22));
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);c.drawColor(Color.rgb(27,30,38));
            stick(c,leftX,mx,my,"MOVE");stick(c,rightX,lx,ly,"LOOK");
            int mask=buttons();
            for(int i=0;i<targets.length;i++){RectF b=targets[i];if(b==null)continue;
                color((mask&(1<<i))!=0?Color.rgb(170,140,80):Color.rgb(65,70,83));c.drawRoundRect(b,10,10,p);
                text(c,LABELS[i],b.centerX(),b.centerY()+b.height()*.14f,b.height()*.35f);
            }
            text(c,"INPUT TEST — NO GAMEPLAY",getWidth()*.5f,getHeight()*.51f,Math.min(getWidth()*.022f,22));
        }
        private void add(int id,float x,float y){
            for(int i=0;i<targets.length;i++)if(targets[i]!=null&&targets[i].contains(x,y)){owners.put(id,i);return;}
            if(Math.hypot(x-leftX,y-centerY)<=r&&!owners.containsValue(-1))owners.put(id,-1);
            else if(Math.hypot(x-rightX,y-centerY)<=r&&!owners.containsValue(-2))owners.put(id,-2);
        }
        private void move(int id,float x,float y){
            Integer owner=owners.get(id);if(owner==null)return;
            if(owner<0){float cx=owner==-1?leftX:rightX;float dx=(x-cx)/r,dy=(y-centerY)/r;
                float[] v=InputMath.stick(dx,dy,0,1);
                if(owner==-1){mx=v[0];my=v[1];}else{lx=v[0];ly=v[1];}
            }
        }
        private void remove(int id){Integer owner=owners.remove(id);if(owner==null)return;if(owner==-1){mx=my=0;}else if(owner==-2){lx=ly=0;}}
        @Override public boolean onTouchEvent(MotionEvent e){
            int a=e.getActionMasked(),i=e.getActionIndex();
            if(a==MotionEvent.ACTION_CANCEL){clear();send();return true;}
            if(a==MotionEvent.ACTION_DOWN||a==MotionEvent.ACTION_POINTER_DOWN)add(e.getPointerId(i),e.getX(i),e.getY(i));
            for(int j=0;j<e.getPointerCount();j++)move(e.getPointerId(j),e.getX(j),e.getY(j));
            if(a==MotionEvent.ACTION_UP||a==MotionEvent.ACTION_POINTER_UP)remove(e.getPointerId(i));
            if(a==MotionEvent.ACTION_UP){clear();performClick();}
            invalidate();send();return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
    }
}
