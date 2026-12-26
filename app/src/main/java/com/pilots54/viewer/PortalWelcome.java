// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

final class PortalWelcome {
    interface Sync { boolean complete(CameraSync.Registry registry, boolean openAfter); }
    private final Activity activity;
    private final Runnable open;
    private final Sync sync;
    private final SharedPreferences prefs;
    private ImageView photo;
    private TextView status;
    private Button syncButton;
    private volatile boolean closed;
    private int photoGeneration;
    private boolean synced;
    PortalWelcome(Activity activity,Runnable open,Sync sync){
        this.activity=activity;this.open=open;this.sync=sync;
        prefs=activity.getSharedPreferences("portal-settings",Activity.MODE_PRIVATE);
    }
    private String portalOrigin(){return PortalDefaults.origin(prefs.getString("origin",null));}
    private int portalPort(){return PortalDefaults.port(prefs.contains("port")?prefs.getInt("port",PortalDefaults.RTSP_PORT):null);}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private TextView text(String s,int size,int color){
        TextView v=new TextView(activity);v.setText(s);v.setTextSize(size);v.setTextColor(color);v.setGravity(Gravity.CENTER);return v;
    }
    private GradientDrawable fill(int color,int stroke){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(8));if(stroke!=0)d.setStroke(dp(2),stroke);return d;
    }
    private Button button(String caption,Runnable action){
        Button b=new Button(activity);b.setText(caption);b.setAllCaps(false);b.setTextColor(Color.WHITE);b.setTextSize(15);
        StateListDrawable states=new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},fill(0xff245465,0xff4cdbc2));states.addState(new int[]{},fill(0xff183146,0xff5d788b));
        b.setBackground(states);b.setPadding(dp(18),0,dp(18),0);b.setFocusable(true);b.setOnClickListener(v->action.run());return b;
    }
    void show(){
        closed=false;
        FrameLayout root=new FrameLayout(activity);root.setBackgroundColor(0xff09131e);
        photo=new ImageView(activity);photo.setScaleType(ImageView.ScaleType.FIT_CENTER);photo.setContentDescription("Family photograph");
        root.addView(photo,new FrameLayout.LayoutParams(-1,-1));
        View topShade=new View(activity);topShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xe809131e,0x8009131e,0x0009131e}));
        root.addView(topShade,new FrameLayout.LayoutParams(-1,dp(120),Gravity.TOP));
        TextView title=text("Paul's Portal",36,Color.WHITE);title.setTypeface(null,Typeface.BOLD);title.setShadowLayer(dp(4),0,dp(2),Color.BLACK);
        FrameLayout.LayoutParams titleP=new FrameLayout.LayoutParams(-1,-2,Gravity.TOP);titleP.topMargin=dp(22);root.addView(title,titleP);
        LinearLayout footer=new LinearLayout(activity);footer.setOrientation(LinearLayout.VERTICAL);footer.setGravity(Gravity.CENTER);footer.setPadding(dp(16),dp(24),dp(16),dp(16));
        footer.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x0009131e,0xdd09131e,0xff09131e}));
        TextView dedication=text("Made for Dad - Christmas 2026",23,Color.WHITE);dedication.setTypeface(null,Typeface.BOLD);dedication.setShadowLayer(dp(3),0,dp(2),Color.BLACK);
        footer.addView(dedication,new LinearLayout.LayoutParams(-1,-2));
        status=text("",13,0xffd1dee8);footer.addView(status,new LinearLayout.LayoutParams(-1,dp(24)));
        LinearLayout actions=new LinearLayout(activity);actions.setGravity(Gravity.CENTER);
        syncButton=button("Sync & open cameras",()->{if(synced)open.run();else syncNow(true);});
        Button saved=button("Open saved cameras",open), setup=button("Portal address",this::configure);
        for(Button b:new Button[]{syncButton,saved,setup}){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,dp(42));p.setMargins(dp(5),0,dp(5),0);actions.addView(b,p);}
        footer.addView(actions,new LinearLayout.LayoutParams(-1,-2));
        root.addView(footer,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        activity.setContentView(root);
        if(portalOrigin().isEmpty())setup.requestFocus();else syncButton.requestFocus();
        loadPhoto();
        if(!portalOrigin().isEmpty())syncNow(false);
    }
    void close(){closed=true;++photoGeneration;}
    private static String strictString(JSONObject object,String key) throws Exception{
        Object value=object.get(key);
        if(!(value instanceof String))throw new IllegalArgumentException("Invalid camera field");
        return (String)value;
    }
    private static int strictInt(JSONObject object,String key) throws Exception{
        Object value=object.get(key);
        if(!(value instanceof Integer)&&!(value instanceof Long))throw new IllegalArgumentException("Invalid frame rate");
        long n=((Number)value).longValue();
        if(n<1||n>120)throw new IllegalArgumentException("Invalid frame rate");
        return (int)n;
    }
    private void configure(){
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(22),dp(8),dp(22),dp(16));
        TextView caption=text("Private HTTPS address of your dashboard",14,0xffd1dee8);form.addView(caption);
        EditText address=new EditText(activity);address.setSingleLine(true);address.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);address.setText(portalOrigin());address.setHint("https://your-server.ts.net");form.addView(address);
        form.addView(text("RTSP port",14,0xffd1dee8));
        EditText port=new EditText(activity);port.setSingleLine(true);port.setInputType(InputType.TYPE_CLASS_NUMBER);port.setText(Integer.toString(portalPort()));form.addView(port);
        AlertDialog dialog=new AlertDialog.Builder(activity).setTitle("Connect to Paul's Portal").setView(form).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String url;int p;
            try{url=CameraSync.origin(address.getText().toString());}
            catch(Exception e){address.setError("Enter an HTTPS dashboard address");return;}
            try{p=Integer.parseInt(port.getText().toString());if(p<1||p>65535)throw new IllegalArgumentException();}
            catch(Exception e){port.setError("Enter a valid port");return;}
            prefs.edit().putString("origin",url).putInt("port",p).apply();
            dialog.dismiss();syncButton.setEnabled(true);synced=false;syncButton.setText("Sync & open cameras");loadPhoto();syncNow(false);
        }));
        dialog.show();
    }
    private static byte[] fetch(String base,String path,int limit) throws Exception{
        HttpsURLConnection c=(HttpsURLConnection)new URL(base+path).openConnection();
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(3500);c.setReadTimeout(3500);c.setUseCaches(false);
        try {
            if(c.getResponseCode()!=200)throw new IllegalStateException("HTTP error");
            if(c.getContentLength()>limit)throw new IllegalStateException("Response too large");
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[8192];int n;
                long deadline=System.nanoTime()+8_000_000_000L;
                while((n=in.read(b))!=-1){if(out.size()+n>limit||System.nanoTime()>deadline)throw new IllegalStateException("Response limit");out.write(b,0,n);}
                if(c.getContentLength()>=0 && out.size()!=c.getContentLength())throw new IllegalStateException("Incomplete response");
                return out.toByteArray();
            }
        }finally{c.disconnect();}
    }
    private void loadPhoto(){
        final int generation=++photoGeneration;
        String base=portalOrigin();
        photo.setImageDrawable(null);
        if(base.isEmpty()){status.setText("Enter your private portal address to load the family photo.");return;}
        status.setText("Connecting to your portal…");
        new Thread(()->{
            Bitmap bitmap=null;
            try{
                byte[] data=fetch(base,"/portal-background.webp",4*1024*1024);
                BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(data,0,data.length,bounds);
                if(bounds.outWidth>0&&bounds.outHeight>0&&bounds.outWidth<=4096&&bounds.outHeight<=4096)
                    bitmap=BitmapFactory.decodeByteArray(data,0,data.length);
            }catch(Exception ignored){}
            final Bitmap result=bitmap;
            activity.runOnUiThread(()->{
                if(closed||photoGeneration!=generation){if(result!=null)result.recycle();return;}
                photo.setImageBitmap(result);
                if(syncButton.isEnabled()&&!synced&&status.getText().toString().startsWith("Connecting"))status.setText(result==null?"Photo unavailable. You can still open your cameras.":"");
            });
        },"portal-photo").start();
    }
    private void syncNow(boolean openAfter){
        String base=portalOrigin();int port=portalPort();
        if(base.isEmpty()){configure();return;}
        final int generation=photoGeneration;
        synced=false;syncButton.setEnabled(false);status.setText("Syncing cameras…");
        new Thread(()->{
            try{
                byte[] data=fetch(base,"/api/cameras",64*1024);
                JSONTokener tokener=new JSONTokener(new String(data,java.nio.charset.StandardCharsets.UTF_8));
                Object response=tokener.nextValue();
                if(!(response instanceof JSONObject)||tokener.nextClean()!=0)throw new IllegalArgumentException("Invalid registry response");
                JSONArray array=((JSONObject)response).getJSONArray("cameras");
                if(array.length()>CameraSync.MAX_CAMERAS)throw new IllegalArgumentException();
                ArrayList<CameraSync.Entry> list=new ArrayList<>();
                for(int i=0;i<array.length();i++){
                    JSONObject c=array.getJSONObject(i);
                    list.add(new CameraSync.Entry(strictString(c,"id"),strictString(c,"name"),strictString(c,"model"),strictString(c,"stream"),strictString(c,"quality"),strictInt(c,"fps")));
                }
                CameraSync.Registry registry=new CameraSync.Registry(base,port,list);
                activity.runOnUiThread(()->{if(!closed&&photoGeneration==generation){
                    syncButton.setEnabled(true);
                    if(sync.complete(registry,openAfter)){
                        if(closed)return;
                        synced=true;syncButton.setText("Open cameras");status.setText(registry.size()+" cameras synced");
                    }else {syncButton.setText("Retry sync");status.setText("Saved list unchanged. Open saved cameras or retry.");}
                }});
            }catch(Exception e){activity.runOnUiThread(()->{if(!closed&&photoGeneration==generation){syncButton.setEnabled(true);syncButton.setText("Retry sync");status.setText("Sync failed. Check Tailscale or open saved cameras.");}});}
        },"portal-sync").start();
    }
}
