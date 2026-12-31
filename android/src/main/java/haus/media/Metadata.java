package haus.media;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.View;
import android.widget.*;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.concurrent.*;
import org.json.JSONObject;
import static haus.media.Main.*;

final class Metadata {
    private final Main app;
    private final ThreadPoolExecutor images=new ThreadPoolExecutor(3,3,20,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(48),new ThreadPoolExecutor.DiscardOldestPolicy());
    private final LruCache<String,Bitmap> cache=new LruCache<String,Bitmap>(12*1024*1024){
        protected int sizeOf(String key,Bitmap value){return value.getAllocationByteCount();}
    };
    private volatile int epoch;

    Metadata(Main app){this.app=app;}
    void reset(){epoch++;cache.evictAll();}
    void close(){images.shutdownNow();reset();}
    static String join(JSONObject item,String... fields){
        ArrayList<String> parts=new ArrayList<>();
        for(String key:fields){
            String value=item.optString(key);
            if(!value.isEmpty()&&!parts.contains(value))parts.add(value);
        }
        return TextUtils.join("  ·  ",parts);
    }

    void art(FrameLayout frame,JSONObject item){
        if(app.sampleMode()){
            ImageView cover=new ImageView(app);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setImageBitmap(app.samples.image(item.optString("ID")));
            frame.addView(cover,-1,-1);
            return;
        }
        String hash=item.optString("Art");
        if(hash.isEmpty())return;
        String url=app.base+"art/"+item.optString("ID");
        String key=app.base+hash;
        int version=epoch;
        ImageView image=new ImageView(app);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(0xff111723);
        frame.addView(image,-1,-1);
        image.setVisibility(View.INVISIBLE);
        Bitmap hit=cache.get(key);
        if(hit!=null){image.setImageBitmap(hit);image.setVisibility(View.VISIBLE);return;}
        frame.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewDetachedFromWindow(View v){}
            public void onViewAttachedToWindow(View v){
                if(version!=epoch||image.getDrawable()!=null)return;
                images.execute(()->{
                    HttpURLConnection c=null;
                    try{
                        Bitmap data=cache.get(key);
                        if(data==null){
                            c=(HttpURLConnection)new URL(url).openConnection();
                            c.setConnectTimeout(4000);c.setReadTimeout(6000);c.setInstanceFollowRedirects(false);
                            if(c.getResponseCode()!=200)return;
                            try(InputStream in=c.getInputStream()){data=BitmapFactory.decodeStream(in);}
                            if(data==null||epoch!=version)return;
                            cache.put(key,data);
                        }
                        final Bitmap bitmap=data;
                        app.runOnUiThread(()->{
                            if(epoch==version&&image.isAttachedToWindow()){
                                image.setImageBitmap(bitmap);image.setVisibility(View.VISIBLE);
                            }
                        });
                    }catch(Exception ignored){ /* The format label remains visible. */ }
                    finally{if(c!=null)c.disconnect();}
                });
            }
        });
    }

    void menu(){
        if(app.sampleMode()){
            new AlertDialog.Builder(app).setTitle("Sample library")
                .setMessage("These silent animations and their bookmarks stay on this device. Connect your own server to sync playback and manage metadata.")
                .setPositiveButton("Close",null).setNeutralButton("Privacy policy",(d,i)->app.privacy())
                .setNegativeButton("Exit sample",(d,i)->app.forget()).show();
            return;
        }
        String[] actions=app.tv?new String[]{"Library metadata","Server connection","Privacy policy","Forget server"}:
            new String[]{"Library metadata","Server connection","Privacy policy","Forget server","Refresh library"};
        new AlertDialog.Builder(app).setTitle("Settings")
            .setItems(actions,(d,i)->{
                if(i==0)settings();else if(i==1)app.setup();else if(i==2)app.privacy();
                else if(i==3)new AlertDialog.Builder(app).setTitle("Forget server?")
                    .setMessage("Remove the saved address and device credential from this device. Shared progress stays on your server.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Forget",(dialog,n)->app.forget()).show();
                else app.refresh(null);
            }).setNegativeButton("Cancel",null).show();
    }
    void settings(){
        String url=app.base+"settings";
        io.execute(()->{
            try{
                JSONObject data=new JSONObject(request(url,null));
                app.runOnUiThread(()->{if(app.active&&url.equals(app.base+"settings"))showSettings(data);});
            }catch(Exception e){app.toast("Metadata settings unavailable. Check the server version and connection.");}
        });
    }
    LinearLayout box(){
        LinearLayout box=app.stack(true);app.pad(box,22,14);
        return box;
    }
    ScrollView scroll(LinearLayout box){
        ScrollView view=new ScrollView(app);view.addView(box);return view;
    }
    void note(LinearLayout box,String text){
        if(!text.isEmpty()){box.addView(app.label(text,14,DIM));app.gap(box,10);}
    }
    Switch option(LinearLayout box,String text,boolean on){
        Switch s=new Switch(app);
        s.setText(text);s.setTextColor(WHITE);s.setTextSize(15);s.setChecked(on);
        s.setSwitchPadding(app.dp(12));s.setMinHeight(app.dp(48));
        s.setFocusable(true);
        app.surface(s,0x00000000);app.pad(s,6,4);
        box.addView(s,-1,-2);return s;
    }
    void showSettings(JSONObject data){
        LinearLayout box=box();
        note(box,"These settings apply to everyone using this server. Hold a title to view details or correct a match.");
        note(box,(data.optBoolean("Busy")?"Indexing · ":"Last scan · ")+data.optInt("Processed")+" files processed");
        if(!data.optBoolean("FFmpeg")||!data.optBoolean("Probe"))note(box,"Install FFmpeg and FFprobe on Ubuntu for artwork and file tags.");
        Switch tags=option(box,"Read embedded tags and NFO files",data.optBoolean("Embedded"));
        Switch art=option(box,"Use local and embedded artwork",data.optBoolean("LocalArt"));
        Switch frames=option(box,"Generate video thumbnails",data.optBoolean("Frames"));
        app.gap(box,14);
        box.addView(app.label("Online providers",18,MINT));
        note(box,"Lookups send titles, years, artists, album or series names to external providers. Names may come from files and folders. Media files and playback history stay on your network.");
        Switch online=option(box,"Allow online lookups",data.optBoolean("Online"));
        Switch downloads=option(box,"Download missing artwork",data.optBoolean("Downloads"));
        Switch automatic=option(box,"Automatically match music and video",data.optBoolean("Automatic"));
        downloads.setEnabled(online.isChecked());automatic.setEnabled(online.isChecked());
        online.setOnCheckedChangeListener((b,on)->{
            downloads.setEnabled(on);automatic.setEnabled(on);
            if(!on){downloads.setChecked(false);automatic.setChecked(false);}
        });
        note(box,"Online lookups are optional. With automatic matching off, hold a title to request a lookup. Books are always manual. Turning lookups off clears online results and rebuilds local metadata.");
        if(!data.optBoolean("TMDB"))note(box,"Movies and TV require a TMDB read token on the server.");
        AlertDialog dialog=new AlertDialog.Builder(app).setTitle("Library metadata")
            .setView(scroll(box)).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        Runnable save=()->{
            try{
                data.put("Embedded",tags.isChecked()).put("LocalArt",art.isChecked()).put("Frames",frames.isChecked())
                    .put("Online",online.isChecked()).put("Downloads",downloads.isChecked()).put("Automatic",automatic.isChecked());
                send("settings",data,"Settings saved. Refresh the library as indexing progresses.");
                dialog.dismiss();
            }catch(Exception e){app.toast("Could not save settings.");}
        };
        box.addView(app.button("Refresh metadata and artwork",v->{
            try{data.put("Refresh",true);save.run();}catch(Exception ignored){}
        }),-1,-2);
        app.gap(box,8);
        box.addView(app.button("Clear caches and go offline",v->{
            new AlertDialog.Builder(app).setTitle("Clear metadata and artwork?")
                .setMessage("This turns off online lookups and rebuilds local results. Media and playback progress are preserved.")
                .setNegativeButton("Cancel",null).setPositiveButton("Clear",(d,n)->{
                    try{data.put("Clear",true);save.run();}catch(Exception ignored){}
                }).show();
        }),-1,-2);
        app.gap(box,18);box.addView(app.label("Credits",18,MINT));
        note(box,"MusicBrainz · Cover Art Archive · Open Library");
        ImageView logo=new ImageView(app);logo.setImageResource(R.drawable.tmdb);
        box.addView(logo,app.dp(110),app.dp(22));
        note(box,"This product uses the TMDB API but is not endorsed or certified by TMDB.");
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->save.run());
    }
    void send(String route,JSONObject data,String message){
        String base=app.base;
        io.execute(()->{
            try{
                request(base+route,data);
                app.runOnUiThread(()->{
                    if(!app.base.equals(base))return;
                    epoch++;cache.evictAll();app.toast(message);
                    if(app.home!=null&&app.playback==null&&app.active)app.refresh(null);
                });
            }catch(ConcurrentModificationException e){app.toast("Settings changed on another device. Reopen settings.");}
            catch(Exception e){app.toast("Request failed. Check the server and online settings.");}
        });
    }
    void details(JSONObject item){
        LinearLayout box=box();
        if(!item.optString("Art").isEmpty()){
            FrameLayout image=new FrameLayout(app);art(image,item);box.addView(image,-1,app.dp(156));app.gap(box,10);
        }
        note(box,join(item,"Artist","Album","Year","Genre"));
        if(!item.optString("Track").isEmpty())note(box,"Track "+item.optString("Track"));
        note(box,item.optString("Overview"));
        note(box,join(item,"Folder","FileTitle","Format"));
        if(!item.optString("Source").isEmpty())note(box,"Matched by "+item.optString("Source"));
        String route="lookup/"+item.optString("ID");
        AlertDialog.Builder dialog=new AlertDialog.Builder(app).setTitle(item.optString("Title")).setView(scroll(box))
            .setNegativeButton("Close",null);
        if(!app.sampleMode())dialog.setPositiveButton("Match…",(d,n)->match(item,route));
        dialog.show();
    }
    void match(JSONObject item,String route){
        LinearLayout box=box();
        note(box,"Enable online lookups under Settings → Library metadata first. This searches one item. Leave blank to use its tags and filename.");
        boolean music=item.optBoolean("Audio")&&!item.optString("Category").toLowerCase(java.util.Locale.ROOT).contains("book")&&!item.optString("Format").equals("m4b");
        EditText query=app.field(music?"Artist | Album":"Movie, series or book title","");
        box.addView(query);
        note(box,"Local only removes the online match and skips this file during automatic matching.");
        new AlertDialog.Builder(app).setTitle("Match metadata").setView(scroll(box))
            .setNegativeButton("Cancel",null)
            .setNeutralButton("Local only",(d,n)->{
                try{send(route,new JSONObject().put("LocalOnly",true),"Restoring local details. Refresh in a moment.");}catch(Exception ignored){}
            })
            .setPositiveButton("Look up",(d,n)->{
                try{send(route,new JSONObject().put("Query",query.getText().toString().trim()),"Lookup queued. Refresh in a moment.");}catch(Exception ignored){}
            }).show();
    }
}
