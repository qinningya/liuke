package com.lzpu.liuke;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 柳课 GitHub 更新通道：
 * 1. 检测：优先 https://github.com/qinningya/liuke 的 Releases API，
 *    失败时回退到静态 version.json（raw.githubusercontent.com 主源 + jsDelivr CDN 备源）。
 * 2. 更新：弹窗「取消 / 更新下载」，点击后在应用内下载 APK，
 *    页面内实时显示下载进度，下载完成后自动调起系统安装器覆盖安装。
 * 零第三方依赖，适用于 API 24+。
 */
public final class GithubUpdate {
    public static final String REPO = "qinningya/liuke";
    public static final String RELEASES_API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    public static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases";
    public static final String VERSION_JSON = "https://raw.githubusercontent.com/" + REPO + "/main/version.json";
    public static final String VERSION_JSON_CDN = "https://cdn.jsdelivr.net/gh/" + REPO + "@main/version.json";
    public static final String DEFAULT_APK = "https://github.com/" + REPO + "/releases/latest/download/liuke.apk";
    public static final String PROVIDER_AUTHORITY = "com.lzpu.liuke.apk";
    public static final String APK_NAME = "update.apk";

    // GitHub Octocat 官方 24x24 图标路径
    private static final String OCTOCAT_PATH =
            "M12 .297c-6.63 0-12 5.373-12 12 0 5.303 3.438 9.8 8.205 11.385.6.113.82-.258.82-.577 "
                    + "0-.285-.01-1.04-.015-2.04-3.338.724-4.042-1.61-4.042-1.61C4.422 18.07 3.633 17.7 "
                    + "3.633 17.7c-1.087-.744.084-.729.084-.729 1.205.084 1.838 1.236 1.838 1.236 "
                    + "1.07 1.835 2.809 1.305 3.495.998.108-.776.417-1.305.76-1.605-2.665-.3-5.466-1.332-5.466-5.93 "
                    + "0-1.31.465-2.38 1.235-3.22-.135-.303-.54-1.523.105-3.176 0 0 1.005-.322 3.3 1.23 "
                    + ".96-.267 1.98-.399 3-.405 1.02.006 2.04.138 3 .405 2.28-1.552 3.285-1.23 3.285-1.23 "
                    + ".645 1.653.24 2.873.12 3.176.765.84 1.23 1.91 1.23 3.22 0 4.61-2.805 5.625-5.475 5.92 "
                    + ".42.36.81 1.096.81 2.22 0 1.606-.015 2.896-.015 3.286 0 .315.21.69.825.57C20.565 "
                    + "22.092 24 17.592 24 12.297c0-6.627-5.373-12-12-12";

    private static final Pattern NUM = Pattern.compile("[a-zA-Z]|-?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?");
    private static final Pattern VER = Pattern.compile("(\\d+(?:\\.\\d+)+)");

    // 下载状态（静态保存，页面刷新/重建后仍能恢复显示）
    private static volatile boolean sDownloading = false;
    private static volatile int sPercent = -1;        // -1 未开始；0..100 下载中/已完成
    private static volatile String sMessage = "";     // 显示在按钮右侧的状态文字
    private static volatile String sApkPath = null;   // 下载完成后的 APK 绝对路径
    private static volatile WeakReference<RowUi> sUiRef;

    private GithubUpdate() { }

    /** 在「我的 → 更新与关于」卡片里追加一行 GitHub 检查更新入口（按钮 + 状态文字 + 进度条）。 */
    public static void addRow(final Activity act, LinearLayout card) {
        if (act == null || card == null) return;

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(act, 2), dp(act, 4), dp(act, 2), dp(act, 2));

