package org.darksiders2.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.graphics.Color;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.RadioGroup;
import android.widget.RadioButton;
import android.widget.SeekBar;
import android.widget.Button;
import android.view.View;

public final class SettingsActivity extends Activity {
    private AppSettings settings;
    interface Changed { void set(int value); }
    @Override public void onCreate(Bundle state){super.onCreate(state);settings=new AppSettings(this);render();}
    private void render(){
        ScrollView scroll=new ScrollView(this);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(20,20,24));
        int pad=Math.round(20*getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets b=insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(pad+b.left,pad+b.top,pad+b.right,pad+b.bottom);return insets;
        });
        text(root,"SETTINGS",26);
        text(root,"GRAPHICS — Vulkan diagnostic",18);
        radio(root,"Frame cap",new String[]{"30 FPS","60 FPS","Display sync"},new int[]{30,60,0},settings.fps(),settings::fps);
        radio(root,"Surface resolution scale",new String[]{"50%","75%","100%"},new int[]{50,75,100},settings.scale(),settings::scale);
        text(root,"Applied to the Vulkan test. Device/driver may limit actual resolution or FPS.",13);
        text(root,"AUDIO",18);
        slider(root,"Media test volume",0,100,settings.volume(),settings::volume);
        text(root,"CONTROLS",18);
        slider(root,"Look sensitivity",50,200,Math.round(settings.sensitivity()*100),v->settings.sensitivity(v/100f));
        slider(root,"Touch opacity",25,100,Math.round(settings.opacity()*100),v->settings.opacity(v/100f));
        text(root,"Settings save automatically. No game runtime is connected yet.",13);
        Button reset=new Button(this);reset.setText("Restore defaults");
        reset.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("Restore settings?")
            .setMessage("Reset graphics, audio and input preferences. Game data will not be removed.")
            .setNegativeButton("Cancel",null).setPositiveButton("Reset",(d,w)->{settings.reset();render();}).show());
        root.addView(reset);
        Button back=new Button(this);back.setText("Back");back.setOnClickListener(v->finish());root.addView(back);
        scroll.addView(root);setContentView(scroll);
    }
    private TextView text(LinearLayout root,String value,int size){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(Color.WHITE);t.setPadding(0,8,0,8);root.addView(t);return t;
    }
    private void radio(LinearLayout root,String name,String[] labels,int[] values,int chosen,Changed changed){
        text(root,name,15);RadioGroup group=new RadioGroup(this);
        int[] ids=new int[values.length];int selected=0;
        for(int i=0;i<values.length;i++){
            RadioButton b=new RadioButton(this);b.setText(labels[i]);ids[i]=View.generateViewId();b.setId(ids[i]);group.addView(b);
            if(values[i]==chosen)selected=ids[i];
        }
        group.check(selected);
        group.setOnCheckedChangeListener((g,id)->{for(int i=0;i<ids.length;i++)if(ids[i]==id){changed.set(values[i]);break;}});
        root.addView(group);
    }
    private void slider(LinearLayout root,String name,int min,int max,int value,Changed changed){
        TextView label=text(root,name+": "+value+"%",15);
        SeekBar bar=new SeekBar(this);bar.setMax(max-min);bar.setProgress(value-min);bar.setContentDescription(name);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar s,int progress,boolean user){int v=min+progress;label.setText(name+": "+v+"%");if(user)changed.set(v);}
            @Override public void onStartTrackingTouch(SeekBar s){}
            @Override public void onStopTrackingTouch(SeekBar s){}
        });root.addView(bar);
    }
}
