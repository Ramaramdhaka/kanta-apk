package com.jgkanta.admin;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.content.Intent;
import android.widget.ImageView;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;
import org.json.JSONObject;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Minimal standalone Android owner console. Firebase UID + database Rules are authority. */
public final class MainActivity extends Activity {
    private static final int BG=0xfffaf9f9,CARD=0xffffffff,SURFACE=0xfff1f0f2;
    private static final int TEXT=0xff19181b,SUB=0xff62616a,ACCENT=0xffd10c1a,GOLD=0xff945100;
    private static final MediaType JSON=MediaType.parse("application/json; charset=utf-8");
    private final ExecutorService pool=Executors.newSingleThreadExecutor();
    private final OkHttpClient http=new OkHttpClient.Builder().callTimeout(20,TimeUnit.SECONDS).build();
    private final SecureRandom random=new SecureRandom();
    private android.content.SharedPreferences vault;
    private String idToken="",refreshToken="";
    private long expiresAt=0;
    private LinearLayout content,records;
    private TextView feedback,stats;
    private EditText customer,search;
    private Spinner plan,type;
    private EditText bannerMessage,bannerLink,updateVersion,updateTitle,updateMessage,updateLink;
    private CheckBox bannerEnabled,updateEnabled;
    private TextView noticesHint;
    private boolean busy=false;
    private int visibleLimit=25;
    private TextView recordsHeader;
    private final Handler uiHandler=new Handler(Looper.getMainLooper());
    private Runnable searchRunnable;
    private final ArrayList<Entry> entries=new ArrayList<>();

    private static class Entry {
        String hash,customer,status,type,expiry,uid,deviceId,plan,collection;
        boolean claimed;
        Entry(String key,JSONObject data,String source) {
            hash=key;collection=source;customer=data.optString("customer","-");
            status=data.optString("status","?");type=data.optString("type","");
            expiry=data.optString("expiry","");uid=data.optString("uid","");
            deviceId=data.optString("deviceId","");plan=data.optString("plan","");
            claimed=data.optBoolean("claimed",false);
        }
    }
    interface Work { void run() throws Exception; }

