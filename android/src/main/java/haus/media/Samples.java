package haus.media;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import java.io.*;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Self-contained first-run library. Never uses a paired server or real playback history. */
final class Samples {
    static final String BASE="sample://local/";
    private static final String[] TITLES={"Tidal Light","Amber Valley","Night Passage","Still Waters","Ember Ridge","Violet Hour"};
    private static final String[] GROUPS={"Coast","Mountains","Night","Coast","Mountains","Night"};
    private final Main app;
    private final Map<String,Bitmap> covers=new HashMap<>();
    Samples(Main app){this.app=app;}
    private SharedPreferences state(){return app.getSharedPreferences("samples",0);}
    private File video(String id){return new File(app.getCacheDir(),"scene"+id+".mp4");}
    Uri uri(String id){return Uri.fromFile(video(id));}

    JSONObject item(String id,boolean prepare)throws Exception{
        int i=Integer.parseInt(id);
        if(i<0||i>=TITLES.length)throw new IOException("Unknown sample");
        if(prepare){
            File file=video(id);
            try(InputStream in=app.getAssets().open("sample/scene"+i+".mp4");
                OutputStream out=new FileOutputStream(file)){
                byte[] chunk=new byte[16384];
                int n;
                while((n=in.read(chunk))!=-1)out.write(chunk,0,n);
            }
        }
        return new JSONObject().put("ID",id).put("Title",TITLES[i]).put("Category",GROUPS[i])
            .put("Format","mp4").put("Folder",GROUPS[i]+" / Silent short")
            .put("Overview","A 40-second animated landscape from the Haus Media sample library. This clip has no sound.")
            .put("Position",state().getInt("pos"+id,0)).put("Duration",40000)
            .put("Updated",state().getLong("time"+id,0));
    }
    JSONArray list()throws Exception{
        JSONArray array=new JSONArray();
        for(int i=0;i<TITLES.length;i++)array.put(item(String.valueOf(i),false));
        return array;
    }
    Bitmap image(String id){
        if(!covers.containsKey(id)){
            try(InputStream in=app.getAssets().open("sample/scene"+id+".jpg")){
                covers.put(id,BitmapFactory.decodeStream(in));
            }catch(IOException ignored){}
        }
        return covers.get(id);
    }
    void save(String id,JSONObject body){
        state().edit().putInt("pos"+id,body.optInt("Position"))
            .putLong("time"+id,System.currentTimeMillis()).apply();
    }
}