        final TextView btn = new TextView(act);
        btn.setText("GitHub 检查更新");
        btn.setTextSize(12.5f);
        btn.setTextColor(color("accentInk", 0xFF1F8A6B));
        btn.setTypeface(null, android.graphics.Typeface.BOLD);
        btn.setGravity(Gravity.CENTER_VERTICAL);
        btn.setPadding(dp(act, 10), dp(act, 7), dp(act, 12), dp(act, 7));
        Drawable icon = new GithubIcon(act);
        int iconSize = dp(act, 17);
        icon.setBounds(0, 0, iconSize, iconSize);
        btn.setCompoundDrawables(icon, null, null, null);
        btn.setCompoundDrawablePadding(dp(act, 7));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color("surfaceAlt", 0xFFE8EEEC));
        bg.setCornerRadius(dp(act, 10));
        bg.setStroke(Math.max(1, dp(act, 0.8f)), color("accent", 0xFF1F8A6B));
        btn.setBackground(bg);
        row.addView(btn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final TextView status = new TextView(act);
        status.setId(0x7FFF1024);
        status.setText("GitHub Releases");
        status.setTextSize(10.5f);
        status.setTextColor(color("ink3", 0xFF66726D));
        status.setPadding(dp(act, 10), dp(act, 4), dp(act, 2), dp(act, 4));
        status.setOnClickListener(v -> {
            if (!sDownloading && sPercent >= 100 && sApkPath != null) {
                installApk(act, new File(sApkPath));
            } else {
                openUrl(act, RELEASES_PAGE);
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        slp.gravity = Gravity.END;
        row.addView(status, slp);

        card.addView(row);

        ProgressBar bar = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(ColorStateList.valueOf(color("accent", 0xFF1F8A6B)));
        bar.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(act, 6));
        blp.setMargins(dp(act, 4), dp(act, 2), dp(act, 4), dp(act, 2));
        card.addView(bar, blp);

        final RowUi ui = new RowUi(act, btn, status, bar);
        btn.setOnClickListener(v -> check(act, ui));
        sUiRef = new WeakReference<>(ui);
        ui.render();
    }

    /** 一行入口对应的视图引用，用于下载进度与页面同步刷新。 */
    private static final class RowUi {
        final Activity act;
        final TextView btn;
        final TextView status;
        final ProgressBar bar;

        RowUi(Activity act, TextView btn, TextView status, ProgressBar bar) {
            this.act = act;
            this.btn = btn;
            this.status = status;
            this.bar = bar;
        }

        void render() {
            boolean downloading = sDownloading;
            btn.setEnabled(!downloading);
            btn.setText(downloading ? "下载中…" : "GitHub 检查更新");
            int pct = sPercent;
            if (pct >= 0 && (downloading || pct >= 100)) {
                bar.setVisibility(View.VISIBLE);
                bar.setProgress(Math.max(0, Math.min(100, pct)));
            } else {
                bar.setVisibility(View.GONE);
            }
            if (sMessage != null && !sMessage.isEmpty()) {
                status.setText(sMessage);
            } else {
                status.setText("GitHub Releases");
            }
        }
    }

    private static int dp(Activity act, float v) {
        return Math.round(act.getResources().getDisplayMetrics().density * v);
    }

    private static int color(String field, int fallback) {
        try {
            return Class.forName("com.lzpu.liuke.Theme").getField(field).getInt(null);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static boolean dark() {
        try {
            return Class.forName("com.lzpu.liuke.Theme").getField("dark").getBoolean(null);
        } catch (Exception e) {
            return false;
        }
    }

    private static void refresh() {
        final WeakReference<RowUi> ref = sUiRef;
        if (ref == null) return;
        final RowUi ui = ref.get();
        if (ui == null) return;
        ui.act.runOnUiThread(ui::render);
    }

    /** 与 Logic.compareVersion 一致的数字段版本比较。 */
    private static int compareVersion(String a, String b) {
        String[] x = (a == null ? "" : a).replaceAll("[^0-9.]", "").split("\\.");
        String[] y = (b == null ? "" : b).replaceAll("[^0-9.]", "").split("\\.");
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int xi = 0, yi = 0;
            try { xi = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0; } catch (Exception ignored) { }
            try { yi = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0; } catch (Exception ignored) { }
            if (xi != yi) return xi > yi ? 1 : -1;
        }
        return 0;
    }

    private static void check(final Activity act, final RowUi ui) {
        if (sDownloading) {
            Toast.makeText(act, "正在下载更新，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!ui.btn.isEnabled()) return;
        final Handler handler = new Handler(Looper.getMainLooper());
        ui.btn.setEnabled(false);
        ui.btn.setText("GitHub 检测中…");
        new Thread(() -> {
            Result r = fetchLatest();
            handler.post(() -> {
                ui.btn.setEnabled(true);
                ui.btn.setText("GitHub 检查更新");
                if (r == null || r.error != null) {
                    String err = r == null ? "未知错误" : r.error;
                    ui.status.setText("检测失败 · 打开 Releases");
                    boolean noRelease = err.contains("404") || err.contains("尚未发布");
                    Toast.makeText(act, noRelease
                                    ? "GitHub 尚未发布 Release 或 version.json，点右侧可直接打开 Releases"
                                    : "GitHub 检查失败：" + err + "，点右侧可直接打开 Releases",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                String cur = versionOf(act);
                if (compareVersion(r.version, cur) > 0) {
                    ui.status.setText("发现新版本 v" + r.version);
                    showDialog(act, r.version, cur, r.urls);
                } else {
                    ui.status.setText("已是最新 v" + cur);
                    Toast.makeText(act, "GitHub 上已是最新版本 v" + cur, Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
    }

    private static void showDialog(final Activity act, final String latest, String cur, final List<String> urls) {
        try {
            AlertDialog.Builder b = new AlertDialog.Builder(act, dark()
                    ? android.R.style.Theme_Material_Dialog
                    : android.R.style.Theme_Material_Light_Dialog);
            b.setTitle("发现新版本 v" + latest);
            b.setMessage("当前版本：v" + cur + "\n最新版本：v" + latest
                    + "\n\n点击「更新下载」将在应用内下载安装包并显示实时进度，下载完成后自动调起安装。"
                    + "覆盖安装即可，本机缓存与登录状态会保留。");
            b.setPositiveButton("更新下载", (d, w) -> startDownload(act, latest, urls));
            b.setNegativeButton("取消", null);
            b.show();
        } catch (Exception ignored) {
            Toast.makeText(act, "发现新版本 v" + latest + "，前往 GitHub Releases 下载", Toast.LENGTH_LONG).show();
            openUrl(act, RELEASES_PAGE);
        }
    }

    /** 选择真正可下载的 APK 直链：页面地址自动换成 Releases 固定资产直链。 */
    private static String pickApkUrl(String url) {
        if (url == null || url.trim().isEmpty()) return DEFAULT_APK;
        String u = url.trim();
        String low = u.toLowerCase(Locale.ROOT);
        if (low.contains(".apk") || low.contains("/releases/download/") || low.contains("/latest/download/")) {
            return u;
        }
        if (low.contains("github.com/" + REPO.toLowerCase(Locale.ROOT))) return DEFAULT_APK;
        return u;
    }

    /** 弹窗点「更新下载」后：按候选源依次尝试应用内下载 APK，页面实时刷新进度，完成后自动调起安装。 */
    private static void startDownload(final Activity act, final String latest, final List<String> urls) {
        if (sDownloading) {
            Toast.makeText(act, "正在下载更新，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        final List<String> candidates = new ArrayList<>();
        if (urls != null) {
            for (String u : urls) {
                String p = pickApkUrl(u);
                if (p != null && !p.isEmpty() && !candidates.contains(p)) candidates.add(p);
            }
        }
        if (candidates.isEmpty()) candidates.add(DEFAULT_APK);

        sDownloading = true;
        sPercent = 0;
        sApkPath = null;
        sMessage = "正在连接下载服务器…";
        refresh();

        final Handler ui = new Handler(Looper.getMainLooper());
        final File dir = act.getCacheDir();
        final File part = new File(dir, APK_NAME + ".part");
        final File out = new File(dir, APK_NAME);

        new Thread(() -> {
            Exception lastErr = null;
            try {
                if (part.exists()) part.delete();
                for (int idx = 0; idx < candidates.size(); idx++) {
                    String candidate = candidates.get(idx);
                    try {
                        if (idx > 0) {
                            sPercent = 0;
                            sMessage = "主源不可用，切换备用源 " + idx + "…";
                            refresh();
                        }
                        downloadOnce(candidate, part);
                        lastErr = null;
                        break;
                    } catch (Exception e) {
                        lastErr = e;
                        if (part.exists()) part.delete();
                    }
                }
                if (lastErr != null) throw lastErr;

                // 简单校验：APK 必须是 ZIP（PK 头），避免把错误页当安装包
                try (RandomAccessFile raf = new RandomAccessFile(part, "r")) {
                    byte[] head = new byte[2];
                    raf.readFully(head);
                    if (head[0] != 'P' || head[1] != 'K') throw new Exception("下载内容不是有效 APK");
                }
                if (out.exists()) out.delete();
                if (!part.renameTo(out)) throw new Exception("保存安装包失败");

                sApkPath = out.getAbsolutePath();
                sPercent = 100;
                final String okVer = latest;
                ui.post(() -> {
                    sDownloading = false;
                    sMessage = "下载完成 v" + okVer + " · 点击安装";
                    refresh();
                    Toast.makeText(act, "下载完成，正在调起安装…", Toast.LENGTH_SHORT).show();
                    installApk(act, out);
                });
            } catch (Exception e) {
                if (part.exists()) part.delete();
                final String err = e.getMessage() == null ? "网络异常" : e.getMessage();
                ui.post(() -> {
                    sDownloading = false;
                    sPercent = -1;
                    sApkPath = null;
                    sMessage = "下载失败：" + err;
                    refresh();
                    Toast.makeText(act, "更新下载失败：" + err, Toast.LENGTH_LONG).show();
                });
            }
        }, "github-update-download").start();
    }

    /** 从单个地址下载到 .part 文件，跟随 301/302/303/307/308 重定向并持续刷新页面进度。 */
    private static void downloadOnce(String urlStr, File part) throws Exception {
        HttpURLConnection conn = null;
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            String cur = urlStr;
            long total = -1;
            for (int hop = 0; hop < 6; hop++) {
                URL u = new URL(cur);
                conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("User-Agent", "liuke-android");
                conn.setRequestProperty("Accept", "*/*");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null || loc.trim().isEmpty()) throw new Exception("重定向缺少 Location");
                    cur = new URL(new URL(cur), loc.trim()).toString();
                    continue;
                }
                if (code != 200) throw new Exception("HTTP " + code);
                String ct = conn.getContentType();
                if (ct != null && ct.toLowerCase(Locale.ROOT).contains("text/html")) {
                    throw new Exception("下载地址返回网页，请在 version.json 的 apk 字段填写 APK 直链");
                }
                total = conn.getContentLengthLong();
                in = conn.getInputStream();
                break;
            }
            if (in == null) throw new Exception("重定向次数过多");

            sMessage = total > 0 ? "正在下载 0% · 0 B / " + fmtSize(total) : "正在下载…";
            refresh();

            fos = new FileOutputStream(part);
            byte[] buf = new byte[16384];
            long done = 0;
            long lastPost = 0;
            int lastPct = -1;
            int n;
            while ((n = in.read(buf)) != -1) {
                fos.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (total > 0) {
                    int pct = (int) Math.min(100, done * 100 / total);
                    if (pct != lastPct || now - lastPost > 250 || pct >= 100) {
                        lastPct = pct;
                        lastPost = now;
                        if (pct > sPercent) sPercent = pct;
                        sMessage = "正在下载 " + pct + "% · " + fmtSize(done) + " / " + fmtSize(total);
                        refresh();
                    }
                } else if (now - lastPost > 250) {
                    lastPost = now;
                    sMessage = "正在下载 " + fmtSize(done);
                    refresh();
                }
            }
            fos.flush();
            fos.close();
            fos = null;
            in.close();
            in = null;
            conn.disconnect();
            conn = null;
        } finally {
            if (fos != null) { try { fos.close(); } catch (Exception ignored) { } }
            if (in != null) { try { in.close(); } catch (Exception ignored) { } }
            if (conn != null) { try { conn.disconnect(); } catch (Exception ignored) { } }
        }
    }

    /** 调起系统安装器覆盖安装下载好的 APK。 */
    private static void installApk(Activity act, File apk) {
        if (apk == null || !apk.exists()) {
            Toast.makeText(act, "安装包不存在，请重新下载", Toast.LENGTH_LONG).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !act.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(act, "请允许柳课安装未知应用，授权后返回点击「点击安装」", Toast.LENGTH_LONG).show();
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + act.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                act.startActivity(i);
            } catch (Exception e) {
                Toast.makeText(act, "无法打开未知来源设置：" + e.getMessage(), Toast.LENGTH_LONG).show();
            }
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.parse("content://" + PROVIDER_AUTHORITY + "/" + APK_NAME),
                    "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(act, "无法启动安装器：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static String fmtSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private static String versionOf(Activity act) {
        try {
            return act.getPackageManager().getPackageInfo(act.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "0.0.0";
        }
    }

    private static void openUrl(Activity act, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url == null ? RELEASES_PAGE : url));
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            act.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(act, "无法打开浏览器：" + url, Toast.LENGTH_LONG).show();
        }
    }

    private static Result fetchLatest() {
        Result release = tryReleasesApi();
        if (release != null && release.version != null && !release.version.isEmpty()) return release;
        Result json = tryStaticJson();
        if (json != null && json.version != null && !json.version.isEmpty()) return json;
        if (release != null && release.error != null && json != null && json.error != null) return json;
        return release != null ? release : json;
    }

    private static Result tryReleasesApi() {
        try {
            String body = get(RELEASES_API, "application/vnd.github+json");
            JSONObject o = new JSONObject(body);
            String tag = o.optString("tag_name", "");
            String name = o.optString("name", "");
            String url = o.optString("html_url", RELEASES_PAGE);
            String ver = parseVersion(tag);
            if (ver.isEmpty()) ver = parseVersion(name);
            boolean hasApk = false;
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String dn = a.optString("name", "");
                    if (dn.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                        String du = a.optString("browser_download_url", "");
                        if (!du.isEmpty()) {
                            url = du;
                            hasApk = true;
                        }
                        if (ver.isEmpty()) ver = parseVersion(dn);
                        break;
                    }
                }
            }
            Result r = new Result();
            r.version = ver;
            r.url = hasApk ? url : DEFAULT_APK;
            r.addUrl(r.url);
            if (hasApk) r.addUrl(DEFAULT_APK);
            if (ver.isEmpty()) r.error = "未找到版本号";
            return r;
        } catch (Exception e) {
            Result r = new Result();
            String msg = e.getMessage() == null ? "网络异常" : e.getMessage();
            if (msg.contains("404")) msg = "尚未发布 Release (HTTP 404)";
            r.error = msg;
            return r;
        }
    }

    private static Result tryStaticJson() {
        String[] urls = { VERSION_JSON, VERSION_JSON_CDN };
        Result last = null;
        for (String u : urls) {
            try {
                String body = get(u, "application/json");
                JSONObject o = new JSONObject(body);
                Result r = new Result();
                r.version = parseVersion(o.optString("version", ""));
                String apk = o.optString("apk", "");
                String apkRaw = o.optString("apkRaw", "");
                String apkCdn = o.optString("apkCdn", "");
                String url = o.optString("url", "");
                if (apk.isEmpty()) apk = url;
                if (apk.isEmpty()) apk = o.optString("html_url", "");
                r.url = pickApkUrl(apk);
                r.addUrl(r.url);
                r.addUrl(apkRaw);
                r.addUrl(apkCdn);
                r.addUrl(DEFAULT_APK);
                if (r.version.isEmpty()) {
                    r.error = "version.json 缺少 version 字段";
                    last = r;
                } else {
                    return r;
                }
            } catch (Exception e) {
                last = new Result();
                last.error = e.getMessage() == null ? "网络异常" : e.getMessage();
            }
        }
        return last;
    }

    private static String parseVersion(String s) {
        if (s == null) return "";
        Matcher m = VER.matcher(s);
        return m.find() ? m.group(1) : "";
    }

    private static String get(String urlStr, String accept) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("Accept", accept);
        c.setRequestProperty("User-Agent", "liuke-android");
        try {
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            br.close();
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    private static final class Result {
        String version = "";
        String url = RELEASES_PAGE;
        String error = null;
        final List<String> urls = new ArrayList<>();

        void addUrl(String u) {
            if (u == null) return;
            String p = pickApkUrl(u.trim());
            if (!p.isEmpty() && !urls.contains(p)) urls.add(p);
        }
    }

    /** GitHub Octocat 矢量图标：深色圆形底 + 白色猫剪影（深色主题反色）。 */
    private static final class GithubIcon extends Drawable {
        private final Path path = parse(OCTOCAT_PATH);
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);

        GithubIcon(android.content.Context ctx) {
            bg.setColor(dark() ? 0xFFE8EEF2 : 0xFF24292F);
            fg.setColor(dark() ? 0xFF24292F : 0xFFFFFFFF);
            fg.setStyle(Paint.Style.FILL);
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height());
            float cx = b.centerX(), cy = b.centerY();
            c.drawCircle(cx, cy, s / 2f, bg);
            float pad = s * 0.16f;
            c.save();
            c.translate(cx - s / 2f + pad, cy - s / 2f + pad);
            float scale = (s - 2 * pad) / 24f;
            c.scale(scale, scale);
            c.drawPath(path, fg);
            c.restore();
        }

        @Override public void setAlpha(int alpha) { bg.setAlpha(alpha); fg.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { bg.setColorFilter(cf); fg.setColorFilter(cf); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
    }

    /** 极简 SVG path 解析器：支持 M/mL/l/H/h/V/v/C/c/Q/q/Z/z，用于绘制 Octocat。 */
    private static Path parse(String d) {
        Path p = new Path();
        Matcher m = NUM.matcher(d);
        List<String> tk = new ArrayList<>();
        while (m.find()) tk.add(m.group());
        float cx = 0, cy = 0, sx = 0, sy = 0;
        char cmd = 0;
        int i = 0;
        while (i < tk.size()) {
            String t = tk.get(i);
            if (t.length() == 1 && Character.isLetter(t.charAt(0))) {
                cmd = t.charAt(0);
                i++;
                if (cmd == 'Z' || cmd == 'z') { p.close(); cx = sx; cy = sy; continue; }
            } else if (cmd == 0) {
                break;
            }
            boolean rel = Character.isLowerCase(cmd);
            char c = Character.toUpperCase(cmd);
            try {
                if (c == 'M' || c == 'L') {
                    float x = Float.parseFloat(tk.get(i++));
                    float y = Float.parseFloat(tk.get(i++));
                    if (rel) { x += cx; y += cy; }
                    if (c == 'M') { p.moveTo(x, y); sx = x; sy = y; cmd = rel ? 'l' : 'L'; }
                    else p.lineTo(x, y);
                    cx = x; cy = y;
                } else if (c == 'H') {
                    float x = Float.parseFloat(tk.get(i++));
                    if (rel) x += cx;
                    p.lineTo(x, cy); cx = x;
                } else if (c == 'V') {
                    float y = Float.parseFloat(tk.get(i++));
                    if (rel) y += cy;
                    p.lineTo(cx, y); cy = y;
                } else if (c == 'C') {
                    float x1 = Float.parseFloat(tk.get(i++));
                    float y1 = Float.parseFloat(tk.get(i++));
                    float x2 = Float.parseFloat(tk.get(i++));
                    float y2 = Float.parseFloat(tk.get(i++));
                    float x = Float.parseFloat(tk.get(i++));
                    float y = Float.parseFloat(tk.get(i++));
                    if (rel) { x1 += cx; y1 += cy; x2 += cx; y2 += cy; x += cx; y += cy; }
                    p.cubicTo(x1, y1, x2, y2, x, y);
                    cx = x; cy = y;
                } else if (c == 'Q') {
                    float x1 = Float.parseFloat(tk.get(i++));
                    float y1 = Float.parseFloat(tk.get(i++));
                    float x = Float.parseFloat(tk.get(i++));
                    float y = Float.parseFloat(tk.get(i++));
                    if (rel) { x1 += cx; y1 += cy; x += cx; y += cy; }
                    p.quadTo(x1, y1, x, y);
                    cx = x; cy = y;
                } else {
                    break;
                }
            } catch (Exception e) {
                break;
            }
        }
        return p;
    }
}
