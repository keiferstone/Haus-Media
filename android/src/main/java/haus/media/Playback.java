package haus.media;

import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;
import android.os.SystemClock;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import android.graphics.drawable.AnimationDrawable;
import android.content.res.ColorStateList;
import java.util.ConcurrentModificationException;
import org.json.JSONObject;
import static haus.media.Main.*;

final class Playback {
    final Main app;
    final JSONObject item;
    final String endpoint;
    final VLCVideoLayout video;
    final boolean casting;
    final MediaPlayer player;
    boolean paused;
    int position;
    long seekUntil;
    final LinearLayout controls,heading;
    final TextView clock,title;
    final ImageButton toggle;
    ImageButton castIcon;
    AnimationDrawable waves;
    final SeekBar seek;
    final boolean audio;
    boolean ready,finished,closed,dragging,dirty;
    long version,lastSave;
    volatile boolean conflict;
    int duration;

    Playback(Main a,JSONObject o){
        app=a;item=o;endpoint=a.base;version=o.optLong("Version");
        audio=o.optBoolean("Audio");
        casting=a.cast.selected!=null;
        player=new MediaPlayer(a.cast.engine());
        video=new VLCVideoLayout(a);
        position=o.optInt("Position");
        controls=a.stack(true);
        heading=a.stack(false);
        title=a.label(o.optString("Title"),19,WHITE);
        clock=a.label("Opening…",14,MINT);
        seek=new SeekBar(a);
        toggle=a.icon(R.drawable.ic_pause,"Pause",v->toggle());
        a.iconSurface(toggle,true);
    }
    void open(){
        FrameLayout frame=new FrameLayout(app);
        frame.addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        video.setFocusable(false);
        video.setOnClickListener(v->{if(controls.isShown()&&!audio)hide.run();else reveal();});
        frame.setOnClickListener(v->reveal());
        controls.setBackgroundColor(0xdb0d1017);
        app.pad(controls,app.tv?40:12,app.tv?22:10);
        title.setMaxLines(2);
        heading.setBackgroundColor(0xb30d1017);
        app.pad(heading,app.tv?32:8,6);
        heading.addView(app.icon(R.drawable.ic_arrow_back,"Back to library",v->app.closePlayer()));
        app.gap(heading,8);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        if(!app.tv){
            castIcon=app.icon(R.drawable.ic_cast,"Cast",v->app.cast.show());
            heading.addView(castIcon);
            if(casting){
                app.describe(castIcon,"Connecting to "+app.cast.selected.displayName);
                waves=new AnimationDrawable();
                for(int id:new int[]{R.drawable.ic_cast_one,R.drawable.ic_cast_two,R.drawable.ic_cast})
                    waves.addFrame(app.getDrawable(id),300);
                waves.setOneShot(false);
                castIcon.setImageDrawable(waves);
            }
        }
        frame.addView(heading,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP));
        if(casting){
            controls.addView(app.label(app.cast.selected.displayName,16,MINT));
            controls.addView(app.label("Stay on Wi-Fi. Back stops casting.",13,DIM));
        }
        controls.addView(clock,-1,app.dp(28));
        seek.setProgressTintList(ColorStateList.valueOf(MINT));
        seek.setThumbTintList(ColorStateList.valueOf(MINT));
        controls.addView(seek,-1,app.dp(48));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=true;reveal();}
            public void onProgressChanged(SeekBar s,int p,boolean user){
                if(user){clock.setText(time(p)+"  /  "+time(duration));if(!dragging)jump(p);}
            }
            public void onStopTrackingTouch(SeekBar s){dragging=false;jump(s.getProgress());}
        });
        LinearLayout buttons=app.stack(false);
        buttons.setGravity(Gravity.CENTER);
        buttons.addView(app.icon(R.drawable.ic_replay_10,"Rewind 10 seconds",v->skip(-10000)),app.dp(56),app.dp(56));
        app.gap(buttons,20);buttons.addView(toggle,app.dp(64),app.dp(64));
        app.gap(buttons,20);
        buttons.addView(app.icon(R.drawable.ic_forward_30,"Forward 30 seconds",v->skip(30000)),app.dp(56),app.dp(56));
        controls.addView(buttons);
        frame.addView(controls,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        app.display(frame);toggle.requestFocus();
        if(waves!=null)waves.start();
        seek.setEnabled(false);
        player.setEventListener(this::event);
        if(casting){
            if(player.setRenderer(app.cast.selected)!=0){
                castFailed();return;
            }
        }else if(!audio)player.attachViews(video,null,true,false);
        Uri source=app.sampleMode()?app.samples.uri(item.optString("ID")):Uri.parse(endpoint+"media/"+item.optString("ID"));
        Media media=new Media(app.cast.engine(),source);
        if(casting)media.addOption(":no-sout-chromecast-show-perf-warning");
        media.setHWDecoderEnabled(true,false);
        if(position>0)media.addOption(":start-time="+(position/1000.0));
        player.play(media); // LibVLC retains the media and releases the caller's reference.
        if(casting)CastService.start(this);
    }

    void castFailed(){
        app.cast.clear();
        app.toast("Cast failed. Check the receiver and Wi-Fi, or reopen the title on this phone.");
        app.closePlayer();
    }
    void event(MediaPlayer.Event e){
        if(closed)return;
        switch(e.type){
            case MediaPlayer.Event.Playing:
                if(!ready){
                    ready=true;
                    lastSave=SystemClock.elapsedRealtime();
                    seekUntil=lastSave+1500;
                    tick.run();
                }
                paused=false;
                video.setKeepScreenOn(!casting);
                CastService.update(this);
                toggle.setImageResource(R.drawable.ic_pause);
                app.describe(toggle,"Pause");
                if(waves!=null){
                    waves.stop();waves=null;
                    castIcon.setImageResource(R.drawable.ic_cast_connected);
                    castIcon.setImageTintList(ColorStateList.valueOf(MINT));
                    app.describe(castIcon,"Casting to "+app.cast.selected.displayName);
                }
                reveal();
                break;
            case MediaPlayer.Event.Paused:
                if(!paused){int p=current();dirty=true;save(p);}
                paused=true;
                CastService.update(this);
                video.setKeepScreenOn(false);
                toggle.setImageResource(R.drawable.ic_play_arrow);
                app.describe(toggle,"Play");
                reveal();
                break;
            case MediaPlayer.Event.EndReached:
                finished=true;
                if(ready){dirty=true;save(0);}
                app.closePlayer();
                break;
            case MediaPlayer.Event.EncounteredError:
                if(casting){castFailed();break;}
                app.toast("VLC could not play this file. Check the connection or format.");
                app.closePlayer();
                break;
        }
    }

    // VLC reports the previous time briefly after asynchronous seeks.
    int current(){
        long value=player.getTime();
        if(!paused && value>=0 && SystemClock.elapsedRealtime()>=seekUntil)
            position=(int)Math.min(Integer.MAX_VALUE,value);
        return position;
    }
    final Runnable hide=()->{
        if(!closed&&ready&&!paused&&!dragging&&!isAudio())setHidden();
    };
    boolean isAudio(){return audio||casting;}
    void setHidden(){controls.setVisibility(View.GONE);heading.setVisibility(View.GONE);}
    void reveal(){
        if(!controls.isShown()){controls.setVisibility(View.VISIBLE);heading.setVisibility(View.VISIBLE);toggle.requestFocus();}
        app.handler.removeCallbacks(hide);
        if(!audio)app.handler.postDelayed(hide,4000);
    }
    final Runnable tick=new Runnable(){
        public void run(){
            if(closed)return;
            duration=(int)Math.max(0,Math.min(Integer.MAX_VALUE,player.getLength()));
            seek.setMax(duration);
            seek.setEnabled(duration>0 && player.isSeekable());
            int p=current();
            if(!dragging){
                seek.setProgress(p);clock.setText(time(p)+"  /  "+(duration>0?time(duration):"Live"));
            }
            if(!paused && player.isPlaying()){
                dirty=true;
                if(android.os.SystemClock.elapsedRealtime()-lastSave>=5000)save(p);
            }
            app.handler.postDelayed(this,500);
        }
    };
    void toggle(){
        if(!ready)return;
        if(!paused){
            int p=current();
            paused=true;
            player.pause();
            dirty=true;
            save(p);
        }else{
            paused=false;
            player.play();
        }
        reveal();
    }
    void skip(int delta){jump(current()+delta);}
    void jump(int target){
        if(!ready||duration<=0||!player.isSeekable())return;
        target=Math.max(0,Math.min(target,duration-1));
        if(player.setTime(target)<0)return;
        position=target;
        CastService.update(this);
        seekUntil=SystemClock.elapsedRealtime()+1200;
        dirty=true;save(target);reveal();
    }
    boolean key(KeyEvent e){
        int k=e.getKeyCode();
        if(k==KeyEvent.KEYCODE_BACK||k==KeyEvent.KEYCODE_VOLUME_DOWN||k==KeyEvent.KEYCODE_VOLUME_UP)return false;
        boolean down=e.getAction()==KeyEvent.ACTION_DOWN;
        switch(k){
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: if(down)skip(30000);return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND: if(down)skip(-10000);return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY: if(down&&paused)toggle();return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: if(down&&!paused)toggle();return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_SPACE: if(down&&e.getRepeatCount()==0)toggle();return true;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:
                if(!controls.isShown()){if(down)toggle();return true;}break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if(!controls.isShown()){if(down)skip(k==KeyEvent.KEYCODE_DPAD_LEFT?-10000:30000);return true;}break;
        }
        if(down)reveal();return false;
    }
    // All writes execute in order. Only the worker advances the expected version.
    void save(int pos){
        final int length=duration;
        if(!dirty||length<=0||conflict)return;
        dirty=false;lastSave=android.os.SystemClock.elapsedRealtime();
        io.execute(()->{
            if(conflict)return;
            try{
                JSONObject body=new JSONObject().put("Position",Math.max(0,Math.min(pos,length)))
                    .put("Duration",length).put("Version",version);
                if(Samples.BASE.equals(endpoint))app.samples.save(item.optString("ID"),body);
                else version=new JSONObject(request(endpoint+"progress/"+item.optString("ID"),body)).getLong("Version");
            }catch(ConcurrentModificationException e){
                conflict=true;app.toast("Another device changed progress. Reopen this title to sync.");
            }catch(Exception e){app.toast("Progress could not be saved.");}
        });
    }
    void close(){
        if(closed)return;
        if(ready&&!finished&&!paused)save(current());
        closed=true;
        CastService.stop(this);
        if(waves!=null)waves.stop();
        app.handler.removeCallbacks(hide);app.handler.removeCallbacks(tick);
        video.setKeepScreenOn(false);
        player.setEventListener(null);
        if(!audio&&!casting)player.detachViews();
        player.stop();
        player.release();
    }
}
