package com.dimas.browserpro;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import org.json.*;
import org.mozilla.geckoview.*;
import java.io.*;
import java.net.*;
import java.util.*;

public class MainActivity extends Activity {
    static GeckoRuntime runtime;
    SharedPreferences prefs;
    boolean dark = true;
    final List<Tab> tabs = new ArrayList<>();
    int current = 0;
    FrameLayout content;
    LinearLayout root, toolbar;
    GeckoView geckoView;
    View homeView;
    ProgressBar progress;
    ImageButton backBtn, fwdBtn, homeBtn;
    TextView addressText, tabCount;
    LinearLayout addressPill;
    FrameLayout overlay;
    String pendingUrl;
    boolean geckoReady;
    static final int REQ_XPI = 41;
    static final int REQ_VOICE = 98, REQ_QR = 99;

    static class Tab {
        GeckoSession session; String url = "", title = "Tab Baru";
        boolean home = true, priv, desktop, canBack, canFwd, loading;
    }

    int dp(int v){ return Math.round(v * getResources().getDisplayMetrics().density); }
    int bg(){ return dark ? Color.BLACK : Color.WHITE; }
    int surface(){ return dark ? Color.rgb(5,8,13) : Color.WHITE; }
    int card(){ return dark ? Color.rgb(13,20,32) : Color.rgb(248,250,252); }
    int border(){ return dark ? Color.rgb(38,38,42) : Color.rgb(226,232,240); }
    int text(){ return dark ? Color.WHITE : Color.rgb(15,23,42); }
    int muted(){ return dark ? Color.rgb(148,163,184) : Color.rgb(100,116,139); }
    int accent(){ return Color.rgb(37,99,235); }
    int accent2(){ return Color.rgb(56,189,248); }

