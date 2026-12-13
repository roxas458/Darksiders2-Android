package org.darksiders2.android;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.graphics.Color;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Button;
import android.view.WindowInsets;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static native String probeNative();
    private static native String runRuntimeSelfTest();
    private static final int PICK_TREE = 21;
    private TextView status, dataStatus, configuration;
    private Button pick, scan, hash, cancel, forget;
    private SharedPreferences prefs;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<?> current;
    private int generation;
    private Uri folder;
    private AtomicFile report;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("game_data", MODE_PRIVATE);
        report = new AtomicFile(new File(getFilesDir(), "game-data-report.json"));
        String stored = prefs.getString("tree", null);
        folder = stored == null ? null : Uri.parse(stored);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(20,20,24));
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);
        root.setOnApplyWindowInsetsListener((v,insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(pad+bars.left,pad+bars.top,pad+bars.right,pad+bars.bottom);
            return insets;
        });
        TextView title = label(root,"DARKSIDERS II\nANDROID");
        title.setTextSize(34);
        title.setTextColor(Color.rgb(220,198,150));
        label(root,"0.15.0 | Accelerated Runtime Integration");
        label(root,"EXTERNAL RUNTIME — Eden (separate installation; game boot unverified)");
        button(root,"Accelerated runtime / launch with Eden",()->startActivity(new Intent(this,BackendActivity.class)));
        button(root,"Main menu readiness / boot diagnostics",()->startActivity(new Intent(this,BootActivity.class)));
        button(root,"Settings",()->startActivity(new Intent(this,SettingsActivity.class)));
        configuration=label(root,new AppSettings(this).summary());
        label(root,"DEVICE DIAGNOSTICS");
        status = label(root,"");
        status.setTextIsSelectable(true);
        button(root,"Run compatibility check",this::refresh);
        button(root,"Run native runtime self-test",this::runtimeTest);
        button(root,"Runtime manager",()->startActivity(new Intent(this,RuntimeActivity.class)));
        button(root,"NSO module loader",()->startActivity(new Intent(this,ModuleActivity.class)));
        button(root,"Share diagnostic summary",this::shareDiagnostics);
        button(root,"Open Vulkan graphics test",() -> startActivity(new Intent(this,VulkanActivity.class)));
        button(root,"Open audio & cinematic tests",() -> startActivity(new Intent(this,MediaActivity.class)));
        button(root,"Open mobile controls test",() -> startActivity(new Intent(this,InputActivity.class)));
        label(root,"GAME DATA");
        dataStatus = label(root,"");
        dataStatus.setTextIsSelectable(true);
        pick = button(root,"Select game data folder",this::pickFolder);
        scan = button(root,"Scan game files",() -> startScan(false));
        hash = button(root,"Calculate SHA-256 for all files",() -> startScan(true));
        cancel = button(root,"Cancel scan",this::cancelScan);
        forget = button(root,"Forget selected folder",this::forgetFolder);
        scroll.addView(root);
        setContentView(scroll);
        refresh();
        showSavedReport();
        setBusy(false);
    }
    private TextView label(LinearLayout root,String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(Color.WHITE);
        view.setPadding(0,8,0,8);
        root.addView(view);
        return view;
    }
    private Button button(LinearLayout root,String value,Runnable action) {
        Button view = new Button(this);
        view.setText(value);
        view.setOnClickListener(v -> action.run());
        root.addView(view);
        return view;
    }
    private void refresh() {
        String result;
        try { System.loadLibrary("ds2runtime"); result = probeNative(); }
        catch (LinkageError e) { result = "Native library unavailable: " + e.getMessage(); }
        status.setText("Android API: "+Build.VERSION.SDK_INT+"\nDevice: "+Build.MODEL+"\n"+result);
    }
    private void runtimeTest() {
        try {
            System.loadLibrary("ds2runtime");
            status.setText(runRuntimeSelfTest());
        } catch (LinkageError e) {
            status.setText("Runtime unavailable: "+e.getMessage());
        }
    }
    @Override protected void onResume() {
        super.onResume();
        if(configuration!=null) configuration.setText(new AppSettings(this).summary());
    }
    private void shareDiagnostics() {
        String data="0.15.0 — Diagnostic report\n"+status.getText()+"\n"+new AppSettings(this).summary()
            +"\n"+dataStatus.getText()+"\nEmbedded game launch unavailable; external backend boot unverified";
        Intent share=new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");share.putExtra(Intent.EXTRA_TEXT,data);
        startActivity(Intent.createChooser(share,"Share diagnostics"));
    }
    private void pickFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent,PICK_TREE);
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request != PICK_TREE || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri next = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(next,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException e) {
            dataStatus.setText("Folder permission could not be persisted. Choose another provider.");
            return;
        }
        if (folder != null && !folder.equals(next)) releaseFolder(folder);
        folder = next;
        prefs.edit().putString("tree",folder.toString()).apply();
        report.delete();
        startScan(false);
    }
    private void releaseFolder(Uri uri) {
        try { getContentResolver().releasePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (SecurityException ignored) {}
    }
    private void setBusy(boolean busy) {
        pick.setEnabled(!busy);
        scan.setEnabled(!busy && folder != null);
        hash.setEnabled(!busy && folder != null);
        forget.setEnabled(!busy && folder != null);
        cancel.setEnabled(busy);
    }
    private void startScan(boolean fullHash) {
        if (folder == null) return;
        final Uri target = folder;
        final int token = ++generation;
        setBusy(true);
        dataStatus.setText(fullHash ? "Reading and hashing all files. Large folders may take a long time." : "Scanning folder and reading file headers...");
        current = worker.submit(() -> {
            try {
                JSONObject result = GameDataScanner.scan(getContentResolver(),target,fullHash);
                runOnUiThread(() -> {
                    if (token != generation || isDestroyed()) return;
                    FileOutputStream out = null;
                    try {
                        out = report.startWrite();
                        out.write(result.toString().getBytes(StandardCharsets.UTF_8));
                        report.finishWrite(out);
                        dataStatus.setText(summary(result));
                    } catch (Exception e) {
                        if (out != null) report.failWrite(out);
                        dataStatus.setText(summary(result)+"\nReport could not be saved.");
                    }
                    setBusy(false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (token != generation || isDestroyed()) return;
                    dataStatus.setText("Scan failed: "+e.getClass().getSimpleName()+"\nTry selecting the folder again.");
                    setBusy(false);
                });
            }
        });
    }
    private static String summary(JSONObject r) {
        return "Files: "+r.optInt("fileCount")
                +"\nKnown bytes: "+r.optLong("knownBytes")
                +"\nUnknown sizes: "+r.optInt("unknownSizes")
                +"\nRead errors: "+r.optInt("errors")
                +"\nScan complete: "+(!r.optBoolean("truncated") && r.optInt("errors")==0)
                +"\nSHA-256 requested: "+r.optBoolean("fullHash")
                +"\nPlatform hint: "+r.optString("platformHint")
                +"\nUnsupported containers: "+r.optInt("unsupportedContainers")
                +"\nGame identity/version: unverified\nRuntime ready: no";
    }
    private void showSavedReport() {
        if (folder == null) { dataStatus.setText("No game data folder selected."); return; }
        try {
            dataStatus.setText("Previous scan (may be stale):\n"+summary(new JSONObject(new String(report.readFully(),StandardCharsets.UTF_8))));
        } catch (Exception e) { dataStatus.setText("Folder selected. Scan required."); }
    }
    private void cancelScan() {
        generation++;
        if (current != null) current.cancel(true);
        dataStatus.setText("Scan cancelled. No new report saved.");
        setBusy(false);
    }
    private void forgetFolder() {
        if (folder != null) releaseFolder(folder);
        folder = null;
        prefs.edit().remove("tree").apply();
        report.delete();
        showSavedReport();
        setBusy(false);
    }
    @Override protected void onDestroy() {
        generation++;
        worker.shutdownNow();
        super.onDestroy();
    }
}
