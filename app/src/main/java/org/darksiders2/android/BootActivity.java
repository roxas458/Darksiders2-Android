package org.darksiders2.android;

import android.app.Activity;
import android.content.Intent;
import android.content.UriPermission;
import android.net.Uri;
import android.os.Bundle;
import android.graphics.Color;
import android.view.WindowInsets;
import android.widget.*;
import java.util.concurrent.*;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;

public final class BootActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Future<?> current;
    private int generation;
    private TextView status;
    private Button start,cancel,share;
    private AtomicFile log;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        log=new AtomicFile(new File(getFilesDir(),"boot-preflight.txt"));
        ScrollView scroll=new ScrollView(this);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(Color.rgb(20,20,24));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets b=insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(b.left+20,b.top+20,b.right+20,b.bottom+20);return insets;
        });
        TextView title=new TextView(this);title.setTextColor(Color.WHITE);title.setTextSize(24);title.setText("GAME BOOT PREFLIGHT — 0.13.10");root.addView(title);
        status=new TextView(this);status.setTextColor(Color.WHITE);status.setTextIsSelectable(true);
        status.setText("Choose a parent folder containing accessible exefs and romfs directories in the launcher.\nThis check does not execute game code.");
        root.addView(status);
        start=button(root,"Run game boot preflight",this::run);
        cancel=button(root,"Cancel / discard",this::cancel);
        share=button(root,"Share displayed log",this::share);
        button(root,"Show previous log",this::previous);
        button(root,"Back",this::finish);
        scroll.addView(root);setContentView(scroll);busy(false);
    }
    private Button button(LinearLayout root,String text,Runnable action){Button b=new Button(this);b.setText(text);b.setOnClickListener(v->action.run());root.addView(b);return b;}
    private void busy(boolean b){start.setEnabled(!b);cancel.setEnabled(b);share.setEnabled(!b);}
    private void run(){
        String s=getSharedPreferences("game_data",MODE_PRIVATE).getString("tree",null);
        if(s==null){status.setText("Select game data folder first.");return;}
        Uri folder=Uri.parse(s);boolean allowed=false;
        for(UriPermission permission:getContentResolver().getPersistedUriPermissions())
            if(permission.isReadPermission()&&folder.equals(permission.getUri()))allowed=true;
        if(!allowed){status.setText("Read permission missing. Select the folder again.");return;}
        final int token=++generation;busy(true);status.setText("Running read-only boot preflight...");
        current=worker.submit(()->{
            String result=new BootPreflight(getContentResolver(),folder).run();
            runOnUiThread(()->{
                if(token!=generation||isDestroyed())return;
                status.setText(result);FileOutputStream stream=null;
                try{stream=log.startWrite();stream.write(result.getBytes(StandardCharsets.UTF_8));log.finishWrite(stream);}
                catch(IOException e){if(stream!=null)log.failWrite(stream);status.append("\nLog could not be saved.");}
                busy(false);
            });
        });
    }
    private void previous(){
        if(!start.isEnabled())return;
        try{status.setText("Previous preflight (may be stale):\n"+new String(log.readFully(),StandardCharsets.UTF_8));}
        catch(IOException e){status.setText("No previous preflight log.");}
    }
    private void share(){
        Intent i=new Intent(Intent.ACTION_SEND);i.setType("text/plain");i.putExtra(Intent.EXTRA_TEXT,status.getText().toString());
        startActivity(Intent.createChooser(i,"Share displayed boot log (may include module names)"));
    }
    private void cancel(){generation++;if(current!=null)current.cancel(true);status.setText("Result discarded.");busy(false);}
    @Override protected void onDestroy(){generation++;worker.shutdownNow();super.onDestroy();}
}
