package org.darksiders2.android;

import android.app.Activity;
import android.os.Bundle;
import android.os.Build;
import android.graphics.Color;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Button;
import android.view.ViewGroup;
import android.view.WindowInsets;

public final class MainActivity extends Activity {
    private static native String probeNative();
    private TextView status;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(20, 20, 24));
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            return insets;
        });
        TextView title = new TextView(this);
        title.setText("DARKSIDERS II\nANDROID");
        title.setTextSize(28);
        title.setTextColor(Color.WHITE);
        root.addView(title);
        TextView subtitle = new TextView(this);
        subtitle.setText("0.1.0  |  Project Foundation\nDiagnostic build — gameplay unavailable");
        subtitle.setTextColor(Color.LTGRAY);
        root.addView(subtitle);
        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextIsSelectable(true);
        status.setPadding(0,pad,0,pad);
        root.addView(status);
        Button refresh = new Button(this);
        refresh.setText("Run compatibility check");
        refresh.setOnClickListener(v -> refresh());
        root.addView(refresh, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        refresh();
    }
    private void refresh() {
        String result;
        try {
            System.loadLibrary("ds2runtime");
            result = probeNative();
        } catch (LinkageError e) {
            result = "Native library unavailable: " + e.getMessage();
        }
        status.setText("Android API: " + Build.VERSION.SDK_INT + "\nDevice: " + Build.MODEL + "\n" + result);
    }
}
