package haus.media;

import android.app.AlertDialog;
import android.content.Context;
import android.net.wifi.WifiManager;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.RendererDiscoverer;
import org.videolan.libvlc.RendererItem;

/** Only listen for multicast while the user is choosing an output. */
final class CastPicker {
    private final Main app;
    private LibVLC vlc;
    private AlertDialog dialog;
    private RendererDiscoverer discovery;
    private WifiManager.MulticastLock lock;
    private final ArrayList<RendererItem> devices=new ArrayList<>();
    RendererItem selected;

    CastPicker(Main app){this.app=app;}

    LibVLC engine(){
        if(vlc==null)vlc=new LibVLC(app.getApplicationContext());
        return vlc;
    }

    void show(){
        if(dialog!=null)return;
        LinearLayout panel=app.stack(true);
        app.pad(panel,20,12);
        TextView hint=app.label("Searching for Google Cast devices on your Wi-Fi…",15,Main.DIM);
        panel.addView(hint);
        if(selected!=null){
            panel.addView(app.label("Selected · "+selected.displayName,16,Main.MINT));
            panel.addView(app.button("Play on this phone",v->choose(null)));
        }
        ListView list=new ListView(app);
        ArrayAdapter<String> names=new ArrayAdapter<>(app,android.R.layout.simple_list_item_1);
        list.setAdapter(names);
        list.setOnItemClickListener((parent,v,i,id)->{
            if(i<devices.size())choose(devices.get(i));
        });
        panel.addView(list,-1,app.dp(190));
        dialog=new AlertDialog.Builder(app).setTitle("Cast to").setView(panel)
            .setNegativeButton("Cancel",null).create();
        dialog.show();
        Runnable timeout=()->{
            if(devices.isEmpty())hint.setText("No devices found yet. Check that your phone and receiver are on the same Wi-Fi.");
        };
        dialog.setOnDismissListener(d->{app.handler.removeCallbacks(timeout);stop();});
        try{
            WifiManager wifi=(WifiManager)app.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if(wifi!=null){
                lock=wifi.createMulticastLock("HausCast");
                lock.acquire();
            }
            RendererDiscoverer scan=new RendererDiscoverer(engine(),"microdns_renderer");
            discovery=scan;
            scan.setEventListener(event->{
                if(discovery!=scan)return;
                RendererItem item=event.getItem();
                if(item==null||!"chromecast".equalsIgnoreCase(item.type))return;
                if(event.type==RendererDiscoverer.Event.ItemAdded){
                    if(!devices.contains(item))devices.add(item);
                }else if(event.type==RendererDiscoverer.Event.ItemDeleted){
                    devices.remove(item);
                }
                names.clear();
                for(RendererItem device:devices)names.add(device.displayName);
                hint.setText(devices.isEmpty()?"Searching on your Wi-Fi…":"Choose where to play");
            });
            if(!scan.start()){
                scan.release();discovery=null;
                hint.setText("Discovery unavailable. Check Wi-Fi and try again.");
            }else app.handler.postDelayed(timeout,10000);
        }catch(RuntimeException e){
            hint.setText("Could not start discovery. Check local network access.");
        }
    }

    private void choose(RendererItem item){
        if(item!=null&&!item.retain())return;
        clear();
        selected=item;
        dismiss();
        app.outputChanged();
    }
    void clear(){
        if(selected!=null)selected.release();
        selected=null;
        app.paintCast();
    }
    void dismiss(){if(dialog!=null)dialog.dismiss();}
    private void stop(){
        dialog=null;
        devices.clear();
        if(discovery!=null){
            RendererDiscoverer scan=discovery;
            discovery=null;
            scan.stop();
        }
        if(lock!=null&&lock.isHeld())lock.release();
        lock=null;
    }
    void release(){
        dismiss();
        clear();
        if(vlc!=null)vlc.release();
    }
}
