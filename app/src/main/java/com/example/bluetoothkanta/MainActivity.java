package com.example.bluetoothkanta;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.net.Uri;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** JG Kanta • Main screen + PIN settings + online, fail-closed license gate. */
public class MainActivity extends Activity {
    private static final int RC_BLUETOOTH = 31;
    private static final int RC_DISCOVERABLE = 32;
    private static final int RC_OUTGOING_SCAN = 33;
    private BluetoothDevice pendingManualDevice;
    private static final int BG = Color.WHITE;
    private static final int PANEL = Color.WHITE;
    private static final int FIELD = Design.SOFT;
    private static final int ACCENT = Design.RED;
    private static final int INK = Design.INK;
    private static final int MUTED = 0xff605e66;
    private static final int RED = 0xffb00015;
    private static final int GREEN = 0xff13753d;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final List<BluetoothDevice> paired = new ArrayList<>();
    private SharedPreferences prefs;
    private LicenseStore licenseStore;
    private BluetoothAdapter bluetooth;
    private BluetoothController transport;
    private KantaService kantaService;
    private boolean boundToService;
    private boolean working = false;
    private boolean licensed = false;
    private boolean wasBackgrounded = false;
    private boolean settingsShowing = false;
    private boolean destroyed = false;
    private String activeKey;
    private String licenseType = "";
    private String expiry = "";

    private TextView mainStatus, sentCount, frameLabel, settingsLog, realNameLabel, loginError;
    private EditText weightEdit, intervalEdit, deviceNameEdit;
    private Spinner receiver1, receiver2;
    private Button loginButton;
    private ProgressBar loginSpinner;
    private int savedInterval = 100;
    private String noticeDialogAttempt = "";

