package com.lzpu.liuke;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 柳课：柳州职业技术大学专属的本地优先课表 / 调课 / 考试 / 成绩应用。 */
public class MainActivity extends Activity {
    private static final int MP = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WC = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final String[] TAB_LABELS = {"课表", "调课", "考试", "成绩", "我的"};
    private static final String UPDATE_URL = PortalClient.YUN_SHARE_PAGE;

    private Store store;
    private final PortalClient client = new PortalClient();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout root, content, navBar;
    private FrameLayout stage;
    private AnimatorSet pageAnim;
    private final TextView[] navItems = new TextView[5];
    private final View[] navDots = new View[5];
    private final NavIcon[] navIcons = new NavIcon[5];

    private int tab = 0;
    private int week = 1;
    private int examSeg = 0;
    private boolean busy = false;
    private String syncError = "";
    private String termXnm = "", termXqm = "", termLabel = "", termSeason = "";
    private Calendar week1;
    private WebView loginWeb;
    private WebView silentWeb;
    private View silentBox;
    private boolean silentRunning = false;
    private boolean updateChecking = false;
    private String latestVersion = "", latestFileName = "";
    private Handler pollHandler;
    private Runnable pollTask;

    private interface BoolCb {
        void on(boolean v);
    }

    // ---------- 生命周期 ----------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        applyTheme();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Glass.backdrop(this));
        setContentView(root);

        refreshTerm();
        week = clampWeek(Logic.weekOf(week1, Calendar.getInstance()));

        if (store.hasCookies()) {
            showMain();
            sync(false);
        } else {
            showLogin("");
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 旋转或改变窗口尺寸：已进入主界面时按新宽度重排（横屏切到侧边导航），不丢当前页签
        if (loginWeb != null || content == null) return;
        applyTheme();
        showMain();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 回到前台且距上次同步超过 10 分钟时自动后台同步一次
        if (content != null && loginWeb == null && store.hasCookies() && !busy && !silentRunning) {
            long last = store.prefLong("last_sync", 0);
            if (last > 0 && System.currentTimeMillis() - last > 10 * 60 * 1000L) sync(false);
        }
    }

    @Override
    public void onBackPressed() {
        if (loginWeb != null && loginWeb.canGoBack()) {
            loginWeb.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        stopPoll();
        if (loginWeb != null) {
            try {
                loginWeb.stopLoading();
                loginWeb.destroy();
            } catch (Exception ignored) { }
            loginWeb = null;
        }
        super.onDestroy();
    }

    private void applyTheme() {
        Theme.apply(store.prefStr("accent", "jade"), store.prefBool("dark", false),
                store.prefStr("ui_style", "classic"));
        String fw = store.prefStr("font_weight", "normal");
        Theme.fontWeight = "bold".equals(fw) ? 2 : ("medium".equals(fw) ? 1 : 0);
        Window w = getWindow();
        w.setStatusBarColor(Theme.bg);
        w.setNavigationBarColor(Theme.isGlass() ? Theme.bg : Theme.surface);
        View dv = w.getDecorView();
        int flags = dv.getSystemUiVisibility();
        if (Theme.dark) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        else flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        dv.setSystemUiVisibility(flags);
    }

    private void refreshTerm() {
        String[] t = Logic.termFor(Calendar.getInstance());
        termXnm = t[0];
        termXqm = t[1];
        termLabel = t[2];
        termSeason = t[3];
        Calendar d = Logic.defaultWeek1(termXnm, termXqm);
        week1 = Logic.parseDate(store.prefStr("week1_" + termLabel, ""));
        if (week1 == null) week1 = d;
    }

    private int clampWeek(int w) {
        return Math.max(1, Math.min(60, w));
    }

    private int currentWeek() {
        return clampWeek(Logic.weekOf(week1, Calendar.getInstance()));
    }

    private String termTitle() {
        String base = termLabel.length() > 2 ? termLabel.substring(0, termLabel.length() - 2) : termLabel;
        return base + " " + termSeason;
    }

    // ---------- 小工具 ----------

    private int dp(float v) {
        return Theme.dp(this, v);
    }

    private TextView tv(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold || Theme.fontWeight >= 2) t.setTypeface(Typeface.DEFAULT_BOLD);
        else if (Theme.fontWeight == 1) t.getPaint().setFakeBoldText(true);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private android.graphics.drawable.Drawable roundBg(int fill, float radiusDp) {
        return Glass.surface(fill, radiusDp, this);
    }

    private android.graphics.drawable.Drawable strokeBg(int fill, int stroke, float radiusDp) {
        if (Theme.isGlass()) return Glass.surface(fill, radiusDp, this);
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    private void applyPageBg(View v) {
        if (v == null) return;
        v.setBackgroundColor(Theme.isGlass() ? Color.TRANSPARENT : Theme.bg);
    }

    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    private LinearLayout.LayoutParams margins(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    private LinearLayout.LayoutParams margins(int w, int h, int l, int t, int r, int b, float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(lp(MP, dp(h)));
        return v;
    }

    private TextView primaryButton(String label, View.OnClickListener l) {
        TextView b = tv(label, 14.5f, Theme.onAccent, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(roundBg(Theme.accent, 12));
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        b.setOnClickListener(l);
        return b;
    }

    private TextView softButton(String label, int color, View.OnClickListener l) {
        TextView b = tv(label, 13.5f, color, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(roundBg(Theme.surfaceAlt, 11));
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        b.setOnClickListener(l);
        return b;
    }

    private TextView arrowButton(String glyph, View.OnClickListener l) {
        TextView t = tv(glyph, 20, Theme.ink, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(roundBg(Theme.surfaceAlt, 18));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(36), dp(36));
        p.setMargins(dp(8), 0, 0, 0);
        t.setLayoutParams(p);
        return t;
    }

    private LinearLayout pageHead(String title, String sub) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(dp(18), dp(16), dp(18), dp(6));
        h.addView(tv(title, 22, Theme.ink, true));
        if (!TextUtils.isEmpty(sub)) h.addView(tv(sub, 11.5f, Theme.ink3, false));
        return h;
    }

    private TextView sectionTitle(String s) {
        TextView t = tv(s, 12, Theme.ink3, true);
        t.setPadding(dp(18), dp(14), dp(18), dp(6));
        return t;
    }

    private LinearLayout cardBox(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(roundBg(Theme.surface, 16));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setLayoutParams(margins(MP, WC, 18, 0, 18, 10));
        if (title != null) {
            c.addView(tv(title, 11.5f, Theme.ink3, true));
            c.addView(spacer(8));
        }
        return c;
    }

    private LinearLayout emptyCard(String title, String sub) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(Theme.surface, 16));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setLayoutParams(margins(MP, WC, 18, 6, 18, 8));
        card.addView(tv(title, 14, Theme.ink, true));
        card.addView(spacer(4));
        card.addView(tv(sub, 12.5f, Theme.ink3, false));
        return card;
    }

    private void addDetailRow(LinearLayout box, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(5), 0, dp(5));
        TextView l = tv(label, 12, Theme.ink2, false);
        row.addView(l, lp(dp(52), WC));
        TextView v = tv(value, 14, Theme.ink, Theme.fontWeight >= 1);
        row.addView(v, lp(0, WC, 1f));
        box.addView(row);
    }

    // ---------- 登录页（学校统一身份认证 WebView，不接触学号密码） ----------

    private void showLogin(String error) {
        cancelSilentRelogin();
        stopPoll();
        WebView oldWeb = loginWeb;
        loginWeb = null;
        root.removeAllViews();
        if (oldWeb != null) {
            try {
                oldWeb.stopLoading();
                oldWeb.destroy();
            } catch (Exception ignored) { }
        }
        root.setBackground(Glass.backdrop(this));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int loginSide = Math.max(20, (getResources().getConfiguration().screenWidthDp - 560) / 2);
        page.setPadding(dp(loginSide), dp(40), dp(loginSide), dp(12));

        LinearLayout brandRow = new LinearLayout(this);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView logo = tv("柳", 20, Theme.onAccent, true);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(roundBg(Theme.accent, 14));
        brandRow.addView(logo, lp(dp(44), dp(44)));

        LinearLayout bt = new LinearLayout(this);
        bt.setOrientation(LinearLayout.VERTICAL);
        bt.setPadding(dp(12), 0, 0, 0);
        bt.addView(tv("登录教务", 20, Theme.ink, true));
        bt.addView(tv("在下方学校统一身份认证页面登录。柳课不保存学号与密码，只在本机加密保存教务会话。", 11.5f, Theme.ink3, false));
        brandRow.addView(bt, lp(0, WC, 1f));
        page.addView(brandRow);

        final TextView status = tv(TextUtils.isEmpty(error) ? "正在打开学校统一身份认证…" : error, 12,
                TextUtils.isEmpty(error) ? Theme.accentInk : Theme.danger, false);
        status.setPadding(0, dp(10), 0, dp(8));
        page.addView(status);

        FrameLayout box = new FrameLayout(this);
        box.setBackground(strokeBg(Theme.surface, Theme.line, 16));
        box.setPadding(dp(1), dp(1), dp(1), dp(1));

        loginWeb = new WebView(this);
        WebSettings ws = loginWeb.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        WebView.setWebContentsDebuggingEnabled(false);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(loginWeb, true);
        loginWeb.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (url != null && url.contains("authserver.lzzy.net")) {
                    status.setText(TextUtils.isEmpty(error) ? "请在学校统一身份认证页面完成登录" : error);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url != null && url.startsWith("http://zfjw.lzzy.net") && !url.contains("/sso/jziotlogin")) {
                    ui.post(() -> tryEnterApp());
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return request == null || request.getUrl() == null
                        || !request.getUrl().toString().contains("lzzy.net");
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return url == null || !url.contains("lzzy.net");
            }
        });
        box.addView(loginWeb, new FrameLayout.LayoutParams(MP, MP));
        page.addView(box, lp(MP, 0, 1f));

