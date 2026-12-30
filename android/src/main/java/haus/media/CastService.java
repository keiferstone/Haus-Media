package haus.media;

import android.app.*;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.os.PowerManager;
import java.lang.ref.WeakReference;

/** Keeps the in-process VLC relay running while the phone UI is backgrounded. */
public final class CastService extends Service {
    private static final String CHANNEL="casting";
    private static WeakReference<Playback> current=new WeakReference<>(null);
    private static CastService service;
    private MediaSession session;
    private PowerManager.WakeLock wake;

    static void start(Playback p){
        current=new WeakReference<>(p);
        try{p.app.startForegroundService(new Intent(p.app,CastService.class));}
        catch(RuntimeException e){
            current.clear();
            p.app.toast("Background playback unavailable. Keep Haus Media open.");
        }
    }
    static boolean running(Playback p){return current.get()==p;}
    static void stop(Playback p){
        if(!running(p))return;
        current.clear();
        p.app.stopService(new Intent(p.app,CastService.class));
    }
    static void update(Playback p){
        if(running(p)&&service!=null)service.publish(p);
    }
    @Override public IBinder onBind(Intent i){return null;}
    @Override public void onCreate(){
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL,"Casting",NotificationManager.IMPORTANCE_LOW));
        wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"haus.media:cast");
        wake.setReferenceCounted(false);
        session=new MediaSession(this,"Haus Media");
        session.setCallback(new MediaSession.Callback(){
            public void onPause(){Playback p=current.get();if(p!=null&&!p.paused)p.toggle();}
            public void onPlay(){Playback p=current.get();if(p!=null&&p.paused)p.toggle();}
            public void onStop(){end();}
            public void onSeekTo(long ms){Playback p=current.get();if(p!=null)p.jump((int)ms);}
        });
        session.setActive(true);
        service=this;
    }
    private void end(){
        Playback p=current.get();
        if(p!=null&&!p.closed&&p.app.playback==p)p.app.closePlayer();
        else stopSelf();
    }
    @Override public int onStartCommand(Intent i,int flags,int startId){
        Playback p=current.get();
        if(p==null||p.closed){stopSelf();return START_NOT_STICKY;}
        if("stop".equals(i.getAction()))end();
        else if("toggle".equals(i.getAction()))p.toggle();
        else publish(p);
        return START_NOT_STICKY;
    }
    private PendingIntent command(String action){
        return PendingIntent.getService(this,0,new Intent(this,CastService.class).setAction(action),PendingIntent.FLAG_IMMUTABLE);
    }
    private void publish(Playback p){
        if(!p.paused&&!wake.isHeld())wake.acquire();
        if(p.paused&&wake.isHeld())wake.release();
        String label=p.item.optString("Title");
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,label)
            .putLong(MediaMetadata.METADATA_KEY_DURATION,p.duration).build());
        int state=!p.ready?PlaybackState.STATE_BUFFERING:p.paused?PlaybackState.STATE_PAUSED:PlaybackState.STATE_PLAYING;
        session.setPlaybackState(new PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PLAY_PAUSE|
                PlaybackState.ACTION_STOP|(p.duration>0?PlaybackState.ACTION_SEEK_TO:0))
            .setState(state,p.position,p.paused?0f:1f).build());
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,Main.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
        session.setSessionActivity(open);
        Notification notification=new Notification.Builder(this,CHANNEL)
            .setSmallIcon(R.drawable.ic_cast_connected).setContentTitle(label).setContentText("Casting · Haus Media")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0,1))
            .addAction(p.paused?R.drawable.ic_play_arrow:R.drawable.ic_pause,p.paused?"Play":"Pause",command("toggle"))
            .addAction(R.drawable.ic_close,"Stop",command("stop")).build();
        startForeground(81,notification);
    }
    @Override public void onTaskRemoved(Intent intent){end();}
    @Override public void onDestroy(){
        if(service==this)service=null;
        if(wake.isHeld())wake.release();
        session.release();super.onDestroy();
    }
}
