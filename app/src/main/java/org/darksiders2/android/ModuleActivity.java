package org.darksiders2.android;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.graphics.Color;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.InputStream;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class ModuleActivity extends Activity {
    private static final int PICK=81;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Future<?> current;
    private TextView status;
    private Button select,fixture,execution,services,graphics,linkTest,mapping,nativeLink,nativeInit,horizon,cancel;
    private static native String runExecutionFixture();
    private static native String runServiceFixture();
    private static native String runGraphicsFixture();
    private static native String runNativeMappingFixture();
    private static native String runNativeInitFixture();
    private static native String runHorizonFixture();
    private int generation;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(20,20,24));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets b=insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(b.left+20,b.top+20,b.right+20,b.bottom+20);return insets;
        });
        TextView title=new TextView(this);title.setTextColor(Color.WHITE);title.setTextSize(24);
        title.setText("MODULE LAB — 0.14.0-alpha.1");root.addView(title);
        status=new TextView(this);status.setTextColor(Color.WHITE);status.setTextIsSelectable(true);
        status.setText("Select one accessible NSO module or run the synthetic fixture.\nOnly built-in execution fixture can run. Imported code remains data-only.");root.addView(status);
        select=button(root,"Select NSO module (native staging)",this::pick);
        fixture=button(root,"Run synthetic loader test",()->load(null));
        execution=button(root,"Run trusted ARM64 execution test",this::executeFixture);
        services=button(root,"Run host OS service tests",this::testServices);
        graphics=button(root,"Run GPU resource & transfer test",this::testGraphics);
        linkTest=button(root,"Run cross-module relocation test",this::testLink);
        mapping=button(root,"Run native two-module mapping test",this::testMapping);
        nativeLink=button(root,"Run native NSO symbol binding test",this::testNativeLink);
        nativeInit=button(root,"Run native initialization fixture",this::testNativeInit);
        horizon=button(root,"Run Horizon IPC & kernel fixture",this::testHorizon);
        cancel=button(root,"Cancel",this::cancel);
        button(root,"Back",this::finish);
        scroll.addView(root);setContentView(scroll);busy(false);
    }
    private Button button(LinearLayout root,String name,Runnable action){
        Button b=new Button(this);b.setText(name);b.setOnClickListener(v->action.run());root.addView(b);return b;
    }
    private void busy(boolean b){select.setEnabled(!b);fixture.setEnabled(!b);execution.setEnabled(!b);services.setEnabled(!b);graphics.setEnabled(!b);linkTest.setEnabled(!b);mapping.setEnabled(!b);nativeLink.setEnabled(!b);nativeInit.setEnabled(!b);horizon.setEnabled(!b);cancel.setEnabled(b);}
    private void executeFixture(){
        int token=++generation;busy(true);status.setText("Running built-in ARM64 fixture...");
        current=worker.submit(()->{
            String result;
            try{System.loadLibrary("ds2runtime");result=runExecutionFixture();}
            catch(LinkageError|RuntimeException e){result="Execution test unavailable: "+e.getMessage();}
            final String message=result;
            runOnUiThread(()->{if(token==generation&&!isDestroyed()){status.setText(message);busy(false);}});
        });
    }
    private void testServices(){
        int token=++generation;busy(true);status.setText("Testing host services...");
        current=worker.submit(()->{
            String result;
            try{System.loadLibrary("ds2runtime");result=runServiceFixture();}
            catch(LinkageError|RuntimeException e){result="Service test unavailable: "+e.getMessage();}
            final String message=result;
            runOnUiThread(()->{if(token==generation&&!isDestroyed()){status.setText(message);busy(false);}});
        });
    }
    private void testGraphics(){
        int token=++generation;busy(true);status.setText("Testing Vulkan resources...");
        current=worker.submit(()->{
            String result;
            try{System.loadLibrary("ds2runtime");result=runGraphicsFixture();}
            catch(LinkageError|RuntimeException e){result="Graphics test unavailable: "+e.getMessage();}
            final String message=result;
            runOnUiThread(()->{if(token==generation&&!isDestroyed()){status.setText(message);busy(false);}});
        });
    }
    private void testLink(){
        try{status.setText(RelocationFixture.selfTest()+"\n\n"+CrossModuleFixture.selfTest());}
        catch(Exception e){status.setText("Relocation fixture failed: "+e.getMessage());}
    }
    private void testMapping(){
        int token=++generation;busy(true);status.setText("Mapping trusted ARM64 modules...");
        current=worker.submit(()->{
            String result;
            try{System.loadLibrary("ds2runtime");result=runNativeMappingFixture();}
            catch(LinkageError|RuntimeException e){result="Native mapping unavailable: "+e.getMessage();}
            final String message=result;
            runOnUiThread(()->{if(token==generation&&!isDestroyed()){status.setText(message);busy(false);}});
        });
    }
    private void testNativeLink(){
        int token=++generation;busy(true);status.setText("Binding trusted data fixtures...");
        current=worker.submit(()->{
            String result;
            try{result=NativeLinkBridge.run(NativeLinkBridge.fixture());}
            catch(Exception|LinkageError e){result="Native link fixture failed: "+e.getMessage();}
            final String message=result;
            runOnUiThread(()->{if(token==generation&&!isDestroyed()){status.setText(message);busy(false);}});
        });
    }
    private void testNativeInit(){
        int token=++generation;busy(true);status.setText("Testing trusted module lifecycle...");
        current=worker.submit(()->{
            String result;
            try{System.loadLibrary("ds2runtime");result=runNativeInitFixture();}
            catch(LinkageError|RuntimeException e){result="Native initialization unavailable: "+e.getMessage();}
            final String message=result;
            runOnUiThread(()->{if(token==generation&&!isDestroyed()){status.setText(message);busy(false);}});
        });
    }
    private void testHorizon(){
        int token=++generation;busy(true);status.setText("Testing Horizon IPC and service sessions...");
        current=worker.submit(()->{
            String result;
            try{System.loadLibrary("ds2runtime");result=runHorizonFixture();}
            catch(LinkageError|RuntimeException e){result="Horizon fixture unavailable: "+e.getMessage();}
            final String message=result;
            runOnUiThread(()->{if(token==generation&&!isDestroyed()){status.setText(message);busy(false);}});
        });
    }
    private void pick(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("*/*");i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(i,PICK);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==PICK&&result==RESULT_OK&&data!=null&&data.getData()!=null&&"content".equals(data.getData().getScheme()))load(data.getData());
    }
    private void load(Uri uri){
        int token=++generation;busy(true);status.setText("Reading module...");
        current=worker.submit(()->{
            String result;
            try{
                Runtime rt=Runtime.getRuntime();
                long available=rt.maxMemory()-(rt.totalMemory()-rt.freeMemory());
                int fileBudget=(int)Math.min(NsoLoader.MAX_FILE,Math.max(0,available/4));
                int imageBudget=(int)Math.min(NsoLoader.MAX_IMAGE,Math.max(0,available/3));
                byte[] data;
                if(uri==null)data=NsoFixture.create();
                else try(InputStream in=getContentResolver().openInputStream(uri)){
                    if(in==null)throw new IOException("No input stream");
                    if(fileBudget<256)throw new IOException("Insufficient heap budget");
                    data=in.readNBytes(fileBudget+1);
                    if(data.length>fileBudget)throw new IOException("Module exceeds device file budget");
                }
                NsoLoader.Image image=NsoLoader.load(data,imageBudget);
                if(uri==null && (image.bytes[0]!=1 || image.bytes[15]!=16 || image.bytes[4096]!=42 || image.bytes[8192]!=7 || image.bytes[8194]!=0))
                    throw new IOException("Synthetic fixture mismatch");
                result=(uri==null?"Synthetic test PASS\n":"")+image.summary()+"\n"+ModMetadata.inspect(image).summary()+"\n"+ElfLinkAnalysis.inspect("selected module",image)+"\n\n"+NativeNsoBridge.inspect(image)+"\n\n"+SvcInventory.scan(image).summary()+"\nImage released after inspection.";
            }catch(Exception e){result="Load rejected: "+e.getMessage();}
            catch(OutOfMemoryError e){result="Load rejected: memory allocation failed";}
            final String message=result;
            runOnUiThread(()->{if(token==generation&&!isDestroyed()){status.setText(message);busy(false);}});
        });
    }
    private void cancel(){generation++;if(current!=null)current.cancel(true);status.setText("Cancelled.");busy(false);}
    @Override protected void onDestroy(){generation++;worker.shutdownNow();super.onDestroy();}
}