        TextView manual = tv("已经登录成功？点这里继续", 12.5f, Theme.accentInk, true);
        manual.setGravity(Gravity.CENTER);
        manual.setPadding(0, dp(10), 0, dp(4));
        manual.setOnClickListener(v -> tryEnterApp());
        page.addView(manual);

        TextView tip = tv("登录时建议勾选「7 天免登录」，柳课会据此静默续期，减少重新登录。\n登录由学校统一身份认证页面完成；退出登录会清除本机会话。", 10.5f, Theme.ink3, false);
        tip.setGravity(Gravity.CENTER);
        page.addView(tip);

        root.addView(page, lp(MP, MP));
        loginWeb.loadUrl("http://zfjw.lzzy.net/sso/jziotlogin");
        startPoll();
    }

    private boolean harvestCookies() {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.flush();
            String c = cm.getCookie("http://zfjw.lzzy.net/");
            if (c == null) c = cm.getCookie("http://zfjw.lzzy.net");
            if (c == null || !c.contains("JSESSIONID")) return false;
            store.saveCookies(c);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void tryEnterApp() {
        if (loginWeb == null) return;
        String url = loginWeb.getUrl();
        if (url == null || !url.startsWith("http://zfjw.lzzy.net") || url.contains("/sso/jziotlogin")) {
            Toast.makeText(this, "还没有检测到登录成功，请先在上方完成学校统一身份认证", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!harvestCookies()) {
            Toast.makeText(this, "还没有拿到教务会话，请稍等片刻再试", Toast.LENGTH_SHORT).show();
            return;
        }
        stopPoll();
        tab = 0;
        showMain();
        sync(true);
    }

    private void startPoll() {
        stopPoll();
        pollHandler = new Handler(Looper.getMainLooper());
        pollTask = new Runnable() {
            @Override
            public void run() {
                if (loginWeb == null || pollHandler == null) return;
                String url = loginWeb.getUrl();
                if (url != null && url.startsWith("http://zfjw.lzzy.net") && !url.contains("/sso/jziotlogin")
                        && harvestCookies()) {
                    stopPoll();
                    tab = 0;
                    showMain();
                    sync(true);
                    return;
                }
                pollHandler.postDelayed(this, 900);
            }
        };
        pollHandler.postDelayed(pollTask, 1200);
    }

    private void stopPoll() {
        if (pollHandler != null && pollTask != null) pollHandler.removeCallbacks(pollTask);
        pollHandler = null;
        pollTask = null;
    }

    // ---------- 静默续期：复用登录 WebView 里 CAS 的长期票据，教务会话过期时无感换新 ----------

    private void cancelSilentRelogin() {
        WebView w = silentWeb;
        View box = silentBox;
        silentWeb = null;
        silentBox = null;
        silentRunning = false;
        if (box != null) {
            try { root.removeView(box); } catch (Exception ignored) { }
        }
        if (w != null) {
            try {
                w.stopLoading();
                w.destroy();
            } catch (Exception ignored) { }
        }
    }

    private void silentRelogin(final Runnable onOk, final Runnable onFail) {
        if (silentRunning) return;
        if (loginWeb != null || content == null) {
            onFail.run();
            return;
        }
        silentRunning = true;
        final WebView w = new WebView(this);
        silentWeb = w;
        WebSettings ws = w.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);

        FrameLayout holder = new FrameLayout(this);
        holder.addView(w, new FrameLayout.LayoutParams(dp(1), dp(1)));
        silentBox = holder;
        root.addView(holder, new LinearLayout.LayoutParams(dp(1), dp(1)));

        final boolean[] finished = {false};
        final Handler h = new Handler(Looper.getMainLooper());
        final Runnable ok = () -> {
            if (finished[0]) return;
            finished[0] = true;
            h.removeCallbacksAndMessages(null);
            cancelSilentRelogin();
            onOk.run();
        };
        final Runnable fail = () -> {
            if (finished[0]) return;
            finished[0] = true;
            h.removeCallbacksAndMessages(null);
            cancelSilentRelogin();
            onFail.run();
        };
        h.postDelayed(fail, 18000);

        w.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (url == null || finished[0]) return;
                if (url.startsWith("http://zfjw.lzzy.net") && !url.contains("/sso/jziotlogin")) {
                    if (harvestCookies()) ok.run();
                } else if (url.contains("authserver.lzzy.net")) {
                    // CAS 仍带着 7 天票据时会自动 302 回教务；若落到登录表单，说明票据已失效
                    h.postDelayed(() -> {
                        if (finished[0]) return;
                        try {
                            view.evaluateJavascript(
                                    "(function(){return document.getElementById('casLoginForm')?'form':'';})()",
                                    new ValueCallback<String>() {
                                        @Override
                                        public void onReceiveValue(String value) {
                                            if (value != null && value.contains("form")) fail.run();
                                        }
                                    });
                        } catch (Exception ignored) { }
                    }, 800);
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request == null ? null : request.getUrl();
                return u == null || !u.toString().contains("lzzy.net");
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return url == null || !url.contains("lzzy.net");
            }
        });
        w.loadUrl("http://zfjw.lzzy.net/sso/jziotlogin");
    }

    // ---------- 主框架 ----------

    private boolean isWide() {
        return getResources().getConfiguration().screenWidthDp >= 720;
    }

    private void showMain() {
        WebView oldWeb = loginWeb;
        loginWeb = null;
        if (oldWeb != null) {
            try {
                oldWeb.stopLoading();
                oldWeb.destroy();
            } catch (Exception ignored) { }
        }
        root.removeAllViews();
        stage = null;
        pageAnim = null;
        root.setBackground(Glass.backdrop(this));
        if (isWide()) {
            // 平板横屏 / 宽屏：侧边导航 + 居中内容列
            root.setOrientation(LinearLayout.HORIZONTAL);
            navBar = buildNav(true);
            root.addView(navBar, new LinearLayout.LayoutParams(dp(84), MP));
            content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            int screenDp = getResources().getConfiguration().screenWidthDp;
            int side = Math.max(0, (screenDp - 84 - 860) / 2);
            if (side > 0) content.setPadding(dp(side), 0, dp(side), 0);
            root.addView(content, new LinearLayout.LayoutParams(0, MP, 1f));
        } else {
            root.setOrientation(LinearLayout.VERTICAL);
            content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            root.addView(content, new LinearLayout.LayoutParams(MP, 0, 1f));
            navBar = buildNav(false);
            root.addView(navBar);
        }
        if (tab < 0 || tab > 4) tab = 0;
        renderTab();
        updateNav();
        if (silentBox != null) {
            // 静默续期进行中遇到旋转/重排：把不可见的续期 WebView 重新挂回根布局
            try {
                root.addView(silentBox, new LinearLayout.LayoutParams(dp(1), dp(1)));
            } catch (Exception ignored) { }
        }
    }

    private LinearLayout buildNav(boolean rail) {
        if (rail) return buildRailNav();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Glass.nav(false, this));

        View line = new View(this);
        line.setBackgroundColor(Theme.line);
        line.setVisibility(Theme.isGlass() ? View.GONE : View.VISIBLE);
        box.addView(line, lp(MP, dp(1)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        // 宽屏时把五个页签收拢在中间 560dp 内，窄屏保持等分铺满
        int screenPx = getResources().getDisplayMetrics().widthPixels;
        int side = Math.max(dp(6), (screenPx - dp(560)) / 2);
        row.setPadding(side, dp(5), side, dp(8));
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            View dot = new View(this);
            dot.setBackground(roundBg(Theme.accent, 2));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(16), dp(2.5f));
            dlp.bottomMargin = dp(4);
            dlp.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(dot, dlp);
            NavIcon icon = NavIcon.make(this, i, Theme.ink3);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(22));
            ilp.bottomMargin = dp(2);
            item.addView(icon, ilp);
            TextView t = tv(TAB_LABELS[i], 11.5f, Theme.ink3, false);
            t.setGravity(Gravity.CENTER);
            // 关键：LinearLayout 竖向时默认子视图宽度 MATCH_PARENT，会导致文字贴左；这里明确 WRAP_CONTENT 才真正居中
            item.addView(t, new LinearLayout.LayoutParams(WC, WC));
            item.setOnClickListener(v -> selectTab(idx));
            row.addView(item, new LinearLayout.LayoutParams(0, dp(58), 1f));
            navItems[i] = t;
            navDots[i] = dot;
            navIcons[i] = icon;
        }
        box.addView(row);
        return box;
    }

    private LinearLayout buildRailNav() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER_HORIZONTAL);
        rail.setPadding(0, dp(18), 0, dp(12));
        rail.setBackground(Glass.nav(true, this));

        TextView logo = tv("柳", 16, Theme.onAccent, true);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(roundBg(Theme.accent, 12));
        rail.addView(logo, new LinearLayout.LayoutParams(dp(36), dp(36)));
        rail.addView(spacer(18));

        for (int i = 0; i < 5; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            View dot = new View(this);
            dot.setBackground(roundBg(Theme.accent, 2));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(16), dp(2.5f));
            dlp.bottomMargin = dp(5);
            dlp.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(dot, dlp);
            NavIcon icon = NavIcon.make(this, i, Theme.ink3);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(24), dp(24));
            ilp.bottomMargin = dp(3);
            item.addView(icon, ilp);
            TextView t = tv(TAB_LABELS[i], 11.5f, Theme.ink3, false);
            t.setGravity(Gravity.CENTER);
            item.addView(t, new LinearLayout.LayoutParams(WC, WC));
            item.setOnClickListener(v -> selectTab(idx));
            rail.addView(item, new LinearLayout.LayoutParams(MP, dp(74)));
            navItems[i] = t;
            navDots[i] = dot;
            navIcons[i] = icon;
        }
        wrap.addView(rail, new LinearLayout.LayoutParams(dp(84), MP));

        View div = new View(this);
        div.setBackgroundColor(Theme.line);
        div.setVisibility(Theme.isGlass() ? View.GONE : View.VISIBLE);
        wrap.addView(div, new LinearLayout.LayoutParams(dp(1), MP));
        return wrap;
    }

    private void updateNav() {
        for (int i = 0; i < 5; i++) {
            if (navItems[i] != null) {
                boolean active = i == tab;
                navItems[i].setTextColor(active ? Theme.accentInk : Theme.ink3);
                navItems[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                navItems[i].setPadding(dp(8), dp(2), dp(8), dp(2));
                navItems[i].setBackground(Theme.isGlass() && active ? roundBg(Theme.accentSoft, 10) : null);
            }
            if (navDots[i] != null) navDots[i].setVisibility(i == tab ? View.VISIBLE : View.INVISIBLE);
            if (navIcons[i] != null) navIcons[i].setIconColor(i == tab ? Theme.accentInk : Theme.ink3);
        }
    }

    private FrameLayout ensureStage() {
        if (content == null) return null;
        if (stage == null || stage.getParent() != content) {
            if (pageAnim != null) {
                pageAnim.cancel();
                pageAnim = null;
            }
            content.removeAllViews();
            stage = new FrameLayout(this);
            content.addView(stage, lp(MP, MP));
        }
        return stage;
    }

    /** 切换页签：旧页滑出淡出、新页滑入淡入并轻微缩放，方向跟随页签顺序。 */
    private void selectTab(int idx) {
        if (idx < 0 || idx > 4) return;
        int prev = tab;
        tab = idx;
        updateNav();
        FrameLayout st = ensureStage();
        if (st == null) return;
        if (pageAnim != null) {
            pageAnim.cancel();
            pageAnim = null;
        }
        View outgoing = st.getChildCount() > 0 ? st.getChildAt(st.getChildCount() - 1) : null;
        st.removeAllViews();
        View incoming = buildTabView();
        if (incoming == null) return;
        if (outgoing == null || prev == idx || !store.prefBool("page_anim", true)) {
            st.addView(incoming, new FrameLayout.LayoutParams(MP, MP));
            return;
        }

        // 旧页在底层淡出，新页在顶层滑入；同时屏蔽旧页触摸，避免过渡期间误点课程
        outgoing.setOnTouchListener((v, e) -> true);
        st.addView(outgoing, new FrameLayout.LayoutParams(MP, MP));
        st.addView(incoming, new FrameLayout.LayoutParams(MP, MP));
        float dist = dp(isWide() ? 30 : 48);
        int dir = idx > prev ? 1 : -1;
        incoming.setAlpha(0f);
        incoming.setTranslationX(dir * dist);
        incoming.setScaleX(0.975f);
        incoming.setScaleY(0.975f);

        AnimatorSet set = new AnimatorSet();
        set.playTogether(
                ObjectAnimator.ofFloat(incoming, "alpha", 0f, 1f),
                ObjectAnimator.ofFloat(incoming, "translationX", dir * dist, 0f),
                ObjectAnimator.ofFloat(incoming, "scaleX", 0.975f, 1f),
                ObjectAnimator.ofFloat(incoming, "scaleY", 0.975f, 1f),
                ObjectAnimator.ofFloat(outgoing, "alpha", 1f, 0f),
                ObjectAnimator.ofFloat(outgoing, "translationX", 0f, -dir * dist * 0.55f),
                ObjectAnimator.ofFloat(outgoing, "scaleX", 1f, 0.985f)
        );
        set.setDuration(300);
        set.setInterpolator(new DecelerateInterpolator(1.5f));
        set.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                try { st.removeView(outgoing); } catch (Exception ignored) { }
                incoming.setAlpha(1f);
                incoming.setTranslationX(0f);
                incoming.setScaleX(1f);
                incoming.setScaleY(1f);
                if (pageAnim == set) pageAnim = null;
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                try { st.removeView(outgoing); } catch (Exception ignored) { }
                incoming.setAlpha(1f);
                incoming.setTranslationX(0f);
                incoming.setScaleX(1f);
                incoming.setScaleY(1f);
            }
        });
        pageAnim = set;
        set.start();
    }

    private View buildTabView() {
        switch (tab) {
            case 0:
                return buildSchedule();
            case 1:
                return buildChanges();
            case 2:
                return buildExams();
            case 3:
                return buildGrades();
            default:
                return buildMe();
        }
    }

    private void renderTab() {
        FrameLayout st = ensureStage();
        if (st == null) return;
        if (pageAnim != null) {
            pageAnim.cancel();
            pageAnim = null;
        }
        st.removeAllViews();
        View v = buildTabView();
        if (v != null) st.addView(v, new FrameLayout.LayoutParams(MP, MP));
    }

    /** 周次切换过渡：方向性滑入 + 淡入。 */
    private void animateWeek(int delta) {
        renderTab();
        View v = stage != null && stage.getChildCount() > 0 ? stage.getChildAt(0) : null;
        if (v == null) return;
        v.setAlpha(0f);
        v.setTranslationX(delta > 0 ? dp(28) : -dp(28));
        v.animate().alpha(1f).translationX(0f).setDuration(240)
                .setInterpolator(new DecelerateInterpolator(1.4f)).start();
    }

    // ---------- 课表页 ----------

    private View buildSchedule() {
        final int curWeek = currentWeek();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        applyPageBg(page);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(18), dp(14), dp(14), dp(6));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(tv("第 " + week + " 周", 22, Theme.ink, true));
        left.addView(tv(termTitle() + " · " + Logic.weekRangeText(week1, week), 11.5f, Theme.ink3, false));
        if (week != curWeek) {
            TextView back = tv("回到本周", 12, Theme.accentInk, true);
            back.setPadding(0, dp(4), 0, 0);
            back.setOnClickListener(v -> {
                week = currentWeek();
                renderTab();
            });
            left.addView(back);
        }
        head.addView(left, lp(0, WC, 1f));
        head.addView(arrowButton("‹", v -> {
            if (week > 1) {
                week--;
                animateWeek(-1);
            }
        }));
        head.addView(arrowButton("›", v -> {
            if (week < 60) {
                week++;
                animateWeek(1);
            }
        }));
        page.addView(head);

        List<PortalClient.Course> all = store.loadCourses(termLabel);
        Calendar now = Calendar.getInstance();

        if (week == curWeek) {
            Logic.NextInfo ni = Logic.nextClass(all, week1, now);
            if (ni != null) page.addView(buildNextCard(ni, now));
        }

        List<PortalClient.Course> filtered = new ArrayList<>();
        for (PortalClient.Course c : all) {
            if (c.weeks.isEmpty() || c.weeks.contains(week)) filtered.add(c);
        }
        boolean showExam = store.prefBool("show_exam", true);
        List<Logic.ExamSlot> slots = new ArrayList<>();
        if (showExam) {
            for (PortalClient.Exam e : store.loadExams(termLabel)) {
                Logic.ExamSlot s = Logic.examSlot(week1, week, e);
                if (s != null) slots.add(s);
            }
        }

        Calendar mon = Logic.mondayOf(week1, week);
        String[] dates = new String[7];
        for (int i = 0; i < 7; i++) dates[i] = Logic.fmMdSlash(Logic.addDays(mon, i));

        int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        int todayDow = Logic.dayOfWeek(now);

        ScheduleView sv = new ScheduleView(this);
        sv.setData(filtered, slots, store.prefBool("show_teacher", true), showExam,
                week == curWeek, week == curWeek ? todayDow : 0, week == curWeek ? nowMin : -1, dates);
        sv.setListener(new ScheduleView.Listener() {
            @Override
            public void onCourseTap(PortalClient.Course c) {
                showCourseDialog(c);
            }

            @Override
            public void onExamTap(Logic.ExamSlot s) {
                showExamDialog(s.exam);
            }

            @Override
            public void onWeekSwipe(int delta) {
                int nw = week + delta;
                if (nw >= 1 && nw <= 60) {
                    week = nw;
                    animateWeek(delta);
                }
            }
        });
        page.addView(sv, lp(MP, 0, 1f));
        return page;
    }

    private View buildNextCard(Logic.NextInfo ni, Calendar now) {
        boolean showT = store.prefBool("show_teacher", true);
        int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(roundBg(Theme.surface, 16));
        card.setPadding(dp(14), dp(11), dp(14), dp(11));
        card.setLayoutParams(margins(MP, WC, 18, 2, 18, 8));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        String tag, rightTxt;
        if (ni.current) {
            tag = "正在上 · 剩余 " + Math.max(0, ni.endMin - nowMin) + " 分钟";
            rightTxt = Logic.BELL[ni.course.endSec - 1][1] + " 下课";
        } else if (ni.offsetDays == 0) {
            int diff = Math.max(0, ni.startMin - nowMin);
            tag = "下一节 · " + diff + " 分钟后";
            rightTxt = Logic.BELL[ni.course.startSec - 1][0] + " 上课";
        } else if (ni.offsetDays == 1) {
            tag = "下一节 · 明天";
            rightTxt = Logic.timeRange(ni.course);
        } else {
            Calendar d = Logic.addDays(now, ni.offsetDays);
            tag = "下一节 · " + Logic.weekdayOf(d);
            rightTxt = Logic.timeRange(ni.course);
        }
        left.addView(tv(tag, 11, Theme.accentInk, true));
        String title = ni.course.name + (showT && !ni.course.room.isEmpty() ? " · " + ni.course.room : "");
        left.addView(tv(title, 14.5f, Theme.ink, true));
        String sub = Logic.secLabel(ni.course) + " " + Logic.timeRange(ni.course)
                + (showT && !ni.course.teacher.isEmpty() ? " · " + ni.course.teacher : "");
        left.addView(tv(sub, 11.5f, Theme.ink3, false));
        card.addView(left, lp(0, WC, 1f));
        card.addView(tv(rightTxt, 12, Theme.accentInk, true));
        return card;
    }

    private void showCourseDialog(PortalClient.Course c) {
        final Dialog d = makeDialog();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Glass.dialog(this));
        box.setPadding(dp(22), dp(20), dp(22), dp(18));
        box.addView(tv(c.name, 19, Theme.ink, true));
        box.addView(tv("课程详情", 11.5f, Theme.accentInk, true));
        box.addView(spacer(12));
        addDetailRow(box, "时间", Logic.dayLabel(c.day) + " " + Logic.secLabel(c) + " · " + Logic.timeRange(c));
        if (!c.room.isEmpty()) addDetailRow(box, "教室", c.room);
        if (!c.teacher.isEmpty()) addDetailRow(box, "教师", c.teacher);
        if (!c.weekRaw.isEmpty()) addDetailRow(box, "周次", c.weekRaw);
        if (!c.credit.isEmpty()) addDetailRow(box, "学分", c.credit);
        View div = new View(this);
        div.setBackgroundColor(Theme.line);
        box.addView(div, margins(MP, dp(1), 0, 10, 0, 2));
        TextView close = primaryButton("关闭", v -> d.dismiss());
        box.addView(close, margins(MP, WC, 0, 4, 0, 0));
        showDialogContent(d, box);
    }

    private void showExamDialog(PortalClient.Exam e) {
        final Dialog d = makeDialog();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Glass.dialog(this));
        box.setPadding(dp(22), dp(20), dp(22), dp(18));
        box.addView(tv(e.courseName + " · 考试", 19, Theme.ink, true));
        box.addView(tv("考试详情", 11.5f, Theme.accentInk, true));
        box.addView(spacer(12));
        if (!e.date.isEmpty()) addDetailRow(box, "日期", e.date + " " + weekdayOfDate(e.date));
        if (!e.start.isEmpty()) addDetailRow(box, "时间", e.start + "–" + e.end);
        if (!e.room.isEmpty()) addDetailRow(box, "地点", e.room);
        if (!e.seat.isEmpty()) addDetailRow(box, "座位", e.seat);
        if (!e.type.isEmpty()) addDetailRow(box, "考核", e.type);
        if (!e.name.isEmpty()) addDetailRow(box, "场次", e.name);
        View div = new View(this);
        div.setBackgroundColor(Theme.line);
        box.addView(div, margins(MP, dp(1), 0, 10, 0, 2));
        TextView close = primaryButton("关闭", v -> d.dismiss());
        box.addView(close, margins(MP, WC, 0, 4, 0, 0));
        showDialogContent(d, box);
    }

    private String weekdayOfDate(String date) {
        Calendar c = Logic.parseDate(date);
        return c == null ? "" : Logic.weekdayOf(c);
    }

    private Dialog makeDialog() {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCanceledOnTouchOutside(true);
        return d;
    }

    private void showDialogContent(Dialog d, LinearLayout box) {
        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(0.08f);
            w.setLayout(Math.min((int) (getResources().getDisplayMetrics().widthPixels * 0.88f), dp(460)), WC);
        }
        d.show();
    }

    // ---------- 调课雷达 ----------

    private View buildChanges() {
        ScrollView sv = new ScrollView(this);
        applyPageBg(sv);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, 0, 0, dp(18));
        page.addView(pageHead("调课雷达", "每次同步自动对比课表，记录新增、取消与调整"));

        List<String[]> changes = store.loadChanges();
        if (changes.isEmpty()) {
            page.addView(emptyCard("还没有调课记录", "首次同步会建立基准课表；之后如有新增、取消、教室或节次调整，会自动记录在这里。"));
        } else {
            for (String[] ch : changes) page.addView(changeCard(ch[0], ch[1], ch[2]));
        }

        page.addView(sectionTitle("相关教务通知"));
        List<PortalClient.Notice> notices = store.loadNotices(true);
        if (notices.isEmpty()) {
            page.addView(emptyCard("暂无调课相关通知", "教务首页出现调课、停课、补考等通知时会汇总在这里。"));
        } else {
            for (PortalClient.Notice n : notices) page.addView(noticeCard(n));
        }
        sv.addView(page);
        return sv;
    }

    private View changeCard(String kind, String title, String detail) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(Theme.surface, 16));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setLayoutParams(margins(MP, WC, 18, 0, 18, 8));

        String badge;
        int color;
        if ("added".equals(kind)) {
            badge = "新增";
            color = Theme.ok;
        } else if ("removed".equals(kind)) {
            badge = "取消";
            color = Theme.danger;
        } else if ("modified".equals(kind)) {
            badge = "调整";
            color = Theme.accentInk;
        } else {
            badge = "通知";
            color = Theme.ink2;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView b = tv(badge, 10.5f, color, true);
        b.setBackground(roundBg(Theme.surfaceAlt, 6));
        b.setPadding(dp(7), dp(2), dp(7), dp(2));
        row.addView(b);
        TextView t = tv(title, 14, Theme.ink, true);
        t.setPadding(dp(8), 0, 0, 0);
        row.addView(t, lp(0, WC, 1f));
        card.addView(row);
        if (!TextUtils.isEmpty(detail)) {
            TextView dv = tv(detail, 12.5f, Theme.ink2, false);
            dv.setPadding(0, dp(5), 0, 0);
            card.addView(dv);
        }
        return card;
    }

    private View noticeCard(final PortalClient.Notice n) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(Theme.surface, 16));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setLayoutParams(margins(MP, WC, 18, 0, 18, 8));
        card.addView(tv(n.title, 13.5f, Theme.ink, false));
        TextView sub = tv("教务通知 · 点击查看原文", 10.5f, Theme.ink3, false);
        sub.setPadding(0, dp(4), 0, 0);
        card.addView(sub);
        card.setOnClickListener(v -> openUrl(n.url));
        return card;
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "无法打开链接", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- 考试页 ----------

    private View buildExams() {
        ScrollView sv = new ScrollView(this);
        applyPageBg(sv);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, 0, 0, dp(18));
        page.addView(pageHead("考试", termTitle()));

        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setBackground(roundBg(Theme.surfaceAlt, 13));
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        String[] labels = {"未考", "已考"};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            TextView t = tv(labels[i], 13, i == examSeg ? Theme.accentInk : Theme.ink3, i == examSeg);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(8), 0, dp(8));
            if (i == examSeg) t.setBackground(roundBg(Theme.surface, 10));
            t.setOnClickListener(v -> {
                examSeg = idx;
                renderTab();
            });
            seg.addView(t, lp(0, WC, 1f));
        }
        page.addView(seg, margins(MP, WC, 18, 6, 18, 8));

        List<PortalClient.Exam> all = store.loadExams(termLabel);
        List<PortalClient.Exam> up = new ArrayList<>();
        List<PortalClient.Exam> past = new ArrayList<>();
        Calendar today = Calendar.getInstance();
        for (PortalClient.Exam e : all) {
            if (Logic.examPast(e, today)) past.add(e);
            else up.add(e);
        }
        Logic.sortExams(up, true);
        Logic.sortExams(past, false);

        if (examSeg == 0) {
            if (up.isEmpty()) {
                page.addView(emptyCard("暂无未考安排", "考试发布后会随同步自动出现。也可以到「我的」手动同步一次。"));
            } else {
                page.addView(examHero(up.get(0), today));
                for (int i = 1; i < up.size(); i++) page.addView(examRow(up.get(i), false));
            }
        } else {
            if (past.isEmpty()) {
                page.addView(emptyCard("暂无已考记录", "考完的考试会按日期倒序排列在这里。"));
            } else {
                for (PortalClient.Exam e : past) page.addView(examRow(e, true));
            }
        }
        sv.addView(page);
        return sv;
    }

    private LinearLayout examHero(PortalClient.Exam e, Calendar today) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(Theme.surface, 18));
        card.setPadding(dp(16), dp(16), dp(16), dp(14));
        card.setLayoutParams(margins(MP, WC, 18, 4, 18, 8));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout dl = new LinearLayout(this);
        dl.setOrientation(LinearLayout.VERTICAL);
        Calendar ed = Logic.parseDate(e.date);
        String md = ed == null ? "--" : String.format(Locale.ROOT, "%02d/%02d",
                ed.get(Calendar.MONTH) + 1, ed.get(Calendar.DAY_OF_MONTH));
        dl.addView(tv(md, 30, Theme.accentInk, true));
        dl.addView(tv(ed == null ? "时间待定" : Logic.weekdayOf(ed), 11.5f, Theme.ink3, false));
        top.addView(dl);

        LinearLayout rl = new LinearLayout(this);
        rl.setOrientation(LinearLayout.VERTICAL);
        rl.setPadding(dp(14), 0, 0, 0);
        int days = Logic.daysUntil(today, e);
        String cd;
        if (days == Integer.MIN_VALUE) cd = "时间待定";
        else if (days < 0) cd = "已结束";
        else if (days == 0) cd = "今天考试";
        else if (days == 1) cd = "明天考试";
        else cd = "还有 " + days + " 天";
        TextView chip = tv(cd, 11, Theme.accentInk, true);
        chip.setBackground(roundBg(Theme.accentSoft, 8));
        chip.setPadding(dp(8), dp(3), dp(8), dp(3));
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(WC, WC);
        chipLp.bottomMargin = dp(4);
        rl.addView(chip, chipLp);
        rl.addView(tv(e.courseName, 17, Theme.ink, true));
        String line = (e.start.isEmpty() ? "" : e.start + "–" + e.end) + (e.room.isEmpty() ? "" : " · " + e.room);
        if (!line.isEmpty()) rl.addView(tv(line, 12.5f, Theme.ink2, false));
        top.addView(rl, lp(0, WC, 1f));
        card.addView(top);

        String extra = joinNonEmpty(" · ", e.name, e.type, e.seat.isEmpty() ? "" : "座位 " + e.seat);
        if (!extra.isEmpty()) {
            TextView ev = tv(extra, 11, Theme.ink3, false);
            ev.setPadding(0, dp(10), 0, 0);
            card.addView(ev);
        }
        return card;
    }

    private LinearLayout examRow(PortalClient.Exam e, boolean past) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(roundBg(Theme.surface, 14));
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        card.setLayoutParams(margins(MP, WC, 18, 0, 18, 8));

        LinearLayout dl = new LinearLayout(this);
        dl.setOrientation(LinearLayout.VERTICAL);
        Calendar ed = Logic.parseDate(e.date);
        String md = ed == null ? "--" : String.format(Locale.ROOT, "%02d/%02d",
                ed.get(Calendar.MONTH) + 1, ed.get(Calendar.DAY_OF_MONTH));
        dl.addView(tv(md, 14, past ? Theme.ink3 : Theme.accentInk, true));
        dl.addView(tv(ed == null ? "待定" : Logic.weekdayOf(ed), 10.5f, Theme.ink3, false));
        card.addView(dl, lp(dp(54), WC));

        LinearLayout rl = new LinearLayout(this);
        rl.setOrientation(LinearLayout.VERTICAL);
        rl.addView(tv(e.courseName, 14.5f, Theme.ink, true));
        String line = (e.start.isEmpty() ? "" : e.start + "–" + e.end) + (e.room.isEmpty() ? "" : " · " + e.room);
        if (!line.isEmpty()) rl.addView(tv(line, 12, Theme.ink2, false));
        String extra = joinNonEmpty(" · ", e.type, e.seat.isEmpty() ? "" : "座位 " + e.seat, e.name);
        if (!extra.isEmpty()) rl.addView(tv(extra, 10.5f, Theme.ink3, false));
        card.addView(rl, lp(0, WC, 1f));
        return card;
    }

    // ---------- 成绩页 ----------

    private View buildGrades() {
        ScrollView sv = new ScrollView(this);
        applyPageBg(sv);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, 0, 0, dp(18));
        page.addView(pageHead("成绩", termTitle()));

        List<PortalClient.Score> scores = store.loadScores();
        Logic.GradeStats g = Logic.gradeStats(scores);
        page.addView(gradesSummary(g));
        if (scores.isEmpty()) {
            page.addView(emptyCard("暂无成绩数据", "成绩发布后点「同步」即可查看加权平均分、平均绩点与分数分布。第一学期成绩通常在期末后公布。"));
        } else {
            for (PortalClient.Score s : scores) page.addView(scoreRow(s));
        }
        sv.addView(page);
        return sv;
    }

    private View gradesSummary(Logic.GradeStats g) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(Theme.surface, 18));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setLayoutParams(margins(MP, WC, 18, 4, 18, 8));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(tv(g.hasAvg ? String.format(Locale.ROOT, "%.2f", g.weightedAvg) : "--", 36, Theme.accentInk, true));
        left.addView(tv("加权平均分", 11, Theme.ink3, false));
        top.addView(left, lp(0, WC, 1f));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.HORIZONTAL);
        right.addView(miniStat("平均绩点", g.hasGpa ? String.format(Locale.ROOT, "%.2f", g.avgGpa) : "--"));
        right.addView(miniStat("已通过学分", fmtCredit(g.passedCredits) + " / " + fmtCredit(g.totalCredits)));
        top.addView(right);
        card.addView(top);

        View divider = new View(this);
        divider.setBackgroundColor(Theme.line);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(MP, dp(1));
        dlp.topMargin = dp(12);
        dlp.bottomMargin = dp(10);
        card.addView(divider, dlp);

        card.addView(tv("已通过 " + g.passedCount + " 门 · 未通过 " + g.failedCount + " 门 · 百分制 " + g.numericCount + " 门",
                12, Theme.ink2, false));

        if (g.numericCount > 0) {
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            int[] colors = {Theme.accent, blend(Theme.accent, Theme.surface, 0.18f), blend(Theme.accent, Theme.surface, 0.36f),
                    blend(Theme.accent, Theme.surface, 0.54f), Theme.danger};
            for (int i = 0; i < 5; i++) {
                if (g.dist[i] == 0) continue;
                View seg = new View(this);
                seg.setBackground(roundBg(colors[i], 4));
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(10), g.dist[i]);
                slp.rightMargin = dp(2);
                bar.addView(seg, slp);
            }
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MP, WC);
            blp.topMargin = dp(10);
            card.addView(bar, blp);

            LinearLayout labels = new LinearLayout(this);
            labels.setOrientation(LinearLayout.HORIZONTAL);
            String[] ranges = {"90+", "80-89", "70-79", "60-69", "<60"};
            for (int i = 0; i < 5; i++) {
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER);
                col.addView(tv(String.valueOf(g.dist[i]), 12, i == 4 && g.dist[4] > 0 ? Theme.danger : Theme.ink, true));
                col.addView(tv(ranges[i], 9.5f, Theme.ink3, false));
                labels.addView(col, lp(0, WC, 1f));
            }
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(MP, WC);
            llp.topMargin = dp(6);
            card.addView(labels, llp);
        } else {
            TextView none = tv("暂无百分制成绩，暂不生成分布", 11.5f, Theme.ink3, false);
            none.setPadding(0, dp(8), 0, 0);
            card.addView(none);
        }
        return card;
    }

    private LinearLayout miniStat(String label, String value) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.END);
        l.setPadding(dp(10), 0, 0, 0);
        l.addView(tv(value, 13.5f, Theme.ink, true));
        l.addView(tv(label, 10.5f, Theme.ink3, false));
        return l;
    }

    private static String fmtCredit(double v) {
        if (Math.abs(v - Math.rint(v)) < 0.001) return String.valueOf((long) Math.rint(v));
        return String.format(Locale.ROOT, "%.1f", v);
    }

    private static int blend(int c1, int c2, float f) {
        int r = (int) (Color.red(c1) * (1 - f) + Color.red(c2) * f);
        int g = (int) (Color.green(c1) * (1 - f) + Color.green(c2) * f);
        int b = (int) (Color.blue(c1) * (1 - f) + Color.blue(c2) * f);
        return Color.rgb(r, g, b);
    }

    private View scoreRow(PortalClient.Score s) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(roundBg(Theme.surface, 14));
        card.setPadding(dp(14), dp(11), dp(14), dp(11));
        card.setLayoutParams(margins(MP, WC, 18, 0, 18, 8));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(tv(s.courseName, 14.5f, Theme.ink, true));
        String credit = s.credit.isEmpty() ? "" : "学分 " + s.credit;
        String gpa = s.gpa.isEmpty() ? "" : "绩点 " + s.gpa;
        String sub = joinNonEmpty(" · ", credit, gpa, s.examType, Logic.termName(s.term));
        if (!sub.isEmpty()) left.addView(tv(sub, 11.5f, Theme.ink3, false));
        card.addView(left, lp(0, WC, 1f));

        double v = Logic.numericScore(s.score);
        boolean fail = !Double.isNaN(v) && v < 60;
        TextView score = tv(s.score.isEmpty() ? "--" : s.score, Double.isNaN(v) ? 17 : 20,
                fail ? Theme.danger : (Double.isNaN(v) ? Theme.accentInk : Theme.ink), true);
        card.addView(score);
        return card;
    }

    // ---------- 我的 / 设置页 ----------

    private View buildMe() {
        ScrollView sv = new ScrollView(this);
        applyPageBg(sv);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, 0, 0, dp(26));
        page.addView(pageHead("我的", "柳职大专属 · 本地优先"));

        // 账号卡片
        LinearLayout acc = cardBox(null);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        String nm = displayName();
        TextView avatar = tv(nm.isEmpty() ? "柳" : nm.substring(0, 1), 18, Theme.accentInk, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(roundBg(Theme.accentSoft, 22));
        row.addView(avatar, lp(dp(44), dp(44)));
        LinearLayout who = new LinearLayout(this);
        who.setOrientation(LinearLayout.VERTICAL);
        who.setPadding(dp(12), 0, 0, 0);
        who.addView(tv(nm.isEmpty() ? "已登录" : nm, 17, Theme.ink, true));
        String uid = client.isLoggedIn() ? client.getUsername() : store.getUsername();
        who.addView(tv(uid.isEmpty() ? "未登录" : uid, 12, Theme.ink3, false));
        row.addView(who, lp(0, WC, 1f));
        acc.addView(row);

        String status = busy ? "正在同步…" : (!syncError.isEmpty() ? "上次同步失败：" + syncError : "最近同步：" + lastSyncText());
        TextView st = tv(status, 12, syncError.isEmpty() ? Theme.ink2 : Theme.danger, false);
        st.setPadding(0, dp(10), 0, 0);
        acc.addView(st);
        TextView note = tv("数据只保存在本机，同步时直连学校教务系统，不经过任何第三方服务器。", 11, Theme.ink3, false);
        note.setPadding(0, dp(3), 0, dp(12));
        acc.addView(note);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView syncBtn = primaryButton("立即同步", v -> sync(true));
        btns.addView(syncBtn, margins(0, WC, 0, 0, 5, 0, 1f));
        TextView logout = softButton("退出登录", Theme.danger, v ->
                confirm("退出登录", "将清除本机保存的教务会话，下次需要重新在学校统一身份认证页面登录。教务系统里的数据不受影响。", "退出", () -> {
                    store.clearCredentials();
                    store.clearCookies();
                    store.setPrefStr("name", "");
                    client.resetSession();
                    try {
                        CookieManager cm = CookieManager.getInstance();
                        cm.removeAllCookies(null);
                        cm.flush();
                    } catch (Exception ignored) { }
                    syncError = "";
                    tab = 0;
                    week = currentWeek();
                    showLogin("");
                }));
        btns.addView(logout, margins(0, WC, 5, 0, 0, 0, 1f));
        acc.addView(btns);
        page.addView(acc);

        // 学期与周次
        LinearLayout termCard = cardBox("学期与周次");
        addDetailRow(termCard, "当前学期", termLabel + " " + termSeason + " · 第 " + currentWeek() + " 周");
        addDetailRow(termCard, "第 1 周周一", Logic.fmtDate(week1));
        LinearLayout wb = new LinearLayout(this);
        wb.setOrientation(LinearLayout.HORIZONTAL);
        TextView minus = softButton("第 1 周提前一周", Theme.ink2, v -> shiftWeek1(-7));
        TextView plus = softButton("第 1 周推后一周", Theme.ink2, v -> shiftWeek1(7));
        wb.addView(minus, margins(0, WC, 0, 8, 5, 0, 1f));
        wb.addView(plus, margins(0, WC, 5, 8, 0, 0, 1f));
        termCard.addView(wb);
        TextView th = tv("用于计算当前周与课表日期；学校校历调整时可在此修正。", 11, Theme.ink3, false);
        termCard.addView(th);
        page.addView(termCard);

        // 外观
        LinearLayout look = cardBox("外观");
        look.addView(tv("界面风格", 13, Theme.ink, false));
        LinearLayout styles = new LinearLayout(this);
        styles.setOrientation(LinearLayout.HORIZONTAL);
        String[][] uiStyles = {{"classic", "经典"}, {"glass", "液态玻璃"}, {"line", "线稿课表"}};
        for (String[] sty : uiStyles) {
            final String id = sty[0];
            boolean sel = id.equals(Theme.uiStyle);
            TextView chip = tv(sty[1], 12.5f, sel ? Theme.onAccent : Theme.ink2, sel);
            chip.setGravity(Gravity.CENTER);
            chip.setBackground(roundBg(sel ? Theme.accent : Theme.surfaceAlt, 11));
            chip.setPadding(0, dp(9), 0, dp(9));
            chip.setOnClickListener(v -> {
                store.setPrefStr("ui_style", id);
                applyTheme();
                showMain();
            });
            styles.addView(chip, margins(0, WC, 4, 8, 4, 0, 1f));
        }
        look.addView(styles);
        look.addView(tv("初次安装默认经典网格；液态玻璃：半透明折射卡片与高光描边、午间/晚间分隔带；线稿课表：清爽白底横线。", 10.5f, Theme.ink3, false));
        look.addView(spacer(6));
        look.addView(tv("字体粗细", 13, Theme.ink, false));
        LinearLayout weights = new LinearLayout(this);
        weights.setOrientation(LinearLayout.HORIZONTAL);
        String[][] fontWeights = {{"normal", "标准"}, {"medium", "适中"}, {"bold", "加粗"}};
        String curW = store.prefStr("font_weight", "normal");
        for (String[] fw : fontWeights) {
            final String id = fw[0];
            boolean sel = id.equals(curW);
            TextView chip = tv(fw[1], 12.5f, sel ? Theme.onAccent : Theme.ink2, sel);
            chip.setGravity(Gravity.CENTER);
            chip.setBackground(roundBg(sel ? Theme.accent : Theme.surfaceAlt, 11));
            chip.setPadding(0, dp(9), 0, dp(9));
            chip.setOnClickListener(v -> {
                store.setPrefStr("font_weight", id);
                applyTheme();
                showMain();
            });
            weights.addView(chip, margins(0, WC, 4, 8, 4, 0, 1f));
        }
        look.addView(weights);
        look.addView(spacer(4));
        look.addView(tv("主题色", 13, Theme.ink, false));
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[][] accents = {{"jade", "柳青"}, {"plum", "紫荆"}, {"indigo", "靛蓝"}};
        for (String[] a : accents) {
            final String id = a[0];
            boolean sel = id.equals(Theme.accentId);
            TextView chip = tv(a[1], 13, sel ? Theme.onAccent : Theme.ink2, sel);
            chip.setGravity(Gravity.CENTER);
            chip.setBackground(roundBg(sel ? Theme.accent : Theme.surfaceAlt, 11));
            chip.setPadding(0, dp(9), 0, dp(9));
            chip.setOnClickListener(v -> {
                store.setPrefStr("accent", id);
                applyTheme();
                showMain();
            });
            chips.addView(chip, margins(0, WC, 5, 8, 5, 0, 1f));
        }
        look.addView(chips);
        look.addView(switchRow("换页过渡动画", "切换页签时平滑滑动淡入淡出", store.prefBool("page_anim", true),
                v -> store.setPrefBool("page_anim", v)));
        look.addView(switchRow("深色模式", "夜间使用更护眼", store.prefBool("dark", false), v -> {
            store.setPrefBool("dark", v);
            applyTheme();
            showMain();
        }));
        look.addView(switchRow("显示教师与教室", "关闭后课程块只显示课程名", store.prefBool("show_teacher", true),
                v -> store.setPrefBool("show_teacher", v)));
        look.addView(switchRow("课表中显示考试", "把本学期的考试按时间画进周课表", store.prefBool("show_exam", true),
                v -> store.setPrefBool("show_exam", v)));
        page.addView(look);

        // 数据与隐私
        LinearLayout data = cardBox("数据与隐私");
        int[] cnt = store.counts();
        data.addView(tv("本地缓存：" + cnt[0] + " 门课程 · " + cnt[1] + " 场考试 · " + cnt[2] + " 条成绩", 13, Theme.ink, false));
        TextView dn = tv("课表、成绩、考试与调课记录仅保存在本机 SQLite，不上传任何服务器。", 11, Theme.ink3, false);
        dn.setPadding(0, dp(4), 0, dp(10));
        data.addView(dn);
        LinearLayout db = new LinearLayout(this);
        db.setOrientation(LinearLayout.HORIZONTAL);
        TextView clearChanges = softButton("清空调课记录", Theme.ink2, v ->
                confirm("清空调课记录", "只清除本机的调课变动与通知记录，不影响课表和教务系统。", "清空", () -> {
                    store.clearChanges();
                    Calendar now = Calendar.getInstance();
                    renderTab();
                }));
        TextView clearCache = softButton("清空本地缓存", Theme.danger, v ->
                confirm("清空本地缓存", "将删除本机缓存的课表、考试、成绩与调课记录，下次同步会重新拉取。账号密码不受影响。", "清空", () -> {
                    store.clearCache();
                    renderTab();
                }));
        db.addView(clearChanges, margins(0, WC, 0, 0, 5, 0, 1f));
        db.addView(clearCache, margins(0, WC, 5, 0, 0, 0, 1f));
        data.addView(db);
        page.addView(data);

        // 更新
        LinearLayout update = cardBox("更新");
        addDetailRow(update, "当前版本", "柳课 " + versionLabel());
        final boolean hasNew = !latestVersion.isEmpty() && Logic.compareVersion(latestVersion, versionLabel()) > 0;
        if (hasNew) addDetailRow(update, "最新版本", "v" + latestVersion + " · 可更新");
        TextView upTip = tv(hasNew
                ? "云盘里已有新版本 " + latestFileName + "，点「前往检测」确认后即可前往下载。"
                : "最新版本放在 139 云盘。点「前往检测」会自动对比云盘里的安装包（liuke-版本号.apk），有新版本时引导前往下载；覆盖安装即可，本机缓存和登录状态会保留。", 11, Theme.ink3, false);
        upTip.setPadding(0, dp(2), 0, dp(10));
        update.addView(upTip);
        LinearLayout ub = new LinearLayout(this);
        ub.setOrientation(LinearLayout.HORIZONTAL);
        TextView goUpdate = primaryButton("前往检测", v -> runUpdateCheck((TextView) v));
        TextView copyLink = softButton("复制链接", Theme.ink2, v -> {
            copyToClipboard(UPDATE_URL);
            Toast.makeText(this, "更新链接已复制", Toast.LENGTH_SHORT).show();
        });
        ub.addView(goUpdate, margins(0, WC, 0, 0, 5, 0, 1f));
        ub.addView(copyLink, margins(0, WC, 5, 0, 0, 0, 1f));
        update.addView(ub);
        page.addView(update);

        TextView about = tv("柳课 " + versionLabel() + " · 为柳州职业技术大学制作\n非官方工具，课表 / 考试 / 成绩来自学校教务系统，仅供个人学习使用。", 11, Theme.ink3, false);
        about.setGravity(Gravity.CENTER);
        about.setPadding(dp(18), dp(10), dp(18), 0);
        page.addView(about);

        sv.addView(page);
        return sv;
    }

    private String versionLabel() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "1.4.0";
        }
    }

    /** 点击「前往检测」：调用云盘分享接口读取最新安装包名，自动判断是否有新版本。 */
    private void runUpdateCheck(final TextView btn) {
        if (updateChecking) return;
        updateChecking = true;
        btn.setEnabled(false);
        btn.setText("检测中…");
        new Thread(() -> {
            PortalClient.LatestVersion lv = null;
            String err = "";
            try {
                lv = client.checkLatestVersion();
            } catch (Exception e) {
                err = e.getMessage() == null ? "网络异常" : e.getMessage();
            }
            final PortalClient.LatestVersion flv = lv;
            final String ferr = err;
            ui.post(() -> {
                updateChecking = false;
                btn.setEnabled(true);
                btn.setText("前往检测");
                if (flv == null || flv.version.isEmpty()) {
                    if (!ferr.isEmpty()) {
                        // 接口不可用或断网时退回原行为：直接打开云盘页
                        Toast.makeText(this, "自动检测失败（" + ferr + "），已为你打开更新页", Toast.LENGTH_LONG).show();
                        openUpdatePage();
                    } else {
                        Toast.makeText(this, "云盘里暂未找到 liuke-版本号.apk 安装包（当前 " + versionLabel() + "）", Toast.LENGTH_LONG).show();
                    }
                    return;
                }
                latestVersion = flv.version;
                latestFileName = flv.fileName;
                if (Logic.compareVersion(flv.version, versionLabel()) > 0) {
                    if (tab == 4 && content != null) renderTab();
                    confirm("发现新版本 v" + flv.version,
                            "云盘里有新安装包 " + flv.fileName + "（当前版本 " + versionLabel() + "）。\n前往云盘下载后覆盖安装即可，本机缓存和登录状态会保留。",
                            "前往下载", this::openUpdatePage);
                } else {
                    Toast.makeText(this, "已是最新版本 v" + versionLabel(), Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
    }

    /** 同步成功后顺带静默检测一次更新；有新版本时提示一次，并在「我的 → 更新」展示。 */
    private void checkUpdateQuietly() {
        if (updateChecking || !latestVersion.isEmpty()) return;
        updateChecking = true;
        new Thread(() -> {
            PortalClient.LatestVersion lv = null;
            try {
                lv = client.checkLatestVersion();
            } catch (Exception ignored) { }
            final PortalClient.LatestVersion flv = lv;
            ui.post(() -> {
                updateChecking = false;
                if (flv == null || flv.version.isEmpty()) return;
                latestVersion = flv.version;
                latestFileName = flv.fileName;
                if (Logic.compareVersion(flv.version, versionLabel()) > 0) {
                    if (!flv.version.equals(store.prefStr("notified_version", ""))) {
                        store.setPrefStr("notified_version", flv.version);
                        Toast.makeText(this, "发现新版本 v" + flv.version + "，可到「我的 → 更新」查看", Toast.LENGTH_LONG).show();
                    }
                }
                if (tab == 4 && content != null && !busy) renderTab();
            });
        }).start();
    }

    private void openUpdatePage() {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(UPDATE_URL));
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            startActivity(i);
        } catch (Exception e) {
            copyToClipboard(UPDATE_URL);
            Toast.makeText(this, "没有可用浏览器，已复制更新链接", Toast.LENGTH_LONG).show();
        }
    }

    private void copyToClipboard(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("update_url", text));
        } catch (Exception ignored) { }
    }

    private void shiftWeek1(int days) {
        week1 = Logic.addDays(week1, days);
        store.setPrefStr("week1_" + termLabel, Logic.fmtDate(week1));
        week = currentWeek();
        renderTab();
    }

    private LinearLayout switchRow(String title, String sub, boolean checked, final BoolCb cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(tv(title, 14, Theme.ink, false));
        if (sub != null) left.addView(tv(sub, 11, Theme.ink3, false));
        row.addView(left, lp(0, WC, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(checked);
        tintSwitch(sw, checked);
        sw.setOnCheckedChangeListener((b, v) -> {
            tintSwitch((Switch) b, v);
            cb.on(v);
        });
        row.addView(sw);
        return row;
    }

    private void tintSwitch(Switch sw, boolean on) {
        try {
            sw.setThumbTintList(ColorStateList.valueOf(on ? Theme.accent : Theme.ink3));
            sw.setTrackTintList(ColorStateList.valueOf(on ? Theme.accentSoft : Theme.line));
        } catch (Exception ignored) { }
    }

    private String displayName() {
        if (!client.getName().isEmpty()) return client.getName();
        return store.prefStr("name", "");
    }

    private String lastSyncText() {
        long t = store.prefLong("last_sync", 0);
        if (t <= 0) return "尚未同步";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(t));
    }

    private static String joinNonEmpty(String sep, String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(p.trim());
        }
        return sb.toString();
    }

    private void confirm(String title, String msg, String okLabel, final Runnable onOk) {
        final Dialog d = makeDialog();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Glass.dialog(this));
        box.setPadding(dp(20), dp(18), dp(20), dp(18));
        box.addView(tv(title, 17, Theme.ink, true));
        box.addView(spacer(8));
        box.addView(tv(msg, 13, Theme.ink2, false));
        box.addView(spacer(16));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = softButton("取消", Theme.ink2, v -> d.dismiss());
        TextView ok = primaryButton(okLabel, v -> {
            d.dismiss();
            onOk.run();
        });
        row.addView(cancel, margins(0, WC, 0, 0, 5, 0, 1f));
        row.addView(ok, margins(0, WC, 5, 0, 0, 0, 1f));
        box.addView(row);
        showDialogContent(d, box);
    }

    // ---------- 同步 ----------

    private void sync(final boolean manual) {
        sync(manual, false);
    }

    private void sync(final boolean manual, final boolean reloginTried) {
        if (busy || silentRunning) return;
        busy = true;
        syncError = "";
        final String cookies = store.getCookies();
        if (tab == 4 && content != null) renderTab();

        new Thread(() -> {
            try {
                if (cookies.isEmpty()) {
                    throw new PortalClient.PortalException("登录状态已失效，请重新登录");
                }
                client.setCookies(cookies);
                List<PortalClient.Course> courses = client.fetchTimetable(termXnm, termXqm);

                List<PortalClient.Score> scores = null;
                try {
                    scores = client.fetchScores(termXnm, termXqm);
                } catch (Exception ignored) { }
                List<PortalClient.Exam> exams = null;
                try {
                    exams = client.fetchExams(termXnm, termXqm);
                } catch (Exception ignored) { }
                List<PortalClient.Notice> notices = null;
                try {
                    notices = client.fetchNotices();
                } catch (Exception ignored) { }

                if (!client.getName().isEmpty()) store.setPrefStr("name", client.getName());

                // 与上次基准课表对比，记录调课变动
                List<PortalClient.Course> oldList = Store.coursesFromJson(store.getBaseline(termLabel));
                int added = 0;
                if (!oldList.isEmpty()) {
                    List<String[]> diff = Logic.diffCourses(oldList, courses);
                    for (String[] d : diff) store.addChange(termLabel, d[0], d[1], d[2]);
                    added = diff.size();
                }
                store.setBaseline(termLabel, Store.coursesJson(courses));
                store.saveCourses(termLabel, courses);
                if (scores != null) store.saveScores(termLabel, scores);
                if (exams != null) store.saveExams(termLabel, exams);
                if (notices != null) store.saveNotices(notices);
                store.setPrefLong("last_sync", System.currentTimeMillis());

                final int diffCount = added;
                final int courseCount = courses.size();
                ui.post(() -> {
                    busy = false;
                    syncError = "";
                    TodayWidget.refresh(this);
                    renderTab();
                    if (manual || diffCount > 0) {
                        Toast.makeText(this, diffCount > 0
                                ? "同步完成，发现 " + diffCount + " 条调课变动"
                                : "同步完成，已缓存 " + courseCount + " 门课程", Toast.LENGTH_SHORT).show();
                    }
                    checkUpdateQuietly();
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? "同步失败，请检查网络" : e.getMessage();
                ui.post(() -> {
                    busy = false;
                    final boolean authIssue = msg.contains("登录状态") || msg.contains("未返回课程数据");
                    if (authIssue && !reloginTried) {
                        // 教务会话过期：先用 CAS 的 7 天票据静默续期，成功则无感重试，失败才回登录页
                        syncError = "正在恢复登录状态…";
                        if (tab == 4 && content != null) renderTab();
                        silentRelogin(() -> {
                            syncError = "";
                            sync(manual, true);
                        }, () -> {
                            syncError = msg;
                            handleSyncFail(msg);
                        });
                        return;
                    }
                    syncError = msg;
                    handleSyncFail(msg);
                });
            }
        }).start();
    }

    private void handleSyncFail(String msg) {
        if (msg.contains("登录状态") || msg.contains("未返回课程数据")) {
            store.clearCookies();
            client.resetSession();
            tab = 0;
            showLogin("登录已过期，请重新在学校统一身份认证页面登录");
        } else {
            if (tab == 4) renderTab();
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        }
    }
}
