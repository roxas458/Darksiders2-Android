package org.darksiders2.android;

import android.app.Activity;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Color;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.VideoView;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MediaActivity extends Activity {
    private static native long openAudio();
    private static native int writeAudio(long handle,float volume);
    private static native String audioInfo(long handle);
    private static native void closeAudio(long handle);
    private static final int PICK_VIDEO=31;
    private static final AudioAttributes ATTRS=new AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    private AudioManager manager;
    private AudioFocusRequest focus;
    private TextView status;
    private VideoView video;
    private MediaPlayer prepared;
    private Button toneButton, chooseButton, playButton;
    private Uri selected;
    private volatile float volume=0.25f;
    private AppSettings settings;
    private Thread audioThread;
    private AtomicBoolean stopAudio;
    private boolean libraryReady, active, videoLoading;
    private int generation;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        settings=new AppSettings(this);volume=settings.volume()/100f;
        manager=getSystemService(AudioManager.class);
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(ATTRS).setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(change->{
                if(change<0) stopAll("Audio focus lost. Press play to restart.");
            },new Handler(Looper.getMainLooper())).build();
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(20,20,24));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets b=insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(b.left+12,b.top+12,b.right+12,b.bottom+12);
            return insets;
        });
        status=new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setText("0.7.0 | Audio & Cinematics\nMedia diagnostics — no game codecs");
        root.addView(status);
        SeekBar gain=new SeekBar(this);
        gain.setMax(100); gain.setProgress(settings.volume());
        gain.setContentDescription("Test volume");
        gain.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar s,int progress,boolean user) {
                volume=progress/100f;
                if(user)settings.volume(progress);
                if(prepared!=null) {
                    try { prepared.setVolume(volume,volume); } catch(IllegalStateException ignored) {}
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        root.addView(gain);
        toneButton=button(root,"Play 3-second native audio test",this::startTone);
        chooseButton=button(root,"Select local video",this::chooseVideo);
        playButton=button(root,"Play selected video",this::startVideo);
        button(root,"Stop playback",()->stopAll("Playback stopped."));
        video=new VideoView(this);
        video.setAudioAttributes(ATTRS);
        video.setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE);
        root.addView(video,new LinearLayout.LayoutParams(-1,0,1));
        button(root,"Back",this::finish);
        setContentView(root);
        try { System.loadLibrary("ds2runtime"); libraryReady=true; }
        catch(LinkageError e) { status.setText("Native audio unavailable: "+e.getMessage()); }
        controls();
    }
    private Button button(LinearLayout root,String text,Runnable action) {
        Button b=new Button(this); b.setText(text); b.setOnClickListener(v->action.run()); root.addView(b); return b;
    }
    private void controls() {
        boolean idle=audioThread==null && !videoLoading && prepared==null;
        toneButton.setEnabled(active && idle && libraryReady);
        chooseButton.setEnabled(active && idle);
        playButton.setEnabled(active && idle && selected!=null);
    }
    private boolean requestFocus() {
        if(manager.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return true;
        status.setText("Audio focus unavailable."); return false;
    }
    private void abandon() { manager.abandonAudioFocusRequest(focus); }
    private void startTone() {
        if(!active || audioThread!=null || prepared!=null || videoLoading || !libraryReady || !requestFocus()) return;
        final AtomicBoolean flag=new AtomicBoolean(false);
        stopAudio=flag;
        final int token=++generation;
        status.setText("Opening native audio...");
        audioThread=new Thread(()->{
            long handle=0;
            String message="Audio stopped.";
            try {
                handle=openAudio();
                if(handle==0) throw new IllegalStateException("No audio handle");
                String info=audioInfo(handle);
                long deadline=System.nanoTime()+3_000_000_000L;
                long frames=0;
                while(!flag.get() && System.nanoTime()<deadline) frames+=writeAudio(handle,volume);
                message=info+"\nFrames submitted: "+frames+"\n"+(flag.get()?"Stopped":frames>0?"Native audio test completed":"No frames submitted");
            } catch(RuntimeException | LinkageError e) {
                message="Native audio failed: "+e.getMessage();
            } finally {
                if(handle!=0) closeAudio(handle);
                final String result=message;
                runOnUiThread(()->{
                    audioThread=null;
                    if(!isDestroyed()) {
                        if(token==generation) { status.setText(result); abandon(); }
                        controls();
                    }
                });
            }
        },"NativeAudio");
        audioThread.start(); controls();
    }
    private void chooseVideo() {
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("video/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent,PICK_VIDEO);
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request==PICK_VIDEO && result==RESULT_OK && data!=null && data.getData()!=null) {
            Uri uri=data.getData();
            if(!"content".equals(uri.getScheme())) { status.setText("Unsupported video source."); return; }
            selected=uri; status.setText("Local video selected. Press play."); controls();
        }
    }
    private void startVideo() {
        if(!active || selected==null || audioThread!=null || videoLoading || prepared!=null || !requestFocus()) return;
        final int token=++generation;
        videoLoading=true; controls();
        status.setText("Preparing local video...");
        video.setOnPreparedListener(mp->{
            if(token!=generation || !active) return;
            videoLoading=false; prepared=mp;
            try {
                mp.setVolume(volume,volume);
                status.setText("Android media playback\n"+mp.getVideoWidth()+" x "+mp.getVideoHeight()+" | "+mp.getDuration()+" ms\nPlatform audio/video synchronization");
                video.start(); controls();
            } catch(RuntimeException e) { stopAll("Video start failed."); }
        });
        video.setOnCompletionListener(mp->{ if(token==generation) stopAll("Video completed."); });
        video.setOnErrorListener((mp,what,extra)->{
            if(token==generation) stopAll("Unsupported or unreadable video: "+what+"/"+extra);
            return true;
        });
        try { video.setVideoURI(selected); }
        catch(RuntimeException e) { stopAll("Cannot open selected video."); }
    }
    private void stopAll(String message) {
        generation++;
        if(stopAudio!=null) stopAudio.set(true);
        videoLoading=false; prepared=null;
        video.stopPlayback();
        abandon();
        status.setText(message); controls();
    }
    @Override protected void onResume() { super.onResume(); active=true; controls(); }
    @Override protected void onPause() { active=false; stopAll("Playback paused. Press play to restart."); super.onPause(); }
    @Override protected void onDestroy() { active=false; stopAll("Playback closed."); super.onDestroy(); }
}
