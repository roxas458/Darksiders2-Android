package org.darksiders2.android;

import android.app.Activity;
import android.content.res.AssetManager;
import android.os.Bundle;
import android.graphics.Color;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Button;
import java.util.concurrent.atomic.AtomicBoolean;

public final class VulkanActivity extends Activity implements SurfaceHolder.Callback {
    private static native long createRenderer(Surface surface, AssetManager assets);
    private static native String rendererInfo(long handle);
    private static native int drawFrame(long handle, float angle);
    private static native void destroyRenderer(long handle);

    private TextView status;
    private SurfaceView view;
    private Thread thread;
    private AtomicBoolean stop;
    private int generation;
    private boolean resumed;
    private boolean surfaceReady;
    private boolean libraryReady;
    private AppSettings settings;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        settings=new AppSettings(this);
        LinearLayout layout=new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(Color.rgb(20,20,24));
        layout.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            return insets;
        });
        status=new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setText("Vulkan diagnostic — no game rendering");
        status.setPadding(16,16,16,16);
        layout.addView(status);
        view=new SurfaceView(this);
        layout.addView(view,new LinearLayout.LayoutParams(-1,0,1));
        Button back=new Button(this);
        back.setText("Back");
        back.setOnClickListener(v->finish());
        layout.addView(back);
        setContentView(layout);
        try { System.loadLibrary("ds2runtime"); libraryReady=true; }
        catch(LinkageError e) { status.setText("Native graphics unavailable: "+e.getMessage()); }
        view.getHolder().addCallback(this);
        view.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l==or-ol && b-t==ob-ot)return;
            int w=r-l,h=b-t,scale=settings.scale();
            if(w>0 && h>0){
                if(scale==100)view.getHolder().setSizeFromLayout();
                else view.getHolder().setFixedSize(ConfigValues.scaledDimension(w,scale),ConfigValues.scaledDimension(h,scale));
            }
        });
    }

    private void update(int token,String message) {
        runOnUiThread(()->{ if(token==generation && !isDestroyed()) status.setText(message); });
    }
    private void start() {
        if(!libraryReady || !resumed || !surfaceReady || thread!=null) return;
        final Surface surface=view.getHolder().getSurface();
        if(!surface.isValid()) return;
        final AtomicBoolean flag=new AtomicBoolean(false);
        stop=flag;
        final int token=++generation;
        final int fps=settings.fps(), scale=settings.scale();
        final long interval=ConfigValues.frameInterval(fps);
        status.setText("Creating Vulkan renderer...");
        thread=new Thread(()->{
            long handle=0;
            try {
                handle=createRenderer(surface,getAssets());
                if(handle==0) throw new IllegalStateException("Renderer returned no handle");
                String info=rendererInfo(handle)+"\nRequested scale: "+scale+"% | Frame cap: "+(fps==0?"Display sync":fps+" FPS");
                long start=System.nanoTime();
                long count=0;
                long last=0;
                while(!flag.get()) {
                    long frameStart=System.nanoTime();
                    int result=drawFrame(handle,(System.nanoTime()-start)/1_000_000_000f);
                    if(result<0) {
                        update(token,info+"\nPresentation ended: VkResult "+result+"\nReopen or resize test.");
                        break;
                    }
                    if(result==1) continue;
                    count++;
                    if(count==1 || count-last>=60) {
                        update(token,info+"\nPresented frames: "+count+"\nSynthetic geometry only");
                        last=count;
                    }
                    if(interval>0 && !flag.get()) {
                        long remaining=interval-(System.nanoTime()-frameStart);
                        if(remaining>0) java.util.concurrent.locks.LockSupport.parkNanos(remaining);
                    }
                }
            } catch(RuntimeException | LinkageError e) {
                update(token,"Vulkan test failed: "+e.getMessage());
            } finally {
                if(handle!=0) destroyRenderer(handle);
            }
        },"VulkanDemo");
        thread.start();
    }
    private void stop() {
        generation++;
        if(thread==null) return;
        stop.set(true);
        boolean interrupted=false;
        for(;;) {
            try { thread.join(); break; }
            catch(InterruptedException e) { interrupted=true; }
        }
        thread=null;
        if(interrupted) Thread.currentThread().interrupt();
    }
    @Override protected void onResume() { super.onResume(); resumed=true; start(); }
    @Override protected void onPause() { resumed=false; stop(); super.onPause(); }
    @Override public void surfaceCreated(SurfaceHolder holder) {}
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int width,int height) {
        stop(); surfaceReady=width>0 && height>0; start();
    }
    @Override public void surfaceDestroyed(SurfaceHolder holder) { surfaceReady=false; stop(); }
    @Override protected void onDestroy() { stop(); super.onDestroy(); }
}