    @Override public void onCreate(Bundle saved) {
        setTheme(android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(saved);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(CARD);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if(android.os.Build.VERSION.SDK_INT>=29)getWindow().getDecorView().setForceDarkAllowed(false);
        try {
            MasterKey key=new MasterKey.Builder(this)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build();
            vault=EncryptedSharedPreferences.create(this,"jg_admin_key_vault",key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
        } catch(Exception e) { vault=null; } // No insecure plaintext fallback.
        loginScreen();
    }
    @Override protected void onDestroy() {if(searchRunnable!=null)uiHandler.removeCallbacks(searchRunnable);pool.shutdownNow();super.onDestroy();}

    private void execute(Work job,Runnable success) {
        if(busy)return;
        busy=true;
        if(feedback!=null){feedback.setText("Working securely…");feedback.setTextColor(GOLD);}
        pool.execute(()->{
            String failure=null;
            try { job.run(); } catch(Exception e) {
                failure=e.getMessage();
                if(failure==null)failure=e.getClass().getSimpleName();
            }
            final String finalFailure=failure;
            runOnUiThread(()->{
                busy=false;
                if(finalFailure==null) {
                    if(feedback!=null){feedback.setText("Ready");feedback.setTextColor(ACCENT);}
                    if(success!=null)success.run();
                } else {
                    if(feedback!=null){feedback.setText("Error: "+finalFailure);feedback.setTextColor(ACCENT);}
                    Toast.makeText(this,finalFailure,Toast.LENGTH_LONG).show();
                }
            });
        });
    }
    private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private GradientDrawable bg(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);if(color==CARD)d.setStroke(dp(1),0xffe1dfe2);d.setCornerRadius(dp(radius));return d;
    }
    private LinearLayout column(){LinearLayout c=new LinearLayout(this);c.setOrientation(LinearLayout.VERTICAL);return c;}
    private LinearLayout row(){LinearLayout c=new LinearLayout(this);c.setOrientation(LinearLayout.HORIZONTAL);c.setGravity(Gravity.CENTER_VERTICAL);return c;}
    private TextView label(String value,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        return t;
    }
    private void space(LinearLayout c,int height){c.addView(new View(this),new LinearLayout.LayoutParams(1,dp(height)));}
    private LinearLayout card(LinearLayout parent){
        LinearLayout c=column();c.setBackground(bg(CARD,18));c.setPadding(dp(17),dp(17),dp(17),dp(17));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(14);parent.addView(c,lp);
        return c;
    }
    private EditText field(String hint,boolean password){
        EditText e=new EditText(this);e.setSingleLine(true);e.setTextSize(15);e.setTextColor(TEXT);
        e.setHintTextColor(SUB);e.setHint(hint);e.setPadding(dp(14),0,dp(14),0);
        e.setBackground(bg(SURFACE,12));e.setMinHeight(dp(52));
        if(password)e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }
    private Button button(String title,int color,Runnable action){
        Button b=new Button(this);b.setAllCaps(false);b.setText(title);
        b.setTextSize(14);b.setTextColor(color==ACCENT?CARD:TEXT);
        b.setMinWidth(0);b.setMinimumWidth(0);b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));
        b.setPadding(dp(5),dp(8),dp(5),dp(8));
        b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        b.setBackgroundTintList(null);b.setStateListAnimator(null);
        b.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x20000000),bg(color,13),null));
        b.setOnClickListener(v->action.run());return b;
    }
    private final LinearLayout[] pages=new LinearLayout[5];
    private final Button[] tabs=new Button[4];
    private final TextView[] counters=new TextView[5];
    private final Button[] modes=new Button[3];
    private static final String[] TITLES={"Dashboard","Licenses","Notices","Account","Generate key"};
    private static final String[][] CHOICES={
        {"All","Active","On hold","Used","Expired"},
        {"All","30 Days","1 Year","Lifetime"},
        {"All","Device lock","One time"},
        {"All","Today","Next 7 days","Next 30 days"},
        {"Name A–Z","Name Z–A","Expiry soonest"}
    };
    private int[] selected=new int[5];
    private int page,mode;
    private ScrollView scroll;
    private TextView heading;
    private Button soon,filters,sort,plus;
    private LinearLayout shell;

    private LinearLayout.LayoutParams flex(){
        return new LinearLayout.LayoutParams(0,-2,1f);
    }
    private void root(String title,String subtitle){
        shell=column();shell.setBackgroundColor(BG);
        scroll=new ScrollView(this);scroll.setFillViewport(true);
        shell.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        content=column();
        int margin=Math.max(dp(15),(getResources().getDisplayMetrics().widthPixels-dp(560))/2);
        content.setPadding(margin,dp(16),margin,dp(24));
        scroll.addView(content);setContentView(shell);
        if(android.os.Build.VERSION.SDK_INT>=35){
            shell.setOnApplyWindowInsetsListener((view,insets)->{
                android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    |android.view.WindowInsets.Type.displayCutout()|android.view.WindowInsets.Type.ime());
                view.setPadding(bars.left,bars.top,bars.right,bars.bottom);
                return insets;
            });
            shell.requestApplyInsets();
        }
        LinearLayout brand=row();content.addView(brand);
        TextView jg=label("JG",34,ACCENT,true);
        jg.setTypeface(Typeface.create("sans-serif-black",Typeface.ITALIC));
        jg.setPadding(0,0,dp(8),0);brand.addView(jg);
        TextView admin=label("ADMIN",17,TEXT,true);
        admin.setLetterSpacing(.18f);brand.addView(admin,flex());
        if(!idToken.isEmpty()){
            Button reload=button("↻",CARD,this::refresh);
            reload.setTextSize(24);reload.setContentDescription("Refresh records");
            brand.addView(reload,dp(48),dp(48));
        }
        space(content,12);
        LinearLayout line=row();content.addView(line);
        heading=label(title,28,TEXT,true);line.addView(heading,flex());
        plus=button("+",ACCENT,()->openPage(4));
        plus.setTextSize(23);plus.setContentDescription("Generate key");
        plus.setVisibility(View.GONE);line.addView(plus,dp(48),dp(48));
        if(!subtitle.isEmpty())content.addView(label(subtitle,14,SUB,false));
        feedback=label("",12,SUB,false);content.addView(feedback);space(content,8);
    }
    private android.graphics.drawable.Drawable tabIcon(int tab,boolean active){
        android.graphics.drawable.Drawable icon=new android.graphics.drawable.Drawable(){
            final android.graphics.Paint pen=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            public void draw(android.graphics.Canvas c){
                pen.setColor(active?ACCENT:TEXT);
                pen.setStrokeWidth(1.9f);
                pen.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                pen.setStrokeJoin(android.graphics.Paint.Join.ROUND);
                pen.setStyle(android.graphics.Paint.Style.STROKE);
                c.save();c.translate(getBounds().left,getBounds().top);
                c.scale(getBounds().width()/24f,getBounds().height()/24f);
                android.graphics.Path path=new android.graphics.Path();
                switch(tab){
                    case 0:
                        path.moveTo(3,10);path.lineTo(12,3);path.lineTo(21,10);path.lineTo(21,21);
                        path.lineTo(15,21);path.lineTo(15,14);path.lineTo(9,14);path.lineTo(9,21);
                        path.lineTo(3,21);path.close();break;
                    case 1:
                        c.drawCircle(16,8,5,pen);path.moveTo(12,12);path.lineTo(3,21);
                        path.moveTo(5,19);path.lineTo(7,21);path.moveTo(8,16);path.lineTo(10,18);break;
                    case 2:
                        path.moveTo(4,17);path.quadTo(6,15,6,11);path.cubicTo(6,1,18,1,18,11);
                        path.quadTo(18,15,20,17);path.close();path.moveTo(10,20);path.quadTo(12,23,14,20);break;
                    default:
                        c.drawCircle(12,7,4,pen);path.moveTo(4,21);path.cubicTo(4,11,20,11,20,21);break;
                }
                c.drawPath(path,pen);c.restore();
            }
            public void setAlpha(int a){pen.setAlpha(a);}
            public void setColorFilter(android.graphics.ColorFilter f){pen.setColorFilter(f);}
            public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
        };
        icon.setBounds(0,0,dp(21),dp(21));return icon;
    }

    private void openPage(int index){
        page=index;
        View focus=getCurrentFocus();
        if(focus!=null){
            ((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(focus.getWindowToken(),0);
            focus.clearFocus();
        }
        heading.setText(TITLES[index]);
        plus.setVisibility(index==1?View.VISIBLE:View.GONE);
        for(int i=0;i<pages.length;i++)pages[i].setVisibility(i==index?View.VISIBLE:View.GONE);
        for(int i=0;i<tabs.length;i++){
            tabs[i].setSelected(i==index);
            tabs[i].setTextColor(i==index?ACCENT:SUB);
            tabs[i].setBackgroundColor(CARD);
            tabs[i].setCompoundDrawables(null,tabIcon(i,i==index),null,null);
            tabs[i].setCompoundDrawablePadding(dp(3));
        }
        if(index==1)render();
        scroll.scrollTo(0,0);
        pages[index].setAlpha(.55f);
        pages[index].animate().alpha(1).setDuration(160).start();
    }
    @Override public void onBackPressed(){
        if(!idToken.isEmpty() && page!=0 && pages[0]!=null)openPage(0);
        else super.onBackPressed();
    }
    private void mark(Button b,boolean active){
        b.setSelected(active);
        b.setBackground(bg(active?0xffffe7e8:SURFACE,12));
        b.setTextColor(active?ACCENT:TEXT);
    }
    private void statusTile(LinearLayout row,int index,String name,int color){
        LinearLayout tile=column();
        tile.setBackground(bg(CARD,15));tile.setPadding(dp(12),dp(12),dp(8),dp(12));
        LinearLayout.LayoutParams lp=flex();
        if(index%2==0)lp.leftMargin=dp(10);
        row.addView(tile,lp);
        tile.addView(label("●  "+name,14,color,true));
        counters[index]=label("—",28,TEXT,true);tile.addView(counters[index]);
        tile.setOnClickListener(v->quick(index,0));
    }
    private void quick(int status,int expiry){
        selected=new int[]{status,0,0,expiry,expiry>0?2:0};
        search.setText("");setMode(0);visibleLimit=25;openPage(1);
    }
    private void setMode(int index){
        mode=index;
        for(int i=0;i<3;i++)mark(modes[i],index==i);
        search.setHint(new String[]{"Search customer name","Search license key","Search hash"}[index]);
        search.setInputType(index==1?InputType.TYPE_CLASS_NUMBER:
            InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    }
    private void options(LinearLayout body,int group,int[] draft){
        body.addView(label(new String[]{"Status","Plan","License type","Expiry","Sort by"}[group],15,TEXT,true));
        space(body,6);
        String[] choices=CHOICES[group];
        Button[] chips=new Button[choices.length];
        LinearLayout line=null;
        int columns=getResources().getConfiguration().screenWidthDp<390 || getResources().getConfiguration().fontScale>1.1f?2:3;
        for(int i=0;i<choices.length;i++){
            if(i%columns==0){line=row();body.addView(line);space(body,6);}
            final int pos=i;
            Button chip=button(choices[i],SURFACE,()->{
                draft[group]=pos;
                for(int j=0;j<chips.length;j++)mark(chips[j],j==pos);
            });
            chips[i]=chip;chip.setTextSize(13);mark(chip,i==draft[group]);
            LinearLayout.LayoutParams lp=flex();lp.rightMargin=dp(4);line.addView(chip,lp);
        }
        space(body,8);
    }
    private void showFilters(){
        android.app.Dialog sheet=new android.app.Dialog(this,android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        LinearLayout box=column();box.setPadding(dp(16),dp(14),dp(16),dp(16));box.setBackground(bg(CARD,20));
        int[] draft=selected.clone();
        LinearLayout top=row();box.addView(top);
        top.addView(label("Filters",22,TEXT,true),flex());
        ScrollView sc=new ScrollView(this);LinearLayout body=column();sc.addView(body);
        Runnable build=()->{body.removeAllViews();for(int i=0;i<draft.length;i++)options(body,i,draft);};
        top.addView(button("Reset",SURFACE,()->{java.util.Arrays.fill(draft,0);build.run();sc.scrollTo(0,0);}));
        build.run();
        box.addView(sc,new LinearLayout.LayoutParams(-1,0,1));
        box.addView(button("Apply filters",ACCENT,()->{
            selected=draft;visibleLimit=25;render();scroll.scrollTo(0,0);sheet.dismiss();
        }));
        sheet.setContentView(box);sheet.show();
        android.view.Window w=sheet.getWindow();
        if(w!=null){
            w.setBackgroundDrawableResource(android.R.color.transparent);w.setGravity(Gravity.BOTTOM);
            w.setLayout(Math.min(dp(540),getResources().getDisplayMetrics().widthPixels),
                (int)(getResources().getDisplayMetrics().heightPixels*.85));
        }
    }
    private void loginScreen(){
        idToken="";refreshToken="";expiresAt=0;
        if(searchRunnable!=null)uiHandler.removeCallbacks(searchRunnable);
        page=0;records=null;search=null;entries.clear();
        root("Admin login","Sign in to manage JG licenses");
        LinearLayout c=card(content);
        c.addView(label("Owner-only license management",18,TEXT,true));space(c,13);
        EditText email=field("Admin email",false);
        email.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        email.setText(BuildConfig.ADMIN_EMAIL);c.addView(email);space(c,11);
        EditText pass=field("Firebase admin password",true);c.addView(pass);space(c,14);
        c.addView(button("SIGN IN",ACCENT,()->{
            String e=email.getText().toString().trim(),p=pass.getText().toString();
            if(!BuildConfig.ADMIN_EMAIL.equalsIgnoreCase(e)||p.isEmpty()){
                feedback.setText("Enter registered admin email and Firebase password.");return;
            }
            pass.setText("");
            execute(()->{
                JSONObject body=new JSONObject();body.put("email",e);body.put("password",p);
                body.put("returnSecureToken",true);
                JSONObject result=request("POST",
                    "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key="+enc(BuildConfig.API_KEY),
                    body,null);
                if(!BuildConfig.ADMIN_UID.equals(result.optString("localId")))throw new IOException("Account is not authorized owner");
                idToken=result.getString("idToken");refreshToken=result.getString("refreshToken");
                expiresAt=System.currentTimeMillis()+result.optLong("expiresIn",3600)*1000L;
            },()->{dashboard();refresh();});
        }));
        space(content,14);content.addView(label("No fixed admin/123 credential is saved. The owner UID is checked again by Firebase Rules.",12,SUB,false));
    }
    private String enc(String value){return URLEncoder.encode(value,StandardCharsets.UTF_8);}
    private JSONObject request(String method,String url,JSONObject body,String condition)throws Exception{
        Request.Builder b=new Request.Builder().url(url).header("Accept","application/json").header("Cache-Control","no-store");
        if(condition!=null)b.header("If-Match",condition);
        if("GET".equals(method))b.get();
        else if("DELETE".equals(method))b.delete();
        else b.method(method,RequestBody.create(body==null?"{}":body.toString(),JSON));
        try(Response response=http.newCall(b.build()).execute()){
            String raw=response.body()==null?"":response.body().string();
            if(!response.isSuccessful()){
                if(response.code()==412)throw new IOException("KEY_COLLISION");
                if(response.code()==401||response.code()==403)throw new IOException("Firebase 401/403: check database Rules and admin account");
                throw new IOException("Firebase HTTP "+response.code());
            }
            return raw.isEmpty()||"null".equals(raw)?new JSONObject():new JSONObject(raw);
        }
    }
    private String sessionToken()throws Exception {
        if(idToken.isEmpty())throw new IOException("Sign in again");
        if(System.currentTimeMillis()+60000<expiresAt)return idToken;
        Request req=new Request.Builder().url("https://securetoken.googleapis.com/v1/token?key="+enc(BuildConfig.API_KEY))
            .post(RequestBody.create("grant_type=refresh_token&refresh_token="+enc(refreshToken),
                MediaType.parse("application/x-www-form-urlencoded"))).build();
        try(Response resp=http.newCall(req).execute()){
            if(!resp.isSuccessful())throw new IOException("Session expired, please sign in again");
            JSONObject data=new JSONObject(resp.body().string());
            idToken=data.getString("id_token");refreshToken=data.optString("refresh_token",refreshToken);
            expiresAt=System.currentTimeMillis()+data.optLong("expires_in",3600)*1000L;
            return idToken;
        }
    }
    private JSONObject database(String method,String path,JSONObject value,String condition)throws Exception{
        return request(method,BuildConfig.DB_URL+"/"+path+".json?auth="+enc(sessionToken()),value,condition);
    }
    private String hashKey(String key)throws Exception {
        if(!key.matches("[0-9]{8}")||!BuildConfig.HASH_SALT.matches("[A-Za-z0-9_-]{24,128}"))
            throw new IOException("Invalid key or build license salt");
        byte[] bytes=MessageDigest.getInstance("SHA-256").digest(
            (key+BuildConfig.HASH_SALT).getBytes(StandardCharsets.UTF_8));
        StringBuilder builder=new StringBuilder(64);
        for(byte v:bytes)builder.append(String.format(Locale.US,"%02x",v&255));
        return builder.toString();
    }
    private String newKey(){return Integer.toString(random.nextInt(90000000)+10000000);}
    private Spinner dropdown(String[] options){
        Spinner s=new Spinner(this);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,options);
        s.setAdapter(adapter);return s;
    }
    private void dashboard(){
        root("Dashboard","");
        selected=new int[5];visibleLimit=25;
        for(int i=0;i<pages.length;i++){pages[i]=column();content.addView(pages[i]);}
        LinearLayout nav=row();nav.setBackgroundColor(CARD);nav.setPadding(dp(4),dp(6),dp(4),dp(6));
        shell.addView(nav);
        String[] names={"Home","Licenses","Notices","Account"};
        for(int i=0;i<4;i++){
            int pos=i;
            Button b=button(names[i],CARD,()->openPage(pos));
            b.setTextSize(12);b.setPadding(0,dp(9),0,dp(9));tabs[i]=b;nav.addView(b,flex());
        }
        LinearLayout home=pages[0];
        LinearLayout hero=card(home);
        GradientDrawable red=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xffed1121,0xffac0011});
        red.setCornerRadius(dp(18));hero.setBackground(red);
        hero.addView(label("Total licenses",16,CARD,true));
        counters[0]=label("—",42,CARD,true);hero.addView(counters[0]);
        hero.setOnClickListener(v->quick(0,0));
        LinearLayout first=row(),second=row();home.addView(first);space(home,10);home.addView(second);
        statusTile(first,1,"Active",0xff08783a);statusTile(first,2,"On hold",0xff995000);
        statusTile(second,3,"Used",0xff225cb9);statusTile(second,4,"Expired",ACCENT);
        space(home,16);home.addView(button("+  Generate key",ACCENT,()->openPage(4)));
        space(home,12);soon=button("Expiring in 7 days",0xffffefe4,()->quick(0,2));home.addView(soon);
        space(home,10);home.addView(button("Banner & updates   ›",CARD,()->openPage(2)));
        space(home,10);stats=label("Loading records…",12,SUB,false);home.addView(stats);
        LinearLayout account=card(pages[3]);account.addView(label("Signed in as",13,SUB,false));
        account.addView(label(BuildConfig.ADMIN_EMAIL,16,TEXT,true));space(account,18);
        account.addView(button("Log out",ACCENT,()->{if(!busy)loginScreen();else Toast.makeText(this,"Wait for the current operation",Toast.LENGTH_SHORT).show();}));
        LinearLayout notice=card(pages[2]);
        notice.addView(label("CUSTOMER BANNER & APP UPDATES",13,ACCENT,true));space(notice,7);
        notice.addView(label("Set messages remotely without changing JG Kanta Bluetooth settings.",12,SUB,false));
        space(notice,11);
        bannerEnabled=new CheckBox(this);
        bannerEnabled.setText("Show announcement banner");bannerEnabled.setTextColor(TEXT);
        notice.addView(bannerEnabled);
        bannerMessage=field("Banner message (up to 180 characters)",false);
        bannerMessage.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(180)});
        notice.addView(bannerMessage);space(notice,8);
        bannerLink=field("Optional HTTPS banner link",false);notice.addView(bannerLink);
        space(notice,12);
        updateEnabled=new CheckBox(this);
        updateEnabled.setText("Announce new JG Kanta APK version");updateEnabled.setTextColor(TEXT);
        notice.addView(updateEnabled);
        updateVersion=field("New APK versionCode (must be greater than installed)",false);
        updateVersion.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        notice.addView(updateVersion);space(notice,8);
        updateTitle=field("Update title",false);notice.addView(updateTitle);space(notice,8);
        updateMessage=field("Update notice text",false);notice.addView(updateMessage);space(notice,8);
        updateLink=field("HTTPS link to new APK / official download page",false);
        notice.addView(updateLink);space(notice,10);
        noticesHint=label("Remote notices require updated Firebase database Rules.",12,SUB,false);
        notice.addView(noticesHint);space(notice,10);
        notice.addView(button("LOAD SAVED NOTICES",SURFACE,this::loadNotices));space(notice,7);
        notice.addView(button("SAVE & PUBLISH CUSTOMER NOTICES",ACCENT,this::saveNotices));
        LinearLayout generator=card(pages[4]);
        generator.addView(label("GENERATE 8-DIGIT KEY",12,ACCENT,true));space(generator,12);
        customer=field("Customer name",false);generator.addView(customer);space(generator,11);
        generator.addView(label("Validity plan",12,SUB,false));space(generator,5);
        plan=dropdown(new String[]{"30 Days • ₹300","1 Year • ₹1200","Lifetime • ₹2000"});
        generator.addView(plan);space(generator,11);
        generator.addView(label("License type",12,SUB,false));space(generator,5);
        type=dropdown(new String[]{"Device Lock (1 phone)","One Time (single claim)"});
        generator.addView(type);space(generator,14);
        generator.addView(button("+ GENERATE KEY",ACCENT,this::generate));
        LinearLayout history=pages[1],segments=row();history.addView(segments);
        String[] fields={"Name","Key","Hash"};
        search=field("Search customer name",false);
        for(int i=0;i<3;i++){
            int pos=i;
            modes[i]=button(fields[i],SURFACE,()->{
                setMode(pos);search.setText("");visibleLimit=25;render();
            });
            segments.addView(modes[i],flex());
        }
        setMode(0);space(history,10);
        LinearLayout searchRow=row();history.addView(searchRow);
        searchRow.addView(search,flex());
        Button clear=button("×",CARD,()->search.setText(""));
        clear.setContentDescription("Clear search");searchRow.addView(clear,dp(46),dp(48));
        space(history,9);LinearLayout tools=row();history.addView(tools);
        filters=button("Filters",CARD,this::showFilters);tools.addView(filters,flex());
        sort=button("Name A–Z",CARD,()->{
            new AlertDialog.Builder(this).setTitle("Sort by").setItems(CHOICES[4],(dialog,i)->{
                selected[4]=i;visibleLimit=25;render();
            }).show();
        });tools.addView(sort,flex());space(history,10);
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int c,int a){}
            public void onTextChanged(CharSequence s,int st,int before,int count){
                if(searchRunnable!=null)uiHandler.removeCallbacks(searchRunnable);
                searchRunnable=()->{visibleLimit=25;render();};
                uiHandler.postDelayed(searchRunnable,180);
            }
            public void afterTextChanged(Editable e){}
        });
        recordsHeader=label("Loading records…",12,SUB,false);history.addView(recordsHeader);space(history,9);
        records=column();history.addView(records);
        history.addView(label("Original keys are encrypted on this phone. Keep an external backup; hashes cannot be reversed.",11,SUB,false));
        openPage(0);
    }
    private void refresh() {
        if(idToken.isEmpty())return;
        final ArrayList<Entry> loaded=new ArrayList<>();
        final boolean[] canReadOld={true};
        final JSONObject[] remoteNotices={null};
        execute(()->{
            try {remoteNotices[0]=database("GET","appPublic/jgKanta",null,null);}
            catch(IOException ignored){/* Optional while Rules are not yet published. */}
            addRecords(loaded,database("GET","licenses",null,null),"licenses");
            try { addRecords(loaded,database("GET","keys",null,null),"keys"); }
            catch(IOException denied) {canReadOld[0]=false;}
            Collections.sort(loaded,(a,b)->a.customer.compareToIgnoreCase(b.customer));
        },()->{
            entries.clear();entries.addAll(loaded);
            updateCounters(canReadOld[0]);
            visibleLimit=25;render();
            if(remoteNotices[0]!=null)populateNotices(remoteNotices[0]);
        });
    }
    private void addRecords(ArrayList<Entry> output,JSONObject json,String source) {
        Iterator<String> it=json.keys();
        while(it.hasNext()){
            String k=it.next();
            if(!k.matches("licenses".equals(source)?"[a-f0-9]{64}":"[0-9]{8}"))continue;
            JSONObject value=json.optJSONObject(k);
            if(value!=null)output.add(new Entry(k,value,source));
        }
    }
    private boolean expired(Entry e){
        try{return LocalDate.parse(e.expiry).isBefore(LocalDate.now());}
        catch(Exception ignored){return false;}
    }

    private static String cleanUrl(String value)throws IOException{
        String input=value==null?"":value.trim();
        if(input.isEmpty())return "";
        if(input.length()>500)throw new IOException("Link too long");
        try {
            java.net.URI parsed=new java.net.URI(input);
            if(!"https".equalsIgnoreCase(parsed.getScheme()) ||
                parsed.getHost()==null || parsed.getUserInfo()!=null) {
                throw new IOException("Use a valid HTTPS link");
            }
            return parsed.toString();
        } catch(java.net.URISyntaxException error){throw new IOException("Invalid HTTPS link");}
    }
    private void populateNotices(JSONObject notice){
        JSONObject banner=notice.optJSONObject("banner");
        JSONObject update=notice.optJSONObject("update");
        if(banner!=null) {
            bannerEnabled.setChecked(banner.optBoolean("enabled",false));
            bannerMessage.setText(banner.optString("text",""));
            bannerLink.setText(banner.optString("url",""));
        }
        if(update!=null) {
            updateEnabled.setChecked(update.optBoolean("enabled",false));
            int code=update.optInt("versionCode",0);
            updateVersion.setText(code==0?"":String.valueOf(code));
            updateTitle.setText(update.optString("title",""));
            updateMessage.setText(update.optString("message",""));
            updateLink.setText(update.optString("url",""));
        }
        if(noticesHint!=null)noticesHint.setText("Current notice configuration loaded from Firebase.");
    }
    private void loadNotices(){
        final JSONObject[] loaded={null};
        execute(()->loaded[0]=database("GET","appPublic/jgKanta",null,null),
            ()->{
                if(loaded[0]!=null)populateNotices(loaded[0]);
                else noticesHint.setText("No published notices yet. Configure and Save.");
            });
    }
    private void saveNotices(){
        String announcement=bannerMessage.getText().toString().trim();
        String bannerHref=bannerLink.getText().toString().trim();
        String title=updateTitle.getText().toString().trim();
        String description=updateMessage.getText().toString().trim();
        String updateHref=updateLink.getText().toString().trim();
        boolean showBanner=bannerEnabled.isChecked(),showUpdate=updateEnabled.isChecked();
        int code=0;
        String rawCode=updateVersion.getText().toString().trim();
        try {if(!rawCode.isEmpty())code=Integer.parseInt(rawCode);}
        catch(NumberFormatException error){feedback.setText("Invalid update versionCode");return;}
        if(showBanner&&announcement.isEmpty()){feedback.setText("Banner text is required");return;}
        if(showUpdate&&(code<1||updateHref.isEmpty())){
            feedback.setText("Update needs versionCode and HTTPS download link");return;
        }
        if(title.length()>80||description.length()>260){
            feedback.setText("Update title/message too long");return;
        }
        final int requestedVersion=code;
        execute(()->{
            JSONObject banner=new JSONObject();
            banner.put("enabled",showBanner);
            banner.put("id",String.valueOf(System.currentTimeMillis()));
            banner.put("text",announcement);
            banner.put("url",cleanUrl(bannerHref));
            JSONObject update=new JSONObject();
            update.put("enabled",showUpdate);
            update.put("versionCode",requestedVersion);
            update.put("title",title.isEmpty()?"New JG Kanta update available":title);
            update.put("message",description.isEmpty()?"A newer version is available.":description);
            update.put("url",cleanUrl(updateHref));
            JSONObject publicInfo=new JSONObject();
            publicInfo.put("banner",banner);publicInfo.put("update",update);
            database("PUT","appPublic/jgKanta",publicInfo,null);
        },()->{
            noticesHint.setText("Saved successfully. Users will see updates on the next app open.");
            Toast.makeText(this,"Notices published",Toast.LENGTH_LONG).show();
        });
    }

    private void generate(){
        final String name=customer.getText().toString().trim();
        if(name.isEmpty()||name.length()>120){feedback.setText("Enter customer name (max 120 chars)");return;}
        final int period=plan.getSelectedItemPosition(),kind=type.getSelectedItemPosition();
        final String[] output=new String[1];
        final Entry[] newLicense=new Entry[1];
        execute(()->{
            for(int i=0;i<10;i++){
                String plain=newKey(),hashed=hashKey(plain);
                JSONObject node=new JSONObject();
                node.put("customer",name);node.put("status","ACTIVE");
                node.put("type",kind==0?"DEVICE_LOCK":"ONE_TIME");
                node.put("expiry",period==2?"2099-12-31":LocalDate.now().plusDays(period==0?30:365).toString());
                node.put("plan",period==0?"30 Days":period==1?"1 Year":"Lifetime");
                node.put("claimed",false);node.put("uid","");node.put("deviceId","");
                node.put("createdAt",System.currentTimeMillis());
                try {
                    database("PUT","licenses/"+hashed,node,"null_etag");
                    if(vault!=null)vault.edit().putString(hashed,plain).apply();
                    output[0]=plain;newLicense[0]=new Entry(hashed,node,"licenses");return;
                } catch(IOException collision) {
                    if("KEY_COLLISION".equals(collision.getMessage()))continue;
                    throw collision;
                }
            }
            throw new IOException("Could not generate unique key");
        },()->{
            customer.setText("");
            copySilently(output[0]);
            new AlertDialog.Builder(this).setTitle("JG License Created ✓")
                .setMessage(message(newLicense[0],output[0])+"\n\n8-digit key copied to clipboard.")
                .setPositiveButton("WhatsApp Share",(dlg,which)->share(newLicense[0],output[0]))
                .setNeutralButton("Copy Key",(dlg,which)->copy(output[0]))
                .setNegativeButton("Done",null).show();
            refresh();
        });
    }
    private void copySilently(String value){
        ClipboardManager cm=(ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("JG License Key",value));
    }
    private void copy(String value){
        copySilently(value);Toast.makeText(this,"License key copied",Toast.LENGTH_SHORT).show();
    }
    private String known(Entry e){
        if("keys".equals(e.collection))return e.hash;
        return vault==null?null:vault.getString(e.hash,null);
    }
    private String message(Entry e,String key){
        String p=e.plan;
        if("30 Days".equals(p))p+=" (₹300)";
        else if("1 Year".equals(p))p+=" (₹1200)";
        else if("Lifetime".equals(p))p+=" (₹2000)";
        return "🔐 *JG Kanta License*\n\n"+
            "👤 Customer: "+e.customer+"\n"+
            "🔑 *License Key: "+key+"*\n"+
            "📦 Plan: "+p+"\n"+
            "📅 Validity: "+("Lifetime".equals(e.plan)?"Lifetime (system expiry "+e.expiry+")":e.expiry)+"\n"+
            "📱 Type: "+("ONE_TIME".equals(e.type)?"One-Time":"Device Lock (1 mobile)")+"\n\n"+
            "Open JG Kanta and enter the 8-digit key to activate your license.\nThank you!";
    }
    private void share(Entry e,String key){
        if(key==null||!key.matches("[0-9]{8}"))return;
        copySilently(key);
        Intent intent=new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT,message(e,key));
        try {startActivity(Intent.createChooser(intent,"Share license via WhatsApp"));}
        catch(Exception error){Toast.makeText(this,"WhatsApp/share app not installed",Toast.LENGTH_LONG).show();}
    }
    private void linkOriginal(Entry e){
        EditText key=field("Original 8-digit number",false);
        key.setInputType(InputType.TYPE_CLASS_NUMBER);
        key.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(8)});
        new AlertDialog.Builder(this).setTitle("Link original key")
            .setMessage("For keys created earlier on the website, enter the original 8-digit number once. It is stored encrypted on this phone.")
            .setView(key).setPositiveButton("Link",(dialog,which)->{
                String value=key.getText().toString().trim();
                try{
                    if(!e.hash.equals(hashKey(value)))throw new IOException("Key does not match this record");
                    if(vault==null)throw new IOException("Encrypted storage unavailable");
                    vault.edit().putString(e.hash,value).apply();
                    render();
                }catch(Exception err){Toast.makeText(this,err.getMessage(),Toast.LENGTH_LONG).show();}
            }).setNegativeButton("Cancel",null).show();
    }
    private static LocalDate date(Entry e){
        try{return LocalDate.parse(e.expiry);}catch(Exception ignored){return LocalDate.MAX;}
    }
    private static boolean statusMatches(Entry e,int index,LocalDate today){
        switch(index){
            case 1:return "ACTIVE".equals(e.status)&&!e.claimed&&!date(e).isBefore(today);
            case 2:return "HOLD".equals(e.status);
            case 3:return e.claimed||"USED".equals(e.status);
            case 4:return date(e).isBefore(today);
            default:return true;
        }
    }
    private static boolean due(Entry e,int range,LocalDate today){
        if(range==0)return true;
        LocalDate end=date(e);
        return !"Lifetime".equalsIgnoreCase(e.plan)&&!end.isBefore(today)
            &&!end.isAfter(today.plusDays(range==1?0:range==2?7:30));
    }
    private static boolean matches(Entry e,int[] f,LocalDate today,int mode,String q,String queryHash,String original){
        if(!statusMatches(e,f[0],today)||!due(e,f[3],today))return false;
        if(f[1]!=0&&!CHOICES[1][f[1]].equalsIgnoreCase(e.plan.trim()))return false;
        if(f[2]!=0&&!(f[2]==1?"DEVICE_LOCK":"ONE_TIME").equals(e.type))return false;
        if(q.isEmpty())return true;
        if(mode==0)return e.customer.toLowerCase(Locale.ROOT).contains(q);
        if(mode==1)return (original!=null&&original.contains(q))||e.hash.equals(queryHash)
            ||("keys".equals(e.collection)&&e.hash.contains(q));
        return !"keys".equals(e.collection)&&e.hash.contains(q);
    }
    private void updateCounters(boolean canReadOld){
        int[] count=new int[5];int old=0,next=0;
        LocalDate today=LocalDate.now();
        for(Entry e:entries){
            for(int i=0;i<count.length;i++)if(statusMatches(e,i,today))count[i]++;
            if(due(e,2,today))next++;
            if("keys".equals(e.collection))old++;
        }
        for(int i=0;i<count.length;i++)counters[i].setText(String.valueOf(count[i]));
        soon.setText("Expiring in 7 days     "+next+"   ›");
        stats.setText("Old keys: "+(canReadOld?String.valueOf(old):"not readable"));
    }
    private void render(){
        if(records==null||search==null||page!=1)return;
        int count=0;
        for(int i=0;i<4;i++)if(selected[i]!=0)count++;
        filters.setText(count==0?"Filters":"Filters ("+count+")");
        sort.setText(CHOICES[4][selected[4]]+"  ▾");
        records.removeAllViews();
        String q=search.getText().toString().trim().toLowerCase(Locale.ROOT);
        String queryHash="";
        if(mode==1&&q.matches("[0-9]{8}"))try{queryHash=hashKey(q);}catch(Exception ignored){}
        int matching=0,shown=0;
        LocalDate today=LocalDate.now();
        ArrayList<Entry> sorted=new ArrayList<>(entries);
        java.util.Comparator<Entry> byName=(a,b)->a.customer.compareToIgnoreCase(b.customer);
        if(selected[4]==2)sorted.sort(java.util.Comparator.comparing(MainActivity::date).thenComparing(byName));
        else sorted.sort(selected[4]==1?byName.reversed():byName);
        for(Entry e:sorted){
            String original=mode==1&&!q.isEmpty()?known(e):null;
            if(!matches(e,selected,today,mode,q,queryHash,original))continue;
            matching++;
            if(shown>=visibleLimit)continue;
            shown++;
            final String originalKey=original==null?known(e):original;
            LinearLayout item=card(records);
            LinearLayout top=row();item.addView(top);
            top.addView(label(e.customer,17,TEXT,true),flex());
            boolean old=expired(e),hold="HOLD".equals(e.status),used=e.claimed||"USED".equals(e.status);
            String state=old?"Expired":hold?"On hold":used?"Used":"ACTIVE".equals(e.status)?"Active":e.status;
            TextView badge=label(state,12,old?ACCENT:hold?GOLD:used?0xff1758aa:0xff106633,true);
            badge.setBackground(bg(old?0xffffe8ec:hold?0xffffefca:used?0xffe6f1ff:0xffdcf7df,18));
            badge.setPadding(dp(9),dp(4),dp(9),dp(4));top.addView(badge);space(item,6);
            item.addView(label((originalKey==null?"HASH "+e.hash.substring(0,12)+"…":originalKey)+
                "  •  "+e.plan,14,ACCENT,true));space(item,5);
            item.addView(label(("keys".equals(e.collection)?"Old Key":"Secure Key")+" • "+
                e.status+(expired(e)?" • EXPIRED":"")+" • "+e.type,12,SUB,false));
            item.addView(label(("Lifetime".equals(e.plan)?"Lifetime":"Validity until: "+e.expiry)+
                (e.claimed?" • Claimed":" • Unclaimed"),12,SUB,false));
            space(item,10);
            LinearLayout actions=row();item.addView(actions);
            if(originalKey!=null){
                actions.addView(button("Copy",SURFACE,()->copy(originalKey)),
                    new LinearLayout.LayoutParams(0,-2,1f));
                LinearLayout.LayoutParams wa=new LinearLayout.LayoutParams(0,-2,1.5f);
                wa.leftMargin=dp(4);
                actions.addView(button("WhatsApp",0xffd9f8e5,()->share(e,originalKey)),wa);
            }else{
                actions.addView(button("Link key",SURFACE,()->linkOriginal(e)),
                    new LinearLayout.LayoutParams(0,-2,1f));
            }
            LinearLayout.LayoutParams mp=new LinearLayout.LayoutParams(0,-2,1f);mp.leftMargin=dp(4);
            actions.addView(button("Manage",CARD,()->manage(e)),mp);
        }
        if(recordsHeader!=null)recordsHeader.setText("Showing "+shown+" of "+matching+
            " matching • Total records "+entries.size());
        if(matching>visibleLimit)records.addView(button(
            "Show next "+Math.min(25,matching-visibleLimit)+" keys",SURFACE,
            ()->{visibleLimit+=25;render();}));
        if(matching==0)records.addView(label("No records found.",13,SUB,false));
    }
    private void manage(Entry entry){
        String[] actions={entry.status.equals("ACTIVE")?"Put on HOLD":"Activate","Reset Device + Owner","Delete License"};
        new AlertDialog.Builder(this).setTitle(entry.customer).setItems(actions,(dialog,which)->{
            if(which==0)confirm("Change license status?",()->{
                JSONObject value=new JSONObject();value.put("status",entry.status.equals("ACTIVE")?"HOLD":"ACTIVE");
                database("PATCH",entry.collection+"/"+entry.hash,value,null);
            });
            else if(which==1)confirm("Reset claim? Another device could activate this key.",()->{
                JSONObject value=new JSONObject();value.put("claimed",false);value.put("uid","");value.put("deviceId","");
                database("PATCH",entry.collection+"/"+entry.hash,value,null);
            });
            else confirm("Permanently delete this customer's license?",()->{
                database("DELETE",entry.collection+"/"+entry.hash,null,null);
                if(vault!=null)vault.edit().remove(entry.hash).apply();
            });
        }).show();
    }
    private void confirm(String question,Work job){
        new AlertDialog.Builder(this).setTitle("Confirm admin action").setMessage(question)
            .setPositiveButton("Confirm",(dialog,which)->execute(job,this::refresh))
            .setNegativeButton("Cancel",null).show();
    }
}
