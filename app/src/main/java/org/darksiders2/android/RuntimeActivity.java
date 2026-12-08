package org.darksiders2.android;

import android.app.Activity;
import android.content.Intent;
import android.content.UriPermission;
import android.net.Uri;
import android.os.Bundle;
import android.graphics.Color;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.json.JSONObject;
import org.json.JSONArray;

public final class RuntimeActivity extends Activity {
    static native String[] nativePhase(int phase);
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Future<?> current;
    private int generation;
    private TextView status;
    private Button suite,inventory,cancel;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(Color.rgb(20,20,24));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets b=insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(b.left+20,b.top+20,b.right+20,b.bottom+20);return insets;
        });
        TextView title=new TextView(this);title.setTextColor(Color.WHITE);title.setTextSize(25);title.setText("RUNTIME MANAGER — 0.14.0-alpha.2");root.addView(title);
        status=new TextView(this);status.setTextColor(Color.WHITE);status.setTextIsSelectable(true);
        status.setText("Original game launch is blocked.\nRun trusted fixtures or scan the selected game folder. No imported code is executed.");root.addView(status);
        suite=button(root,"Run integrated fixture suite",this::runSuite);
        inventory=button(root,"Check selected game folder",this::scan);
        cancel=button(root,"Cancel / discard result",this::cancel);
        button(root,"Back",this::finish);scroll.addView(root);setContentView(scroll);busy(false);
    }
    private Button button(LinearLayout root,String text,Runnable action){
        Button b=new Button(this);b.setText(text);b.setOnClickListener(v->action.run());root.addView(b);return b;
    }
    private void busy(boolean b){suite.setEnabled(!b);inventory.setEnabled(!b);cancel.setEnabled(b);}
    private void show(int token,String text,boolean done){
        runOnUiThread(()->{if(token==generation&&!isDestroyed()){status.setText(text);if(done)busy(false);}});
    }
    private void runSuite(){
        final int token=++generation;busy(true);status.setText("Running synthetic NSO loader...");
        current=worker.submit(()->{
            RuntimeReport report=new RuntimeReport();
            try{
                NsoLoader.Image m=NsoLoader.load(NsoFixture.create(),10000);
                boolean ok=m.bytes[0]==1&&m.bytes[15]==16&&m.bytes[4096]==42&&m.bytes[8192]==7;
                report.record("NSO staging",ok,m.summary());
            }catch(Exception e){report.record("NSO staging",false,e.toString());}
            try{System.loadLibrary("ds2runtime");}
            catch(LinkageError e){show(token,report.summary()+"\nNative library unavailable: "+e.getMessage(),true);return;}
            String[] names={"ARM64 fixture","Host OS services","Vulkan resources","PCM & input fixture"};
            for(int i=0;i<names.length;i++){
                if(Thread.currentThread().isInterrupted())return;
                show(token,report.summary()+"\n\nRunning "+names[i]+"...",false);
                try{
                    String[] result=nativePhase(i);
                    boolean ok=result!=null&&result.length==2&&"PASS".equals(result[0]);
                    report.record(names[i],ok,result!=null&&result.length==2?String.valueOf(result[1]):"Malformed native result");
                }catch(RuntimeException|LinkageError e){report.record(names[i],false,e.toString());}
            }
            show(token,report.summary(),true);
        });
    }
    private void scan(){
        String stored=getSharedPreferences("game_data",MODE_PRIVATE).getString("tree",null);
        if(stored==null){status.setText("Select a game folder in the launcher first.");return;}
        Uri folder=Uri.parse(stored);
        boolean granted=false;
        for(UriPermission permission:getContentResolver().getPersistedUriPermissions())
            if(permission.isReadPermission()&&folder.equals(permission.getUri()))granted=true;
        if(!granted){status.setText("Folder permission missing. Select it again in the launcher.");return;}
        final int token=++generation;busy(true);status.setText("Scanning selected folder (read only)...");
        current=worker.submit(()->{
            String result;
            try{
                JSONObject r=GameDataScanner.scan(getContentResolver(),folder,false);
                JSONArray files=r.getJSONArray("files");
                int plausible=0,unknown=0,rejected=0;
                long imageBytes=0;
                for(int i=0;i<files.length();i++){
                    if(Thread.currentThread().isInterrupted())return;
                    JSONObject h=files.getJSONObject(i).optJSONObject("nsoHeader");
                    if(h==null)continue;
                    String s=h.optString("status");
                    if(s.equals("header bounds plausible")){plausible++;imageBytes+=h.optLong("estimatedImageBytes");}
                    else if(s.equals("header plausible; file size unknown"))unknown++;
                    else rejected++;
                }
                result="FRESH GAME DATA PREFLIGHT\nFiles: "+r.optInt("fileCount")+
                    "\nScan complete: "+(!r.optBoolean("truncated")&&r.optInt("errors")==0)+
                    "\nRead errors: "+r.optInt("errors")+
                    "\nNSO headers plausible / unknown size / rejected: "+plausible+" / "+unknown+" / "+rejected+
                    "\nEstimated combined plausible image bytes: "+imageBytes+
                    "\nUnsupported containers: "+r.optInt("unsupportedContainers")+
                    "\nGame identity/version: unverified\nFor per-module dependencies, open Module Lab and select a module."+
                    "\nOriginal game launch: BLOCKED";
            }catch(Exception e){result="Preflight failed: "+e.getClass().getSimpleName();}
            show(token,result,true);
        });
    }
    private void cancel(){generation++;if(current!=null)current.cancel(true);status.setText("Result discarded. Native checks already running may finish before the next task.");busy(false);}
    @Override protected void onDestroy(){generation++;worker.shutdownNow();super.onDestroy();}
}