    private final KantaService.UiListener serviceObserver = (status, connected, sent, log) -> {
        if (mainStatus != null && !settingsShowing) {
            mainStatus.setText((connected>0?"●  ":"")+status);
            refreshControls();
            mainStatus.setTextColor(connected > 0 ? GREEN : MUTED);
        }
        if (sentCount != null && !settingsShowing) sentCount.setText("Frames sent: " + sent);
        if (settingsLog != null && settingsShowing) settingsLog.setText(log);
    };
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (!(binder instanceof KantaService.LocalBinder)) return;
            kantaService = ((KantaService.LocalBinder) binder).service();
            transport = kantaService.controller();
            kantaService.attach(serviceObserver);
            kantaService.setActivityVisible(true);
            if (licensed && activeKey != null) {
                kantaService.authorize(activeKey, licenseType);
                showMain();
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            kantaService = null;
            transport = null;
            boundToService = false;
            if (licensed && !destroyed) {
                licensed = false;
                showBlocked("JG background service disconnected. Reopen JG.", activeKey);
            }
        }
    };

    @Override public void onCreate(Bundle state) {
        setTheme(android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR |
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            View host=findViewById(android.R.id.content);
            host.setOnApplyWindowInsetsListener((v,insets)->{
                android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
                v.setPadding(bars.left,bars.top,bars.right,bars.bottom);
                return insets;
            });
        }
        if(android.os.Build.VERSION.SDK_INT>=29)getWindow().getDecorView().setForceDarkAllowed(false);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (!SecurityGuard.enforce(this)) return;
        FirebaseLicenseSession.begin(getApplicationContext());
        prefs = getSharedPreferences("jg_ui", MODE_PRIVATE);
        try {
            licenseStore = new LicenseStore(this);
        } catch (Exception storageFailure) {
            LinearLayout problem = base(Gravity.CENTER);
            title(problem, "JG", 42, Gravity.CENTER);
            label(problem, "Secure license storage unavailable. Please reinstall or contact support.",
                    16, RED, Gravity.CENTER);
            setContentView(problem);
            return;
        }
        BluetoothManager mgr = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        bluetooth = mgr == null ? null : mgr.getAdapter();
        savedInterval = prefs.getInt("interval_ms", 100);
        String saved = licenseStore.getDeviceLockKey();
        if (saved == null) showLogin(null);
        else checkLicense(saved, true);
    }

    @Override protected void onStart() {
        super.onStart();
        if (wasBackgrounded && licensed && activeKey != null &&
                Obfuscated.deviceLock().equals(licenseType)) {
            wasBackgrounded = false;
            checkLicense(activeKey, true);
        } else {
            wasBackgrounded = false;
            if (licensed) bindToKanta();
        }
        if (kantaService != null) kantaService.setActivityVisible(true);
    }

    @Override protected void onStop() {
        if (licensed) wasBackgrounded = true;
        if (kantaService != null) {
            kantaService.setActivityVisible(false);
            kantaService.detach(serviceObserver);
        }
        unbindFromKanta();
        super.onStop();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        unbindFromKanta();
        // The foreground service owns all SPP sockets, not the Activity.
        network.shutdownNow();
        super.onDestroy();
    }

    private void unbindFromKanta() {
        if (boundToService) {
            try { unbindService(connection); } catch (Exception ignored) { }
            boundToService = false;
        }
        kantaService = null;
        transport = null;
    }

    private void startServiceWithBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= 31 && !allowedConnect()) {
            requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE
            }, RC_BLUETOOTH);
            return;
        }
        bindToKanta();
    }

    private void bindToKanta() {
        if (boundToService || !licensed || activeKey == null) return;
        Intent intent = new Intent(this, KantaService.class).setAction(KantaService.ACTION_RUN);
        try {
            startForegroundService(intent);
            boundToService = bindService(new Intent(this, KantaService.class),
                    connection, Context.BIND_AUTO_CREATE);
            if (!boundToService) showBlocked("Could not connect to JG service.", activeKey);
        } catch (Exception ex) {
            showBlocked("Unable to start background Bluetooth service.", activeKey);
        }
    }

    private void stopTransport() {
        KantaService active = KantaService.active();
        if (active != null) active.endAuthorizedSession();
        unbindFromKanta();
    }

    private void checkLicense(String key, boolean silent) {
        if (working) return;
        working = true;
        licensed = false;  // Important: never grant access until fresh verification succeeds.
        if (silent) {
            showSplash("Verifying your JG license...");
        } else {
            // Keep login UI visible so the requested loading spinner remains visible.
            if (loginButton != null) loginButton.setEnabled(false);
            if (loginSpinner != null) loginSpinner.setVisibility(View.VISIBLE);
            if (loginError != null) { loginError.setText("Checking license..."); loginError.setTextColor(MUTED); }
        }
        network.execute(() -> {
            LicenseVerifier.Result result = LicenseVerifier.verify(getApplicationContext(), key, silent);
            main.post(() -> {
                if (destroyed) return;
                working = false;
                if (result.valid) {
                    licenseStore.resetFailures();
                    activeKey = key;
                    licenseType = result.type;
                    expiry = result.expiry;
                    if (Obfuscated.deviceLock().equals(result.type)) {
                        try { licenseStore.saveDeviceLockKey(key); }
                        catch (Exception e) {
                            activeKey = null;
                            showLogin("Cannot securely save license: " + e.getMessage());
                            return;
                        }
                    } else {
                        // ONE_TIME never written to prefs. It expires when process restarts.
                        licenseStore.clear();
                    }
                    licensed = true;
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    if (kantaService != null) {
                        kantaService.authorize(activeKey, licenseType);
                        showMain();
                    } else {
                        showSplash("Starting JG Bluetooth service...");
                        startServiceWithBluetoothPermission();
                    }
                    if (!silent && result.message != null && !result.message.isEmpty()) {
                        Toast.makeText(this, result.message, Toast.LENGTH_LONG).show();
                    }
                } else {
                    if (!silent && result.badKeyAttempt) licenseStore.failAttempt();
                    stopTransport();
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    activeKey = null;
                    licensed = false;
                    if (result.serverRejected) {
                        licenseStore.clear(); // HOLD, expiry, revoked -> force login.
                        showLogin(loginErrorText(result.message));
                    } else if (silent) {
                        // Offline, network error, invalid response token: fail closed, retry only.
                        showBlocked(result.message, key);
                    } else {
                        showLogin(loginErrorText(result.message));
                    }
                }
            });
        });
    }

    private String loginErrorText(String message) {
        return licenseStore.lockRemainingMs() > 0
                ? "Too many wrong attempts! Try again after 10 minutes." : message;
    }

    private void showSplash(String label) {
        LinearLayout root = base(Gravity.CENTER);
        root.setBackground(new android.graphics.drawable.GradientDrawable(
            GradientDrawable.Orientation.TL_BR,new int[]{0xfffb1721,0xff970114}));
        View mark=new Design.Brand(this,164,Color.WHITE);
        root.addView(mark);
        mark.setAlpha(.15f); mark.setScaleX(.72f);mark.setScaleY(.72f);
        mark.animate().alpha(1).scaleX(1).scaleY(1).setDuration(520).start();
        space(root, 32);
        ProgressBar spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(dp(36), dp(36));
        bar.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(spinner, bar);
        space(root, 15);
        label(root, label, 15, Color.WHITE, Gravity.CENTER);
        setContentView(root);
    }

    private void showBlocked(String error, String key) {
        LinearLayout root = base(Gravity.CENTER);
        root.addView(logo(92));
        space(root, 18);
        title(root, "License check", 26, Gravity.CENTER);
        space(root, 24);
        label(root, error, 16, RED, Gravity.CENTER);
        space(root, 25);
        action(root, "RETRY LICENSE CHECK", ACCENT, BG, () -> checkLicense(key, true));
        space(root, 12);
        ghost(root, "USE A DIFFERENT KEY", () -> {
            licenseStore.clear();
            activeKey = null;
            showLogin(null);
        });
        setContentView(scroll(root));
    }

    private void showLogin(String error) {
        settingsShowing = false;
        LinearLayout content = base(Gravity.CENTER);
        View welcome=logo(105);
        content.addView(welcome);
        Design.pulse(welcome);
        space(content, 16);
        title(content, "Welcome", 33, Gravity.CENTER);
        space(content, 8);
        label(content, "Enter your 8-digit license key", 12, MUTED, Gravity.CENTER);
        space(content, 30);
        LinearLayout card = panel();
        content.addView(card);
        label(card, "8-DIGIT LICENSE KEY", 12, MUTED, Gravity.START);
        space(card, 8);
        EditText keyEdit = input("12345678", InputType.TYPE_CLASS_NUMBER, "");
        keyEdit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8)});
        keyEdit.setGravity(Gravity.CENTER); keyEdit.setLetterSpacing(.12f);
        card.addView(keyEdit);
        space(card, 18);
        loginButton = action(card, "VERIFY & LOGIN", ACCENT, BG, null);
        loginSpinner = new ProgressBar(this);
        loginSpinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        loginSpinner.setVisibility(View.GONE);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(dp(30), dp(30));
        pp.gravity = Gravity.CENTER_HORIZONTAL;
        pp.topMargin = dp(12);
        card.addView(loginSpinner, pp);
        loginError = label(card, error == null ? "Internet is required every time the app opens." : error,
                13, error == null ? MUTED : RED, Gravity.CENTER);
        loginError.setPadding(0, dp(10), 0, 0);
        space(content, 14);
        action(content, "Buy Now", FIELD, INK, this::showPlans);
        long remainingLock = licenseStore.lockRemainingMs();
        if (remainingLock > 0) {
            loginButton.setEnabled(false);
            loginError.setText("Too many wrong attempts! Try again after 10 minutes.");
            loginError.setTextColor(RED);
            scheduleLockoutRefresh(loginButton, loginError);
        }
        loginButton.setOnClickListener(v -> {
            if (licenseStore.lockRemainingMs() > 0) {
                loginButton.setEnabled(false);
                loginError.setText("Too many wrong attempts! Try again after 10 minutes.");
                loginError.setTextColor(RED);
                scheduleLockoutRefresh(loginButton, loginError);
                return;
            }
            String typed = keyEdit.getText().toString().trim();
            if (!typed.matches("[0-9]{8}")) {
                loginError.setText("Enter an 8-digit numeric License Key");
                loginError.setTextColor(RED);
                return;
            }
            loginButton.setEnabled(false);
            loginSpinner.setVisibility(View.VISIBLE);
            checkLicense(typed, false);
        });
        setContentView(scroll(content));
        showPublicNotices(content);
        if (error != null && !error.isEmpty()) Toast.makeText(this, error, Toast.LENGTH_LONG).show();
    }


    /** Non-blocking informational UI. Never changes Bluetooth or license permissions. */
    private void showPublicNotices(LinearLayout screen) {
        AppNotices.fetch(notice -> {
            if(destroyed || screen.getParent() == null) return;
            if(notice.bannerEnabled && !notice.bannerText.isEmpty()) {
                String bannerId=notice.campaign.isEmpty()
                    ? Integer.toHexString(notice.bannerText.hashCode()) : notice.campaign;
                if(!bannerId.equals(prefs.getString("hidden_banner", ""))) {
                    LinearLayout card=panel();
                    LinearLayout bar=horizontal();bar.setGravity(Gravity.CENTER_VERTICAL);
                    TextView msg=new TextView(this);
                    msg.setText("📣  "+notice.bannerText);
                    msg.setTextSize(14);msg.setTextColor(INK);
                    LinearLayout.LayoutParams mp=new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,1f);
                    bar.addView(msg,mp);
                    Button close=new Button(this);
                    close.setText("×");close.setContentDescription("Close announcement");
                    close.setTextSize(24);close.setAllCaps(false);close.setTextColor(INK);
                    close.setBackground(shape(FIELD,0));
                    LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(dp(46),dp(46));
                    cp.leftMargin=dp(7);
                    bar.addView(close,cp);
                    card.addView(bar);
                    close.setOnClickListener(v->{
                        prefs.edit().putString("hidden_banner",bannerId).apply();
                        screen.removeView(card);
                    });
                    if(!notice.bannerUrl.isEmpty()){
                        Button open=action(card,"MORE INFORMATION",FIELD,INK,
                            ()->openNoticeLink(notice.bannerUrl));
                        open.setTextSize(12);
                    }
                    // Only insert a standalone advisory panel. Keep every existing
                    // weight control, receiver button and service size unchanged.
                    screen.addView(card,0,new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                }
            }

            int currentVersion=BuildConfig.VERSION_CODE;
            if(notice.updateEnabled && notice.minVersion>currentVersion
                    && !notice.updateUrl.isEmpty()){
                String campaign="version_"+notice.minVersion;
                if(!campaign.equals(prefs.getString("dismissed_update",""))
                        && !campaign.equals(noticeDialogAttempt)
                        && !isFinishing()){
                    noticeDialogAttempt=campaign;
                    new AlertDialog.Builder(this,android.R.style.Theme_Material_Light_Dialog_Alert)
                        .setTitle(notice.updateTitle.isEmpty()
                            ? "JG Kanta Update Available":notice.updateTitle)
                        .setMessage(notice.updateText.isEmpty()
                            ? "An updated JG Kanta APK is available.":notice.updateText)
                        .setPositiveButton("UPDATE", (dialog,which)->
                            openNoticeLink(notice.updateUrl))
                        .setNegativeButton("LATER",(dialog,which)->
                            prefs.edit().putString("dismissed_update",campaign).apply())
                        .show();
                }
            }
        });
    }
    private void openNoticeLink(String link){
        try {
            Uri parsed=Uri.parse(link);
            if(!"https".equalsIgnoreCase(parsed.getScheme()) ||
                    parsed.getHost()==null){
                toast("Invalid update link");return;
            }
            startActivity(new Intent(Intent.ACTION_VIEW,parsed));
        }catch(Exception ignored){toast("Unable to open the link");}
    }

    private void showPlans() {
        LinearLayout plans=panel();
        for(String plan:new String[]{"30 days    ₹300","1 year       ₹1,200","Lifetime   ₹2,000"}){
            title(plans,plan,18,Gravity.START);
            space(plans,14);
        }
        new AlertDialog.Builder(this,android.R.style.Theme_Material_Light_Dialog_Alert).setTitle("License plans").setView(plans)
            .setNegativeButton("Back",null)
            .setPositiveButton("Continue on WhatsApp",(dialog,which)->openLicensePurchase()).show();
    }

    private void openLicensePurchase() {
        String message = "Hello, I want to buy a JG Kanta License Key. " +
                "Plans: 30 Days - Rs 300, 1 Year - Rs 1200, Life Time - Rs 2000. " +
                "Please share payment details.";
        Uri link = Uri.parse("https://wa.me/918094251586?text=" + Uri.encode(message));
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, link));
        } catch (ActivityNotFoundException e) {
            toast("Unable to open WhatsApp link. Please check your browser.");
        }
    }

    private void scheduleLockoutRefresh(Button button, TextView text) {
        main.postDelayed(new Runnable() {
            @Override public void run() {
                if (destroyed || loginButton != button || loginError != text) return;
                if (licenseStore.lockRemainingMs() <= 0) {
                    button.setEnabled(true);
                    text.setText("You can try again.");
                    text.setTextColor(MUTED);
                } else {
                    button.setEnabled(false);
                    text.setText("Too many wrong attempts! Try again after 10 minutes.");
                    main.postDelayed(this, 1000);
                }
            }
        }, 1000);
    }

    private final Button[] presets=new Button[10];
    private TextView playIcon,stopIcon;
    private boolean activeStyle;
    private void refreshControls(){
        if (transport==null || playIcon==null || stopIcon==null) return;
        boolean active=transport.isSending();
        if(active==activeStyle)return;
        activeStyle=active;
        playIcon.setBackground(Design.surface(this,active?FIELD:ACCENT,0,60));
        playIcon.setTextColor(active?MUTED:BG);
        stopIcon.setBackground(Design.surface(this,active?ACCENT:BG,active?0:Design.LINE,60));
        stopIcon.setTextColor(active?BG:INK);
    }
    private void highlight(String value){
        double kg;
        try { kg=Double.parseDouble(value); } catch(Exception ignored){kg=-1;}
        for(int i=0;i<presets.length;i++){
            Button b=presets[i];
            boolean selected=kg==(i+1)*5;
            if(b==null || b.isSelected()==selected)continue;
            b.setSelected(selected);
            b.setBackground(Design.surface(this,selected?ACCENT:BG,0,11));
            b.setTextColor(selected?BG:INK);
        }
    }

    private void fitWeight(){
        int width=Math.min(480,getResources().getConfiguration().screenWidthDp);
        float room=dp(Math.max(100,width-115));
        weightEdit.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
            Math.min(dp(64),room/Math.max(3.5f,weightEdit.length()*.63f)));
    }

    private void showMain() {
        settingsShowing = false;
        if (!licensed || kantaService == null || transport == null) return;
        transport.setIntervalMs(savedInterval);
        transport.setServiceName(prefs.getString("service_name", "JG"));
        LinearLayout content = base(Gravity.TOP);
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerP = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(66));
        content.addView(header, headerP);
        header.addView(logo(62));
        TextView name=Design.word(this,"KANTA",16,INK);
        name.setLetterSpacing(.21f);
        name.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        name.setPadding(dp(10),0,0,0);
        header.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        Button settings=smallButton("⚙︎");
        settings.setContentDescription("Settings");
        header.addView(settings);
        settings.setOnClickListener(v -> openPinPrompt());
        LinearLayout strip=horizontal();
        strip.setBackground(shape(PANEL,Design.LINE));
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPadding(dp(6),dp(11),dp(6),dp(11));
        content.addView(strip);
        mainStatus=label(strip,"No receivers connected",13,MUTED,Gravity.CENTER);
        mainStatus.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        sentCount=label(strip,"Frames sent: 0",12,INK,Gravity.CENTER);
        sentCount.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        space(content,20);
        title(content,"WEIGHT",12,Gravity.CENTER).setLetterSpacing(.3f);
        LinearLayout display=horizontal();
        display.setGravity(Gravity.CENTER);
        content.addView(display);
        weightEdit = input("20", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
                prefs.getString("weight", "20"));
        weightEdit.setTextSize(60);
        weightEdit.setMinWidth(0); weightEdit.setMinimumWidth(0);
        weightEdit.setTypeface(Typeface.DEFAULT_BOLD);
        weightEdit.setGravity(Gravity.CENTER);
        weightEdit.setBackground(null);
        weightEdit.setPadding(0,0,0,0);
        weightEdit.setContentDescription("Weight in kilograms");
        weightEdit.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        weightEdit.setMaxWidth(dp(370));
        display.addView(weightEdit,new LinearLayout.LayoutParams(-2,-2));
        TextView unit=Design.word(this,"kg",30,ACCENT);
        unit.setPadding(dp(5),0,0,0);display.addView(unit);
        TextView hint=label(content,"Tap weight to type",13,MUTED,Gravity.CENTER);
        View.OnClickListener edit=v->{
            weightEdit.requestFocus();
            ((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE))
                .showSoftInput(weightEdit,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        };
        hint.setOnClickListener(edit);unit.setOnClickListener(edit);weightEdit.setOnClickListener(edit);
        space(content,9);
        Design.Scale scale=new Design.Scale(this);
        content.addView(scale,-1,dp(26));
        space(content,16);
        title(content,"Quick weight (kg)",18,Gravity.START);
        space(content,8);
        LinearLayout tray=new LinearLayout(this);
        tray.setOrientation(LinearLayout.VERTICAL);
        tray.setPadding(dp(5),dp(6),dp(5),dp(4));
        tray.setBackground(shape(FIELD,0));content.addView(tray);
        addWeightShortcuts(tray);
        frameLabel = null; // Keep 12-byte Bluetooth packet; hide technical TX details from UI.
        weightEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                updateWeight(s.toString());
                highlight(s.toString());
                fitWeight();
                Design.pulse(scale);
            }
        });
        updateWeight(weightEdit.getText().toString());
        highlight(weightEdit.getText().toString());
        fitWeight();
        space(content,18);
        LinearLayout actions=horizontal();
        actions.setGravity(Gravity.BOTTOM);
        content.addView(actions);
        Design.control(actions,"Wait","◉",false,()->{
            if (ensureBluetooth()) {
                transport.waitForIncoming();
                if (transport.getActiveCount() < 2) makeDiscoverable();
            }
        });
        playIcon=Design.control(actions,"Start","▶︎",true,()->{
            updateWeight(weightEdit.getText().toString());
            if (!ensureBluetooth()) return;
            if (transport.getActiveCount() == 0 && !transport.isListening()) {
                transport.waitForIncoming();
                toast("Waiting for an SPP receiver. Start will send when connected.");
            }
            transport.startSending();
        });
        stopIcon=Design.control(actions,"Stop","■",false,()->{
            if (transport != null) transport.stopSending();
        });
        activeStyle=false;
        kantaService.attach(serviceObserver);
        refreshControls();
        space(content,18);
        android.widget.Switch floating=new android.widget.Switch(this);
        floating.setText("Floating window");
        floating.setTextColor(INK); floating.setTextSize(16);floating.setTypeface(Typeface.DEFAULT_BOLD);
        floating.setMinHeight(dp(50));
        floating.setThumbTintList(new android.content.res.ColorStateList(
            new int[][]{{android.R.attr.state_checked},{}},new int[]{ACCENT,0xffbdbbc1}));
        floating.setTrackTintList(new android.content.res.ColorStateList(
            new int[][]{{android.R.attr.state_checked},{}},new int[]{0xffffabb0,Design.LINE}));
        floating.setChecked(Settings.canDrawOverlays(this)&&prefs.getBoolean("floating_controls_enabled",true));
        floating.setOnClickListener(v->{
            if(kantaService==null){floating.setChecked(false);return;}
            if(floating.isChecked()){
                enableFloatingControls();
                floating.setChecked(Settings.canDrawOverlays(this));
            }else kantaService.closeFloatingControls();
        });
        content.addView(floating,-1,-2);
        label(content,"License valid until " + (expiry.isEmpty() ? "—" : expiry),13,MUTED,Gravity.START);
        setContentView(scroll(content));
        showPublicNotices(content);
        ensureBluetooth();
    }

    private void enableFloatingControls() {
        if (!licensed || kantaService == null) return;
        if (!Settings.canDrawOverlays(this)) {
            new AlertDialog.Builder(this,android.R.style.Theme_Material_Light_Dialog_Alert)
                    .setTitle("Floating JG controls")
                    .setMessage("Allow Display over other apps so JG controls can be used while you open WhatsApp and other apps.")
                    .setNegativeButton("NOT NOW", null)
                    .setPositiveButton("OPEN SETTINGS", (dialog, which) -> {
                        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName()));
                        try { startActivity(i); } catch (Exception ex) { toast("Enable overlay in phone settings."); }
                    }).show();
            return;
        }
        kantaService.enableFloatingControls();
        toast("Floating JG enabled. Open another app to see controls.");
    }

    private void addWeightShortcuts(LinearLayout parent) {
        final String[] shortcuts = {"5", "10", "15", "20", "25", "30", "35", "40", "45", "50"};
        for (int row = 0; row < 2; row++) {
            LinearLayout line = horizontal();
            parent.addView(line, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));
            for (int column = 0; column < 5; column++) {
                final String weight = shortcuts[row * 5 + column];
                Button choice = new Button(this);
                choice.setText(weight);
                choice.setAllCaps(false);
                choice.setTextSize(17); presets[row*5+column]=choice;
                choice.setTextColor(INK);
                choice.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                choice.setMinWidth(0);
                choice.setMinimumWidth(0);
                choice.setPadding(0, 0, 0, 0);
                choice.setBackground(Design.surface(this,BG,0,11)); choice.setElevation(dp(2));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1f);
                params.setMargins(dp(2), 0, dp(2), 0);
                line.addView(choice, params);
                choice.setOnClickListener(v -> {
                    Design.pulse(v);
                    weightEdit.setText(weight);
                    weightEdit.setSelection(weightEdit.getText().length());
                });
            }
            if (row == 0) space(parent, 5);
        }
    }

    private void updateWeight(String value) {
        try {
            double kg = Double.parseDouble(value.trim());
            if (!Double.isFinite(kg) || kg < 0 || kg > 999.999) throw new Exception("Range");
            String frame = String.format(Locale.US, "WT%07.3fKG ", kg);
            if (frame.getBytes(StandardCharsets.US_ASCII).length != 12) throw new Exception("Length");
            if (transport != null) transport.setPacket(frame);
            if (frameLabel != null) { frameLabel.setText("TX: " + frame + "  •  12 bytes"); frameLabel.setTextColor(ACCENT); }
            prefs.edit().putString("weight", value).apply();
        } catch (Exception e) {
            if (transport != null) transport.setPacket(null);
            if (frameLabel != null) { frameLabel.setText("Enter 0 to 999.999 KG"); frameLabel.setTextColor(RED); }
        }
    }

    private void openPinPrompt() {
        if (!licensed) return;
        EditText pin = new EditText(this);
        pin.setHint("8-digit PIN"); pin.setGravity(Gravity.CENTER); pin.setLetterSpacing(.15f);
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8)});
        pin.setPadding(dp(20), dp(18), dp(20), dp(18));
        new AlertDialog.Builder(this,android.R.style.Theme_Material_Light_Dialog_Alert)
                .setTitle("Settings locked")
                .setMessage("Enter your 8-digit PIN")
                .setView(pin)
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("UNLOCK", (dialog, which) -> {
                    if ("18360100".equals(pin.getText().toString())) showSettings();
                    else toast("Wrong settings password");
                }).show();
    }

    private void foldSection(LinearLayout content,LinearLayout area,String name){
        Button toggle=action(content,name+"   ＋",FIELD,INK,null);
        area.setVisibility(View.GONE);
        content.addView(area);
        toggle.setOnClickListener(v->{
            boolean expand=area.getVisibility()!=View.VISIBLE;
            area.setVisibility(expand?View.VISIBLE:View.GONE);
            toggle.setText(name+(expand?"   −":"   ＋"));
            if(expand) Design.pulse(area);
        });
    }

    private void addConnectionMode(LinearLayout content) {
        LinearLayout mode = panel();
        content.addView(mode);
        section(mode, "POS connection • Nord test");
        android.widget.Switch toggle = new android.widget.Switch(this);
        toggle.setText("Compatibility Mode");
        toggle.setTextColor(INK);
        toggle.setTextSize(16);
        toggle.setMinHeight(dp(48));
        toggle.setSwitchPadding(dp(12));
        mode.addView(toggle, new LinearLayout.LayoutParams(-1, -2));
        TextView explanation = label(mode, "", 13, MUTED, Gravity.START);
        Runnable refreshMode = () -> {
            boolean on = transport != null && transport.compatibilityEnabled();
            toggle.setChecked(on);
            explanation.setText(on
                    ? "Reduced authentication for " + transport.compatibilityLabel()
                        + " only. Tap Wait on Home, then connect from the POS. Resets when the service ends."
                    : "Secure by default. For a paired POS that cannot connect, try Compatibility Mode.");
        };
        refreshMode.run();
        toggle.setOnClickListener(v -> {
            boolean enabling = toggle.isChecked();
            refreshMode.run(); // reflect the real mode until the selection is confirmed
            if (transport == null || !licensed) return;
            if (transport.getActiveCount() > 0) {
                toast("Use Receivers → Disconnect all before switching modes.");
                return;
            }
            if (!enabling) {
                if (transport.setCompatibilityTarget(null)) toast("Secure mode. Tap Wait again.");
                else toast("Disconnect receivers before switching modes.");
                refreshMode.run();
                return;
            }
            if (!ensureBluetooth()) return;
            List<BluetoothDevice> devices;
            List<String> labels = new ArrayList<>();
            try {
                devices = new ArrayList<>(bluetooth.getBondedDevices());
                for (BluetoothDevice device : devices) {
                    String name = device.getName();
                    String address = device.getAddress();
                    labels.add((name == null ? "Paired device" : name) + "  •  "
                            + address.substring(Math.max(0, address.length() - 5)));
                }
            } catch (RuntimeException ex) {
                toast("Could not read paired devices. Check Nearby devices permission.");
                return;
            }
            if (devices.isEmpty()) {
                toast("Pair the POS in Bluetooth settings first.");
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("Choose your paired POS")
                    .setItems(labels.toArray(new String[0]), (dialog, index) -> {
                        BluetoothDevice chosen = devices.get(index);
                        new AlertDialog.Builder(this)
                                .setTitle("Enable Compatibility Mode?")
                                .setMessage("Only use this test with your own POS in a trusted area. Bluetooth identity "
                                        + "checks are weaker. Incoming data access is limited to "
                                        + labels.get(index) + ". Transmission will pause until you restart it.")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Enable", (confirm, which) -> {
                                    if (transport == null || !licensed) return;
                                    if (transport.setCompatibilityTarget(chosen)) {
                                        toast("Go back, tap Wait, then connect from the POS.");
                                    } else toast("Check pairing and disconnect active receivers first.");
                                    refreshMode.run();
                                }).show();
                    })
                    .setNegativeButton("Cancel", null).show();
        });
        space(mode, 12);
        ghost(mode, "Restart WAIT", () -> {
            if (transport == null || !ensureBluetooth()) return;
            if (transport.getActiveCount() != 0) {
                toast("Active receiver kept connected. Disconnect all first to restart.");
                return;
            }
            transport.waitForIncoming();
            toast("Check Connection log for READY. Connect from the POS.");
        });
        space(content, 16);
    }

    private void showSettings() {
        if (!licensed) return;
        settingsShowing = true;
        LinearLayout content = base(Gravity.TOP);
        LinearLayout bar = horizontal();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(bar);
        Button back = smallButton("‹");
        bar.addView(back);
        back.setOnClickListener(v -> returnMain());
        TextView heading = new TextView(this);
        heading.setText("Settings");
        heading.setTextSize(22);
        heading.setTextColor(INK);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams h = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        h.leftMargin = dp(12);
        bar.addView(heading, h);
        space(content, 20);

        LinearLayout license = panel();
        content.addView(license);
        section(license, "License");
        label(license, "Type: " + licenseType + "    Expiry: " + (expiry.isEmpty() ? "Not specified" : expiry), 13, MUTED, Gravity.START);
        space(content, 16);

        addConnectionMode(content);
        LinearLayout radio = panel();
        content.addView(radio);
        section(radio, "Bluetooth device name");
        deviceNameEdit = input("JG", InputType.TYPE_CLASS_TEXT,
                prefs.getString("service_name", "JG"));
        radio.addView(deviceNameEdit);
        space(radio, 10);
        action(radio, "APPLY / VERIFY NAME", ACCENT, BG, () -> renameBluetooth());
        space(radio, 10);
        ghost(radio, "OPEN PHONE BLUETOOTH SETTINGS", () ->
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        realNameLabel = label(radio, "", 12, MUTED, Gravity.START);
        refreshDeviceName();
        space(content, 16);

        LinearLayout receivers = panel();
        foldSection(content,receivers,"Receivers");
        section(receivers, "Receivers (up to 2)");
        label(receivers, "Paired Bluetooth Classic SPP receivers", 12, MUTED, Gravity.START);
        space(receivers, 6);
        receiver1 = new Spinner(this);
        receiver2 = new Spinner(this);
        receivers.addView(receiver1);
        space(receivers, 9);
        action(receivers, "CONNECT RECEIVER 1", FIELD, INK, () -> connectSpinner(receiver1));
        space(receivers, 11);
        receivers.addView(receiver2);
        space(receivers, 9);
        action(receivers, "CONNECT RECEIVER 2", FIELD, INK, () -> connectSpinner(receiver2));
        space(receivers, 11);
        ghost(receivers, "REFRESH PAIRED DEVICES", () -> populatePaired());
        space(receivers, 10);
        ghost(receivers, "MAKE PHONE DISCOVERABLE", () -> makeDiscoverable());
        space(receivers, 10);
        ghost(receivers, "DISCONNECT ALL", () -> {
            if (transport != null) transport.disconnectAll();
        });
        populatePaired();
        space(content, 16);

        LinearLayout transmit = panel();
        foldSection(content,transmit,"Transmission");
        section(transmit, "Transmission");
        label(transmit, "Interval (milliseconds), 1 to 60000", 12, MUTED, Gravity.START);
        space(transmit, 8);
        intervalEdit = input("100", InputType.TYPE_CLASS_NUMBER, Integer.toString(savedInterval));
        transmit.addView(intervalEdit);
        space(transmit, 10);
        action(transmit, "SAVE INTERVAL", ACCENT, BG, () -> saveInterval());
        label(transmit, "Timing may vary by device. 1 ms is not guaranteed.", 12, MUTED, Gravity.START);
        space(content, 16);

        LinearLayout logs = panel();
        foldSection(content,logs,"Connection log");
        section(logs, "Connection & error log");
        ghost(logs, "COPY LOG", () -> {
            if (transport == null) return;
            ClipboardManager clip = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clip != null) clip.setPrimaryClip(ClipData.newPlainText("JG logs", transport.getLog()));
            toast("Log copied");
        });
        settingsLog = label(logs, transport == null ? "" : transport.getLog(), 12, MUTED, Gravity.START);
        settingsLog.setTextIsSelectable(true);
        space(content, 18);
        ghost(content, "LOG OUT / REMOVE SAVED KEY", () -> {
            licenseStore.clear();
            activeKey = null;
            licensed = false;
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            stopTransport();
            showLogin(null);
        });
        space(content, 25);
        setContentView(scroll(content));
    }

    private void saveInterval() {
        try {
            int n = Integer.parseInt(intervalEdit.getText().toString().trim());
            if (n < 1 || n > 60000) throw new NumberFormatException();
            savedInterval = n;
            prefs.edit().putInt("interval_ms", n).apply();
            if (transport != null) transport.setIntervalMs(n);
            toast("Interval saved: " + n + "ms");
        } catch (NumberFormatException ex) { toast("Interval must be 1 to 60000 ms"); }
    }

    private void renameBluetooth() {
        String requested = deviceNameEdit.getText().toString().trim();
        if (requested.isEmpty() || requested.getBytes(StandardCharsets.UTF_8).length > 248) {
            toast("Enter a valid Bluetooth name (max 248 bytes)");
            return;
        }
        prefs.edit().putString("service_name", requested).apply();
        if (transport != null) transport.setServiceName(requested);
        if (!ensureBluetooth()) return;
        try {
            boolean accepted = bluetooth.setName(requested);
            toast(accepted ? "Rename requested; verify actual name" : "Phone blocked rename. Use Bluetooth Settings.");
        } catch (Exception e) { toast("Rename blocked. Use Bluetooth Settings."); }
        main.postDelayed(() -> {
            refreshDeviceName();
            if (realNameLabel != null) {
                try {
                    if (!requested.equals(bluetooth.getName())) {
                        toast("Actual Bluetooth name unchanged. Rename in phone Settings.");
                    }
                } catch (Exception ignored) { }
            }
        }, 1500);
    }

    private void refreshDeviceName() {
        if (realNameLabel == null) return;
        if (bluetooth == null || !allowedConnect()) {
            realNameLabel.setText("Allow Nearby devices to check the actual phone name");
            return;
        }
        try {
            String actual = bluetooth.getName();
            realNameLabel.setText("Actual phone name: " + (actual == null ? "Unknown" : actual)
                    + "\nThe service name can be different from the phone name.");
        } catch (Exception e) { realNameLabel.setText("Cannot read current Bluetooth name"); }
    }

    private void populatePaired() {
        if (receiver1 == null || receiver2 == null) return;
        if (!ensureBluetooth()) return;
        paired.clear();
        List<String> names = new ArrayList<>();
        try {
            Set<BluetoothDevice> devices = bluetooth.getBondedDevices();
            for (BluetoothDevice device : devices) {
                paired.add(device);
                String name = device.getName();
                names.add((name == null ? "Unknown" : name) + "  •  " + device.getAddress());
            }
        } catch (Exception e) { toast("Could not read paired devices"); }
        if (names.isEmpty()) names.add("No paired receiver found");
        ArrayAdapter<String> adapter1 = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        adapter1.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        receiver1.setAdapter(adapter1);
        ArrayAdapter<String> adapter2 = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        adapter2.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        receiver2.setAdapter(adapter2);
        if (names.size() > 1) receiver2.setSelection(1);
    }

    private void connectSpinner(Spinner dropdown) {
        if (!ensureBluetooth() || transport == null) return;
        int index = dropdown.getSelectedItemPosition();
        if (index < 0 || index >= paired.size()) { toast("Pair a Bluetooth SPP receiver first"); return; }
        if (transport.compatibilityEnabled()) {
            toast("Use Wait and connect from the selected POS in Compatibility Mode.");
            return;
        }
        BluetoothDevice device = paired.get(index);
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)
                != PackageManager.PERMISSION_GRANTED) {
            pendingManualDevice = device;
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN}, RC_OUTGOING_SCAN);
            return;
        }
        connectManual(device);
    }

    private void connectManual(BluetoothDevice device) {
        if (transport == null || !licensed || device == null || !allowedConnect()) return;
        transport.allowScan(Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)
                == PackageManager.PERMISSION_GRANTED);
        transport.connect(device);
        toast("Connecting. Check log if receiver closes the link.");
    }

    private boolean allowedConnect() {
        return Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean allowedAdvertise() {
        return Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean ensureBluetooth() {
        if (bluetooth == null) { toast("Bluetooth not supported on this phone"); return false; }
        if (!allowedConnect() || !allowedAdvertise()) {
            if (Build.VERSION.SDK_INT >= 31) {
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_ADVERTISE}, RC_BLUETOOTH);
            }
            return false;
        }
        try {
            if (!bluetooth.isEnabled()) { toast("Switch on Bluetooth first"); return false; }
        } catch (SecurityException e) { toast("Nearby devices permission required"); return false; }
        return true;
    }

    private void makeDiscoverable() {
        if (!ensureBluetooth()) return;
        Intent intent = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
        intent.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
        try { startActivityForResult(intent, RC_DISCOVERABLE); }
        catch (Exception ex) { toast("Discoverable request failed"); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == RC_DISCOVERABLE && licensed) {
            KantaService service = KantaService.active();
            if (service != null && service.controller() != null) service.controller().discoverableResult(resultCode);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] requested, int[] results) {
        super.onRequestPermissionsResult(code, requested, results);
        if (code == RC_OUTGOING_SCAN) {
            BluetoothDevice device = pendingManualDevice;
            pendingManualDevice = null;
            connectManual(device);
            return;
        }
        if (code == RC_BLUETOOTH) {
            toast(allowedConnect() && allowedAdvertise() ? "Bluetooth permission granted" : "Allow Nearby devices permission");
            if (licensed && !boundToService && kantaService == null) {
                if (allowedConnect()) bindToKanta();
                else showBlocked("Nearby devices permission is required for Bluetooth service.", activeKey);
            }
            if (settingsShowing) { refreshDeviceName(); populatePaired(); }
        }
    }

    @Override public void onBackPressed() {
        if (settingsShowing && licensed) returnMain();
        else super.onBackPressed();
    }

    private void returnMain() {
        if (!licensed) { showLogin(null); return; }
        // Preserve both live SPP sockets when returning from Settings.
        settingsShowing = false;
        settingsLog = null;
        showMain();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int color, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(19));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private LinearLayout base(int gravity) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int margin=Math.max(dp(14),(getResources().getDisplayMetrics().widthPixels-dp(520))/2);
        root.setPadding(margin,dp(12),margin,dp(20));
        root.setGravity(gravity);
        root.setFocusableInTouchMode(true);
        root.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        return root;
    }
    private LinearLayout horizontal() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }
    private LinearLayout panel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(19), dp(20), dp(19), dp(20));
        p.setBackground(shape(PANEL, Design.LINE));
        return p;
    }
    private View logo(int px) { return new Design.Brand(this, px, ACCENT); }
    private ScrollView scroll(LinearLayout content) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        scroll.addView(content);
        return scroll;
    }
    private void space(LinearLayout parent, int dp) {
        View view = new View(this);
        parent.addView(view, new LinearLayout.LayoutParams(1, dp(dp)));
    }
    private TextView title(LinearLayout parent, String str, int size, int gravity) {
        TextView t = label(parent, str, size, INK, gravity);
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }
    private void section(LinearLayout parent, String text) {
        TextView t = title(parent, text, 18, Gravity.START);
        t.setTextColor(ACCENT);
        t.setPadding(0, 0, 0, dp(12));
    }
    private TextView label(LinearLayout parent, String s, int size, int color, int gravity) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(gravity);
        parent.addView(t);
        return t;
    }
    private EditText input(String hint, int inputType, String value) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setInputType(inputType);
        edit.setHint(hint);
        edit.setHintTextColor(MUTED);
        edit.setTextColor(INK);
        edit.setTextSize(18);
        edit.setBackground(shape(FIELD, Design.LINE));
        edit.setPadding(dp(16), dp(12), dp(16), dp(12));
        edit.setText(value);
        edit.setSelectAllOnFocus(true);
        return edit;
    }
    private Button action(LinearLayout parent, String title, int bg, int fg, Runnable fn) {
        Button button = new Button(this);
        button.setText(title.matches("[A-Z 0-9/]+") ? title.substring(0,1)+title.substring(1).toLowerCase(Locale.US) : title);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setTextColor(fg);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setBackground(Design.surface(this,bg,bg == PANEL ? Design.LINE : 0,15));
        button.setMinHeight(dp(54));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        parent.addView(button, p);
        if (fn != null) button.setOnClickListener(v -> fn.run());
        return button;
    }
    private Button smallButton(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(25);
        b.setTextColor(INK);
        b.setBackground(Design.surface(this,PANEL,Design.LINE,14)); b.setPadding(0,0,0,0);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(52)));
        return b;
    }
    private void ghost(LinearLayout parent, String label, Runnable action) {
        action(parent, label, FIELD, INK, action);
    }
}
