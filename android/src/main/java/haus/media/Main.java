package haus.media;

import android.app.*;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import android.content.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public class Main extends Activity {
    static final int BG=0xff0d1017, PANEL=0xff1c2230, MINT=0xff86efbf, DIM=0xffaab6c9, WHITE=0xfff6f8fc;
    static final ExecutorService io=Executors.newSingleThreadExecutor();
    final Handler handler=new Handler(Looper.getMainLooper());
    final ArrayList<JSONObject> all=new ArrayList<>(), shown=new ArrayList<>();
    SharedPreferences prefs;
    String base, filter="All", query="";
    LinearLayout home, tabs;
    GridView grid;
    SwipeRefreshLayout pull;
    TextView status;
    boolean tv, active;
    int generation;
    Playback playback;
    final CastPicker cast=new CastPicker(this);
    final Metadata metadata=new Metadata(this);
    ImageButton castButton;
    final Samples samples=new Samples(this);
    boolean sampleMode(){return Samples.BASE.equals(base);}
    private Runnable removeBack;

    @android.annotation.TargetApi(33)
    void syncBack(){
        if(removeBack!=null){removeBack.run();removeBack=null;}
        if(playback==null&&(home!=null||(base.isEmpty()&&!entering)))return;
        android.window.OnBackInvokedCallback callback=this::navigateBack;
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback);
        removeBack=()->getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(callback);
    }

    public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=getSharedPreferences("haus",0);
        base=prefs.getString("base","");
        if(!base.isEmpty()&&!base.contains("/device/")){
            prefs.edit().remove("host").remove("base").apply();
            base="";
        }
        tv=(getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK)==Configuration.UI_MODE_TYPE_TELEVISION;
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        if(base.isEmpty()) setup(); else library();

    }

    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    LinearLayout stack(boolean vertical){
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    GradientDrawable shape(int color){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(12)); return d;
    }
    void surface(View v,int color){
        StateListDrawable d=new StateListDrawable();
        GradientDrawable focus=shape(0xff28433e);
        focus.setStroke(dp(2),MINT);
        d.addState(new int[]{android.R.attr.state_pressed},focus);
        d.addState(new int[]{android.R.attr.state_focused},focus);
        d.addState(new int[]{},shape(color));
        v.setBackground(d);
    }
    TextView label(String s,int size,int color){
        TextView t=new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }
    TextView button(String s,View.OnClickListener action){
        TextView t=label(s,15,WHITE);
        t.setGravity(Gravity.CENTER); t.setFocusable(true);
        t.setOnClickListener(action); surface(t,PANEL); pad(t,14,0);
        t.setMinHeight(dp(48)); t.setMinWidth(dp(48)); return t;
    }
    EditText field(String hint,String value){
        EditText e=new EditText(this);
        e.setSingleLine(); e.setHint(hint); e.setText(value); e.setTextSize(16);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        e.setTextColor(WHITE); e.setHintTextColor(DIM);
        surface(e,PANEL); pad(e,14,12); return e;
    }
    void gap(LinearLayout box,int n){box.addView(new Space(this),dp(n),dp(n));}
    Drawable glyph(int resource,int size,int color){
        Drawable icon=getDrawable(resource).mutate();
        icon.setBounds(0,0,dp(size),dp(size));
        icon.setTint(color);
        return icon;
    }
    void describe(ImageButton b,String name){
        b.setContentDescription(name);
        b.setTooltipText(name);
    }
    ImageButton icon(int resource,String name,View.OnClickListener action){
        ImageButton b=new ImageButton(this);
        describe(b,name);
        b.setImageResource(resource);
        b.setImageTintList(ColorStateList.valueOf(WHITE));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setMinimumWidth(dp(48)); b.setMinimumHeight(dp(48));
        b.setFocusable(true);
        b.setOnClickListener(action);
        iconSurface(b,false);
        pad(b,12,12);
        return b;
    }
    void iconSurface(ImageButton b,boolean primary){
        GradientDrawable normal=shape(primary?MINT:Color.TRANSPARENT);
        normal.setCornerRadius(dp(40));
        GradientDrawable focused=shape(primary?MINT:0xff28433e);
        focused.setCornerRadius(dp(40));
        focused.setStroke(dp(3),primary?WHITE:MINT);
        StateListDrawable states=new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},focused);
        states.addState(new int[]{},normal);
        GradientDrawable mask=shape(WHITE); mask.setCornerRadius(dp(40));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(primary?0x40000000:0x40ffffff),states,mask));
        b.setImageTintList(ColorStateList.valueOf(primary?BG:WHITE));
    }
    void display(View v){
        // Keep system insets separate from the screen's own content margins.
        if(v.getParent() instanceof ViewGroup)((ViewGroup)v.getParent()).removeView(v);
        FrameLayout root=new FrameLayout(this);
        root.setFitsSystemWindows(true);root.setBackgroundColor(BG);
        root.addView(v,-1,-1);
        setContentView(root);
        if(Build.VERSION.SDK_INT>=33)syncBack();
    }
    Nearby nearby;
    boolean entering;
    void setup(){
        cancelRequest();
        if(nearby!=null)nearby.stop();
        entering=false;
        generation++; home=null;
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout box=stack(true); pad(box,tv?140:26,32);
        scroll.addView(box);
        box.addView(label("H A U S    /    M E D I A",14,MINT)); gap(box,18);
        box.addView(label("Connect your library",28,WHITE)); gap(box,10);
        box.addView(label("Choose your server on a trusted home network. HTTP connections are unencrypted.",15,DIM)); gap(box,18);
        TextView status=label("",15,MINT);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        box.addView(status); gap(box,10);
        LinearLayout rows=stack(true);
        box.addView(rows,-1,-2);
        nearby=new Nearby(this,rows,status);
        box.addView(button("Search again",v->{nearby.stop();nearby.start();}),-1,-2);
        gap(box,12);
        if(base.isEmpty()){
            box.addView(button("Explore sample library",v->{
                generation++;base=Samples.BASE;filter="All";query="";all.clear();
                library();refresh(null);
            }),-1,-2);
            gap(box,12);
        }
        box.addView(button("Privacy policy",v->privacy()),-1,-2);
        if(!base.isEmpty()){
            gap(box,12);
            box.addView(button("Cancel",v->{generation++;library();refresh(null);}),-1,-2);
        }
        display(scroll);
        if(active)nearby.start();
    }

    private Runnable poll;
    private String pendingRoot, pendingToken;
    private void cancelRequest(){
        if(poll!=null)handler.removeCallbacks(poll);
        poll=null;
        if(pendingRoot==null)return;
        String root=pendingRoot,token=pendingToken;
        pendingRoot=null;pendingToken=null;
        io.execute(()->{
            try{request(root+"connect",deviceRequest(token).put("cancel",true),"POST");}
            catch(Exception ignored){}
        });
    }

    private JSONObject deviceRequest(String token)throws JSONException{
        return new JSONObject().put("name",Build.MODEL+(tv?" (TV)":" (phone)")).put("token",token);
    }

    void connection(String address){
        if(base.startsWith("http://"+address+"/device/")){
            generation++;library();refresh(null);return;
        }
        nearby.stop();
        entering=true;
        int attempt=++generation;
        String root="http://"+address+"/";
        byte[] bytes=new byte[32];
        new java.security.SecureRandom().nextBytes(bytes);
        String token=String.format(Locale.ROOT,"%064x",new java.math.BigInteger(1,bytes));
        pendingRoot=root;
        pendingToken=token;
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout box=stack(true);pad(box,tv?140:26,28);
        scroll.addView(box);
        box.addView(label("H A U S    /    M E D I A",14,MINT));gap(box,18);
        TextView title=label("Connecting…",26,WHITE);
        box.addView(title);gap(box,10);
        box.addView(label(address,17,MINT));gap(box,12);
        TextView message=label("Checking server access…",16,DIM);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        box.addView(message);gap(box,18);
        TextView open=button("Open dashboard",v->{
            try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(root)));}
            catch(ActivityNotFoundException e){toast("Open "+root+" in a browser.");}
        });
        open.setVisibility(View.GONE);
        box.addView(open,-1,-2);
        gap(box,10);
        box.addView(button("Back to servers",v->setup()),-1,-2);
        display(scroll);
        long until=SystemClock.elapsedRealtime()+300000;
        poll=()->{
            if(attempt!=generation||!active||poll==null)return;
            if(SystemClock.elapsedRealtime()>=until){
                title.setText(R.string.expired_title);
                message.setText(R.string.expired_message);
                cancelRequest();return;
            }
            io.execute(()->{
                String answer;
                try{answer=new JSONObject(request(root+"connect",deviceRequest(token),"POST")).getString("state");}
                catch(Exception e){answer="error";}
                String state=answer;
                runOnUiThread(()->{
                    if(attempt!=generation||poll==null)return;
                    handler.removeCallbacks(poll);
                    if("allowed".equals(state)){
                        pendingRoot=null;pendingToken=null;poll=null;
                        base=root+"device/"+token+"/";
                        prefs.edit().putString("base",base).apply();
                        filter="All";query="";all.clear();library();if(active)refresh(null);
                    }else if("denied".equals(state)){
                        title.setText(R.string.denied_title);
                        message.setText(R.string.denied_message);
                        cancelRequest();
                    }else if("pending".equals(state)||"setup".equals(state)){
                        boolean first=state.equals("setup");
                        title.setText(first?R.string.setup_title:R.string.approval_title);
                        message.setText(first?getString(R.string.setup_message,root):
                            getString(R.string.approval_message,Build.MODEL,root));
                        if(!tv)open.setVisibility(View.VISIBLE);
                        if(active)handler.postDelayed(poll,2500);
                    }else{
                        title.setText(R.string.connection_failed);
                        message.setText(R.string.connection_help);
                        cancelRequest();
                    }
                });
            });
        };
        poll.run();
    }

    void privacy(){
        try(InputStream in=getAssets().open("privacy.txt");Scanner reader=new Scanner(in,"UTF-8")){
            String policy=reader.useDelimiter("\\A").next();
            new AlertDialog.Builder(this).setTitle("Privacy policy").setMessage(policy).setPositiveButton("Close",null).show();
        }catch(Exception e){toast("Privacy questions? Contact appsbykeif@gmail.com");}
    }
    void forget(){
        generation++;prefs.edit().clear().apply();cast.clear();base="";query="";filter="All";
        all.clear();shown.clear();metadata.reset();setup();
    }
    static String request(String url,JSONObject body)throws Exception{
        return request(url,body,"PUT");
    }
    static String request(String url,JSONObject body,String method)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setConnectTimeout(4000); c.setReadTimeout(8000); c.setInstanceFollowRedirects(false);
        try{
            if(body!=null){
                c.setRequestMethod(method); c.setDoOutput(true);
                c.setRequestProperty("Content-Type","application/json");
                try(OutputStream out=c.getOutputStream()){out.write(body.toString().getBytes("UTF-8"));}
            }
            if(c.getResponseCode()==403)throw new SecurityException();
            if(c.getResponseCode()==409)throw new ConcurrentModificationException();
            if(c.getResponseCode()!=200)throw new IOException();
            try(InputStream in=c.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[16384]; int n;
                while((n=in.read(buffer))!=-1){
                    if("POST".equals(method)&&out.size()+n>1024)throw new IOException();
                    out.write(buffer,0,n);
                }
                return out.toString("UTF-8");
            }
        }finally{c.disconnect();}
    }
    void library(){
        if(nearby!=null)nearby.stop();
        nearby=null; entering=false;
        home=stack(true); pad(home,tv?38:16,tv?22:8);
        LinearLayout top=stack(false);
        TextView brand=label("HAUS",24,MINT); brand.setLetterSpacing(.14f);
        top.addView(brand,0,dp(48)); ((LinearLayout.LayoutParams)brand.getLayoutParams()).weight=1;
        if(sampleMode()){top.addView(button("Exit sample",v->forget()));gap(top,8);}
        if(tv){
            top.addView(button("Refresh",v->refresh(null))); gap(top,8);
            top.addView(button("Settings",v->metadata.menu()));
        }else{
            top.addView(icon(R.drawable.ic_settings,"Settings",v->metadata.menu()));
            castButton=icon(R.drawable.ic_cast,"Cast",v->cast.show());
            top.addView(castButton);
            paintCast();
        }
        home.addView(top); gap(home,10);
        EditText search=field("Search titles, artists, albums…",query);
        LinearLayout bar=stack(false);
        GradientDrawable pill=shape(PANEL);pill.setCornerRadius(dp(28));
        bar.setBackground(pill);
        search.setBackground(null);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setCompoundDrawablesRelative(glyph(R.drawable.ic_search,24,DIM),null,null,null);
        search.setCompoundDrawablePadding(dp(12));
        search.setOnFocusChangeListener((v,focus)->pill.setStroke(focus?dp(2):0,MINT));
        pad(search,16,0);
        bar.addView(search,new LinearLayout.LayoutParams(0,dp(56),1));
        ImageButton clear=icon(R.drawable.ic_close,"Clear search",v->{search.setText("");search.requestFocus();});
        clear.setVisibility(query.isEmpty()?View.GONE:View.VISIBLE);
        bar.addView(clear);gap(bar,4);
        home.addView(bar); gap(home,8);
        HorizontalScrollView strip=new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        tabs=stack(false); strip.addView(tabs); home.addView(strip);
        status=label("Loading library…",14,DIM); home.addView(status,-1,dp(36));
        grid=new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT); grid.setColumnWidth(dp(tv?208:155));
        grid.setVerticalSpacing(dp(12)); grid.setHorizontalSpacing(dp(12));
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setAdapter(new Cards());
        grid.setOnItemClickListener((a,v,i,id)->refresh(shown.get(i).optString("ID")));
        grid.setOnItemLongClickListener((a,v,i,id)->{metadata.details(shown.get(i));return true;});
        View results=grid;
        if(!tv){
            pull=new SwipeRefreshLayout(this);
            pull.setColorSchemeColors(MINT);
            pull.setProgressBackgroundColorSchemeColor(PANEL);
            pull.setOnChildScrollUpCallback((parent,child)->grid.canScrollVertically(-1));
            pull.setOnRefreshListener(()->refresh(null));
            pull.addView(grid,-1,-1);
            results=pull;
        }
        home.addView(results,new LinearLayout.LayoutParams(-1,0,1));
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable s){
                query=s.toString();clear.setVisibility(query.isEmpty()?View.GONE:View.VISIBLE);
                applyFilter();grid.setSelection(0);
            }
        });
        search.setOnEditorActionListener((v,action,event)->{
            if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)return false;
            getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(v.getWindowToken(),0);
            grid.requestFocus();return true;
        });
        display(home); buildTabs();
    }
    void refresh(String playId){
        int attempt=++generation;
        if(pull!=null&&playId!=null)pull.setRefreshing(false);
        String endpoint=base+"library";
        status.setText(playId==null?"Updating library…":"Checking resume position…");
        io.execute(()->{
            try{
                if(playId!=null){
                    JSONObject current=endpoint.startsWith(Samples.BASE)?samples.item(playId,true):new JSONObject(request(endpoint+"/"+playId,null));
                    runOnUiThread(()->{
                        if(attempt!=generation||!active)return;
                        playback=new Playback(this,current);
                        playback.open();
                    });
                    return;
                }
                JSONArray data=endpoint.startsWith(Samples.BASE)?samples.list():new JSONArray(request(endpoint,null));
                ArrayList<JSONObject> items=new ArrayList<>();
                for(int i=0;i<data.length();i++)items.add(data.getJSONObject(i));
                runOnUiThread(()->{
                    if(attempt!=generation||!active)return;
                    all.clear();all.addAll(items);
                    buildTabs();applyFilter();
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    if(attempt==generation&&e instanceof SecurityException){
                        forget();toast("Device access ended. Select your server to reconnect.");return;
                    }
                    if(attempt==generation)status.setText(tv?"Server unavailable. Select Refresh to retry.":"Server unavailable. Pull down to retry.");
                });
            }finally{
                runOnUiThread(()->{
                    if(attempt==generation&&pull!=null)pull.setRefreshing(false);
                });
            }
        });
    }
    void buildTabs(){
        TreeSet<String> names=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for(JSONObject o:all)names.add(o.optString("Category"));
        ArrayList<String> options=new ArrayList<>(Arrays.asList("All","Recent"));
        options.addAll(names);
        if(!options.contains(filter))filter="All";
        tabs.removeAllViews();
        for(String name:options){
            TextView tab=button(name,v->{filter=name;paintTabs();applyFilter();grid.setSelection(0);});
            tabs.addView(tab); gap(tabs,8);
        }
        paintTabs();
    }
    void paintTabs(){
        for(int i=0;i<tabs.getChildCount();i+=2){
            TextView t=(TextView)tabs.getChildAt(i);
            boolean chosen=filter.contentEquals(t.getText());
            t.setSelected(chosen);
            t.setTextSize(14);
            t.setTextColor(chosen?MINT:WHITE);
            t.setCompoundDrawablesRelative(chosen?glyph(R.drawable.ic_check,18,MINT):null,null,null,null);
            t.setCompoundDrawablePadding(dp(6));
            GradientDrawable idle=shape(chosen?0xff20443d:BG);
            idle.setCornerRadius(dp(8));
            if(!chosen)idle.setStroke(dp(1),0xff647182);
            GradientDrawable focus=shape(0xff28433e);
            focus.setCornerRadius(dp(8));focus.setStroke(dp(2),MINT);
            StateListDrawable state=new StateListDrawable();
            state.addState(new int[]{android.R.attr.state_focused},focus);
            state.addState(new int[]{},idle);
            int inset=dp(tv?4:8);
            t.setBackground(new InsetDrawable(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),state,null),0,inset,0,inset));
            pad(t,12,0);
        }
    }
    void applyFilter(){
        shown.clear();
        String q=query.trim().toLowerCase(Locale.ROOT);
        for(JSONObject o:all){
            String category=o.optString("Category");
            boolean match=filter.equals("All")||filter.equals(category)||(filter.equals("Recent")&&o.optLong("Position")>0);
            String full=category+" "+o.optString("Folder")+" "+o.optString("Title")+" "+o.optString("FileTitle")
                +" "+o.optString("Artist")+" "+o.optString("Album")+" "+o.optString("Genre")+" "+o.optString("Year");
            if(match&&full.toLowerCase(Locale.ROOT).contains(q))shown.add(o);
        }
        if(filter.equals("Recent"))shown.sort((a,b)->Long.compare(b.optLong("Updated"),a.optLong("Updated")));
        ((Cards)grid.getAdapter()).notifyDataSetChanged();
        status.setText(all.isEmpty()?"Library empty. Check your media folders.":shown.isEmpty()?"No matching titles":shown.size()+(shown.size()==1?" title":" titles"));
    }
    class Cards extends BaseAdapter {
        public int getCount(){return shown.size();}
        public JSONObject getItem(int i){return shown.get(i);}
        public long getItemId(int i){return i;}
        public View getView(int i,View recycled,ViewGroup parent){
            JSONObject o=getItem(i);
            LinearLayout card=stack(true); pad(card,10,10);
            card.setLayoutParams(new AbsListView.LayoutParams(-1,dp(tv?248:234)));
            int tint=o.optBoolean("Audio")?0xffe7bd82:MINT;
            GradientDrawable normal=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{o.optBoolean("Audio")?0xff40332c:0xff203b40,PANEL});
            normal.setCornerRadius(dp(12));
            StateListDrawable bg=new StateListDrawable();
            GradientDrawable highlight=shape(0xff304851);highlight.setStroke(dp(3),MINT);
            bg.addState(new int[]{android.R.attr.state_selected},highlight);
            bg.addState(new int[]{},normal);
            card.setBackground(new RippleDrawable(ColorStateList.valueOf(0x42ffffff),bg,null));
            TextView format=label(o.optString("Format").toUpperCase(Locale.ROOT),12,tint);
            format.setLetterSpacing(.08f);
            format.setCompoundDrawablesRelative(glyph(o.optBoolean("Audio")?R.drawable.ic_music:R.drawable.ic_movie,18,tint),null,null,null);
            format.setCompoundDrawablePadding(dp(6));
            FrameLayout cover=new FrameLayout(Main.this);
            cover.setBackground(shape(0x55000000));cover.setClipToOutline(true);
            format.setGravity(Gravity.CENTER);
            cover.addView(format,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
            metadata.art(cover,o);
            card.addView(cover,-1,dp(tv?116:104));
            TextView title=label(o.optString("Title"),17,WHITE);
            title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);title.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(title,new LinearLayout.LayoutParams(-1,0,1));
            String folder=o.optString("Folder");
            String by=Metadata.join(o,"Artist","Album","Year");
            TextView meta=label(!by.isEmpty()?by:folder.isEmpty()?o.optString("Category"):folder.replace("/","  /  "),13,DIM);
            meta.setSingleLine();meta.setEllipsize(by.isEmpty()?TextUtils.TruncateAt.START:TextUtils.TruncateAt.END);card.addView(meta);
            int pos=o.optInt("Position");
            TextView play=label(pos>0?"Resume  "+time(pos):"Play",13,tint);
            play.setCompoundDrawablesRelative(glyph(R.drawable.ic_play_arrow,18,tint),null,null,null);
            play.setCompoundDrawablePadding(dp(4));
            card.addView(play,-1,dp(28));
            if(pos==0)return card;
            ProgressBar p=new ProgressBar(Main.this,null,android.R.attr.progressBarStyleHorizontal);
            p.setProgressTintList(ColorStateList.valueOf(tint));
            p.setProgress((int)(100L*pos/Math.max(1,o.optInt("Duration"))));
            card.addView(p,-1,dp(4));return card;
        }
    }
    static String time(int ms){
        int s=ms/1000;
        return String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60);
    }
    void toast(String message){runOnUiThread(()->Toast.makeText(this,message,Toast.LENGTH_LONG).show());}
    void paintCast(){
        if(castButton==null)return;
        castButton.setImageResource(R.drawable.ic_cast);
        castButton.setImageTintList(ColorStateList.valueOf(cast.selected==null?WHITE:MINT));
        describe(castButton,cast.selected==null?"Cast":"Cast device selected, "+cast.selected.displayName);
    }
    void outputChanged(){
        paintCast();
        if(playback==null){
            toast(cast.selected==null?"Playing on this phone":"Next title will play on "+cast.selected.displayName);
            return;
        }
        // The single I/O queue commits the previous bookmark before loading the new player.
        String id=playback.item.optString("ID");
        playback.close();playback=null;
        display(home);refresh(id);
    }
    void closePlayer(){
        playback.close();playback=null;
        display(home);grid.requestFocus();if(active)refresh(null);
    }
    public boolean dispatchKeyEvent(KeyEvent e){
        if(playback!=null&&playback.key(e))return true;
        return super.dispatchKeyEvent(e);
    }
    // API 33+ registers navigateBack with the platform dispatcher in syncBack.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed(){navigateBack();}
    private void navigateBack(){
        if(playback!=null)closePlayer();
        else if(entering)setup();
        else if(home==null&&!base.isEmpty()){generation++;library();refresh(null);}
        else super.onBackPressed();
    }
    protected void onResume(){super.onResume();active=true;if(poll!=null)poll.run();if(nearby!=null&&!entering)nearby.start();if(home!=null&&playback==null)refresh(null);}
    protected void onPause(){active=false;if(poll!=null)handler.removeCallbacks(poll);if(nearby!=null)nearby.stop();if(!entering)generation++;cast.dismiss();if(pull!=null)pull.setRefreshing(false);if(playback!=null&&!CastService.running(playback))closePlayer();super.onPause();}
    protected void onDestroy(){generation++;cancelRequest();if(removeBack!=null)removeBack.run();if(playback!=null)playback.close();metadata.close();cast.release();super.onDestroy();}
}
