package haus.media;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.HashMap;

// Android 8 supports just one pending resolve per NSD client.
@SuppressWarnings("deprecation")
final class Nearby {
    private static final String TYPE="_hausmedia._tcp.";
    private final Main app;
    private final LinearLayout rows;
    private final TextView status;
    private final NsdManager nsd;
    private final HashMap<String,NsdServiceInfo> live=new HashMap<>();
    private final HashMap<String,View> buttons=new HashMap<>();
    private final ArrayDeque<NsdServiceInfo> queue=new ArrayDeque<>();
    private Scan scan;
    private boolean resolving;

    Nearby(Main app,LinearLayout rows,TextView status){
        this.app=app;
        this.rows=rows;
        this.status=status;
        nsd=app.getSystemService(NsdManager.class);
    }

    private final Runnable hint=this::showHint;
    private void showHint(){
        if(buttons.isEmpty())status.setText(R.string.servers_empty);
    }

    void start(){
        if(scan!=null)return;
        status.setText(R.string.servers_searching);
        scan=new Scan();
        try{
            nsd.discoverServices(TYPE,NsdManager.PROTOCOL_DNS_SD,scan);
            app.handler.postDelayed(hint,7000);
        }catch(RuntimeException e){failed();}
    }

    void stop(){
        app.handler.removeCallbacks(hint);
        Scan old=scan;
        scan=null;
        if(old!=null)try{nsd.stopServiceDiscovery(old);}catch(RuntimeException ignored){}
        live.clear();
        buttons.clear();
        queue.clear();
        rows.removeAllViews();
    }

    private void failed(){
        stop();
        status.setText(R.string.servers_unavailable);
    }

    private final class Scan implements NsdManager.DiscoveryListener {
        public void onDiscoveryStarted(String type){}
        public void onDiscoveryStopped(String type){}
        public void onStopDiscoveryFailed(String type,int error){}
        public void onStartDiscoveryFailed(String type,int error){
            app.handler.post(()->{if(scan==this)failed();});
        }
        public void onServiceFound(NsdServiceInfo info){
            app.handler.post(()->{
                if(scan!=this||live.size()>=32||live.putIfAbsent(info.getServiceName(),info)!=null)return;
                queue.add(info);
                resolveNext();
            });
        }
        public void onServiceLost(NsdServiceInfo info){
            app.handler.post(()->{
                if(scan!=this)return;
                String name=info.getServiceName();
                NsdServiceInfo lost=live.remove(name);
                if(lost!=null)queue.remove(lost);
                View row=buttons.remove(name);
                if(row!=null)rows.removeView(row);
                if(buttons.isEmpty())hint.run();
            });
        }
    }

    private void resolveNext(){
        if(resolving||queue.isEmpty())return;
        NsdServiceInfo info=queue.remove();
        String name=info.getServiceName();
        if(live.get(name)!=info){resolveNext();return;}
        resolving=true;
        try{
            nsd.resolveService(info,new NsdManager.ResolveListener(){
                public void onResolveFailed(NsdServiceInfo service,int error){finish(null);}
                public void onServiceResolved(NsdServiceInfo service){finish(service);}
                void finish(NsdServiceInfo service){
                    app.handler.post(()->{
                        resolving=false;
                        if(live.get(name)==info){
                            if(service==null)live.remove(name);
                            else show(name,service);
                        }
                        resolveNext();
                    });
                }
            });
        }catch(RuntimeException e){resolving=false;resolveNext();}
    }

    private void show(String name,NsdServiceInfo service){
        InetAddress ip=service.getHost();
        int port=service.getPort();
        if(ip==null||ip.getAddress().length!=4||!ip.isSiteLocalAddress()||port<1||port>65535)return;
        if(!name.matches("[a-zA-Z0-9-]{1,63}"))return;
        String address=ip.getHostAddress()+":"+port;
        String title=name.replaceFirst("^Haus-","").replaceFirst("-"+port+"$","");
        if(title.isEmpty())title=name;
        status.setText(R.string.servers_nearby);
        TextView row=app.button(title+"  ·  "+address,v->app.connection(address));
        LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(-1,-2);
        layout.bottomMargin=app.dp(10);
        buttons.put(name,row);
        rows.addView(row,layout);
    }
}
