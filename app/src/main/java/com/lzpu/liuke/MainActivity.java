package com.lzpu.liuke;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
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
import android.webkit.WebResourceError;
import android.webkit.WebResourceResponse;
import android.webkit.WebChromeClient;
import android.widget.ProgressBar;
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
    private static final String[] TAB_LABELS = {"课表", "调课", "考试", "我的"};
    private static final int TAB_EXAMS = 2, TAB_ME = 3;
    private static final String UPDATE_URL = PortalClient.YUN_SHARE_PAGE;

    private Store store;
    private final PortalClient updateClient = new PortalClient();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout root, content, navBar;
    private FrameLayout stage;
    private ValueAnimator pageAnim;
    private final TextView[] navItems = new TextView[TAB_LABELS.length];
    private final View[] navDots = new View[TAB_LABELS.length];
    private final NavIcon[] navIcons = new NavIcon[TAB_LABELS.length];

    private int tab = 0;
    private int week = 1;
    private int examSeg = 0;
    private boolean showGrades;
    private int lastWeek, lastToday;
    private String displayDate;
    private Dialog weekDialog, noticeDialog;
    private final Runnable dayCheck = this::checkDate;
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
        week = nearestWeek();
        TodayWidget.refresh(this);

        if (store.hasCookies()) {
            showMain();
            // 从旧版本更新时可能只有姓名，首次进入即补齐学号。
            if (store.studentNumber().isEmpty()) sync(false);
        } else {
            showLogin("");
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 旋转或改变窗口尺寸：已进入主界面时按新宽度重排（横屏切到侧边导航），不丢当前页签
        if (loginWeb != null || content == null) return;
        if (weekDialog != null) weekDialog.dismiss();
        applyTheme();
        showMain();
    }

    @Override
    protected void onResume() {
        super.onResume();
        checkDate();
        // 回到前台且距上次同步超过 10 分钟时自动后台同步一次
        if (content != null && loginWeb == null && store.hasCookies() && !busy && !silentRunning) {
            long last = store.prefLong("last_sync", 0);
            if (last <= 0 || System.currentTimeMillis() - last > 10 * 60 * 1000L) sync(false);
        }
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(dayCheck);
        super.onPause();
    }

    // 运行中跨过周一或从后台回来时，跟随本周；主动翻到其他周时保留浏览位置。
    private void checkDate() {
        Calendar now = Calendar.getInstance();
        String date = Logic.fmtDate(now);
        if (!date.equals(displayDate)) {
            boolean follow = lastToday == 0 || week == lastToday;
            String oldTerm = termLabel;
            refreshTerm();
            if (weekDialog != null) weekDialog.dismiss();
            week = follow || !oldTerm.equals(termLabel) ? nearestWeek() : clampWeek(week);
            if (content != null && loginWeb == null) {
                renderTab();
                if (!oldTerm.equals(termLabel) && store.hasCookies()) sync(false);
            }
            TodayWidget.refresh(this);
        }
        ui.removeCallbacks(dayCheck);
        long nextDay = Logic.addDays(Logic.startOfDay(now), 1).getTimeInMillis();
        ui.postDelayed(dayCheck, Math.max(1000L, nextDay - now.getTimeInMillis() + 250));
    }

    @Override
    public void onBackPressed() {
        if (loginWeb != null && loginWeb.canGoBack()) {
            loginWeb.goBack();
            return;
        }
        if (loginWeb == null && tab == TAB_EXAMS && examSeg == 1 && showGrades) {
            showGrades = false;
            renderTab();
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
        if (weekDialog != null) weekDialog.dismiss();
        if (noticeDialog != null) noticeDialog.dismiss();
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
        week1 = store.semesterStart(t);
        lastWeek = store.semesterLength(termLabel, week1);
        Calendar today = Calendar.getInstance();
        displayDate = Logic.fmtDate(today);
        lastToday = Logic.teachingWeek(week1, today, lastWeek);
    }

    private int clampWeek(int w) {
        return Math.max(1, Math.min(lastWeek, w));
    }

    private int nearestWeek() {
        return clampWeek(Logic.weekOf(week1, Calendar.getInstance()));
    }

    private int currentWeek() {
        return Logic.teachingWeek(week1, Calendar.getInstance(), lastWeek);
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
        bt.addView(tv("通过学校统一身份认证登录。柳课在本机加密保存学号和教务会话，不保存密码。", 11.5f, Theme.ink3, false));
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
            if (loginWeb != null) store.clearStudentProfile();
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
        if (tab < 0 || tab >= TAB_LABELS.length) tab = 0;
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
        // 宽屏时把四个页签收拢在中间 560dp 内，窄屏保持等分铺满
        int screenPx = getResources().getDisplayMetrics().widthPixels;
        int side = Math.max(dp(6), (screenPx - dp(560)) / 2);
        row.setPadding(side, dp(5), side, dp(8));
        for (int i = 0; i < TAB_LABELS.length; i++) {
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
            NavIcon icon = NavIcon.make(this, i == TAB_ME ? 4 : i, Theme.ink3);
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

        for (int i = 0; i < TAB_LABELS.length; i++) {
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
            NavIcon icon = NavIcon.make(this, i == TAB_ME ? 4 : i, Theme.ink3);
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
        for (int i = 0; i < TAB_LABELS.length; i++) {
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

    /** 页签与课表使用相同的动效，方向跟随页签顺序。 */
    private void selectTab(int idx) {
        if (idx < 0 || idx >= TAB_LABELS.length) return;
        int prev = tab;
        if (idx == 0 && prev == 0) week = nearestWeek();
        if (idx != TAB_EXAMS) showGrades = false;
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
        PageMotion motion = PageMotion.selected(store);
        if (outgoing == null || prev == idx || motion == PageMotion.NONE) {
            st.addView(incoming, new FrameLayout.LayoutParams(MP, MP));
            return;
        }

        // 旧页在底层淡出，新页在顶层滑入；同时屏蔽旧页触摸，避免过渡期间误点课程
        outgoing.setOnTouchListener((v, e) -> true);
        st.addView(outgoing, new FrameLayout.LayoutParams(MP, MP));
        st.addView(incoming, new FrameLayout.LayoutParams(MP, MP));
        int dir = idx > prev ? 1 : -1;
        motion.apply(incoming, dir, st.getWidth());
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(285);
        anim.setInterpolator(new DecelerateInterpolator(1.45f));
        anim.addUpdateListener(a -> {
            float p = (float) a.getAnimatedValue();
            motion.apply(outgoing, -dir * p, st.getWidth());
            motion.apply(incoming, dir * (1f - p), st.getWidth());
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                st.removeView(outgoing);
                motion.apply(incoming, 0f, st.getWidth());
                if (pageAnim == animation) pageAnim = null;
            }
        });
        pageAnim = anim;
        anim.start();
    }

    private View buildTabView() {
        switch (tab) {
            case 0:
                return buildSchedule();
            case 1:
                return buildChanges();
            case 2:
                return buildExams();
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

    // ---------- 课表页 ----------

    private View buildSchedule() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        applyPageBg(page);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(18), dp(14), dp(14), dp(6));
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout title = new LinearLayout(this);
        title.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = tv("", 22, Theme.ink, true);
        heading.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        title.addView(heading);
        TextView back = tv("", 11.5f, Theme.accentInk, true);
        back.setBackground(roundBg(Theme.accentSoft, 12));
        back.setPadding(dp(10), dp(4), dp(10), dp(4));
        title.addView(back, margins(WC, WC, 10, 0, 0, 0));
        left.addView(title);
        TextView dates = tv("", 11.5f, Theme.ink3, false);
        dates.setSingleLine();
        dates.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(dates, lp(MP, WC));
        head.addView(left, lp(0, WC, 1f));
        page.addView(head);

        int thisWeek = currentWeek();
        Calendar now = Calendar.getInstance();
        List<PortalClient.Course> courses = store.loadCourses(termLabel);
        boolean showExam = store.prefBool("show_exam", true);
        List<PortalClient.Exam> exams = showExam ? store.loadExams(termLabel) : new ArrayList<>();
        Logic.NextInfo next = thisWeek == 0 ? null : Logic.nextClass(courses, week1, now, lastWeek);
        View reminder = next == null ? null : buildNextCard(next, now);
        WeekPager.Pages pages = new WeekPager.Pages() {
            @Override public ScheduleView create(int number) {
                return buildGrid(number, thisWeek, courses, exams, showExam);
            }

            @Override public void selected(int number) {
                week = number;
                heading.setText("第 " + number + " 周");
                dates.setText(termTitle() + " · " + Logic.weekRangeText(week1, number));
                updateAction(store.prefBool("reminder_folded", false));
            }

            @Override public void reminderFolded(boolean folded) {
                store.setPrefBool("reminder_folded", folded);
                updateAction(folded);
            }

            private void updateAction(boolean folded) {
                boolean here = week == thisWeek;
                back.setText(here ? (next != null && next.current ? "正在上  ﹀" : "下一节  ﹀") : "回到本周");
                back.setContentDescription(here ? "展开课程提醒" : "回到本周");
                back.setVisibility(thisWeek > 0 && (!here || (folded && reminder != null)) ? View.VISIBLE : View.INVISIBLE);
            }
        };
        pages.selected(week);
        WeekPager pager = new WeekPager(this, week, thisWeek, lastWeek, reminder,
                store.prefBool("reminder_folded", false), PageMotion.selected(store), pages);
        if (reminder != null) reminder.setOnClickListener(v -> pager.toggleReminder());
        back.setOnClickListener(v -> {
            if (week == thisWeek) pager.toggleReminder();
            else pager.goTo(thisWeek);
        });
        TextView choose = tv("选周", 13, Theme.accentInk, true);
        choose.setGravity(Gravity.CENTER);
        choose.setBackground(roundBg(Theme.accentSoft, 18));
        choose.setContentDescription("选择本学期周次");
        choose.setOnClickListener(v -> showWeekPicker(pager));
        head.addView(choose, lp(dp(64), dp(38)));
        page.addView(pager, lp(MP, 0, 1f));
        return page;
    }

    private void showWeekPicker(WeekPager pager) {
        if (weekDialog != null && weekDialog.isShowing()) return;
        final Dialog d = makeDialog();
        weekDialog = d;
        d.setOnDismissListener(ignored -> weekDialog = null);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Glass.dialog(this));
        box.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout title = new LinearLayout(this);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.addView(tv("选择周次", 19, Theme.ink, true), lp(0, WC, 1f));
        TextView cancel = tv("取消", 14, Theme.accentInk, true);
        cancel.setPadding(dp(12), dp(9), dp(6), dp(9));
        cancel.setOnClickListener(v -> d.dismiss());
        title.addView(cancel);
        box.addView(title);
        int today = currentWeek();
        box.addView(tv(termTitle() + " · 共 " + lastWeek + " 周" +
                (today == 0 ? " · 非教学周" : " · 本周第 " + today + " 周"), 12, Theme.ink2, false));
        ScrollView scroll = new ScrollView(this);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        int columns = getResources().getConfiguration().screenWidthDp < 350 ? 3 : 4;
        int rows = (lastWeek + columns - 1) / columns;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(this);
            grid.addView(row);
            for (int col = 0; col < columns; col++) {
                final int number = r * columns + col + 1;
                if (number > lastWeek) {
                    row.addView(new View(this), margins(0, WC, 3, 3, 3, 3, 1f));
                    continue;
                }
                boolean selected = number == week, here = number == today;
                Calendar monday = Logic.mondayOf(week1, number);
                LinearLayout cell = new LinearLayout(this);
                cell.setGravity(Gravity.CENTER);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setBackground(roundBg(selected ? Theme.accent : here ? Theme.accentSoft : Theme.surfaceAlt, 12));
                cell.addView(tv("第" + number + "周", 13, selected ? Theme.onAccent :
                        here ? Theme.accentInk : Theme.ink, true), lp(WC, WC));
                String hint = (here ? "本周" : Logic.fmMdSlash(monday) + " 起");
                cell.addView(tv(hint, 10.5f, selected ? Theme.onAccent : here ? Theme.accentInk : Theme.ink2,
                        here), lp(WC, WC));
                cell.setSelected(selected);
                cell.setContentDescription("第" + number + "周，" + Logic.weekRangeText(week1, number)
                        + (here ? "，本周" : ""));
                cell.setOnClickListener(v -> {
                    d.dismiss();
                    if (pager.isAttachedToWindow()) pager.goTo(number);
                    else if (tab == 0 && loginWeb == null) {
                        week = clampWeek(number);
                        renderTab();
                    }
                });
                row.addView(cell, margins(0, dp(56), 3, 3, 3, 3, 1f));
            }
        }
        scroll.addView(grid);
        int maxHeight = Math.max(dp(80), dp(getResources().getConfiguration().screenHeightDp - 182));
        box.addView(scroll, margins(MP, Math.min(maxHeight, rows * dp(62)), 0, 12, 0, 0));
        showDialogContent(d, box);
        if (d.getWindow() != null) d.getWindow().setDimAmount(0.32f);
        scroll.post(() -> scroll.scrollTo(0, Math.max(0, ((week - 1) / columns) * dp(62)
                - (scroll.getHeight() - dp(62)) / 2)));
    }

    private ScheduleView buildGrid(int number, int thisWeek, List<PortalClient.Course> courses,
                                   List<PortalClient.Exam> exams, boolean showExam) {
        List<PortalClient.Course> filtered = new ArrayList<>();
        for (PortalClient.Course c : courses) {
            if (c.weeks.isEmpty() || c.weeks.contains(number)) filtered.add(c);
        }
        List<Logic.ExamSlot> slots = new ArrayList<>();
        for (PortalClient.Exam e : exams) {
            Logic.ExamSlot slot = Logic.examSlot(week1, number, e);
            if (slot != null) slots.add(slot);
        }

        Calendar mon = Logic.mondayOf(week1, number);
        String[] dates = new String[7];
        for (int i = 0; i < 7; i++) dates[i] = Logic.fmMdSlash(Logic.addDays(mon, i));
        Calendar now = Calendar.getInstance();
        int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        boolean today = number == thisWeek;
        ScheduleView grid = new ScheduleView(this);
        grid.setCompact(store.prefBool("compact_schedule", true));
        grid.setData(filtered, slots, store.prefBool("show_teacher", true), showExam, today,
                today ? Logic.dayOfWeek(now) : 0, today ? nowMin : -1, dates);
        grid.setListener(new ScheduleView.Listener() {
            @Override public void onCourseTap(PortalClient.Course c) {
                showCourseDialog(c);
            }

            @Override public void onExamTap(Logic.ExamSlot s) {
                showExamDialog(s.exam);
            }
        });
        return grid;
    }

    private View buildNextCard(Logic.NextInfo ni, Calendar now) {
        boolean showT = store.prefBool("show_teacher", true);
        int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(Theme.surface, 16));
        card.setPadding(dp(14), dp(7), dp(14), dp(11));
        card.setLayoutParams(margins(MP, WC, 18, 2, 18, 8));

        String tag;
        if (ni.current) {
            tag = "正在上 · 剩余 " + Math.max(0, ni.endMin - nowMin) + " 分钟";
            tag += " · " + Logic.BELL[ni.course.endSec - 1][1] + " 下课";
        } else if (ni.offsetDays == 0) {
            int diff = Math.max(0, ni.startMin - nowMin);
            tag = "下一节 · " + diff + " 分钟后";
            tag += " · " + Logic.BELL[ni.course.startSec - 1][0] + " 上课";
        } else if (ni.offsetDays == 1) {
            tag = "下一节 · 明天";
        } else {
            Calendar d = Logic.addDays(now, ni.offsetDays);
            tag = "下一节 · " + Logic.weekdayOf(d);
        }
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(tv(tag, 11.5f, Theme.accentInk, true), lp(0, WC, 1f));
        TextView fold = tv("收起", 11.5f, Theme.accentInk, true);
        bar.addView(fold);
        TextView arrow = tv("›", 19, Theme.accentInk, false);
        arrow.setGravity(Gravity.CENTER);
        arrow.setRotation(-90);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bar.addView(arrow, lp(dp(20), dp(26)));
        card.addView(bar);
        String room = store.prefBool("compact_schedule", true)
                ? ScheduleView.shortRoom(ni.course.room) : ni.course.room;
        String title = ni.course.name + (showT && !room.isEmpty() ? " · " + room : "");
        card.addView(tv(title, 14.5f, Theme.ink, true));
        String sub = Logic.secLabel(ni.course) + " " + Logic.timeRange(ni.course)
                + (showT && !ni.course.teacher.isEmpty() ? " · " + ni.course.teacher : "");
        card.addView(tv(sub, 11.5f, Theme.ink3, false));
        card.setContentDescription(tag + "，" + title + "，" + sub + "，收起课程提醒");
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
        TextView sub = tv("教务通知 · 在柳课内阅读", 10.5f, Theme.ink3, false);
        sub.setPadding(0, dp(4), 0, 0);
        card.addView(sub);
        card.setOnClickListener(v -> showNotice(n));
        return card;
    }

    private void showNotice(PortalClient.Notice notice) {
        if (noticeDialog != null) return;
        String url = PortalClient.noticeUrl(notice.url);
        if (url.isEmpty()) {
            Toast.makeText(this, "这条通知没有可用的校内链接", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog dialog = makeDialog();
        noticeDialog = dialog;
        LinearLayout reader = new LinearLayout(this);
        reader.setOrientation(LinearLayout.VERTICAL);
        reader.setBackgroundColor(Theme.bg);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(4), dp(6), dp(4));
        TextView close = tv("返回", 14, Theme.accentInk, true);
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(v -> dialog.dismiss());
        bar.addView(close, lp(dp(58), dp(44)));
        TextView heading = tv("教务通知", 16, Theme.ink, true);
        heading.setGravity(Gravity.CENTER);
        bar.addView(heading, lp(0, WC, 1f));
        TextView reload = tv("刷新", 14, Theme.accentInk, true);
        reload.setGravity(Gravity.CENTER);
        bar.addView(reload, lp(dp(58), dp(44)));
        reader.addView(bar);
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(ColorStateList.valueOf(Theme.accent));
        reader.addView(progress, lp(MP, dp(3)));
        TextView error = tv("", 13, Theme.ink2, false);
        error.setGravity(Gravity.CENTER);
        error.setPadding(dp(20), dp(14), dp(20), dp(14));
        error.setVisibility(View.GONE);
        reader.addView(error);
        WebView web = new WebView(this);
        reader.addView(web, lp(MP, 0, 1f));
        WebSettings settings = web.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setSupportMultipleWindows(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int percent) {
                progress.setProgress(percent);
                progress.setVisibility(percent < 100 ? View.VISIBLE : View.INVISIBLE);
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (!PortalClient.noticeUrl(request.getUrl().toString()).isEmpty()) return false;
                if (request.isForMainFrame()) Toast.makeText(MainActivity.this,
                        "仅支持在此查看校内页面", Toast.LENGTH_SHORT).show();
                return true;
            }

            @Override public void onPageStarted(WebView view, String target, Bitmap icon) {
                error.setVisibility(View.GONE);
                view.setVisibility(View.VISIBLE);
            }

            @Override public void onPageFinished(WebView view, String target) {
                // 仅调整教务通知正文排版，不改认证页或附件页面。
                Uri uri = Uri.parse(target);
                if (!"zfjw.lzzy.net".equalsIgnoreCase(uri.getHost())
                        || !"/xtgl/xwck_ckXw.html".equals(uri.getPath())) return;
                String css = "table{width:100%!important;max-width:100%!important;min-width:0!important;"
                        + "margin-left:0!important;margin-right:0!important;table-layout:fixed!important;"
                        + "border-collapse:collapse!important}table col,table td,table th{width:auto!important;"
                        + "min-width:0!important;height:auto!important}table td,table th{padding:5px 2px!important;"
                        + "vertical-align:middle!important}table td,table th,table p,table span,table div{"
                        + "white-space:normal!important;overflow-wrap:anywhere!important;text-indent:0!important;"
                        + "font-size:13px!important;line-height:1.55!important;letter-spacing:normal!important}"
                        + "table p{margin:0!important}img{max-width:100%!important;height:auto!important}"
                        + "p,a{overflow-wrap:anywhere!important}";
                view.evaluateJavascript("(function(){if(!document.head||document.getElementById('liuke-mobile'))return;"
                        + "var s=document.createElement('style');s.id='liuke-mobile';s.textContent="
                        + org.json.JSONObject.quote(css) + ";document.head.appendChild(s);})();", null);
            }

            private void failed(WebView view) {
                view.setVisibility(View.GONE);
                progress.setVisibility(View.INVISIBLE);
                error.setText(notice.title + "\n\n原文加载失败，点右上角刷新重试。");
                error.setVisibility(View.VISIBLE);
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError e) {
                if (request.isForMainFrame()) failed(view);
            }

            @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                if (request.isForMainFrame()) failed(view);
            }
        });
        web.setDownloadListener((link, agent, disposition, mime, length) ->
                Toast.makeText(this, "此附件暂不支持在线预览", Toast.LENGTH_SHORT).show());
        reload.setOnClickListener(v -> web.loadUrl(url));
        dialog.setOnDismissListener(d -> {
            noticeDialog = null;
            web.stopLoading();
            reader.removeView(web);
            web.destroy();
        });
        dialog.setContentView(reader);
        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Theme.bg));
            w.setDimAmount(0f);
            w.setLayout(MP, MP);
        }
        web.loadUrl(url);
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
                showGrades = false;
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
            LinearLayout grades = cardBox(null);
            grades.setOrientation(LinearLayout.HORIZONTAL);
            grades.setGravity(Gravity.CENTER_VERTICAL);
            grades.addView(NavIcon.make(this, 3, Theme.accentInk), lp(dp(22), dp(22)));
            grades.addView(tv("成绩", 15, Theme.ink, true), margins(0, WC, 10, 0, 0, 0, 1f));
            grades.addView(tv(showGrades ? "收起" : "查看成绩与绩点", 12, Theme.accentInk, false));
            TextView arrow = tv("›", 20, Theme.accentInk, false);
            arrow.setGravity(Gravity.CENTER);
            arrow.setRotation(showGrades ? -90 : 90);
            grades.addView(arrow, lp(dp(24), dp(26)));
            grades.setOnClickListener(v -> {
                showGrades = !showGrades;
                renderTab();
            });
            page.addView(grades);
            if (showGrades) appendGrades(page);
            page.addView(sectionTitle("已考记录"));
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

    private void appendGrades(LinearLayout page) {
        List<PortalClient.Score> scores = store.loadScores();
        Logic.GradeStats g = Logic.gradeStats(scores);
        page.addView(gradesSummary(g));
        if (scores.isEmpty()) {
            page.addView(emptyCard("暂无成绩数据", "成绩发布后点「同步」即可查看加权平均分、平均绩点与分数分布。第一学期成绩通常在期末后公布。"));
        } else {
            for (PortalClient.Score s : scores) page.addView(scoreRow(s));
        }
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

    private void addMotionOptions(LinearLayout parent) {
        PageMotion[] modes = PageMotion.values();
        TextView[] buttons = new TextView[modes.length];
        java.util.function.Consumer<PageMotion> highlight = chosen -> {
            for (int i = 0; i < modes.length; i++) {
                boolean active = modes[i] == chosen;
                TextView button = buttons[i];
                button.setSelected(active);
                button.setTextColor(active ? Theme.onAccent : Theme.ink2);
                button.setBackground(roundBg(active ? Theme.accent : Theme.surfaceAlt, 11));
            }
        };
        LinearLayout row = null;
        for (int i = 0; i < modes.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                parent.addView(row);
            }
            PageMotion mode = modes[i];
            TextView chip = tv(mode.label, 12.5f, Theme.ink2, false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(0, dp(10), 0, dp(10));
            chip.setOnClickListener(v -> {
                store.setPrefStr("page_motion", mode.name());
                highlight.accept(mode);
            });
            buttons[i] = chip;
            row.addView(chip, margins(0, WC, 4, 8, 4, 0, 1f));
        }
        highlight.accept(PageMotion.selected(store));
    }

    /** 各栏目共用一个折叠控件，内容在重绘后恢复展开状态。 */
    private void addSection(ScrollView scroll, LinearLayout page, String key, String title,
                            java.util.function.Supplier<String> detail, LinearLayout body) {
        LinearLayout card = cardBox(null);
        card.setPadding(dp(16), dp(4), dp(16), dp(4));
        LinearLayout toggle = new LinearLayout(this);
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setMinimumHeight(dp(50));
        toggle.addView(tv(title, 14, Theme.ink, true), lp(WC, WC));
        TextView summary = tv("", 12, Theme.ink3, false);
        summary.setGravity(Gravity.END);
        summary.setSingleLine();
        summary.setEllipsize(TextUtils.TruncateAt.END);
        toggle.addView(summary, margins(0, WC, 6, 0, 6, 0, 1f));
        TextView arrow = tv("›", 20, Theme.accentInk, false);
        arrow.setGravity(Gravity.CENTER);
        toggle.addView(arrow, lp(dp(22), dp(30)));
        card.addView(toggle);
        body.setPadding(0, dp(2), 0, dp(10));
        card.addView(body);
        BoolCb expand = open -> {
            body.setVisibility(open ? View.VISIBLE : View.GONE);
            summary.setText(open ? "收起" : detail.get());
            summary.setTextColor(open ? Theme.accentInk : Theme.ink3);
            toggle.setContentDescription(title + (open ? "，收起" : "，展开，" + detail.get()));
            arrow.setRotation(open ? -90 : 90);
        };
        expand.on(store.prefBool(key, false));
        toggle.setOnClickListener(v -> {
            boolean open = body.getVisibility() != View.VISIBLE;
            store.setPrefBool(key, open);
            boolean animate = PageMotion.selected(store) != PageMotion.NONE;
            if (animate) android.transition.TransitionManager.beginDelayedTransition(page,
                    new android.transition.AutoTransition().setDuration(80));
            expand.on(open);
            // 等折叠动画结束，ScrollView 才能取到展开后的可滚动高度。
            if (open) card.postDelayed(() -> {
                if (!body.isShown()) return;
                int top = Math.max(0, card.getTop() - dp(10));
                int needed = Math.max(0, card.getBottom() + dp(10) - scroll.getHeight());
                int target = Math.min(top, needed);
                if (animate) scroll.smoothScrollTo(0, target);
                else scroll.scrollTo(0, target);
            }, animate ? 270 : 16);
        });
        page.addView(card);
    }

    private LinearLayout sectionBody() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        return body;
    }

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
        String number = store.studentNumber();
        String detail = number.isEmpty() ? (busy ? "识别中…" : "待同步") : number;
        TextView student = tv("学号  " + detail, 12.5f, Theme.ink2, false);
        student.setPadding(0, dp(2), 0, 0);
        who.addView(student);
        row.addView(who, lp(0, WC, 1f));
        acc.addView(row);

        String status = busy ? "正在同步…" : (!syncError.isEmpty() ? "上次同步失败：" + syncError : "最近同步：" + lastSyncText());
        TextView st = tv(status, 12, syncError.isEmpty() ? Theme.ink2 : Theme.danger, false);
        st.setPadding(0, dp(10), 0, 0);
        acc.addView(st);
        TextView note = tv("数据只保存在本机，同步时直连学校教务系统，不经过任何第三方服务器。", 11, Theme.ink3, false);
        note.setPadding(0, dp(3), 0, dp(12));
        TextView syncBtn = primaryButton(busy ? "正在同步…" : "立即同步", v -> sync(true));
        syncBtn.setEnabled(!busy);
        acc.addView(syncBtn, margins(MP, WC, 0, 12, 0, 0));
        TextView logout = softButton("退出登录", Theme.danger, v ->
                confirm("退出登录", "将清除本机保存的教务会话，下次需要重新在学校统一身份认证页面登录。教务系统里的数据不受影响。", "退出", () -> {
                    busy = false;
                    store.clearCredentials();
                    store.clearCookies();
                    try {
                        CookieManager cm = CookieManager.getInstance();
                        cm.removeAllCookies(null);
                        cm.flush();
                    } catch (Exception ignored) { }
                    syncError = "";
                    tab = 0;
                    week = nearestWeek();
                    showLogin("");
                }));
        page.addView(acc);

        // 学期与周次
        LinearLayout termCard = sectionBody();
        String today = currentWeek() > 0 ? "第 " + currentWeek() + " 周" : "非教学周";
        addDetailRow(termCard, "学期", termTitle() + " · " + today);
        addDetailRow(termCard, "首周", Logic.fmtDate(week1) + " 周一");
        LinearLayout wb = new LinearLayout(this);
        wb.addView(softButton("首周提前一周", Theme.ink2, v -> shiftWeek1(-7)),
                margins(0, WC, 0, 6, 5, 10, 1f));
        wb.addView(softButton("首周推后一周", Theme.ink2, v -> shiftWeek1(7)),
                margins(0, WC, 5, 6, 0, 10, 1f));
        termCard.addView(wb);
        LinearLayout count = new LinearLayout(this);
        count.setGravity(Gravity.CENTER_VERTICAL);
        count.addView(tv("学期周数", 14, Theme.ink, false), lp(0, WC, 1f));
        count.addView(softButton("−", Theme.ink, v -> setTermLength(Math.max(1, lastWeek - 1))), lp(dp(40), dp(40)));
        TextView length = tv(lastWeek + " 周", 14, Theme.ink, true);
        length.setGravity(Gravity.CENTER);
        count.addView(length, lp(dp(64), WC));
        count.addView(softButton("＋", Theme.ink, v -> setTermLength(lastWeek + 1)), lp(dp(40), dp(40)));
        termCard.addView(count);
        String mode = store.prefLong("term_weeks_" + termLabel, 0) == 0 ? "自动" : "手动";
        termCard.addView(tv(mode + " · 末周 " + Logic.weekRangeText(week1, lastWeek), 12, Theme.ink2, false),
                margins(MP, WC, 0, 8, 0, 8));
        termCard.addView(softButton("恢复默认校历和自动周数", Theme.accentInk, v -> {
            store.setPrefStr("week1_" + termLabel, "");
            setTermLength(0);
        }));
        addSection(sv, page, "term_open", "学期与周次", () -> today + " / 共 " + lastWeek + " 周", termCard);

        // 外观
        String style = Theme.isGlass() ? "液态玻璃" : Theme.isLine() ? "线稿课表" : "经典";
        LinearLayout look = sectionBody();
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
        look.addView(spacer(12));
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
        look.addView(spacer(12));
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
        look.addView(spacer(12));
        look.addView(tv("换页动画", 13, Theme.ink, false));
        look.addView(tv("切换周次和页签时生效。翻周时往回拖即可取消。", 11, Theme.ink3, false));
        addMotionOptions(look);
        look.addView(spacer(6));
        look.addView(switchRow("简约课表", "保留上课时间和中午、下午的放学时间。", store.prefBool("compact_schedule", true),
                v -> store.setPrefBool("compact_schedule", v)));
        look.addView(switchRow("深色模式", "夜间使用更护眼", store.prefBool("dark", false), v -> {
            store.setPrefBool("dark", v);
            applyTheme();
            showMain();
        }));
        look.addView(switchRow("显示教师与教室", "关闭后课程块只显示课程名", store.prefBool("show_teacher", true),
                v -> store.setPrefBool("show_teacher", v)));
        look.addView(switchRow("课表中显示考试", "把本学期的考试按时间画进周课表", store.prefBool("show_exam", true),
                v -> store.setPrefBool("show_exam", v)));
        addSection(sv, page, "appearance_open", "外观", () -> style + " · " + PageMotion.selected(store).label, look);

        // 数据与隐私
        LinearLayout data = sectionBody();
        data.addView(note);
        int[] cnt = store.counts();
        data.addView(tv("本地缓存：" + cnt[0] + " 门课程 · " + cnt[1] + " 场考试 · " + cnt[2] + " 条成绩", 13, Theme.ink, false));
        data.addView(spacer(10));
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
        data.addView(logout, margins(MP, WC, 0, 10, 0, 0));
        addSection(sv, page, "data_open", "数据与隐私", () -> "缓存与账号", data);

        // 更新
        LinearLayout update = sectionBody();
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
        GithubUpdate.addRow(this, update);


        TextView about = tv("柳课 " + versionLabel() + " · 为柳州职业技术大学制作\n非官方工具，课表 / 考试 / 成绩来自学校教务系统，仅供个人学习使用。", 11, Theme.ink3, false);
        about.setGravity(Gravity.CENTER);
        about.setPadding(dp(18), dp(10), dp(18), 0);
        update.addView(about);
        addSection(sv, page, "update_open", "更新与关于",
                () -> hasNew ? "发现新版本" : "v" + versionLabel(), update);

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
                lv = updateClient.checkLatestVersion();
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
                    if (tab == TAB_ME && content != null) renderTab();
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
                lv = updateClient.checkLatestVersion();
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
                if (tab == TAB_ME && content != null && !busy) renderTab();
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
        applyCalendar();
    }

    private void setTermLength(int length) {
        if (length < 0 || length > 30) return;
        store.setPrefLong("term_weeks_" + termLabel, length);
        applyCalendar();
    }

    private void applyCalendar() {
        refreshTerm();
        week = nearestWeek();
        TodayWidget.refresh(this);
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
        final String syncTerm = termLabel, syncYear = termXnm, syncSeason = termXqm;
        final String cookies = store.getCookies();
        if (tab == TAB_ME && content != null) renderTab();

        new Thread(() -> {
            try {
                if (cookies.isEmpty()) {
                    throw new PortalClient.PortalException("登录状态已失效，请重新登录");
                }
                PortalClient client = new PortalClient();
                client.setCookies(cookies);
                List<PortalClient.Course> courses = client.fetchTimetable(syncYear, syncSeason);

                List<PortalClient.Score> scores = null;
                try {
                    scores = client.fetchScores(syncYear, syncSeason);
                } catch (Exception ignored) { }
                List<PortalClient.Exam> exams = null;
                try {
                    exams = client.fetchExams(syncYear, syncSeason);
                } catch (Exception ignored) { }
                List<PortalClient.Notice> notices = null;
                try {
                    notices = client.fetchNotices();
                } catch (Exception ignored) { }

                client.completeStudentProfile();
                if (!cookies.equals(store.getCookies())) return;

                // 与上次基准课表对比，记录调课变动
                List<PortalClient.Course> oldList = Store.coursesFromJson(store.getBaseline(syncTerm));
                int added = 0;
                if (!oldList.isEmpty()) {
                    List<String[]> diff = Logic.diffCourses(oldList, courses);
                    for (String[] d : diff) store.addChange(syncTerm, d[0], d[1], d[2]);
                    added = diff.size();
                }
                store.setBaseline(syncTerm, Store.coursesJson(courses));
                store.saveCourses(syncTerm, courses);
                if (scores != null) store.saveScores(syncTerm, scores);
                if (exams != null) store.saveExams(syncTerm, exams);
                if (notices != null) store.saveNotices(notices);
                store.setPrefLong("last_sync", System.currentTimeMillis());

                final int diffCount = added;
                final int courseCount = courses.size();
                ui.post(() -> {
                    if (!cookies.equals(store.getCookies())) return;
                    busy = false;
                    store.saveStudentProfile(client.getName(), client.getUsername());
                    syncError = "";
                    lastWeek = store.semesterLength(termLabel, week1);
                    week = clampWeek(week);
                    lastToday = currentWeek();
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
                    if (!cookies.equals(store.getCookies())) return;
                    busy = false;
                    final boolean authIssue = msg.contains("登录状态") || msg.contains("未返回课程数据");
                    if (authIssue && !reloginTried) {
                        // 教务会话过期：先用 CAS 的 7 天票据静默续期，成功则无感重试，失败才回登录页
                        syncError = "正在恢复登录状态…";
                        if (tab == TAB_ME && content != null) renderTab();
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
            tab = 0;
            showLogin("登录已过期，请重新在学校统一身份认证页面登录");
        } else {
            if (tab == TAB_ME) renderTab();
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        }
    }
}
