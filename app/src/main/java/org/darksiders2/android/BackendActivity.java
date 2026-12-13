package org.darksiders2.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** Explicit hand-off to a separately installed backend. Not an embedded emulator. */
public final class BackendActivity extends Activity {
    private static final int PICK_GAME = 108;
    private static final String STATE_PACKAGE = "backend_package";
    private TextView status;
    private Button launch, open;
    private String pendingPackage;
    private String lastAction = "";

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) {
            String p = saved.getString(STATE_PACKAGE);
            if (BackendContract.supportedPackage(p)) pendingPackage = p;
        }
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
        TextView title = label(root,"ACCELERATED RUNTIME");
        title.setTextSize(26);
        title.setTextColor(Color.rgb(220,198,150));
        label(root,"External Eden backend. The emulator must be installed and configured separately. No game data or emulator binary is bundled.");
        status = label(root,"");
        status.setTextIsSelectable(true);
        button(root,"Refresh backend status",this::refresh);
        open = button(root,"Open installed Eden",() -> choose(false));
        launch = button(root,"Select local game file and launch in Eden",() -> choose(true));
        label(root,"Use only your legally accessible game files or an open homebrew test program. This launcher transfers the selected file URI, not a copy. A successful hand-off is not proof of game boot. Graphics, controls and settings remain managed by Eden.");
        scroll.addView(root);
        setContentView(scroll);
        refresh();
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
    private ComponentName component(String pkg) {
        return new ComponentName(pkg, BackendContract.ACTIVITY);
    }
    private List<String> available() {
        List<String> result = new ArrayList<>();
        for (String pkg : BackendContract.packages()) {
            try {
                ActivityInfo info = getPackageManager().getActivityInfo(component(pkg),0);
                if (info.exported && info.enabled && info.applicationInfo.enabled) result.add(pkg);
            } catch (PackageManager.NameNotFoundException | SecurityException ignored) {}
        }
        return result;
    }
    private void refresh() {
        List<String> list = available();
        boolean ready = !list.isEmpty();
        open.setEnabled(ready);
        launch.setEnabled(ready);
        status.setText((ready ? "Compatible entry point detected:\n"+String.join("\n",list)
            : "No supported Eden installation detected. Install/configure it separately if you choose to test this backend.")
            +"\nOriginal Darksiders II boot: not verified"
            +(lastAction.isEmpty()?"":"\n"+lastAction));
    }
    @Override protected void onResume() {
        super.onResume();
        if (status != null) refresh();
    }
    private void choose(boolean file) {
        List<String> list = available();
        if (list.isEmpty()) { refresh(); return; }
        if (list.size()==1) { proceed(list.get(0),file); return; }
        new AlertDialog.Builder(this).setTitle("Choose installed runtime")
            .setItems(list.toArray(new String[0]),(d,i)->proceed(list.get(i),file))
            .setNegativeButton("Cancel",null).show();
    }
    private void proceed(String pkg,boolean file) {
        if (!available().contains(pkg)) { refresh(); return; }
        if (!file) {
            Intent intent = getPackageManager().getLaunchIntentForPackage(pkg);
            if (intent == null) { lastAction="Backend home screen unavailable."; refresh(); return; }
            try { startActivity(intent); lastAction="Opened backend application."; }
            catch (ActivityNotFoundException | SecurityException e) { lastAction="Backend launch rejected."; }
            refresh();
            return;
        }
        pendingPackage = pkg;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("*/*");
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(picker,PICK_GAME); }
        catch (ActivityNotFoundException e) { pendingPackage=null; lastAction="Document picker unavailable."; refresh(); }
    }
    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        } catch (RuntimeException ignored) {}
        return null;
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(STATE_PACKAGE,pendingPackage);
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=PICK_GAME) return;
        String pkg = pendingPackage;
        pendingPackage = null;
        if (result!=RESULT_OK || data==null) return;
        Uri uri = data.getData();
        if (!BackendContract.supportedPackage(pkg) || !available().contains(pkg)) {
            lastAction="Selected backend no longer available."; refresh(); return;
        }
        if (uri==null || !"content".equals(uri.getScheme()) || !BackendContract.supportedFile(displayName(uri))) {
            lastAction="Select a local .nsp, .xci or .nro document."; refresh(); return;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setComponent(component(pkg));
        intent.setDataAndType(uri,BackendContract.MIME);
        intent.setClipData(ClipData.newRawUri("Selected game",uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(intent);
            lastAction="Launch request sent to Eden. Game startup and rendering are not confirmed.";
        } catch (ActivityNotFoundException | SecurityException e) {
            lastAction="Launch request rejected by Android or the backend.";
        }
        refresh();
    }
}