    String themeMode(){ return prefs.getString("theme_mode","dark"); }
    boolean resolveDark(){
        String m = themeMode();
        if ("light".equals(m)) return false;
        if ("system".equals(m)) return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        return true;
    }

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        prefs = getSharedPreferences("midpro", MODE_PRIVATE);
        dark = resolveDark();
        pendingUrl = getIntent() != null && getIntent().getData() != null ? getIntent().getDataString() : null;
        // Tampilkan homepage dulu. Mesin Gecko dimulai setelah UI terlihat,
        // supaya kegagalan mesin tidak menjadi force close tanpa penjelasan.
        try {
            buildUi();
        } catch (Throwable e) {
            showStartupError("Tampilan awal gagal dibuat", e);
            return;
        }
        getWindow().getDecorView().postDelayed(this::initGecko, 900);
    }

    void initGecko(){
        try {
            writeGeckoConfig();
            if (runtime == null) {
                GeckoRuntimeSettings.Builder rb = new GeckoRuntimeSettings.Builder()
                    .configFilePath(new File(getFilesDir(),"geckoview-config.yaml").getAbsolutePath())
                    .aboutConfigEnabled(false)
                    .extensionsProcessEnabled(false)
                    .preferredColorScheme(dark ? 0 : 1);
                ContentBlocking.Settings cb = new ContentBlocking.Settings.Builder()
                    .antiTracking(prefs.getBoolean("tracking_strict", true) ? ContentBlocking.AntiTracking.STRICT : ContentBlocking.AntiTracking.DEFAULT)
                    .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                    .queryParameterStrippingEnabled(true)
                    .queryParameterStrippingPrivateBrowsingEnabled(true)
                    .build();
                rb.contentBlocking(cb);
                runtime = GeckoRuntime.create(this, rb.build());
            }
            if (geckoView == null) {
                geckoView = new GeckoView(this);
                geckoView.setVisibility(View.GONE);
                content.addView(geckoView, 0, new FrameLayout.LayoutParams(-1,-1));
            }
            geckoReady = true;
            try { setupExtensionController(); } catch (Throwable ignored) {}
            try { ensureAdblock(); } catch (Throwable ignored) {}
            if (tabs.isEmpty()) restoreTabs();
            if (tabs.isEmpty()) newTab(null, false, true);
            if (pendingUrl != null) { String u = pendingUrl; pendingUrl = null; navigate(u); }
            showCurrent();
        } catch (Throwable e) {
            geckoReady = false;
            showStartupError("Mesin Gecko gagal dimulai", e);
        }
    }

    void showStartupError(String title, Throwable e){
        try {
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            ScrollView sv = new ScrollView(this);
            sv.setBackgroundColor(bg());
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(22), dp(36), dp(22), dp(30));
            col.addView(tv("Mid Browser Pro", 22, text(), true));
            TextView h = tv(title, 17, accent2(), true);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-2,-2);
            hp.topMargin = dp(14); col.addView(h, hp);
            TextView info = tv("Aplikasi tidak ditutup paksa. Screenshot layar ini dan kirim ke pembuat aplikasi supaya penyebabnya bisa diperbaiki.\n\nVersi 1.0.4 • Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") • " + Build.MANUFACTURER + " " + Build.MODEL, 14, muted(), false);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-2,-2);
            ip.topMargin = dp(10); col.addView(info, ip);
            Button retry = new Button(this);
            retry.setText("Coba Lagi");
            retry.setOnClickListener(v -> recreate());
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(50));
            bp.topMargin = dp(18); col.addView(retry, bp);
            TextView detail = tv(sw.toString(), 11, text(), false);
            detail.setTextIsSelectable(true);
            detail.setTypeface(Typeface.MONOSPACE);
            LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(-2,-2);
            dp2.topMargin = dp(18); col.addView(detail, dp2);
            sv.addView(col);
            setContentView(sv);
        } catch (Throwable ignored) {}
    }

    @Override protected void onNewIntent(Intent i){
        super.onNewIntent(i);
        if (i.getData() != null) {
            if (!geckoReady) { pendingUrl = i.getDataString(); return; }
            newTab(i.getDataString(), false, true); showCurrent();
        }
    }
    @Override protected void onPause(){ super.onPause(); saveTabs(); }
    @Override public void onBackPressed(){
        if (overlay != null && overlay.getVisibility() == View.VISIBLE) { closeOverlay(); return; }
        Tab t = cur();
        if (t != null && !t.home && t.canBack) t.session.goBack();
        else if (t != null && !t.home) goHome(t);
        else super.onBackPressed();
    }

    // ---------- Gecko config: proxy + privasi nyata lewat prefs ----------
    void writeGeckoConfig(){
        StringBuilder s = new StringBuilder("prefs:\n");
        boolean proxyOn = prefs.getBoolean("proxy_on", false);
        String type = prefs.getString("proxy_type","socks5");
        String host = prefs.getString("proxy_host","").trim();
        int port = prefs.getInt("proxy_port", 0);
        String bypass = prefs.getString("proxy_bypass","localhost, 127.0.0.1");
        if (proxyOn && !host.isEmpty() && port > 0) {
            s.append("  network.proxy.type: 1\n");
            if ("socks5".equals(type) || "socks4".equals(type)) {
                s.append("  network.proxy.socks: \"").append(esc(host)).append("\"\n");
                s.append("  network.proxy.socks_port: ").append(port).append("\n");
                s.append("  network.proxy.socks_version: ").append("socks4".equals(type)?4:5).append("\n");
                s.append("  network.proxy.socks_remote_dns: true\n");
            } else {
                s.append("  network.proxy.http: \"").append(esc(host)).append("\"\n");
                s.append("  network.proxy.http_port: ").append(port).append("\n");
                s.append("  network.proxy.ssl: \"").append(esc(host)).append("\"\n");
                s.append("  network.proxy.ssl_port: ").append(port).append("\n");
                s.append("  network.proxy.share_proxy_settings: true\n");
            }
            s.append("  network.proxy.no_proxies_on: \"").append(esc(bypass)).append("\"\n");
            s.append("  network.proxy.allow_hijacking_localhost: false\n");
            if (prefs.getBoolean("webrtc_block", true))
                s.append("  media.peerconnection.enabled: false\n");
        } else {
            s.append("  network.proxy.type: 0\n");
        }
        if (prefs.getBoolean("https_only", false)) s.append("  dom.security.https_only_mode: true\n");
        if (prefs.getBoolean("doh", false)) {
            s.append("  network.trr.mode: 2\n");
            s.append("  network.trr.uri: \"https://mozilla.cloudflare-dns.com/dns-query\"\n");
        }
        if (prefs.getBoolean("antifp", false)) s.append("  privacy.resistFingerprinting: true\n");
        s.append("  privacy.trackingprotection.enabled: true\n");
        s.append("  browser.safebrowsing.malware.enabled: true\n");
        s.append("  extensions.update.enabled: ").append(prefs.getBoolean("ext_autoupdate", true)).append("\n");
        try (FileOutputStream o = new FileOutputStream(new File(getFilesDir(),"geckoview-config.yaml"))) {
            o.write(s.toString().getBytes("UTF-8"));
        } catch (Exception ignored) {}
    }
    String esc(String v){ return v.replace("\\","").replace("\"",""); }
    void restartApp(){
        writeGeckoConfig();
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(i);
        Runtime.getRuntime().exit(0);
    }

    // ---------- UI ----------
    GradientDrawable round(int color, int radius, int stroke){
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }
    TextView tv(String s, int size, int color, boolean bold){
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    ImageButton iconBtn(int res, String desc){
        ImageButton b = new ImageButton(this);
        b.setImageResource(res); b.setContentDescription(desc);
        b.setBackgroundColor(Color.TRANSPARENT); b.setColorFilter(text());
        b.setPadding(dp(11),dp(11),dp(11),dp(11));
        return b;
    }

    void buildUi(){
        getWindow().setStatusBarColor(bg()); getWindow().setNavigationBarColor(bg());
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(bg());
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100); progress.setVisibility(View.GONE);
        progress.setProgressDrawable(new ClipDrawable(new ColorDrawable(accent2()), Gravity.LEFT, ClipDrawable.HORIZONTAL));
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(2)));
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));
        // GeckoView dibuat di initGecko() setelah homepage tampil.
        homeView = buildHome();
        content.addView(homeView, new FrameLayout.LayoutParams(-1,-1));

        toolbar = new LinearLayout(this); toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setGravity(Gravity.CENTER_VERTICAL); toolbar.setBackgroundColor(bg());
        toolbar.setPadding(dp(4), dp(2), dp(4), dp(2));
        View line = new View(this); line.setBackgroundColor(border());
        root.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
        backBtn = iconBtn(R.drawable.ic_back_line, "Kembali");
        backBtn.setOnClickListener(v -> { Tab t=cur(); if(t!=null && !t.home && t.canBack) t.session.goBack(); });
        fwdBtn = iconBtn(R.drawable.ic_forward_line, "Maju");
        fwdBtn.setOnClickListener(v -> { Tab t=cur(); if(t!=null && t.canFwd) t.session.goForward(); });
        toolbar.addView(backBtn, new LinearLayout.LayoutParams(dp(46), dp(50)));
        toolbar.addView(fwdBtn, new LinearLayout.LayoutParams(dp(46), dp(50)));

        homeBtn = iconBtn(R.drawable.ic_home, "Beranda");
        homeBtn.setColorFilter(accent());
        homeBtn.setOnClickListener(v -> { Tab t=cur(); if(t!=null) goHome(t); });
        toolbar.addView(homeBtn, new LinearLayout.LayoutParams(0, dp(50), 1f));

        addressPill = new LinearLayout(this); addressPill.setOrientation(LinearLayout.HORIZONTAL);
        addressPill.setGravity(Gravity.CENTER_VERTICAL);
        addressPill.setBackground(round(dark?Color.rgb(17,24,39):Color.rgb(241,245,249), 24, border()));
        addressPill.setPadding(dp(14),0,dp(14),0);
        ImageView lock = new ImageView(this); lock.setImageResource(R.drawable.ic_lock);
        lock.setColorFilter(muted()); lock.setPadding(0,dp(4),dp(6),dp(4));
        addressPill.addView(lock, new LinearLayout.LayoutParams(dp(22), dp(30)));
        addressText = tv("Cari atau masukkan alamat", 14, muted(), false);
        addressText.setSingleLine(true); addressText.setEllipsize(TextUtils.TruncateAt.END);
        addressPill.addView(addressText, new LinearLayout.LayoutParams(0,-2,1f));
        addressPill.setOnClickListener(v -> showAddressEditor());
        toolbar.addView(addressPill, new LinearLayout.LayoutParams(0, dp(42), 1f));

        FrameLayout tabWrap = new FrameLayout(this);
        ImageButton tabBtn = iconBtn(R.drawable.ic_tab_square, "Tab");
        tabBtn.setOnClickListener(v -> showTabs());
        tabBtn.setOnLongClickListener(v -> { newTab(null,false,true); showCurrent(); return true; });
        tabCount = tv("1", 11, text(), true); tabCount.setGravity(Gravity.CENTER);
        tabWrap.addView(tabBtn, new FrameLayout.LayoutParams(-1,-1));
        tabWrap.addView(tabCount, new FrameLayout.LayoutParams(-1,-1));
        toolbar.addView(tabWrap, new LinearLayout.LayoutParams(dp(46), dp(50)));
        ImageButton menu = iconBtn(R.drawable.ic_menu, "Menu");
        menu.setOnClickListener(v -> showMenu());
        toolbar.addView(menu, new LinearLayout.LayoutParams(dp(46), dp(50)));
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(54)));

        overlay = new FrameLayout(this); overlay.setVisibility(View.GONE);
        overlay.setBackgroundColor(Color.argb(140,0,0,0));
        overlay.setOnClickListener(v -> closeOverlay());
        FrameLayout outer = new FrameLayout(this);
        outer.addView(root, new FrameLayout.LayoutParams(-1,-1));
        outer.addView(overlay, new FrameLayout.LayoutParams(-1,-1));
        setContentView(outer);
    }

    View buildHome(){
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(bg());
        LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL); col.setPadding(dp(16), dp(64), dp(16), dp(48));
        ImageView logo = new ImageView(this);
        try (InputStream in = getAssets().open(dark ? "mid-browser-logo-mark.png" : "mid-browser-logo-mark-light.png")) {
            logo.setImageBitmap(BitmapFactory.decodeStream(in));
        } catch (Exception ignored) {}
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        col.addView(logo, new LinearLayout.LayoutParams(dp(64), dp(64)));
        LinearLayout pill = new LinearLayout(this); pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(round(dark?Color.rgb(5,7,10):Color.WHITE, 28, dark?Color.rgb(46,74,107):Color.rgb(191,219,254)));
        pill.setPadding(dp(16),0,dp(10),0);
        ImageView si = new ImageView(this); si.setImageResource(R.drawable.ic_search); si.setColorFilter(accent2());
        pill.addView(si, new LinearLayout.LayoutParams(dp(24), dp(24)));
        EditText q = new EditText(this);
        q.setHint("Cari atau masukkan alamat"); q.setHintTextColor(muted()); q.setTextColor(text());
        q.setTextSize(15); q.setBackgroundColor(Color.TRANSPARENT); q.setSingleLine(true);
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        q.setOnEditorActionListener((v,a,e) -> { String s=q.getText().toString().trim(); if(!s.isEmpty()){ q.setText(""); navigate(s); } return true; });
        pill.addView(q, new LinearLayout.LayoutParams(0, dp(52), 1f));
        ImageButton mic = new ImageButton(this);
        mic.setImageResource(R.drawable.ic_mic); mic.setContentDescription("Pencarian suara");
        mic.setBackgroundColor(Color.TRANSPARENT);
        if (!dark) mic.setColorFilter(Color.rgb(51,65,85));
        mic.setPadding(dp(6),dp(6),dp(6),dp(6));
        mic.setOnClickListener(v -> voiceSearch());
        pill.addView(mic, new LinearLayout.LayoutParams(dp(36), dp(40)));
        ImageButton lens = new ImageButton(this);
        lens.setImageResource(R.drawable.ic_lens); lens.setContentDescription("Pindai QR");
        lens.setBackgroundColor(Color.TRANSPARENT);
        lens.setPadding(dp(6),dp(6),dp(6),dp(6));
        lens.setOnClickListener(v -> scanQr());
        pill.addView(lens, new LinearLayout.LayoutParams(dp(36), dp(40)));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, dp(54));
        pp.topMargin = dp(30); col.addView(pill, pp);

        Object[][] sc = {{"Google","https://www.google.com",R.drawable.ic_brand_google},
            {"YouTube","https://www.youtube.com",R.drawable.ic_brand_youtube},
            {"GitHub","https://github.com",dark?R.drawable.ic_brand_github:R.drawable.ic_brand_github_dark},
            {"Wikipedia","https://id.wikipedia.org",dark?R.drawable.ic_brand_wikipedia:R.drawable.ic_brand_wikipedia_dark},
            {"Spotify","https://open.spotify.com",R.drawable.ic_brand_spotify},
            {"Gmail","https://mail.google.com",R.drawable.ic_brand_gmail},
            {"Peta","https://maps.google.com",R.drawable.ic_brand_maps},
            {"Berita","https://news.google.com",R.drawable.ic_brand_news},
            {"Tambah","",R.drawable.ic_plus}};
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            int from = r*5, to = Math.min(from+5, sc.length);
            for (int i = from; i < to; i++) {
                final Object[] item = sc[i];
                LinearLayout cell = new LinearLayout(this); cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                FrameLayout circle = new FrameLayout(this);
                circle.setBackground(round(dark?Color.rgb(27,27,30):Color.rgb(248,250,252), 30, dark?Color.rgb(42,42,46):border()));
                ImageView ico = new ImageView(this);
                ico.setImageResource((Integer) item[2]);
                if ("Tambah".equals(item[0])) ico.setColorFilter(accent());
                FrameLayout.LayoutParams ip2 = new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER);
                circle.addView(ico, ip2);
                cell.addView(circle, new LinearLayout.LayoutParams(dp(60), dp(60)));
                TextView label = tv((String) item[0], 12, text(), false); label.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,-2); lp.topMargin = dp(6);
                cell.addView(label, lp);
                cell.setOnClickListener(v -> {
                    if (((String) item[1]).isEmpty()) toast("Pintasan khusus bisa ditambah dari Penanda");
                    else navigate((String) item[1]);
                });
                row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
            }
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1,-2);
            rp.topMargin = dp(r==0?30:26); col.addView(row, rp);
        }
        sv.addView(col);
        return sv;
    }

    Tab cur(){ return tabs.isEmpty() ? null : tabs.get(Math.min(current, tabs.size()-1)); }

    Tab newTab(String url, boolean priv, boolean activate){
        if (!geckoReady || runtime == null) {
            if (url != null) pendingUrl = url;
            toast("Mesin Pro sedang disiapkan, tunggu sebentar");
            return cur();
        }
        Tab t = new Tab(); t.priv = priv;
        GeckoSessionSettings.Builder sb = new GeckoSessionSettings.Builder()
            .usePrivateMode(priv)
            .useTrackingProtection(true)
            .suspendMediaWhenInactive(false);
        t.session = new GeckoSession(sb.build());
        setupDelegates(t);
        t.session.open(runtime);
        tabs.add(t);
        if (activate) current = tabs.size()-1;
        if (url != null && !url.isEmpty()) { t.home = false; t.url = url; t.session.loadUri(url); }
        saveTabs();
        return t;
    }
    void closeTab(int i){
        if (i < 0 || i >= tabs.size()) return;
        Tab t = tabs.remove(i);
        try { t.session.close(); } catch (Exception ignored) {}
        if (tabs.isEmpty()) newTab(null,false,true);
        current = Math.max(0, Math.min(current, tabs.size()-1));
        saveTabs(); showCurrent();
    }
    void goHome(Tab t){ t.home = true; t.url = ""; t.title = "Tab Baru"; showCurrent(); saveTabs(); }

    void showCurrent(){
        Tab t = cur();
        if (t == null) {
            if (homeView != null) homeView.setVisibility(View.VISIBLE);
            if (geckoView != null) geckoView.setVisibility(View.GONE);
            if (tabCount != null) tabCount.setText("1");
            if (homeBtn != null) homeBtn.setVisibility(View.VISIBLE);
            if (addressPill != null) addressPill.setVisibility(View.GONE);
            return;
        }
        for (Tab x : tabs) x.session.setActive(x == t && !t.home);
        if (t.home) {
            if (geckoView != null) geckoView.setVisibility(View.GONE);
            homeView.setVisibility(View.VISIBLE);
            addressText.setText("Cari atau masukkan alamat"); addressText.setTextColor(muted());
            if (homeBtn != null) homeBtn.setVisibility(View.VISIBLE);
            if (addressPill != null) addressPill.setVisibility(View.GONE);
        } else {
            homeView.setVisibility(View.GONE);
            if (geckoView != null) {
                geckoView.setVisibility(View.VISIBLE);
                if (geckoView.getSession() != t.session) geckoView.setSession(t.session);
            }
            addressText.setText(displayUrl(t.url)); addressText.setTextColor(text());
            if (homeBtn != null) homeBtn.setVisibility(View.GONE);
            if (addressPill != null) addressPill.setVisibility(View.VISIBLE);
        }
        tabCount.setText(String.valueOf(tabs.size()));
        backBtn.setAlpha(t.canBack ? 1f : 0.35f);
        fwdBtn.setAlpha(t.canFwd ? 1f : 0.35f);
        progress.setVisibility(t.loading ? View.VISIBLE : View.GONE);
    }
    String displayUrl(String u){
        if (u == null) return "";
        return u.replaceFirst("^https?://(www\\.)?","").replaceFirst("/$","");
    }
    String searchUrl(String q){
        String e = prefs.getString("search_engine","google");
        String enc = Uri.encode(q);
        switch(e){
            case "duckduckgo": return "https://duckduckgo.com/?q="+enc;
            case "bing": return "https://www.bing.com/search?q="+enc;
            case "brave": return "https://search.brave.com/search?q="+enc;
            default: return "https://www.google.com/search?q="+enc;
        }
    }
    void navigate(String input){
        if (!geckoReady || runtime == null) {
            pendingUrl = input;
            toast("Mesin Pro sedang disiapkan, tunggu sebentar");
            return;
        }
        Tab t = cur(); if (t == null) t = newTab(null,false,true);
        if (t == null) return;
        String s = input.trim();
        String url;
        if (s.startsWith("http://") || s.startsWith("https://") || s.startsWith("about:") || s.startsWith("moz-extension://")) url = s;
        else if (!s.contains(" ") && s.contains(".") && !s.startsWith(".")) url = "https://" + s;
        else url = searchUrl(s);
        t.home = false; t.url = url; t.loading = true;
        t.session.loadUri(url);
        showCurrent();
    }
    void voiceSearch(){
        try {
            Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "id-ID");
            i.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Cari atau masukkan alamat");
            startActivityForResult(i, REQ_VOICE);
        } catch (Exception e) { toast("Pencarian suara tidak tersedia di perangkat ini"); }
    }
    void scanQr(){
        try {
            Intent i = new Intent("com.google.zxing.client.android.SCAN");
            i.putExtra("SCAN_MODE", "QR_CODE_MODE");
            startActivityForResult(i, REQ_QR);
        } catch (Exception e) { toast("Pemindai QR tidak tersedia di perangkat ini"); }
    }
    void toast(String s){ Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    void hideKeyboard(View v){
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    // ---------- Delegates ----------
    void setupDelegates(Tab t){
        t.session.setNavigationDelegate(new GeckoSession.NavigationDelegate(){
            public void onLocationChange(GeckoSession s, String url, List<GeckoSession.PermissionDelegate.ContentPermission> p, Boolean g){
                if (url != null && !url.equals("about:blank")) {
                    t.url = url; t.home = false;
                    if (!t.priv) addHistory(t.title, url);
                }
                if (t == cur()) showCurrent();
                saveTabs();
            }
            public void onCanGoBack(GeckoSession s, boolean v){ t.canBack = v; if (t==cur()) showCurrent(); }
            public void onCanGoForward(GeckoSession s, boolean v){ t.canFwd = v; if (t==cur()) showCurrent(); }
            public GeckoResult<GeckoSession> onNewSession(GeckoSession s, String uri){
                Tab nt = newTab(uri, t.priv, true); showCurrent();
                return GeckoResult.fromValue(nt.session);
            }
            public GeckoResult<String> onLoadError(GeckoSession s, String uri, WebRequestError e){
                t.loading = false;
                String msg = "Halaman tidak bisa dimuat";
                if (prefs.getBoolean("proxy_on", false)) msg += ". Periksa proksi kamu, koneksi tidak dialihkan ke jalur langsung.";
                final String m = msg;
                runOnUiThread(() -> { toast(m); showCurrent(); });
                return GeckoResult.fromValue("data:text/html,<html><body style='background:%23000;color:%23fff;font-family:sans-serif;padding:40px'><h2>Gagal memuat</h2><p>" + m + "</p></body></html>");
            }
        });
        t.session.setProgressDelegate(new GeckoSession.ProgressDelegate(){
            public void onPageStart(GeckoSession s, String url){ t.loading = true; if (t==cur()) showCurrent(); }
            public void onPageStop(GeckoSession s, boolean success){ t.loading = false; if (t==cur()) showCurrent(); }
            public void onProgressChange(GeckoSession s, int p){
                if (t==cur()) { progress.setProgress(p); progress.setVisibility(p>=100?View.GONE:View.VISIBLE); }
            }
        });
        t.session.setContentDelegate(new GeckoSession.ContentDelegate(){
            public void onTitleChange(GeckoSession s, String title){
                if (title != null && !title.isEmpty()) { t.title = title; if (!t.priv && !t.url.isEmpty()) addHistory(title, t.url); }
            }
            public void onExternalResponse(GeckoSession s, WebResponse r){ handleDownload(r); }
            public void onFullScreen(GeckoSession s, boolean fs){
                toolbar.setVisibility(fs ? View.GONE : View.VISIBLE);
                getWindow().getDecorView().setSystemUiVisibility(fs ? View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION : (dark?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR));
            }
            public void onCrash(GeckoSession s){ runOnUiThread(() -> toast("Tab mengalami gangguan, coba muat ulang")); }
        });
        t.session.setHistoryDelegate(new GeckoSession.HistoryDelegate(){
            public GeckoResult<Boolean> onVisited(GeckoSession s, String url, String last, int flags){
                if (!t.priv && url != null && url.startsWith("http")) addHistory(t.title, url);
                return GeckoResult.fromValue(!t.priv);
            }
            public GeckoResult<boolean[]> getVisited(GeckoSession s, String[] urls){
                boolean[] r = new boolean[urls.length];
                Set<String> h = historyUrls();
                for (int i=0;i<urls.length;i++) r[i] = h.contains(urls[i]);
                return GeckoResult.fromValue(r);
            }
        });
        t.session.setPermissionDelegate(new GeckoSession.PermissionDelegate(){
            public void onAndroidPermissionsRequest(GeckoSession s, String[] perms, Callback cb){
                requestPermissions(perms, 7);
                cb.reject();
            }
            public GeckoResult<Integer> onContentPermissionRequest(GeckoSession s, ContentPermission perm){
                GeckoResult<Integer> res = new GeckoResult<>();
                runOnUiThread(() -> new AlertDialog.Builder(MainActivity.this)
                    .setTitle("Izin situs")
                    .setMessage("Izinkan " + perm.uri + " memakai fitur ini?")
                    .setPositiveButton("Izinkan", (d,w) -> res.complete(ContentPermission.VALUE_ALLOW))
                    .setNegativeButton("Tolak", (d,w) -> res.complete(ContentPermission.VALUE_DENY))
                    .setOnCancelListener(d -> res.complete(ContentPermission.VALUE_DENY))
                    .show());
                return res;
            }
        });
    }

    void handleDownload(WebResponse r){
        try {
            String name = "unduhan";
            String cd = r.headers.get("Content-Disposition");
            if (cd != null && cd.contains("filename=")) name = cd.substring(cd.indexOf("filename=")+9).replace("\"","").trim();
            else {
                String path = Uri.parse(r.uri).getLastPathSegment();
                if (path != null && !path.isEmpty()) name = path;
            }
            name = name.replaceAll("[\\\\/:*?\"<>|]","_");
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(r.uri));
            req.setTitle(name); req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            String ua = r.headers.get("User-Agent"); if (ua != null) req.addRequestHeader("User-Agent", ua);
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            dm.enqueue(req);
            addDownload(name, r.uri);
            toast("Mengunduh " + name);
        } catch (Exception e) { toast("Unduhan gagal dimulai"); }
    }

    // ---------- Data lokal ----------
    JSONArray readArr(String key){
        try { return new JSONArray(prefs.getString(key,"[]")); } catch (Exception e){ return new JSONArray(); }
    }
    void writeArr(String key, JSONArray a){ prefs.edit().putString(key, a.toString()).apply(); }
    void addHistory(String title, String url){
        if (url == null || !url.startsWith("http")) return;
        JSONArray a = readArr("history"); JSONArray out = new JSONArray();
        try {
            JSONObject o = new JSONObject(); o.put("title", title==null?"":title); o.put("url", url); o.put("time", System.currentTimeMillis());
            out.put(o);
            for (int i=0;i<a.length() && out.length()<300;i++){
                JSONObject x = a.optJSONObject(i);
                if (x != null && !url.equals(x.optString("url"))) out.put(x);
            }
        } catch (Exception ignored) {}
        writeArr("history", out);
    }
    Set<String> historyUrls(){
        Set<String> s = new HashSet<>(); JSONArray a = readArr("history");
        for (int i=0;i<a.length();i++){ JSONObject o=a.optJSONObject(i); if(o!=null) s.add(o.optString("url")); }
        return s;
    }
    void addDownload(String name, String url){
        JSONArray a = readArr("downloads"); JSONArray out = new JSONArray();
        try {
            JSONObject o=new JSONObject(); o.put("title",name); o.put("url",url); o.put("time",System.currentTimeMillis());
            out.put(o);
            for (int i=0;i<a.length() && out.length()<100;i++) out.put(a.optJSONObject(i));
        } catch (Exception ignored) {}
        writeArr("downloads", out);
    }
    boolean isBookmarked(String url){
        JSONArray a = readArr("bookmarks");
        for (int i=0;i<a.length();i++){ JSONObject o=a.optJSONObject(i); if(o!=null && url.equals(o.optString("url"))) return true; }
        return false;
    }
    void toggleBookmark(){
        Tab t = cur(); if (t==null || t.home || t.url.isEmpty()) { toast("Buka halaman dulu"); return; }
        JSONArray a = readArr("bookmarks"); JSONArray out = new JSONArray(); boolean found=false;
        for (int i=0;i<a.length();i++){ JSONObject o=a.optJSONObject(i); if(o==null) continue;
            if (t.url.equals(o.optString("url"))) found=true; else out.put(o); }
        if (!found) {
            try { JSONObject o=new JSONObject(); o.put("title",t.title); o.put("url",t.url); JSONArray n=new JSONArray(); n.put(o);
                for(int i=0;i<out.length();i++) n.put(out.optJSONObject(i)); out=n; } catch(Exception ignored){}
            toast("Penanda tersimpan");
        } else toast("Penanda dihapus");
        writeArr("bookmarks", out);
    }
    void saveTabs(){
        JSONArray a = new JSONArray();
        for (Tab t : tabs) if (!t.priv) {
            try { JSONObject o=new JSONObject(); o.put("url", t.home?"":t.url); o.put("title", t.title); a.put(o); } catch(Exception ignored){}
        }
        writeArr("saved_tabs", a);
        prefs.edit().putInt("saved_current", current).apply();
    }
    void restoreTabs(){
        JSONArray a = readArr("saved_tabs");
        for (int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null) continue;
            String url=o.optString("url");
            Tab t = newTab(url.isEmpty()?null:url, false, false);
            t.title = o.optString("title","Tab Baru");
        }
        if (!tabs.isEmpty()) current = Math.max(0, Math.min(prefs.getInt("saved_current",0), tabs.size()-1));
    }

    // ---------- Sheet / overlay ----------
    LinearLayout sheetBase(String title){
        overlay.removeAllViews(); overlay.setVisibility(View.VISIBLE);
        ScrollView sv = new ScrollView(this);
        LinearLayout sheet = new LinearLayout(this); sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(round(surface(), 24, border()));
        sheet.setPadding(dp(18), dp(14), dp(18), dp(22));
        View handle = new View(this); handle.setBackground(round(muted(), 3, 0));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(42), dp(4));
        hp.gravity = Gravity.CENTER_HORIZONTAL; hp.bottomMargin = dp(14);
        sheet.addView(handle, hp);
        TextView h = tv(title, 18, text(), true); sheet.addView(h);
        sv.addView(sheet);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2);
        lp.gravity = Gravity.BOTTOM; lp.setMargins(dp(8),0,dp(8),dp(8));
        overlay.addView(sv, lp);
        sheet.setOnClickListener(v -> {});
        return sheet;
    }
    void closeOverlay(){ overlay.setVisibility(View.GONE); overlay.removeAllViews(); }
    LinearLayout row(int icon, String title, String sub, View.OnClickListener click){
        LinearLayout r = new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(dp(6),dp(11),dp(6),dp(11));
        if (icon != 0) {
            ImageView iv = new ImageView(this); iv.setImageResource(icon); iv.setColorFilter(accent2());
            r.addView(iv, new LinearLayout.LayoutParams(dp(26), dp(26)));
        }
        LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0,-2,1f); cp.leftMargin = dp(12);
        col.addView(tv(title, 15, text(), false));
        if (sub != null && !sub.isEmpty()) col.addView(tv(sub, 12, muted(), false));
        r.addView(col, cp);
        if (click != null) r.setOnClickListener(click);
        return r;
    }
    LinearLayout toggleRow(String title, String sub, boolean on, java.util.function.Consumer<Boolean> cb){
        LinearLayout r = row(0, title, sub, null);
        Switch sw = new Switch(this); sw.setChecked(on);
        sw.setOnCheckedChangeListener((b,v) -> cb.accept(v));
        r.addView(sw);
        return r;
    }
    void addTop(LinearLayout sheet, View v){ LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2); p.topMargin=dp(6); sheet.addView(v,p); }

    void showAddressEditor(){
        Tab t = cur();
        LinearLayout sheet = sheetBase("Alamat");
        EditText e = new EditText(this);
        e.setText(t != null && !t.home ? t.url : "");
        e.setHint("Cari atau masukkan alamat"); e.setTextColor(text()); e.setHintTextColor(muted());
        e.setSingleLine(true); e.setSelectAllOnFocus(true);
        e.setBackground(round(card(), 14, border())); e.setPadding(dp(14),dp(12),dp(14),dp(12));
        addTop(sheet, e);
        // Saran dari penanda + riwayat
        LinearLayout sug = new LinearLayout(this); sug.setOrientation(LinearLayout.VERTICAL);
        addTop(sheet, sug);
        Runnable refresh = () -> {
            sug.removeAllViews();
            String q = e.getText().toString().toLowerCase(Locale.ROOT).trim();
            if (q.isEmpty()) return;
            int shown = 0;
            for (String key : new String[]{"bookmarks","history"}) {
                JSONArray a = readArr(key);
                for (int i=0;i<a.length() && shown<6;i++){
                    JSONObject o=a.optJSONObject(i); if(o==null) continue;
                    String title=o.optString("title"), url=o.optString("url");
                    if (title.toLowerCase(Locale.ROOT).contains(q) || url.toLowerCase(Locale.ROOT).contains(q)) {
                        sug.addView(row(R.drawable.ic_history, title.isEmpty()?displayUrl(url):title, displayUrl(url),
                            v -> { closeOverlay(); navigate(url); }));
                        shown++;
                    }
                }
            }
        };
        e.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){ refresh.run(); }
            public void afterTextChanged(Editable s){}
        });
        e.setOnEditorActionListener((v,a,ev) -> {
            String s=e.getText().toString().trim();
            if (!s.isEmpty()){ closeOverlay(); hideKeyboard(e); navigate(s); }
            return true;
        });
        e.requestFocus();
        e.postDelayed(() -> { InputMethodManager im=(InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
            if(im!=null) im.showSoftInput(e, InputMethodManager.SHOW_IMPLICIT); }, 200);
    }

    void showMenu(){
        Tab t = cur();
        LinearLayout sheet = sheetBase(t != null && !t.home ? t.title : "Menu");
        // Baris aksi ekstensi (ikon kecil di atas panel menu)
        LinearLayout extRow = new LinearLayout(this); extRow.setOrientation(LinearLayout.HORIZONTAL);
        extRow.setGravity(Gravity.CENTER_VERTICAL);
        addTop(sheet, extRow);
        runtime.getWebExtensionController().list().accept(list -> runOnUiThread(() -> {
            int n=0;
            for (WebExtension ext : list) {
                if (ext.isBuiltIn || !ext.metaData.enabled) continue;
                if (++n > 6) break;
                TextView b = tv(ext.metaData.name == null ? "E" : ext.metaData.name.substring(0,1).toUpperCase(Locale.ROOT), 14, accent2(), true);
                b.setGravity(Gravity.CENTER); b.setBackground(round(card(), 20, border()));
                b.setContentDescription(ext.metaData.name);
                b.setOnClickListener(v -> openExtensionAction(ext));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(40),dp(40)); p.rightMargin=dp(8);
                extRow.addView(b,p);
            }
            if (n==0) extRow.addView(tv("Belum ada ekstensi aktif", 12, muted(), false));
        }), err -> {});
        Object[][] actions = {
            {R.drawable.ic_plus, "Tab Baru", (View.OnClickListener)v->{closeOverlay(); newTab(null,false,true); showCurrent();}},
            {R.drawable.ic_private, "Tab Penyamaran", (View.OnClickListener)v->{closeOverlay(); newTab(null,true,true); showCurrent();}},
            {R.drawable.ic_bookmark, t!=null && isBookmarked(t.url)?"Tersimpan":"Penanda", (View.OnClickListener)v->{toggleBookmark(); showMenu();}},
            {R.drawable.ic_history, "Riwayat", (View.OnClickListener)v->showList("Riwayat","history")},
            {R.drawable.ic_download, "Unduhan", (View.OnClickListener)v->showList("Unduhan","downloads")},
            {R.drawable.ic_extension, "Ekstensi", (View.OnClickListener)v->showExtensions()},
            {R.drawable.ic_search, "Temukan di Halaman", (View.OnClickListener)v->showFind()},
            {R.drawable.ic_desktop, "Mode Desktop", (View.OnClickListener)v->{toggleDesktop(); showMenu();}},
            {R.drawable.ic_shield, "Blokir Iklan", (View.OnClickListener)v->toggleAdblock()},
            {R.drawable.ic_globe, "Proksi", (View.OnClickListener)v->showProxy()},
            {R.drawable.ic_theme, "Tema", (View.OnClickListener)v->showTheme()},
            {R.drawable.ic_share, "Bagikan", (View.OnClickListener)v->{closeOverlay(); shareCurrent();}},
            {R.drawable.ic_copy, "Salin Tautan", (View.OnClickListener)v->{closeOverlay(); copyCurrent();}},
            {R.drawable.ic_refresh, "Muat Ulang", (View.OnClickListener)v->{closeOverlay(); if(t!=null && !t.home) t.session.reload();}},
            {R.drawable.ic_settings, "Pengaturan", (View.OnClickListener)v->showSettings()},
            {R.drawable.ic_exit, "Keluar", (View.OnClickListener)v->{saveTabs(); finish();}},
        };
        for (int r=0;r<actions.length;r+=4){
            LinearLayout rowL = new LinearLayout(this); rowL.setOrientation(LinearLayout.HORIZONTAL);
            for (int i=r;i<Math.min(r+4,actions.length);i++){
                Object[] a = actions[i];
                LinearLayout cell = new LinearLayout(this); cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL); cell.setPadding(dp(2),dp(10),dp(2),dp(10));
                ImageView iv = new ImageView(this); iv.setImageResource((Integer)a[0]); iv.setColorFilter(text());
                cell.addView(iv, new LinearLayout.LayoutParams(dp(26),dp(26)));
                TextView lb = tv((String)a[1], 11, text(), false); lb.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=dp(6);
                cell.addView(lb, lp);
                boolean active = ("Mode Desktop".equals(a[1]) && t!=null && t.desktop)
                    || ("Proksi".equals(a[1]) && prefs.getBoolean("proxy_on",false))
                    || ("Blokir Iklan".equals(a[1]) && prefs.getBoolean("adblock_on",true));
                if (active) {
                    View dot = new View(this); dot.setBackground(round(accent2(),3,0));
                    LinearLayout.LayoutParams dpp=new LinearLayout.LayoutParams(dp(6),dp(6)); dpp.topMargin=dp(4);
                    cell.addView(dot, dpp);
                }
                cell.setOnClickListener((View.OnClickListener)a[2]);
                rowL.addView(cell, new LinearLayout.LayoutParams(0,-2,1f));
            }
            addTop(sheet, rowL);
        }
    }
    void shareCurrent(){
        Tab t=cur(); if(t==null||t.home) return;
        Intent i=new Intent(Intent.ACTION_SEND); i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, t.url); i.putExtra(Intent.EXTRA_SUBJECT, t.title);
        startActivity(Intent.createChooser(i,"Bagikan"));
    }
    void copyCurrent(){
        Tab t=cur(); if(t==null||t.home) return;
        android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("tautan", t.url)); toast("Tautan disalin");
    }
    void toggleDesktop(){
        Tab t=cur(); if(t==null) return;
        t.desktop = !t.desktop;
        t.session.getSettings().setUserAgentMode(t.desktop ? GeckoSessionSettings.USER_AGENT_MODE_DESKTOP : GeckoSessionSettings.USER_AGENT_MODE_MOBILE);
        t.session.getSettings().setViewportMode(t.desktop ? GeckoSessionSettings.VIEWPORT_MODE_DESKTOP : GeckoSessionSettings.VIEWPORT_MODE_MOBILE);
        if (!t.home) t.session.reload();
        toast(t.desktop ? "Mode desktop aktif" : "Mode seluler aktif");
    }
    void showFind(){
        Tab t=cur(); if(t==null||t.home){ toast("Buka halaman dulu"); return; }
        LinearLayout sheet=sheetBase("Temukan di Halaman");
        EditText e=new EditText(this); e.setHint("Kata yang dicari"); e.setTextColor(text()); e.setHintTextColor(muted());
        e.setSingleLine(true); e.setBackground(round(card(),14,border())); e.setPadding(dp(14),dp(12),dp(14),dp(12));
        addTop(sheet,e);
        TextView status=tv("",12,muted(),false); addTop(sheet,status);
        Button b=new Button(this); b.setText("Cari Berikutnya"); b.setTextColor(Color.WHITE); b.setBackground(round(accent(),14,0));
        b.setOnClickListener(v->{
            String q=e.getText().toString();
            if(q.isEmpty()) return;
            t.session.getFinder().find(q, GeckoSession.FINDER_FIND_FORWARD).accept(r->runOnUiThread(()->
                status.setText(r.found ? ("Ditemukan " + r.current + " dari " + r.total) : "Tidak ditemukan")), err->{});
        });
        addTop(sheet,b);
    }
    void showTabs(){
        LinearLayout sheet=sheetBase("Tab");
        for (int i=0;i<tabs.size();i++){
            final int idx=i; Tab t=tabs.get(i);
            LinearLayout r=row(t.priv?R.drawable.ic_private:R.drawable.ic_tab_square,
                (t.priv?"Penyamaran · ":"") + (t.title==null||t.title.isEmpty()?"Tab Baru":t.title),
                t.home?"Halaman awal":displayUrl(t.url),
                v->{ current=idx; closeOverlay(); showCurrent(); });
            if (idx==current) r.setBackground(round(dark?Color.rgb(10,25,52):Color.rgb(239,246,255),14,accent()));
            ImageButton x=iconBtn(R.drawable.ic_close,"Tutup tab");
            x.setOnClickListener(v->{ closeTab(idx); showTabs(); });
            r.addView(x, new LinearLayout.LayoutParams(dp(40),dp(40)));
            addTop(sheet,r);
        }
        addTop(sheet, row(R.drawable.ic_plus,"Tab Baru","",v->{closeOverlay(); newTab(null,false,true); showCurrent();}));
        addTop(sheet, row(R.drawable.ic_private,"Tab Penyamaran Baru","Tidak dicatat ke riwayat",v->{closeOverlay(); newTab(null,true,true); showCurrent();}));
    }
    void showList(String title, String key){
        LinearLayout sheet=sheetBase(title);
        JSONArray a=readArr(key);
        if (a.length()==0) addTop(sheet, tv("Belum ada " + title.toLowerCase(Locale.ROOT), 14, muted(), false));
        for (int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null) continue;
            String ti=o.optString("title"), url=o.optString("url");
            addTop(sheet, row(key.equals("downloads")?R.drawable.ic_download:R.drawable.ic_history,
                ti.isEmpty()?displayUrl(url):ti, displayUrl(url),
                v->{ closeOverlay(); if(!key.equals("downloads")) navigate(url); }));
        }
        if (a.length()>0) addTop(sheet, row(R.drawable.ic_trash,"Hapus Semua","",v->{ writeArr(key,new JSONArray()); showList(title,key); }));
    }

    // ---------- Ekstensi ----------
    void setupExtensionController(){
        WebExtensionController c = runtime.getWebExtensionController();
        c.setPromptDelegate(new WebExtensionController.PromptDelegate(){
            public GeckoResult<AllowOrDeny> onInstallPrompt(WebExtension ext, String[] perms, String[] origins){
                return promptExtension("Pasang ekstensi?", ext, perms, origins);
            }
            public GeckoResult<AllowOrDeny> onUpdatePrompt(WebExtension ext, WebExtension upd, String[] perms, String[] origins){
                return promptExtension("Perbarui ekstensi?", upd, perms, origins);
            }
            public GeckoResult<AllowOrDeny> onOptionalPrompt(WebExtension ext, String[] perms, String[] origins){
                return promptExtension("Izinkan izin baru?", ext, perms, origins);
            }
        });
    }
    GeckoResult<AllowOrDeny> promptExtension(String title, WebExtension ext, String[] perms, String[] origins){
        GeckoResult<AllowOrDeny> res = new GeckoResult<>();
        runOnUiThread(() -> {
            StringBuilder m = new StringBuilder();
            m.append(ext.metaData.name == null ? ext.id : ext.metaData.name);
            if (ext.metaData.version != null) m.append("  v").append(ext.metaData.version);
            m.append("\n\nEkstensi ini meminta izin:\n");
            if (perms != null) for (String p : perms) m.append("• ").append(permLabel(p)).append("\n");
            if (origins != null) for (String o : origins) m.append("• Akses situs: ").append(o).append("\n");
            if ((perms==null||perms.length==0) && (origins==null||origins.length==0)) m.append("• Tidak ada izin khusus\n");
            m.append("\nHanya pasang ekstensi dari sumber tepercaya.");
            new AlertDialog.Builder(this).setTitle(title).setMessage(m.toString())
                .setPositiveButton("Pasang", (d,w)->res.complete(AllowOrDeny.ALLOW))
                .setNegativeButton("Batal", (d,w)->res.complete(AllowOrDeny.DENY))
                .setOnCancelListener(d->res.complete(AllowOrDeny.DENY)).show();
        });
        return res;
    }
    String permLabel(String p){
        switch(p){
            case "tabs": return "Melihat dan mengelola tab";
            case "webRequest": case "webRequestBlocking": return "Memantau dan memblokir permintaan jaringan";
            case "cookies": return "Mengakses kuki";
            case "storage": return "Menyimpan data ekstensi";
            case "history": return "Mengakses riwayat";
            case "bookmarks": return "Mengakses penanda";
            case "downloads": return "Mengelola unduhan";
            case "proxy": return "Mengatur proksi";
            case "notifications": return "Menampilkan notifikasi";
            case "clipboardRead": return "Membaca papan klip";
            case "clipboardWrite": return "Menulis papan klip";
            case "geolocation": return "Mengakses lokasi";
            case "privacy": return "Mengubah pengaturan privasi";
            case "sessions": return "Mengakses sesi tab";
            case "contextMenus": return "Menambah menu konteks";
            case "activeTab": return "Mengakses tab aktif saat diklik";
            case "scripting": return "Menjalankan skrip di halaman";
            case "declarativeNetRequest": return "Memblokir permintaan jaringan";
            case "alarms": return "Menjadwalkan tugas latar";
            case "webNavigation": return "Memantau navigasi";
            default: return p;
        }
    }
    void attachExtensionDelegates(WebExtension ext){
        ext.setActionDelegate(new WebExtension.ActionDelegate(){
            public GeckoResult<GeckoSession> onTogglePopup(WebExtension e, WebExtension.Action action){
                Tab t = newTab(null, false, true); showCurrent(); closeOverlay();
                return GeckoResult.fromValue(t.session);
            }
            public GeckoResult<GeckoSession> onOpenPopup(WebExtension e, WebExtension.Action action){
                Tab t = newTab(null, false, true); showCurrent(); closeOverlay();
                return GeckoResult.fromValue(t.session);
            }
            public void onBrowserAction(WebExtension e, GeckoSession s, WebExtension.Action a){
                if (a != null) a.click();
            }
        });
        ext.setTabDelegate(new WebExtension.TabDelegate(){
            public GeckoResult<GeckoSession> onNewTab(WebExtension e, WebExtension.CreateTabDetails d){
                boolean priv = d.cookieStoreId != null && d.cookieStoreId.contains("private");
                Tab t = newTab(d.url, priv, d.active == null || d.active);
                showCurrent();
                return GeckoResult.fromValue(t.session);
            }
            public void onOpenOptionsPage(WebExtension e){
                if (e.metaData.optionsPageUrl != null) { closeOverlay(); newTab(e.metaData.optionsPageUrl,false,true); showCurrent(); }
            }
        });
    }
    void openExtensionAction(WebExtension ext){
        attachExtensionDelegates(ext);
        // Klik aksi ekstensi lewat popup: buka tab popup bila ada, jika tidak buka opsi/info
        toast("Membuka " + (ext.metaData.name==null?"ekstensi":ext.metaData.name));
        if (ext.metaData.optionsPageUrl != null) {
            closeOverlay(); newTab(ext.metaData.optionsPageUrl,false,true); showCurrent();
        }
    }
    void ensureAdblock(){
        runtime.getWebExtensionController()
            .ensureBuiltIn("resource://android/assets/extensions/adblock/", "adblock@midbrowser.dimas")
            .accept(ext -> {
                attachExtensionDelegates(ext);
                boolean on = prefs.getBoolean("adblock_on", true);
                if (on && !ext.metaData.enabled)
                    runtime.getWebExtensionController().enable(ext, WebExtensionController.EnableSource.APP);
                if (!on && ext.metaData.enabled)
                    runtime.getWebExtensionController().disable(ext, WebExtensionController.EnableSource.APP);
            }, err -> {});
    }
    void toggleAdblock(){
        boolean on = !prefs.getBoolean("adblock_on", true);
        prefs.edit().putBoolean("adblock_on", on).apply();
        runtime.getWebExtensionController().list().accept(list -> {
            for (WebExtension ext : list) if ("adblock@midbrowser.dimas".equals(ext.id)) {
                if (on) runtime.getWebExtensionController().enable(ext, WebExtensionController.EnableSource.USER);
                else runtime.getWebExtensionController().disable(ext, WebExtensionController.EnableSource.USER);
            }
            runOnUiThread(() -> { toast(on?"Blokir iklan aktif":"Blokir iklan nonaktif"); showMenu(); });
        }, err -> runOnUiThread(() -> toast("Gagal mengubah blokir iklan")));
    }

    void showExtensions(){
        LinearLayout sheet = sheetBase("Ekstensi");
        addTop(sheet, tv("Ekstensi Firefox/WebExtension asli, berjalan di mesin Gecko.", 12, muted(), false));
        LinearLayout listBox = new LinearLayout(this); listBox.setOrientation(LinearLayout.VERTICAL);
        addTop(sheet, listBox);
        listBox.addView(tv("Memuat…", 14, muted(), false));
        runtime.getWebExtensionController().list().accept(list -> runOnUiThread(() -> {
            listBox.removeAllViews();
            listBox.addView(tv("Terpasang", 15, text(), true));
            int shown=0;
            for (WebExtension ext : list) {
                attachExtensionDelegates(ext);
                shown++;
                String name = ext.metaData.name == null ? ext.id : ext.metaData.name;
                String sub = (ext.isBuiltIn ? "Bawaan Mid · " : "") + "v" + (ext.metaData.version==null?"?":ext.metaData.version)
                    + (ext.metaData.enabled ? " · Aktif" : " · Nonaktif")
                    + (ext.metaData.allowedInPrivateBrowsing ? " · Penyamaran diizinkan" : "");
                LinearLayout r = row(R.drawable.ic_extension, name, sub, v -> showExtensionDetail(ext));
                Switch sw = new Switch(this); sw.setChecked(ext.metaData.enabled);
                sw.setOnCheckedChangeListener((b,v) -> {
                    GeckoResult<WebExtension> res = v
                        ? runtime.getWebExtensionController().enable(ext, WebExtensionController.EnableSource.USER)
                        : runtime.getWebExtensionController().disable(ext, WebExtensionController.EnableSource.USER);
                    res.accept(x -> runOnUiThread(this::showExtensions),
                               e -> runOnUiThread(() -> { toast("Gagal mengubah ekstensi"); showExtensions(); }));
                });
                r.addView(sw);
                listBox.addView(r);
            }
            if (shown==0) listBox.addView(tv("Belum ada ekstensi terpasang", 14, muted(), false));
        }), err -> runOnUiThread(() -> { listBox.removeAllViews(); listBox.addView(tv("Gagal memuat daftar ekstensi",14,muted(),false)); }));

        addTop(sheet, tv("Pasang Ekstensi", 15, text(), true));
        addTop(sheet, row(R.drawable.ic_globe, "Jelajahi Katalog Firefox", "addons.mozilla.org — ketuk Pasang di halaman ekstensi",
            v -> { closeOverlay(); navigate("https://addons.mozilla.org/android/"); }));
        String[][] rec = {
            {"uBlock Origin","Pemblokir iklan & pelacak","https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"},
            {"Dark Reader","Mode gelap untuk semua situs","https://addons.mozilla.org/firefox/downloads/latest/darkreader/latest.xpi"},
            {"Bitwarden","Pengelola kata sandi","https://addons.mozilla.org/firefox/downloads/latest/bitwarden-password-manager/latest.xpi"},
            {"Privacy Badger","Blokir pelacak tak terlihat","https://addons.mozilla.org/firefox/downloads/latest/privacy-badger17/latest.xpi"},
        };
        for (String[] r : rec) {
            addTop(sheet, row(R.drawable.ic_extension, r[0], r[1] + " · Direkomendasikan",
                v -> installExtension(r[2], null)));
        }
        addTop(sheet, row(R.drawable.ic_download, "Pasang dari Berkas .xpi", "Berkas manual, belum terverifikasi katalog",
            v -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.setType("*/*"); i.addCategory(Intent.CATEGORY_OPENABLE);
                try { startActivityForResult(i, REQ_XPI); } catch (Exception e){ toast("Pemilih berkas tidak tersedia"); }
            }));
        addTop(sheet, row(R.drawable.ic_globe, "Pasang dari Tautan .xpi", "Tempel tautan berkas ekstensi",
            v -> showInstallUrl()));
        addTop(sheet, row(R.drawable.ic_refresh, "Perbarui Semua", "Periksa pembaruan ekstensi terpasang", v -> updateAllExtensions()));
    }
    void showInstallUrl(){
        LinearLayout sheet=sheetBase("Pasang dari Tautan");
        EditText e=new EditText(this); e.setHint("https://…/ekstensi.xpi"); e.setTextColor(text()); e.setHintTextColor(muted());
        e.setSingleLine(true); e.setBackground(round(card(),14,border())); e.setPadding(dp(14),dp(12),dp(14),dp(12));
        addTop(sheet,e);
        Button b=new Button(this); b.setText("Pasang"); b.setTextColor(Color.WHITE); b.setBackground(round(accent(),14,0));
        b.setOnClickListener(v->{ String u=e.getText().toString().trim();
            if(u.startsWith("https://")) installExtension(u,null); else toast("Tautan harus https://"); });
        addTop(sheet,b);
    }
    void installExtension(String uri, String method){
        toast("Memasang ekstensi…");
        GeckoResult<WebExtension> res = method == null
            ? runtime.getWebExtensionController().install(uri)
            : runtime.getWebExtensionController().install(uri, method);
        res.accept(ext -> runOnUiThread(() -> {
                attachExtensionDelegates(ext);
                toast("Ekstensi terpasang: " + (ext.metaData.name==null?ext.id:ext.metaData.name));
                showExtensions();
            }),
            err -> runOnUiThread(() -> toast("Pemasangan gagal/dibatalkan: " + friendlyErr(err))));
    }
    String friendlyErr(Throwable e){
        String m = e == null ? "" : String.valueOf(e.getMessage());
        if (m.contains("SIGN") || m.contains("sign")) return "tanda tangan tidak valid";
        if (m.contains("NETWORK") || m.contains("network")) return "jaringan bermasalah";
        if (m.isEmpty() || m.equals("null")) return "ekstensi ditolak atau tidak kompatibel";
        return m.length() > 90 ? m.substring(0,90) : m;
    }
    void updateAllExtensions(){
        runtime.getWebExtensionController().list().accept(list -> {
            int n=0;
            for (WebExtension ext : list) if (!ext.isBuiltIn) { runtime.getWebExtensionController().update(ext); n++; }
            final int c=n;
            runOnUiThread(() -> toast(c==0 ? "Tidak ada ekstensi untuk diperbarui" : "Memeriksa pembaruan " + c + " ekstensi"));
        }, err -> runOnUiThread(() -> toast("Gagal memeriksa pembaruan")));
    }
    void showExtensionDetail(WebExtension ext){
        String name = ext.metaData.name == null ? ext.id : ext.metaData.name;
        LinearLayout sheet=sheetBase(name);
        if (ext.metaData.description != null) addTop(sheet, tv(ext.metaData.description, 13, muted(), false));
        addTop(sheet, tv("Versi " + (ext.metaData.version==null?"?":ext.metaData.version) + " · " + (ext.metaData.enabled?"Aktif":"Nonaktif"), 12, muted(), false));
        addTop(sheet, toggleRow("Aktif", "", ext.metaData.enabled, v -> {
            GeckoResult<WebExtension> res = v
                ? runtime.getWebExtensionController().enable(ext, WebExtensionController.EnableSource.USER)
                : runtime.getWebExtensionController().disable(ext, WebExtensionController.EnableSource.USER);
            res.accept(x->runOnUiThread(this::showExtensions), e->runOnUiThread(()->toast("Gagal mengubah ekstensi")));
        }));
        addTop(sheet, toggleRow("Izinkan di Penyamaran", "Ekstensi boleh berjalan di tab penyamaran",
            ext.metaData.allowedInPrivateBrowsing, v ->
                runtime.getWebExtensionController().setAllowedInPrivateBrowsing(ext, v)
                    .accept(x->runOnUiThread(()->toast("Pengaturan penyamaran disimpan")),
                            e->runOnUiThread(()->toast("Gagal menyimpan pengaturan")))));
        if (ext.metaData.optionsPageUrl != null)
            addTop(sheet, row(R.drawable.ic_settings,"Pengaturan Ekstensi","Buka halaman opsi",
                v->{ closeOverlay(); newTab(ext.metaData.optionsPageUrl,false,true); showCurrent(); }));
        addTop(sheet, tv("Izin", 15, text(), true));
        boolean any=false;
        if (ext.metaData.permissions != null) for (String p : ext.metaData.permissions){ addTop(sheet, tv("• " + permLabel(p), 13, muted(), false)); any=true; }
        if (ext.metaData.origins != null) for (String o : ext.metaData.origins){ addTop(sheet, tv("• Akses situs: " + o, 13, muted(), false)); any=true; }
        if (!any) addTop(sheet, tv("Tidak ada izin khusus", 13, muted(), false));
        if (!ext.isBuiltIn) {
            addTop(sheet, row(R.drawable.ic_refresh,"Perbarui","",v->
                runtime.getWebExtensionController().update(ext)
                    .accept(x->runOnUiThread(()->{toast("Ekstensi diperbarui"); showExtensions();}),
                            e->runOnUiThread(()->toast("Tidak ada pembaruan / gagal")))));
            addTop(sheet, row(R.drawable.ic_trash,"Hapus Ekstensi","",v->
                new AlertDialog.Builder(this).setTitle("Hapus ekstensi?")
                    .setMessage(name + " akan dihapus dari Mid Browser Pro.")
                    .setPositiveButton("Hapus",(d,w)->
                        runtime.getWebExtensionController().uninstall(ext)
                            .accept(x->runOnUiThread(()->{toast("Ekstensi dihapus"); showExtensions();}),
                                    e->runOnUiThread(()->toast("Gagal menghapus ekstensi"))))
                    .setNegativeButton("Batal",null).show()));
        }
        addTop(sheet, row(R.drawable.ic_back,"Kembali ke Ekstensi","",v->showExtensions()));
    }
    @Override protected void onActivityResult(int req, int res, Intent data){
        super.onActivityResult(req,res,data);
        if (req == REQ_VOICE && res == RESULT_OK && data != null) {
            java.util.ArrayList<String> r = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) navigate(r.get(0));
            return;
        }
        if (req == REQ_QR && res == RESULT_OK && data != null) {
            String contents = data.getStringExtra("SCAN_RESULT");
            if (contents != null && !contents.isEmpty()) navigate(contents);
            return;
        }
        if (req == REQ_XPI && res == RESULT_OK && data != null && data.getData() != null) {
            new Thread(() -> {
                try {
                    String name = "ekstensi.xpi";
                    try (Cursor c = getContentResolver().query(data.getData(), null, null, null, null)) {
                        if (c != null && c.moveToFirst()) {
                            int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                            if (i >= 0 && c.getString(i) != null) name = c.getString(i);
                        }
                    }
                    File out = new File(getCacheDir(), name.endsWith(".xpi") ? name : name + ".xpi");
                    try (InputStream in = getContentResolver().openInputStream(data.getData());
                         FileOutputStream o = new FileOutputStream(out)) {
                        byte[] buf = new byte[8192]; int n;
                        while ((n = in.read(buf)) > 0) o.write(buf,0,n);
                    }
                    runOnUiThread(() -> installExtension(Uri.fromFile(out).toString(),
                        WebExtensionController.INSTALLATION_METHOD_FROM_FILE));
                } catch (Exception e) {
                    runOnUiThread(() -> toast("Berkas ekstensi tidak bisa dibaca"));
                }
            }).start();
        }
    }

    // ---------- Proksi ----------
    void showProxy(){
        LinearLayout sheet=sheetBase("Proksi");
        boolean on=prefs.getBoolean("proxy_on",false);
        addTop(sheet, tv(on ? "Status: Aktif — " + prefs.getString("proxy_type","socks5").toUpperCase(Locale.ROOT)
            + " " + prefs.getString("proxy_host","") + ":" + prefs.getInt("proxy_port",0)
            : "Status: Nonaktif", 13, on?accent2():muted(), true));
        addTop(sheet, tv("Proksi berlaku untuk semua lalu lintas Gecko termasuk unduhan dan ekstensi. DNS SOCKS5 lewat proksi, WebRTC dimatikan saat proksi aktif agar IP tidak bocor. Jika proksi gagal, halaman error — tidak diam-diam balik ke koneksi langsung. Perubahan diterapkan dengan memulai ulang aplikasi.", 12, muted(), false));
        String[] types={"socks5","socks4","http","https"};
        String[] labels={"SOCKS5","SOCKS4","HTTP","HTTPS"};
        LinearLayout typeRow=new LinearLayout(this); typeRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i=0;i<types.length;i++){
            final String tp=types[i];
            TextView chip=tv(labels[i],13, tp.equals(prefs.getString("proxy_type","socks5"))?Color.WHITE:text(), true);
            chip.setGravity(Gravity.CENTER); chip.setPadding(dp(10),dp(8),dp(10),dp(8));
            chip.setBackground(round(tp.equals(prefs.getString("proxy_type","socks5"))?accent():card(),18,border()));
            chip.setOnClickListener(v->{ prefs.edit().putString("proxy_type",tp).apply(); showProxy(); });
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1f); p.rightMargin=dp(6);
            typeRow.addView(chip,p);
        }
        addTop(sheet,typeRow);
        EditText host=new EditText(this); host.setHint("Alamat proksi (host)"); host.setText(prefs.getString("proxy_host",""));
        host.setTextColor(text()); host.setHintTextColor(muted()); host.setSingleLine(true);
        host.setBackground(round(card(),14,border())); host.setPadding(dp(14),dp(12),dp(14),dp(12));
        addTop(sheet,host);
        EditText port=new EditText(this); port.setHint("Port"); port.setInputType(InputType.TYPE_CLASS_NUMBER);
        int pv=prefs.getInt("proxy_port",0); if(pv>0) port.setText(String.valueOf(pv));
        port.setTextColor(text()); port.setHintTextColor(muted()); port.setSingleLine(true);
        port.setBackground(round(card(),14,border())); port.setPadding(dp(14),dp(12),dp(14),dp(12));
        addTop(sheet,port);
        EditText bypass=new EditText(this); bypass.setHint("Lewati (bypass), pisah koma");
        bypass.setText(prefs.getString("proxy_bypass","localhost, 127.0.0.1"));
        bypass.setTextColor(text()); bypass.setHintTextColor(muted()); bypass.setSingleLine(true);
        bypass.setBackground(round(card(),14,border())); bypass.setPadding(dp(14),dp(12),dp(14),dp(12));
        addTop(sheet,bypass);
        addTop(sheet, toggleRow("Blokir WebRTC saat proksi aktif","Cegah kebocoran IP asli",prefs.getBoolean("webrtc_block",true),
            v->prefs.edit().putBoolean("webrtc_block",v).apply()));
        TextView status=tv("",12,muted(),false); addTop(sheet,status);
        Button test=new Button(this); test.setText("Uji Koneksi"); test.setTextColor(text()); test.setBackground(round(card(),14,border()));
        test.setOnClickListener(v->{
            String h=host.getText().toString().trim(); int p=parsePort(port);
            if(h.isEmpty()||p<=0){ status.setText("Isi host dan port dulu"); return; }
            status.setText("Menguji " + h + ":" + p + "…");
            new Thread(()->{
                long t0=System.currentTimeMillis(); String msg;
                try (Socket s=new Socket()){ s.connect(new InetSocketAddress(h,p),6000);
                    msg="Terhubung ke proksi dalam " + (System.currentTimeMillis()-t0) + " ms"; }
                catch(Exception e){ msg="Gagal terhubung: " + e.getMessage(); }
                final String m=msg; runOnUiThread(()->status.setText(m));
            }).start();
        });
        addTop(sheet,test);
        Button apply=new Button(this); apply.setText(on?"Simpan & Mulai Ulang":"Aktifkan & Mulai Ulang");
        apply.setTextColor(Color.WHITE); apply.setBackground(round(accent(),14,0));
        apply.setOnClickListener(v->{
            String h=host.getText().toString().trim(); int p=parsePort(port);
            if(h.isEmpty()||p<=0){ toast("Isi host dan port yang benar"); return; }
            prefs.edit().putBoolean("proxy_on",true).putString("proxy_host",h).putInt("proxy_port",p)
                .putString("proxy_bypass",bypass.getText().toString().trim()).apply();
            toast("Proksi disimpan, aplikasi dimulai ulang");
            restartApp();
        });
        addTop(sheet,apply);
        if (on) {
            Button off=new Button(this); off.setText("Nonaktifkan Proksi & Mulai Ulang");
            off.setTextColor(text()); off.setBackground(round(card(),14,border()));
            off.setOnClickListener(v->{ prefs.edit().putBoolean("proxy_on",false).apply(); restartApp(); });
            addTop(sheet,off);
        }
        addTop(sheet, row(R.drawable.ic_globe,"Cek IP Saya","Buka halaman pemeriksa IP",v->{closeOverlay(); navigate("https://api.ipify.org");}));
    }
    int parsePort(EditText e){ try{ int p=Integer.parseInt(e.getText().toString().trim()); return (p>0&&p<65536)?p:0; }catch(Exception ex){ return 0; } }

    // ---------- Tema & Pengaturan ----------
    void showTheme(){
        LinearLayout sheet=sheetBase("Tema");
        String[][] opts={{"dark","Gelap","Hitam seperti referensi"},{"light","Terang","Putih, layout sama"},{"system","Ikuti Sistem","Mengikuti tema perangkat"}};
        for (String[] o: opts){
            boolean sel=o[0].equals(themeMode());
            addTop(sheet, row(sel?R.drawable.ic_check:R.drawable.ic_theme, o[1], o[2], v->{
                prefs.edit().putString("theme_mode",o[0]).apply();
                dark=resolveDark(); closeOverlay(); buildUi(); showCurrent();
                toast("Tema " + o[1] + " aktif");
            }));
        }
    }
    void showSettings(){
        LinearLayout sheet=sheetBase("Pengaturan");
        addTop(sheet, tv("Umum",15,text(),true));
        addTop(sheet, row(R.drawable.ic_search,"Mesin Pencari",searchEngineLabel(),v->showSearchEngine()));
        addTop(sheet, row(R.drawable.ic_bookmark,"Penanda","",v->showList("Penanda","bookmarks")));
        addTop(sheet, row(R.drawable.ic_history,"Riwayat","",v->showList("Riwayat","history")));
        addTop(sheet, row(R.drawable.ic_download,"Unduhan","",v->showList("Unduhan","downloads")));
        addTop(sheet, tv("Tampilan",15,text(),true));
        addTop(sheet, row(R.drawable.ic_theme,"Tema",themeLabel(),v->showTheme()));
        addTop(sheet, tv("Ekstensi & Fitur Pro",15,text(),true));
        addTop(sheet, row(R.drawable.ic_extension,"Ekstensi","Pasang dan kelola ekstensi Firefox",v->showExtensions()));
        addTop(sheet, toggleRow("Perbarui Ekstensi Otomatis","Berlaku setelah aplikasi dimulai ulang",
            prefs.getBoolean("ext_autoupdate",true), v->{prefs.edit().putBoolean("ext_autoupdate",v).apply(); writeGeckoConfig();}));
        addTop(sheet, row(R.drawable.ic_globe,"Proksi",prefs.getBoolean("proxy_on",false)?"Aktif":"Nonaktif",v->showProxy()));
        addTop(sheet, tv("Privasi & Keamanan",15,text(),true));
        addTop(sheet, toggleRow("Perlindungan Pelacakan Ketat","Blokir pelacak, kuki terisolasi, hapus parameter pelacakan",
            prefs.getBoolean("tracking_strict",true), v->{prefs.edit().putBoolean("tracking_strict",v).apply(); toast("Berlaku setelah aplikasi dimulai ulang");}));
        addTop(sheet, toggleRow("HTTPS Saja","Naikkan koneksi ke HTTPS bila bisa",
            prefs.getBoolean("https_only",false), v->{prefs.edit().putBoolean("https_only",v).apply(); writeGeckoConfig(); toast("Berlaku setelah aplikasi dimulai ulang");}));
        addTop(sheet, toggleRow("DNS Aman (DoH)","DNS terenkripsi lewat Cloudflare",
            prefs.getBoolean("doh",false), v->{prefs.edit().putBoolean("doh",v).apply(); writeGeckoConfig(); toast("Berlaku setelah aplikasi dimulai ulang");}));
        addTop(sheet, toggleRow("Blokir Sidik Jari","privacy.resistFingerprinting — bisa mengubah tampilan sebagian situs",
            prefs.getBoolean("antifp",false), v->{prefs.edit().putBoolean("antifp",v).apply(); writeGeckoConfig(); toast("Berlaku setelah aplikasi dimulai ulang");}));
        addTop(sheet, toggleRow("Blokir Iklan Bawaan","Ekstensi bawaan Mid, nonaktifkan bila memakai uBlock Origin",
            prefs.getBoolean("adblock_on",true), v->{
                prefs.edit().putBoolean("adblock_on",v).apply(); ensureAdblock(); toast(v?"Blokir iklan aktif":"Blokir iklan nonaktif");
            }));
        addTop(sheet, row(R.drawable.ic_trash,"Hapus Data Penjelajahan","Kuki, cache, dan data situs",v->
            new AlertDialog.Builder(this).setTitle("Hapus data penjelajahan?")
                .setMessage("Kuki, cache, dan data situs akan dihapus. Penanda dan ekstensi tetap ada.")
                .setPositiveButton("Hapus",(d,w)->{
                    runtime.getStorageController().clearData(StorageController.ClearFlags.ALL);
                    writeArr("history", new JSONArray());
                    toast("Data penjelajahan dihapus");
                }).setNegativeButton("Batal",null).show()));
        addTop(sheet, tv("Tentang",15,text(),true));
        addTop(sheet, row(R.drawable.ic_info,"Info Mid Browser Pro","Versi 1.0.4",v->showInfo()));
    }
    String themeLabel(){ String m=themeMode(); return "light".equals(m)?"Terang":"system".equals(m)?"Ikuti Sistem":"Gelap"; }
    String searchEngineLabel(){
        switch(prefs.getString("search_engine","google")){
            case "duckduckgo": return "DuckDuckGo";
            case "bing": return "Bing";
            case "brave": return "Brave";
            default: return "Google";
        }
    }
    void showSearchEngine(){
        LinearLayout sheet=sheetBase("Mesin Pencari");
        String[][] opts={{"google","Google"},{"duckduckgo","DuckDuckGo"},{"bing","Bing"},{"brave","Brave"}};
        for (String[] o:opts){
            boolean sel=o[0].equals(prefs.getString("search_engine","google"));
            addTop(sheet,row(sel?R.drawable.ic_check:R.drawable.ic_search,o[1],"",v->{
                prefs.edit().putString("search_engine",o[0]).apply(); showSettings();
            }));
        }
    }
    void showInfo(){
        LinearLayout sheet=sheetBase("Info");
        ImageView logo=new ImageView(this);
        try (InputStream in=getAssets().open(dark?"mid-browser-logo-mark.png":"mid-browser-logo-mark-light.png")){
            logo.setImageBitmap(BitmapFactory.decodeStream(in));
        } catch(Exception ignored){}
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(72),dp(72));
        lp.gravity=Gravity.CENTER_HORIZONTAL; lp.topMargin=dp(10);
        sheet.addView(logo,lp);
        TextView n=tv("Mid Browser Pro",20,text(),true); n.setGravity(Gravity.CENTER); addTop(sheet,n);
        TextView v=tv("Versi 1.0.4",14,muted(),false); v.setGravity(Gravity.CENTER); addTop(sheet,v);
        TextView d=tv("Browser Android berbasis Gecko dengan ekstensi Firefox, proksi, dan tema hitam-putih.",13,muted(),false);
        d.setGravity(Gravity.CENTER); addTop(sheet,d);
        TextView g=tv("Generated by Dimas",14,accent2(),true); g.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams gp=new LinearLayout.LayoutParams(-1,-2); gp.topMargin=dp(18);
        sheet.addView(g,gp);
    }
}
