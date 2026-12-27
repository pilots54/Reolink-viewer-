// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.content.res.ColorStateList;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaCodecList;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.os.SystemClock;
import android.content.SharedPreferences;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@androidx.media3.common.util.UnstableApi
public class MainActivity extends Activity {
    private static final int BG=0xff09131e, PANEL=0xff15283a, INK=0xffe6f0fa, MUTED=0xffa2b6c6, ACCENT=0xff4cdbc2;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private CameraStore store;
    private ArrayList<CameraSync.Camera> cameras=new ArrayList<>();
    private final ArrayList<Tile> tiles=new ArrayList<>();
    private int count=1,page=0, full=-1;
    private boolean hd=false, started=false, welcomed=false, storageReadable=true;
    private PortalWelcome portalWelcome;
    private final RotationPolicy rotation=new RotationPolicy();
    private boolean automatic=false, preferredAutomatic=false;
    private boolean displayDiagnostics=false;
    private int rotationSeconds=10;
    private TextView fullControls;
    private final Runnable hideFullControls=()->{if(fullControls!=null)fullControls.setVisibility(View.GONE);if(full>=0&&!tiles.isEmpty())tiles.get(0).stats.setVisibility(View.GONE);};
    private final Runnable rotationTick=new Runnable(){
        @Override public void run(){
            if(!started||full<0||!automatic)return;
            if(rotation.advance(SystemClock.elapsedRealtime(),rotationSeconds,rotationOrder().size(),true)){
                stepFull(1);
            } else ui.postDelayed(this,250);
        }
    };
    private static final boolean NATIVE_OK;
    static {
        boolean ok;
        try { System.loadLibrary("viewer_uid"); ok=true; } catch(UnsatisfiedLinkError e) { ok=false; }
        NATIVE_OK=ok;
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        store=new CameraStore(this);
        try { cameras=store.load(); } catch(Exception e) { storageReadable=false;toast("Could not open encrypted camera list. Storage has not been reset."); }
        count=store.count();
        SharedPreferences prefs=getSharedPreferences("viewer",MODE_PRIVATE);
        displayDiagnostics=prefs.getBoolean("displayDiagnostics",false);
        rotationSeconds=RotationPolicy.validInterval(prefs.getInt("rotationSeconds",10));
        preferredAutomatic=prefs.getBoolean("rotationAutomatic",false);
    }
    @Override protected void onStart() {
        super.onStart(); started=true;
        if(welcomed) render();
        else {
            portalWelcome=new PortalWelcome(this, this::openPortal, this::syncPortal);
            portalWelcome.show();
        }
    }
    @Override protected void onStop() {
        started=false; welcomed=false; cancelRotation(); full=-1; hd=false; if(portalWelcome!=null) portalWelcome.close(); stopTiles(); super.onStop();
    }
    @Override public void onBackPressed() {
        if(full!=-1) { leaveFull(); } else super.onBackPressed();
    }
    private void openPortal() {
        if(!started || welcomed) return;
        welcomed=true;
        if(portalWelcome!=null) portalWelcome.close();
        portalWelcome=null;
        render();
    }
    private boolean syncPortal(CameraSync.Registry registry, boolean openAfter) {
        if(!started || welcomed || !storageReadable) return false;
        ArrayList<CameraSync.Camera> next;
        try { next=CameraSync.reconcile(cameras,registry); }
        catch(IllegalArgumentException e){toast(e.getMessage());return false;}
        ArrayList<CameraSync.Camera> old=cameras;
        int oldCount=count;
        cameras=next;
        if(!store.hasSavedList() && !next.isEmpty()) count=Math.min(next.size(),4);
        if(!save()){cameras=old;count=oldCount;return false;}
        page=0;full=-1;hd=false;
        if(openAfter)openPortal();
        return true;
    }
    private int dp(float x) { return Math.round(x*getResources().getDisplayMetrics().density); }
    private void toast(String s) { Toast.makeText(this,s,Toast.LENGTH_LONG).show(); }
    private GradientDrawable shape(int color,int stroke,float radius) {
        GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius));
        if(stroke!=0) d.setStroke(dp(2),stroke);
        return d;
    }
    private StateListDrawable focusBg(boolean tile) {
        StateListDrawable d=new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_focused},shape(tile?0xff081621:0xff245465,ACCENT,8));
        d.addState(new int[]{android.R.attr.state_pressed},shape(0xff295b69,ACCENT,8));
        d.addState(new int[]{},shape(tile?0xff040b12:PANEL,0xff294051,8));
        return d;
    }
    private TextView label(String s,int size,int color) {
        TextView v=new TextView(this); v.setText(s); v.setTextColor(color); v.setTextSize(size);
        return v;
    }
    private Button button(String text,Runnable r) {
        Button b=new Button(this); b.setText(text); b.setTextColor(INK); b.setTextSize(14); b.setAllCaps(false);
        b.setMinimumHeight(dp(42)); b.setMinHeight(dp(42)); b.setPadding(dp(13),0,dp(13),0);
        b.setBackground(focusBg(false)); b.setFocusable(true); b.setOnClickListener(v->r.run()); return b;
    }
    private void addButton(LinearLayout bar,Button b) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,dp(44)); p.setMargins(dp(5),0,0,0); bar.addView(b,p);
    }
    private void stopTiles() { for(Tile tile:tiles) tile.stop(); tiles.clear(); }
    private ArrayList<Integer> selected() {
        ArrayList<Integer> list=new ArrayList<>(); for(int i=0;i<cameras.size();i++) if(cameras.get(i).selected)list.add(i); return list;
    }
    private void cancelRotation(){
        ui.removeCallbacks(rotationTick);ui.removeCallbacks(hideFullControls);
        automatic=false;fullControls=null;
    }
    private void saveRotationPrefs(){
        getSharedPreferences("viewer",MODE_PRIVATE).edit().putInt("rotationSeconds",rotationSeconds)
            .putBoolean("rotationAutomatic",preferredAutomatic).apply();
    }
    private ArrayList<Integer> rotationOrder(){return selected();}
    private void leaveFull(){
        ArrayList<Integer> order=selected();int position=order.indexOf(full);
        if(position>=0)page=position/count;
        cancelRotation();full=-1;hd=false;render();
    }
    private void openFull(int index,boolean auto){
        if(index<0||index>=cameras.size())return;
        full=index;hd=false;automatic=auto;render();
    }
    private void stepFull(int direction){
        ArrayList<Integer> order=rotationOrder();
        if(order.isEmpty())return;
        int next=RotationPolicy.next(order.size(),order.indexOf(full),direction);
        if(order.get(next)==full)return;
        full=order.get(next);hd=false;render();
    }
    private void showFullControls(){
        if(fullControls==null||full<0)return;
        fullControls.setText(cameras.get(full).name+"  •  "+(automatic?"Auto rotation · "+rotationSeconds+"s":"Manual rotation")
            +"\n← / →  Previous / Next    OK  "+(automatic?"Pause":"Auto")+ "    ↑  Info    ↓  Options    Back  Grid");
        fullControls.setVisibility(View.VISIBLE);
        if(displayDiagnostics&&!tiles.isEmpty()&&tiles.get(0).stats.length()>0)tiles.get(0).stats.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideFullControls);ui.postDelayed(hideFullControls,3500);
    }
    private void armRotation(){
        ui.removeCallbacks(rotationTick);
        rotation.reset(SystemClock.elapsedRealtime());
        if(started&&full>=0&&automatic&&rotationOrder().size()>1)ui.postDelayed(rotationTick,250);
    }
    private void toggleRotation(){
        automatic=!automatic;preferredAutomatic=automatic;saveRotationPrefs();armRotation();showFullControls();
    }
    private void chooseInterval(Runnable after){
        String[] labels=new String[RotationPolicy.INTERVALS.length];int checked=0;
        for(int i=0;i<labels.length;i++){
            labels[i]=RotationPolicy.INTERVALS[i]+" seconds";if(RotationPolicy.INTERVALS[i]==rotationSeconds)checked=i;
        }
        new AlertDialog.Builder(this).setTitle("Rotation interval").setSingleChoiceItems(labels,checked,(d,i)->{
            rotationSeconds=RotationPolicy.INTERVALS[i];saveRotationPrefs();d.dismiss();after.run();
        }).setNegativeButton("Cancel",null).show();
    }
    private void chooseFullMode(){
        ArrayList<Integer> order=selected();if(order.isEmpty()){toast("Select cameras first");return;}
        new AlertDialog.Builder(this).setTitle("Full-screen viewing")
            .setItems(new String[]{"Start manual scrolling","Start automatic rotation ("+rotationSeconds+"s)","Set rotation interval"},(d,i)->{
                if(i==2){chooseInterval(this::chooseFullMode);return;}
                preferredAutomatic=i==1;saveRotationPrefs();
                openFull(order.get(Math.min(page*count,order.size()-1)),preferredAutomatic);
            }).setNegativeButton("Cancel",null).show();
    }
    private void toggleDiagnostics(){
        displayDiagnostics=!displayDiagnostics;
        getSharedPreferences("viewer",MODE_PRIVATE).edit().putBoolean("displayDiagnostics",displayDiagnostics).apply();
        for(Tile tile:tiles)tile.stats.setVisibility(displayDiagnostics&&tile.stats.length()>0&&(!tile.fullscreen||(fullControls!=null&&fullControls.getVisibility()==View.VISIBLE))?View.VISIBLE:View.GONE);
    }
    private void displayOptions(){
        new AlertDialog.Builder(this).setTitle("Options").setMultiChoiceItems(new String[]{"Display diagnostics"},new boolean[]{displayDiagnostics},(d,i,checked)->{if(checked!=displayDiagnostics)toggleDiagnostics();}).setNegativeButton("Close",null).show();
    }
    private void fullOptions(){
        boolean wasAutomatic=automatic;automatic=false;ui.removeCallbacks(rotationTick);
        ArrayList<String> options=new ArrayList<>(Arrays.asList("Rotation interval","Reconnect camera"));
        if(!cameras.get(full).server())options.add(hd?"Quality: switch to SD":"Quality: switch to HD");
        final boolean[] nested={false};
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(cameras.get(full).name)
            .setItems(options.toArray(new String[0]),(d,i)->{
                if(i==0){
                    nested[0]=true;
                    String[] labels=new String[RotationPolicy.INTERVALS.length];int checked=0;
                    for(int j=0;j<labels.length;j++){
                        labels[j]=RotationPolicy.INTERVALS[j]+" seconds";
                        if(RotationPolicy.INTERVALS[j]==rotationSeconds)checked=j;
                    }
                    AlertDialog interval=new AlertDialog.Builder(this).setTitle("Rotation interval")
                        .setSingleChoiceItems(labels,checked,(sub,j)->{
                            rotationSeconds=RotationPolicy.INTERVALS[j];saveRotationPrefs();sub.dismiss();
                        }).setNegativeButton("Cancel",null).create();
                    interval.setOnDismissListener(sub->{if(started&&full>=0){automatic=wasAutomatic;armRotation();showFullControls();}});
                    interval.show();
                } else {
                    nested[0]=true;automatic=wasAutomatic;
                    if(i==2)hd=!hd;
                    render();
                }
            }).setNegativeButton("Close",null).create();
        dialog.setOnDismissListener(d->{if(!nested[0]&&started&&full>=0){automatic=wasAutomatic;armRotation();showFullControls();}});
        dialog.show();
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        if(full>=0&&welcomed&&started){
            int key=event.getKeyCode();
            if(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT||
                key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER||
                key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){
                if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
                    if(key==KeyEvent.KEYCODE_DPAD_LEFT)stepFull(-1);
                    else if(key==KeyEvent.KEYCODE_DPAD_RIGHT)stepFull(1);
                    else if(key==KeyEvent.KEYCODE_DPAD_UP)showFullControls();
                    else if(key==KeyEvent.KEYCODE_DPAD_DOWN)fullOptions();
                    else toggleRotation();
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
    private void renderFull(){
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(Color.BLACK);
        Tile tile=new Tile(cameras.get(full),hd,this::toggleRotation,0);
        tiles.add(tile);tile.frame.setPadding(0,0,0,0);
        tile.name.setVisibility(View.VISIBLE);tile.stats.setVisibility(View.GONE);
        root.addView(tile.frame,new FrameLayout.LayoutParams(-1,-1));
        fullControls=label("",16,INK);fullControls.setGravity(Gravity.CENTER);
        fullControls.setPadding(dp(15),dp(12),dp(15),dp(12));fullControls.setBackgroundColor(0xdd09131e);
        root.addView(fullControls,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        armRotation();setContentView(root);tile.frame.requestFocus();showFullControls();
    }
    private void render() {
        if(!started) return;
        stopTiles();
        ui.removeCallbacks(rotationTick);ui.removeCallbacks(hideFullControls);fullControls=null;
        if(full>=0&&full<cameras.size()){renderFull();return;}
        full=-1;
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20),dp(15),dp(20),dp(14)); root.setBackgroundColor(BG);
        LinearLayout bar=new LinearLayout(this); bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=label(full<0?"Paul\'s Portal":"Live camera",21,INK);
        title.setTypeface(null,android.graphics.Typeface.BOLD);
        bar.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button first;
        if(full>=0) {
            first=button("← Grid",()->{full=-1;hd=false;render();}); addButton(bar,first);
            if(!cameras.get(full).server()) addButton(bar,button(hd?"Quality: HD":"Quality: SD",()->{hd=!hd;render();}));
            addButton(bar,button("Reconnect",this::render));
        } else {
            first=button("Cameras ("+cameras.size()+"/12)",this::manageCameras); addButton(bar,first);
            addButton(bar,button("Options",this::displayOptions));
            addButton(bar,button("Select",this::chooseCameras));
            addButton(bar,button("Layout: "+count,this::chooseLayout));
            addButton(bar,button("Full screen",this::chooseFullMode));
            addButton(bar,button("Arrange",this::chooseArrange));
            ArrayList<Integer> active=selected(); int pages=Math.max(1,(active.size()+count-1)/count);
            page=Math.max(0,Math.min(page,pages-1));
            if(pages>1) addButton(bar,button("Page "+(page+1)+"/"+pages,()->{page=(page+1)%pages;render();}));
            addButton(bar,button("Reconnect",this::render)); addButton(bar,button("Help",this::help));
        }
        HorizontalScrollView toolbar=new HorizontalScrollView(this);toolbar.setHorizontalScrollBarEnabled(false);toolbar.setFillViewport(true);toolbar.addView(bar,new FrameLayout.LayoutParams(-2,-1));root.addView(toolbar,new LinearLayout.LayoutParams(-1,dp(49)));
        TextView sub=label(full>=0?(cameras.get(full).server()?"Server stream · RTSP/TCP":(hd?"Clear stream · may exceed device decoder capacity":"Standard · direct UID connection")):
            selected().size()+" selected   •   "+count+" visible at a time",13,MUTED);
        LinearLayout.LayoutParams subParams=new LinearLayout.LayoutParams(-1,-2);
        subParams.setMargins(0,dp(4),0,dp(9)); root.addView(sub,subParams);
        ArrayList<Integer> shown=new ArrayList<>();
        if(full>=0 && full<cameras.size()) shown.add(full);
        if(full<0) {
            ArrayList<Integer> active=selected(); int offset=page*count;
            for(int i=offset;i<Math.min(offset+count,active.size());i++) shown.add(active.get(i));
        }
        if(shown.isEmpty()) {
            LinearLayout empty=new LinearLayout(this); empty.setOrientation(LinearLayout.VERTICAL); empty.setGravity(Gravity.CENTER);
            TextView headline=label(cameras.isEmpty()?"Add your first camera":"No cameras selected",27,INK); empty.addView(headline);
            TextView info=label(cameras.isEmpty()?"Connect to the camera server through Tailscale.":"Choose which saved cameras to watch.",15,MUTED);
            info.setPadding(0,dp(10),0,dp(20)); empty.addView(info);
            empty.addView(button(cameras.isEmpty()?"Set up server":"Select cameras",cameras.isEmpty()?this::setupServer:this::chooseCameras));
            if(cameras.isEmpty())empty.addView(button("Add camera manually",this::manageCameras));
            root.addView(empty,new LinearLayout.LayoutParams(-1,0,1));
        } else {
            int slots=full>=0?1:count; int cols=slots<=2?slots:slots<=4?2:slots<=6?3:slots<=9?3:4;
            int rows=(slots+cols-1)/cols;
            GridLayout grid=new GridLayout(this); grid.setColumnCount(cols); grid.setRowCount(rows);
            grid.setUseDefaultMargins(false);
            for(int i=0;i<rows*cols;i++){
                View child;
                if(i<shown.size()) {
                    int idx=shown.get(i);
                    Tile tile=new Tile(cameras.get(idx),full>=0 && hd,()->{if(full<0)openFull(idx,preferredAutomatic);},i*500L);
                    tiles.add(tile); child=tile.frame;
                } else {
                    FrameLayout blank=new FrameLayout(this); blank.setBackground(shape(0xff0c1a26,0xff1b3242,8));
                    if(i<slots) { TextView note=label("No camera selected",13,MUTED); note.setGravity(Gravity.CENTER); blank.addView(note,new FrameLayout.LayoutParams(-1,-1)); }
                    child=blank;
                }
                GridLayout.LayoutParams p=new GridLayout.LayoutParams(GridLayout.spec(i/cols,1,1f),GridLayout.spec(i%cols,1,1f));
                p.width=0;p.height=0;p.setMargins(dp(4),dp(4),dp(4),dp(4));p.setGravity(Gravity.FILL); grid.addView(child,p);
            }
            root.addView(grid,new LinearLayout.LayoutParams(-1,0,1));
        }
        TextView footer=label(full>=0?"Back returns to the grid.":"D-pad: navigate   •   OK: enlarge camera   •   Start with 1 camera, then increase layout size.",12,MUTED);
        footer.setPadding(0,dp(8),0,0); root.addView(footer);
        setContentView(root); first.requestFocus();
    }
    private boolean save() {
        if(storageReadable && store.save(cameras,count)) return true;
        toast("Could not save safely to device storage. Check storage and retry."); return false;
    }
    private void manageCameras() {
        ArrayList<String> options=new ArrayList<>();
        options.add("Manual server presets (3 streams)");
        options.add("Portal address / sync cameras");
        options.add("+ Add RTSP stream");
        options.add("+ Add direct UID camera");
        for(CameraSync.Camera camera:cameras) options.add(camera.name+(camera.server()?" · Server":" · UID")+(camera.selected?" · selected":""));
        new AlertDialog.Builder(this).setTitle("Manage cameras").setItems(options.toArray(new String[0]),(d,i)->{
            if(i==0){setupServer();return;}
            if(i==1){stopTiles(); full=-1; hd=false; welcomed=false; portalWelcome=new PortalWelcome(this,this::openPortal,this::syncPortal);portalWelcome.show();return;}
            if(i<4 && cameras.size()>=12){toast("Remove an existing camera first.");return;}
            if(i==2){editServerCamera(-1);return;}
            if(i==3){editCamera(-1);return;}
            int index=i-4;
            if(cameras.get(index).server()) editServerCamera(index); else editCamera(index);
        }).setNegativeButton("Close",null).show();
    }
    private EditText field(LinearLayout form,String caption,String value,int type) {
        TextView title=label(caption,14,MUTED); title.setPadding(0,dp(7),0,0);form.addView(title);
        EditText e=new EditText(this);e.setText(value); e.setInputType(type);e.setSingleLine(true);
        e.setTextColor(INK);e.setSelectAllOnFocus(true);form.addView(e,new LinearLayout.LayoutParams(-1,-2)); return e;
    }
    private void setupServer() {
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(22),dp(5),dp(22),dp(10));
        EditText host=field(form,"Server Tailscale IPv4 address or hostname","",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        EditText port=field(form,"RTSP port","8554",InputType.TYPE_CLASS_NUMBER);
        TextView note=label("Adds the three existing Standard streams (1212A, 510A, 510WA) without camera logins. Existing cameras are kept.",14,MUTED);form.addView(note);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Set up camera server").setView(form).setNegativeButton("Cancel",null).setPositiveButton("Add streams",null).create();
        dialog.setOnShowListener(x->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String[] urls;
            try{urls=ServerStreams.presets(host.getText().toString(),port.getText().toString());}
            catch(IllegalArgumentException e){host.setError("Enter a valid host and port");return;}
            String[] names={"RLC-1212A","RLC-510A","RLC-510WA"};
            ArrayList<CameraSync.Camera> previous=new ArrayList<>(cameras);
            ArrayList<CameraSync.Camera> next=new ArrayList<>(cameras);
            for(int i=0;i<urls.length;i++){
                boolean exists=false;
                for(CameraSync.Camera c:next)if(c.rtsp.equals(urls[i])){exists=true;break;}
                if(!exists)next.add(new CameraSync.Camera(names[i],"","","",true,urls[i],"","",true));
            }
            if(next.size()>12){toast("Not enough room for all three streams. Remove unused cameras.");return;}
            cameras=next;
            if(!save()){cameras=previous;return;}
            dialog.dismiss();full=-1;hd=false;page=0;render();
        }));
        dialog.show();
    }
    private void editServerCamera(int index) {
        CameraSync.Camera old=index>=0?cameras.get(index):null;
        if(old!=null && old.managed()){
            new AlertDialog.Builder(this).setTitle(old.name).setMessage("This camera is managed by your portal dashboard. Rename or remove it there, then sync again. Use Select to hide it from your grid.").setPositiveButton("OK",null).show();
            return;
        }
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(22),dp(5),dp(22),dp(10));
        EditText name=field(form,"Camera name",old==null?"":old.name,InputType.TYPE_CLASS_TEXT);
        EditText url=field(form,"RTSP URL (from your server)",old==null?"rtsp://":old.rtsp,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle(old==null?"Add server stream":"Edit "+old.name).setView(form).setNegativeButton("Cancel",null).setPositiveButton("Save & view",null);
        if(old!=null)builder.setNeutralButton("Remove",(d,w)->new AlertDialog.Builder(this).setTitle("Remove "+old.name+"?")
            .setMessage("Removes only the saved viewer entry. The server will keep publishing.").setNegativeButton("Cancel",null)
            .setPositiveButton("Remove",(a,b)->{cameras.remove(index);if(!save()){cameras.add(index,old);return;}full=-1;page=0;render();}).show());
        AlertDialog dialog=builder.create();
        dialog.setOnShowListener(x->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String n=name.getText().toString().trim(),u=url.getText().toString().trim();
            if(n.isEmpty()){name.setError("Enter a name");return;}
            if(!ServerStreams.valid(u)){url.setError("Enter an RTSP URL with host and stream path");return;}
            for(int i=0;i<cameras.size();i++)if(i!=index&&cameras.get(i).rtsp.equals(u)){url.setError("Stream already saved");return;}
            CameraSync.Camera next=new CameraSync.Camera(n,"","","",old==null||old.selected,u);
            if(old==null){if(cameras.size()>=12)return;cameras.add(next);}else cameras.set(index,next);
            if(!save()){if(old==null)cameras.remove(cameras.size()-1);else cameras.set(index,old);return;}
            dialog.dismiss();full=-1;hd=false;page=0;render();
        }));
        dialog.show();
    }
    private void editCamera(int index) {
        CameraSync.Camera old=index>=0?cameras.get(index):null;
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(22),dp(5),dp(22),dp(10));
        EditText name=field(form,"Camera name",old==null?"":old.name,InputType.TYPE_CLASS_TEXT);
        EditText uid=field(form,"Device UID (from Reolink Device Info)",old==null?"":old.uid,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        EditText user=field(form,"Camera username (not your Reolink account email)",old==null?"admin":old.user,InputType.TYPE_CLASS_TEXT);
        EditText pass=field(form,"Camera password",old==null?"":old.password,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle(old==null?"Add remote camera":"Edit "+old.name)
            .setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save & view",null);
        if(old!=null)builder.setNeutralButton("Remove",(d,w)->new AlertDialog.Builder(this).setTitle("Remove "+old.name+"?")
            .setMessage("This removes only the saved connection from the Fire TV.").setNegativeButton("Cancel",null)
            .setPositiveButton("Remove",(a,b)->{cameras.remove(index); if(!save()){cameras.add(index,old);return;}full=-1;page=0;render();}).show());
        AlertDialog dialog=builder.create();
        dialog.setOnShowListener(x->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String n=name.getText().toString().trim(), id=uid.getText().toString().trim().toUpperCase(Locale.ROOT);
            String u=user.getText().toString().trim(), p=pass.getText().toString();
            if(n.isEmpty()){name.setError("Enter a name");return;}
            if(!id.matches("[A-Z0-9]{10,40}")){uid.setError("Enter the UID from Device Info (letters/numbers)");return;}
            if(u.isEmpty()){user.setError("Enter camera username");return;}
            for(int i=0;i<cameras.size();i++) if(i!=index&&!cameras.get(i).server()&&cameras.get(i).uid.equals(id)){uid.setError("Camera already saved");return;}
            CameraSync.Camera next=new CameraSync.Camera(n,id,u,p,old==null||old.selected);
            if(old==null){if(cameras.size()>=12)return;cameras.add(next);}else cameras.set(index,next);
            if(!save()){if(old==null)cameras.remove(cameras.size()-1);else cameras.set(index,old);return;}
            dialog.dismiss(); full=-1; page=0; render();
        }));
        dialog.show();
    }
    private void chooseCameras() {
        if(cameras.isEmpty()){manageCameras();return;}
        String[] names=new String[cameras.size()]; boolean[] checks=new boolean[cameras.size()];
        for(int i=0;i<cameras.size();i++){names[i]=cameras.get(i).name;checks[i]=cameras.get(i).selected;}
        new AlertDialog.Builder(this).setTitle("Select cameras to watch").setMultiChoiceItems(names,checks,(d,i,on)->checks[i]=on)
            .setNegativeButton("Cancel",null).setPositiveButton("Apply",(d,w)->{
                boolean[] previous=new boolean[cameras.size()];
                for(int i=0;i<checks.length;i++){previous[i]=cameras.get(i).selected;cameras.get(i).selected=checks[i];}
                if(!save()){for(int i=0;i<checks.length;i++)cameras.get(i).selected=previous[i];return;} page=0;render();
            }).show();
    }
    private void chooseArrange(){
        ArrayList<Integer> order=selected();
        if(order.size()<2){toast("Select at least two cameras first.");return;}
        String[] positions=new String[order.size()];
        for(int i=0;i<positions.length;i++)positions[i]="Position "+(i+1)+" — "+cameras.get(order.get(i)).name;
        new AlertDialog.Builder(this).setTitle("Choose camera to move").setItems(positions,(d,from)->{
            new AlertDialog.Builder(this).setTitle("Swap with which position?").setItems(positions,(dest,to)->{
                if(from==to)return;
                LayoutOrder.swap(cameras,order,from,to);
                if(!save()){LayoutOrder.swap(cameras,order,from,to);return;}
                page=to/count;render();
            }).setNegativeButton("Cancel",null).show();
        }).setNegativeButton("Cancel",null).show();
    }
    private void chooseLayout() {
        String[] choices=new String[12];for(int i=0;i<12;i++)choices[i]=(i+1)+(i==0?" camera":" cameras");
        new AlertDialog.Builder(this).setTitle("How many cameras at once?").setSingleChoiceItems(choices,count-1,(d,i)->{
            int previous=count;count=i+1;if(!save()){count=previous;return;}d.dismiss();page=0;render();
        }).setNegativeButton("Cancel",null).show();
    }
    private void help() {
        new AlertDialog.Builder(this).setTitle("Paul’s Portal V1.4")
            .setMessage("1. Connect Tailscale on the TV.\n2. The welcome screen syncs automatically. Use Portal address to change the server or port if needed.\n3. Begin with one Standard stream, then increase the layout.\n4. Add additional RTSP streams individually, or direct UID cameras using their own credentials.\n\nServer streams use TCP and retry independently. Quality is controlled by the server; enlargement doesn't request HD. No recording or audio. This unofficial beta is for private-network testing.\n\nSource: github.com/pilots54/Reolink-viewer-")
            .setPositiveButton("OK",null).show();
    }
    private final class Tile {
        final FrameLayout frame; final TextureView texture; final TextView status; final TextView stats; final TextView name; final boolean fullscreen;
        Session session; ServerPlayer serverPlayer; boolean disposed=false;
        Tile(CameraSync.Camera camera,boolean high,Runnable tap,long delayMs) {
            fullscreen=full>=0;
            frame=new FrameLayout(MainActivity.this);frame.setBackground(focusBg(true));frame.setPadding(dp(3),dp(3),dp(3),dp(3));
            frame.setFocusable(true);frame.setClickable(true);frame.setOnClickListener(v->tap.run());
            texture=new TextureView(MainActivity.this);texture.setFocusable(false);
            frame.addView(texture,new FrameLayout.LayoutParams(-1,-1));
            status=label("Connecting…",13,INK);status.setGravity(Gravity.CENTER);status.setPadding(dp(8),dp(5),dp(8),dp(5));
            status.setBackgroundColor(0xaa09131e);
            FrameLayout.LayoutParams middle=new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER);frame.addView(status,middle);
            name=label(camera.name,14,INK);name.setPadding(dp(9),dp(5),dp(9),dp(5));name.setBackgroundColor(0xd0122939);
            frame.addView(name,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
            stats=label("",12,INK); stats.setPadding(dp(6),dp(3),dp(6),dp(3)); stats.setBackgroundColor(0xaa09131e);
            frame.addView(stats,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.RIGHT)); stats.setVisibility(View.GONE);
            texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener(){
                @Override public void onSurfaceTextureAvailable(SurfaceTexture tex,int w,int h){
                    if(disposed)return;
                    ui.postDelayed(()->{
                    if(disposed||!texture.isAvailable()||texture.getSurfaceTexture()!=tex)return;
                    if(camera.server()){
                        serverPlayer=new ServerPlayer(MainActivity.this,new Surface(tex),camera.rtsp,
                            s->{if(!disposed){status.setText(s);status.setVisibility(s.isEmpty()?View.GONE:View.VISIBLE);}},
                            line->{if(!disposed){stats.setText(line);stats.setVisibility(displayDiagnostics&&(!fullscreen||(fullControls!=null&&fullControls.getVisibility()==View.VISIBLE))?View.VISIBLE:View.GONE);}});
                        serverPlayer.start();return;
                    }
                    if(!NATIVE_OK){status.setText("UID engine unavailable on this device");return;}
                    session=new Session(camera,new Surface(tex),high,s->{
                        if(!disposed){status.setText(s);status.setVisibility(s.isEmpty()?View.GONE:View.VISIBLE);}
                    },line->{if(!disposed){stats.setText(line);stats.setVisibility(displayDiagnostics&&(!fullscreen||(fullControls!=null&&fullControls.getVisibility()==View.VISIBLE))?View.VISIBLE:View.GONE);}},
                    reason->{if(!disposed&&high&&hd&&full>=0){hd=false;toast(reason+" Switching to SD.");render();}});
                    session.start();
                    },delayMs);
                }
                @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s,int w,int h){}
                @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s){stop();return true;}
                @Override public void onSurfaceTextureUpdated(SurfaceTexture s){if(serverPlayer!=null)serverPlayer.frameDisplayed();if(!disposed&&fullscreen&&full>=0)rotation.frame(SystemClock.elapsedRealtime());}
            });
        }
        void stop(){disposed=true;if(serverPlayer!=null){serverPlayer.stop();serverPlayer=null;}if(session!=null){session.stop();session=null;}}
    }
    private interface Status { void update(String text); }
    public static final class Session {
        private final CameraSync.Camera camera; private final Surface surface; private final boolean hd;
        private final Status status, stats, hdFallback; private final Handler ui=new Handler(Looper.getMainLooper());
        private volatile boolean running=true,sourceEnded=false,refreshRequested=false;
        private MediaCodec codec; private int codecKind,width,height;
        private int decodedWidth=0,decodedHeight=0;
        private volatile int generation=0;
        private int decoderGeneration=-1;
        private volatile long healthySinceNs=0;
        private volatile boolean autoKnown=false;
        private volatile boolean playing=false; private boolean waitKey=true;
        private long pts=0;
        private final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        private final LiveQueue queue=new LiveQueue();
        private final AtomicInteger inputFrames=new AtomicInteger(), sourceSamples=new AtomicInteger(), mediaErrors=new AtomicInteger();
        private final AtomicLong sourceAdvanceUs=new AtomicLong(), inputBytes=new AtomicLong();
        private volatile String connectionMode="UID";
        private final LiveLag lag=new LiveLag();
        private volatile int stalls=0,decoderResets=0;
        private volatile long connectedNs=0;
        private long lastResetNs=0;
        private int failedDecoderAttempts=0;
        private volatile String refreshReason="";
        private volatile long firstVideoNs=0,lastVideoNs=0;
        private volatile int sourceWidth=0,sourceHeight=0,sourceFps=0,sourceCodec=0,retries=0;
        private long lastRenderNs=0;
        private boolean stallShown=false;
        private int rendered=0, droppedOutput=0;
        private long reportTime=System.nanoTime();
        Session(CameraSync.Camera c,Surface s,boolean high,Status listener,Status statistics,Status fallback){
            camera=c;surface=s;hd=high;status=listener;stats=statistics;hdFallback=fallback;
        }
        private native String nativePlay(String uid,String username,String password,boolean hd,boolean preferDirect);
        public boolean isRunning(){return running&&!refreshRequested;}
        public void onNativeConnectionMode(String mode){connectionMode=mode;if("Auto UID".equals(mode))autoKnown=true;}
        public void onNativeStreamInfo(int w,int h,int fps){sourceWidth=w;sourceHeight=h;sourceFps=fps;}
        public void onNativeMediaError(){mediaErrors.incrementAndGet();queue.reset();}
        public void onNativeKeyTime(long epoch){lag.key(epoch,System.currentTimeMillis(),System.nanoTime()/1000);}
        private void refresh(String reason){
            if(running&&!refreshRequested){refreshReason=reason;refreshRequested=true;}
        }
        public void onNativeStatus(String s){ui.post(()->status.update(s));}
        // UID reception must not wait on MediaCodec or the Surface.
        void start(){
            new Thread(this::decodeLoop,"live-decoder").start();
            new Thread(()->{
                try {
                    String result="";
                    int attempts=0;
                    // If automatic discovery previously worked, avoid repeatedly
                    // spending the direct-discovery timeout on this tile.
                    while(running){
                        firstVideoNs=0;lastVideoNs=0;healthySinceNs=0;
                        sourceWidth=0;sourceHeight=0;sourceFps=0;sourceCodec=0;
                        lag.reset();queue.reset();generation++;
                        refreshRequested=false;connectedNs=System.nanoTime();
                        result=nativePlay(camera.uid,camera.user,camera.password,hd,!autoKnown&&attempts==0);
                        if(!running)break;
                        boolean refresh=refreshRequested;
                        if(healthySinceNs>0&&System.nanoTime()-healthySinceNs>=60_000_000_000L)attempts=0;
                        if(!RecoveryPolicy.retry(hd,attempts,refresh,result))break;
                        attempts=Math.min(attempts+1,1000);retries++;queue.reset();playing=false;
                        generation++;
                        lag.reset();firstVideoNs=0;lastVideoNs=0;
                        long delay=RecoveryPolicy.delayMs(attempts);
                        onNativeStatus((refresh?refreshReason:"Stream interrupted")+" · retry "+attempts+" in "+delay/1000.0+"s…");
                        try{long until=System.nanoTime()+delay*1_000_000L;while(running&&System.nanoTime()<until)Thread.sleep(100);}
                        catch(InterruptedException e){Thread.currentThread().interrupt();break;}
                    }
                    if(running){
                        if(hd){final String why=result==null||result.isEmpty()?"HD stream ended.":result;ui.post(()->hdFallback.update(why));}
                        else onNativeStatus(result==null||result.isEmpty()?"Stream ended. Select Reconnect.":result);
                    }
                } catch(Throwable e){if(running){if(hd)ui.post(()->hdFallback.update("HD connection error."));else onNativeStatus("Unexpected connection error. Select Reconnect.");}}
                finally {sourceEnded=true;queue.close();}
            },"uid-receiver").start();
        }
        void stop(){running=false;queue.close();}
        private void releaseCodec(){
            decodedWidth=0;decodedHeight=0;
            if(codec!=null){try{codec.stop();}catch(Exception ignored){}try{codec.release();}catch(Exception ignored){}codec=null;}
        }
        private static int startCode(byte[] data,int i){
            if(i+3<data.length&&data[i]==0&&data[i+1]==0&&data[i+2]==0&&data[i+3]==1)return 4;
            if(i+2<data.length&&data[i]==0&&data[i+1]==0&&data[i+2]==1)return 3;
            return 0;
        }
        private static void setCodecData(MediaFormat f,byte[] bytes,int kind){
            byte[] sps=null,pps=null;ByteArrayOutputStream hevc=new ByteArrayOutputStream();
            boolean vps=false,s=false,p=false;
            for(int i=0;i<bytes.length-3;){
                int n=startCode(bytes,i);if(n==0){i++;continue;}
                int start=i+n;if(start>=bytes.length)break;
                int end=start+1;while(end<bytes.length&&startCode(bytes,end)==0)end++;
                int type=kind==264?(bytes[start]&31):((bytes[start]&0x7e)>>1);
                if(kind==264&&type==7)sps=Arrays.copyOfRange(bytes,i,end);
                if(kind==264&&type==8)pps=Arrays.copyOfRange(bytes,i,end);
                if(kind==265&&(type==32||type==33||type==34)){
                    hevc.write(bytes,i,end-i);vps|=type==32;s|=type==33;p|=type==34;
                }
                i=end;
            }
            if(sps!=null&&pps!=null){f.setByteBuffer("csd-0",ByteBuffer.wrap(sps));f.setByteBuffer("csd-1",ByteBuffer.wrap(pps));}
            if(vps&&s&&p)f.setByteBuffer("csd-0",ByteBuffer.wrap(hevc.toByteArray()));
        }
        // Drain decoded frames without automatically discarding every output burst.
        private boolean drain() {
            if(codec==null)return false;
            boolean displayed=false;
            for(int i=0;i<12;i++) {
                int o=codec.dequeueOutputBuffer(info,0);
                if(o>=0){
                    long now=System.nanoTime();
                    // PTS tracks local monotonic receive/feed time, not wall clock.
                    // Avoid flushing every output when a short burst arrives.
                    // If decoding itself is >900ms late, skip the stale output.
                    if(info.presentationTimeUs>0 && now/1000-info.presentationTimeUs>900_000L){
                        codec.releaseOutputBuffer(o,false);droppedOutput++;continue;
                    }
                    codec.releaseOutputBuffer(o,true);
                    displayed=true;rendered++;lastRenderNs=now;stallShown=false;failedDecoderAttempts=0;
                    if(healthySinceNs==0)healthySinceNs=now;
                } else if(o==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    MediaFormat format=codec.getOutputFormat();
                    if(format.containsKey(MediaFormat.KEY_WIDTH)&&format.containsKey(MediaFormat.KEY_HEIGHT)){
                        decodedWidth=format.getInteger(MediaFormat.KEY_WIDTH);decodedHeight=format.getInteger(MediaFormat.KEY_HEIGHT);
                        if(format.containsKey("crop-left")&&format.containsKey("crop-right"))decodedWidth=format.getInteger("crop-right")-format.getInteger("crop-left")+1;
                        if(format.containsKey("crop-top")&&format.containsKey("crop-bottom"))decodedHeight=format.getInteger("crop-bottom")-format.getInteger("crop-top")+1;
                    }
                    continue;
                } else if(o==MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED)continue;
                else break;
            }
            if(displayed&&!playing){playing=true;onNativeStatus("");}
            return displayed;
        }
        private void configure(LiveQueue.Frame f) throws Exception {
            releaseCodec();
            String mime=f.codec==264?MediaFormat.MIMETYPE_VIDEO_AVC:MediaFormat.MIMETYPE_VIDEO_HEVC;
            MediaFormat format=MediaFormat.createVideoFormat(mime,f.width,f.height);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,Math.max(f.data.length,Math.max(262144,Math.min(16*1024*1024,f.width*f.height))));
            format.setInteger(MediaFormat.KEY_PRIORITY,0);
            setCodecData(format,f.data,f.codec);
            if(hd){
                String decoder=new MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format);
                if(decoder==null)throw new IllegalArgumentException("Unsupported HD format");
                codec=MediaCodec.createByCodecName(decoder);
            }else codec=MediaCodec.createDecoderByType(mime);
            if(android.os.Build.VERSION.SDK_INT>=30){
                try {
                    if(codec.getCodecInfo().getCapabilitiesForType(mime).isFeatureSupported("low-latency"))
                        format.setInteger("low-latency",1);
                }catch(Exception ignored){}
            }
            codec.configure(format,surface,null,0);codec.start();
            codecKind=f.codec;width=f.width;height=f.height;waitKey=true;
        }
        private void feed(LiveQueue.Frame f) throws Exception {
            if(f.width<=0||f.height<=0||f.width>8192||f.height>8192)throw new IllegalArgumentException();
            if(f.reset||codec==null||codecKind!=f.codec||width!=f.width||height!=f.height){
                if(!f.key){queue.reset();waitKey=true;return;}
                configure(f);
            }
            drain();
            if(waitKey&&!f.key)return;
            int index=-1;
            long end=System.nanoTime()+100_000_000L;
            while(running&&index<0&&System.nanoTime()<end){
                index=codec.dequeueInputBuffer(3000);
                if(index<0)drain();
            }
            if(index<0){recoverDecoder("Decoder input blocked");return;}
            ByteBuffer input=codec.getInputBuffer(index);
            if(input==null||f.data.length>input.capacity()){
                recoverDecoder("Decoder input buffer too small");return;
            }
            input.clear();input.put(f.data);
            pts=Math.max(pts+1,f.receivedNs/1000);
            codec.queueInputBuffer(index,0,f.data.length,pts,f.key?MediaCodec.BUFFER_FLAG_KEY_FRAME:0);
            waitKey=false;
            drain();
        }
        private void reportStats(){
            long now=System.nanoTime();long elapsed=now-reportTime;
            if(elapsed<2_000_000_000L)return;
            float dt=elapsed/1e9f;
            int input=inputFrames.getAndSet(0),out=rendered,dropped=queue.takeDrops()+droppedOutput;
            rendered=0;droppedOutput=0;reportTime=now;
            long advance=sourceAdvanceUs.getAndSet(0), bytes=inputBytes.getAndSet(0);
            int samples=sourceSamples.getAndSet(0), errors=mediaErrors.getAndSet(0);
            String speed=samples>=2?String.format(Locale.US," · %.1fx source",advance/(dt*1_000_000.0)):"";
            String line=String.format(Locale.US,"%s · %.0f kbps\n%.0f in · %.0f out fps%s",connectionMode,bytes*8/(dt*1000),input/dt,out/dt,speed);
            line+="\n"+(hd?"Main requested":"Sub requested")+(sourceCodec>0?" · H"+sourceCodec:"");
            if(sourceWidth>0&&sourceHeight>0)line+=" · header "+sourceWidth+"×"+sourceHeight+(sourceFps>0?" / "+sourceFps+"fps":"");
            if(decodedWidth>0&&decodedHeight>0)line+="\nDecoded "+decodedWidth+"×"+decodedHeight;
            if(dropped>0||errors>0||retries>0||stalls>0||decoderResets>0)line+="\n"+dropped+" drops · "+errors+" errors · "+retries+" retries · "+stalls+" stalls / "+decoderResets+" resets";
            long growth=lag.growthMs(now/1000), age=lag.ageMs(now/1000);
            if(growth>=0)line+=String.format(Locale.US,"\nLag growth %.1fs",growth/1000.0);
            if(age!=Long.MIN_VALUE)line+=String.format(Locale.US," · key since %.1fs",age/1000.0);
            long last=lastVideoNs;
            if(last==0&&now-connectedNs>2_000_000_000L&&connectedNs>0)line+="\nWaiting for first video";
            if(last>0&&now-last>2_000_000_000L)line+=String.format(Locale.US,"\nNo input %.1fs",(now-last)/1e9);
            else if(last>0&&lastRenderNs>0&&now-lastRenderNs>2_000_000_000L)line+="\nDecoder stalled";
            final String display=line;
            ui.post(()->{if(running)stats.update(display);});
        }
        private void recoverDecoder(String reason){
            long now=System.nanoTime();
            releaseCodec();queue.reset();waitKey=true;playing=false;
            if(now-lastResetNs<750_000_000L)return;
            lastResetNs=now;decoderResets++;failedDecoderAttempts++;
            onNativeStatus(reason+" · waiting for keyframe…");
            // A new stream starts with a fresh keyframe; do not kill the tile.
            if(failedDecoderAttempts>=2){failedDecoderAttempts=0;refresh("Decoder recovery");}
        }
        private void decodeLoop(){
            try {
                while(running&&!sourceEnded&&surface.isValid()){
                    try{
                        if(decoderGeneration!=generation){releaseCodec();decoderGeneration=generation;waitKey=true;playing=false;lastRenderNs=0;stallShown=false;failedDecoderAttempts=0;}
                        drain();
                        LiveQueue.Frame f=queue.poll(System.nanoTime());
                        if(f!=null)feed(f);
                        else queue.waitForData(8);
                        reportStats();
                        long now=System.nanoTime();
                        if(playing&&!stallShown&&lastRenderNs>0&&now-lastRenderNs>2_500_000_000L){
                            stalls++;stallShown=true;playing=false;healthySinceNs=0;
                            onNativeStatus(lastVideoNs>0&&now-lastVideoNs>2_000_000_000L?"Waiting for live data…":"Waiting for decoder…");
                        }
                        if(!refreshRequested&&firstVideoNs>0&&now-firstVideoNs>5_000_000_000L&&lastVideoNs>0&&now-lastVideoNs<2_000_000_000L&&
                            (lastRenderNs==0||now-lastRenderNs>5_000_000_000L)&&now-lastResetNs>5_000_000_000L){
                            recoverDecoder("Decoder stalled");
                        }
                    }catch(InterruptedException e){throw e;}
                    catch(Exception e){
                        if(!running||sourceEnded)break;
                        recoverDecoder("Decoder restart ("+e.getClass().getSimpleName()+")");
                        Thread.sleep(250);
                    }
                }
            }catch(InterruptedException e){Thread.currentThread().interrupt();}
            finally {running=false;queue.close();releaseCodec();surface.release();}
        }
        public boolean onNativeFrame(byte[] data,int w,int h,int kind,boolean key,long cameraPts) {
            if(!running||sourceEnded||refreshRequested)return false;
            long arrival=System.nanoTime();
            if(firstVideoNs==0)firstVideoNs=arrival;
            lastVideoNs=arrival;sourceCodec=kind;
            inputFrames.incrementAndGet();
            inputBytes.addAndGet(data.length);
            long delta=lag.sample(cameraPts,arrival/1000);
            if(delta>0){sourceAdvanceUs.addAndGet(delta);sourceSamples.incrementAndGet();}
            // Refresh both qualities, only for sustained growth after startup.
            // The keyframe epoch estimate, when valid, takes priority over PTS.
            if(arrival-firstVideoNs>10_000_000_000L&&lag.shouldRefresh(arrival/1000)){
                refresh("Live delay growing");return false;
            }
            queue.offer(data,w,h,kind,key,arrival);
            return true;
        }
    }
}

