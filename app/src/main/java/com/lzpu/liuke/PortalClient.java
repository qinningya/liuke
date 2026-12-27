package com.lzpu.liuke;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 柳课直连柳州职业技术大学教务（正方 ZFSOFT v9 + 统一身份认证 CAS），零第三方依赖。 */
public class PortalClient {
    public static final String PORTAL = "http://zfjw.lzzy.net";
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36 Edg/159.0.4402.72";
    private static final String CHECK = PORTAL + "/xtgl/index_initMenu.html?jsdm=xs";
    private static final String MENU_SET = PORTAL + "/xtgl/index_cxBczjsygnmk.html";
    private static final String KB_PAGE = PORTAL + "/kbcx/xskbcx_cxXskbcxIndex.html?layout=default&gnmkdm=N2151";
    private static final String KB_API = PORTAL + "/kbcx/xskbcx_cxXsgrkb.html";
    private static final String CJ_PAGE = PORTAL + "/cjcx/cjcx_cxDgXscj.html?layout=default&gnmkdm=N305005";
    private static final String CJ_API = PORTAL + "/cjcx/cjcx_cxXsgrcj.html?doType=query";
    private static final String KS_PATH = "/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105";
    private static final String NEWS_API = PORTAL + "/xtgl/index_cxNews.html?localeKey=zh_CN";

    private final Map<String, String> cookieJar = new HashMap<>();
    private String username = "";
    private String name = "";

    public String getUsername() { return username; }
    public String getName() { return name; }

    static class Resp {
        String url;
        int status;
        String body;
    }

    public static class PortalException extends Exception {
        public PortalException(String message) { super(message); }
    }

    private static final Pattern HIDDEN_INPUT = Pattern.compile("<input\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR = Pattern.compile(
            "([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");
    private static final Pattern ANCHOR = Pattern.compile(
            "<a\\b[^>]*href\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')[^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TAG = Pattern.compile("<[^>]+>");
    private static final Pattern EXAM_TIME = Pattern.compile(
            "(\\d{4})-(\\d{1,2})-(\\d{1,2})\\s*[\\(（]?\\s*(\\d{1,2}:\\d{2})\\s*[-~－—]\\s*(\\d{1,2}:\\d{2})");

    public void resetSession() {
        cookieJar.clear();
        username = "";
        name = "";
    }

    /** 用 WebView 登录成功后取到的教务 Cookie 初始化会话（只保留 zfjw 域）。 */
    public void setCookies(String cookieHeader) {
        resetSession();
        if (cookieHeader == null || cookieHeader.isEmpty()) return;
        for (String part : cookieHeader.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String k = part.substring(0, eq).trim();
            String v = part.substring(eq + 1).trim();
            if (!k.isEmpty() && !v.isEmpty()) cookieJar.put(k, v);
        }
    }

    public String cookies() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : cookieJar.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private void storeCookies(List<String> headers) {
        if (headers == null) return;
        for (String h : headers) {
            if (h == null || h.isEmpty()) continue;
            String first = h.split(";", 2)[0].trim();
            int eq = first.indexOf('=');
            if (eq <= 0) continue;
            String key = first.substring(0, eq).trim();
            String value = first.substring(eq + 1).trim();
            boolean expired = h.toLowerCase(Locale.ROOT).contains("max-age=0");
            if (value.isEmpty() || expired) cookieJar.remove(key);
            else cookieJar.put(key, value);
        }
    }

    private String cookieHeader() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : cookieJar.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private Map<String, String> parseHidden(String html) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher inputs = HIDDEN_INPUT.matcher(html);
        while (inputs.find()) {
            String tag = inputs.group();
            if (!"hidden".equalsIgnoreCase(attr(tag, "type"))) continue;
            String key = attr(tag, "name");
            if (key != null && !key.isEmpty()) out.put(key, attr(tag, "value") == null ? "" : attr(tag, "value"));
        }
        return out;
    }

    private static String attr(String tag, String key) {
        Matcher m = ATTR.matcher(tag);
        while (m.find()) {
            if (key.equalsIgnoreCase(m.group(1))) return m.group(2) != null ? m.group(2) : m.group(3);
        }
        return null;
    }

    private static String unescape(String s) {
        if (s == null) return "";
        return s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&#x27;", "'").replace("&apos;", "'").trim();
    }

    private static String stripTags(String s) {
        return unescape(TAG.matcher(s == null ? "" : s).replaceAll(" ")).replaceAll("\\s+", " ");
    }

    private Resp request(String method, String urlStr, Map<String, String> form, String referer)
            throws PortalException {
        String current = urlStr;
        for (int hop = 0; hop < 12; hop++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(current);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setRequestMethod(method);
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json,*/*;q=0.8");
                conn.setRequestProperty("X-Requested-With", "XMLHttpRequest");
                if (referer != null && !referer.isEmpty()) conn.setRequestProperty("Referer", referer);
                String ch = cookieHeader();
                if (!ch.isEmpty()) conn.setRequestProperty("Cookie", ch);
                if (form != null) {
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                    byte[] body = encodeForm(form).getBytes(StandardCharsets.UTF_8);
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(body);
                    }
                }
                int status = conn.getResponseCode();
                for (Map.Entry<String, List<String>> h : conn.getHeaderFields().entrySet()) {
                    if (h.getKey() != null && "Set-Cookie".equalsIgnoreCase(h.getKey())) storeCookies(h.getValue());
                }
                String body = readBody(status >= 400 ? conn.getErrorStream() : conn.getInputStream());
                String loc = conn.getHeaderField("Location");
                String next = (status >= 300 && status < 400 && loc != null && !loc.isEmpty())
                        ? new URL(url, loc).toString() : null;
                if (next == null || next.startsWith("javascript:")) {
                    Resp r = new Resp();
                    r.url = current;
                    r.status = status;
                    r.body = body;
                    return r;
                }
                current = next;
                method = "GET";
                form = null;
                referer = url.toString();
            } catch (PortalException pe) {
                throw pe;
            } catch (Exception e) {
                throw new PortalException("请求教务失败：" + e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw new PortalException("教务系统重定向次数过多");
    }

    private static String encodeForm(Map<String, String> data) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : data.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                    .append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), "UTF-8"));
        }
        return sb.toString();
    }

    private static String readBody(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** 先走 /sso/jziotlogin 预建会话，再把 jsessionid 拼进 CAS service，ticket 回跳后绑定学号。 */
    public void login(String user, String password) throws PortalException {
        resetSession();
        Resp start = request("GET", PORTAL + "/sso/jziotlogin", null, null);
        if (!start.url.contains("authserver.lzzy.net/authserver/login")) {
            throw new PortalException("未能进入统一身份认证入口，请检查网络后重试");
        }
        Map<String, String> payload = parseHidden(start.body);
        payload.put("username", user.trim());
        payload.put("password", password);
        payload.put("rememberMe", "on");
        payload.put("captchaResponse", "");
        Resp res = request("POST", start.url, payload, start.url);
        if (res.url.contains("/noAccount") || res.body.contains("账号可能存在异常")) {
            throw new PortalException("统一身份认证已通过，但教务平台提示账号异常，请联系教务处");
        }
        Matcher key = Pattern.compile("id=\"sessionUserKey\"[^>]*value=\"([^\"]+)\"").matcher(res.body);
        if (!key.find() || res.body.contains("casLoginForm")) {
            Matcher err = Pattern.compile("用户名或密码错误|密码错误|验证码不正确|用户不存在").matcher(res.body);
            throw new PortalException(err.find() ? err.group() : "登录未成功，请检查学号和密码");
        }
        username = key.group(1);
        Matcher nm = Pattern.compile("id=\"xm\"[^>]*value=\"([^\"]+)\"").matcher(res.body);
        name = nm.find() ? unescape(nm.group(1)) : "";
    }

    public boolean isLoggedIn() { return !username.isEmpty(); }

    private void activate(String gndm) throws PortalException {
        Map<String, String> form = new HashMap<>();
        form.put("gndm", gndm);
        request("POST", MENU_SET, form, CHECK);
    }

    // 仅采用教务返回的学生字段，不把手机号、任课教师或课程编号作为学号。
    static String studentNumber(String text) {
        String value = clean(text);
        return value.matches("(?=.*[0-9])[A-Za-z0-9]{6,20}") ? value : "";
    }

    private static String numberFrom(JSONObject data) {
        if (data == null) return "";
        for (String key : new String[]{"XH", "xh", "XH_ID", "xh_id", "xhId", "studentNo"}) {
            String number = studentNumber(data.optString(key, ""));
            if (!number.isEmpty()) return number;
        }
        return "";
    }

    // 部分学期的课表只在个人信息或教务页面中提供学号。
    void readStudentProfile(String body, String page) {
        try {
            JSONObject root = new JSONObject(body);
            JSONObject info = root.optJSONObject("xsxx");
            if (info == null) info = root.optJSONObject("XSXX");
            if (info != null) {
                name = clean(firstNonEmpty(info.optString("XM", ""), info.optString("xm", "")));
                if ("null".equalsIgnoreCase(name)) name = "";
            }
            username = firstNonEmpty(numberFrom(info), numberFrom(root));
        } catch (Exception ignored) { }
        if (username.isEmpty()) readStudentPage(page);
    }

    private void readStudentPage(String html) {
        if (html == null || html.contains("casLoginForm")) return;
        Matcher inputs = HIDDEN_INPUT.matcher(html);
        String account = "";
        while (inputs.find()) {
            String tag = inputs.group();
            String id = firstNonEmpty(attr(tag, "id"), attr(tag, "name"));
            if ("xh".equalsIgnoreCase(id) || "xh_id".equalsIgnoreCase(id)) {
                String value = studentNumber(attr(tag, "value"));
                if (!value.isEmpty()) {
                    username = value;
                    return;
                }
            } else if ("sessionUserKey".equalsIgnoreCase(id)) {
                account = studentNumber(attr(tag, "value"));
            }
        }
        if (username.isEmpty()) username = account;
    }

    void readStudentRows(JSONArray rows) {
        if (!username.isEmpty() || rows == null) return;
        for (int i = 0; i < rows.length(); i++) {
            String number = numberFrom(rows.optJSONObject(i));
            if (!number.isEmpty()) {
                username = number;
                return;
            }
        }
    }

    public void completeStudentProfile() {
        if (!username.isEmpty()) return;
        try {
            Resp menu = request("GET", CHECK, null, KB_PAGE);
            if (menu.url.startsWith(PORTAL + "/")) readStudentPage(menu.body);
        } catch (PortalException ignored) { }
    }

    public List<Course> fetchTimetable(String xnm, String xqm) throws PortalException {
        activate("N2151");
        Resp page = request("GET", KB_PAGE, null, CHECK);
        Map<String, String> form = new LinkedHashMap<>();
        form.put("xnm", xnm);
        form.put("xqm", xqm);
        form.put("kzlx", "ck");
        form.put("xsdm", "");
        form.put("kclbdm", "");
        form.put("kclxdm", "");
        Resp r = request("POST", KB_API, form, KB_PAGE);
        if (r.body.contains("casLoginForm") || r.body.contains("统一身份认证")) {
            throw new PortalException("登录状态已失效，请重新登录");
        }
        readStudentProfile(r.body, page.url.startsWith(PORTAL + "/") ? page.body : "");
        JSONArray list = optArray(r.body, "kbList");
        readStudentRows(list);
        List<Course> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) continue;
            int day = parseInt(o.optString("xqj", ""));
            if (day < 1 || day > 7) continue;
            String secRaw = firstNonEmpty(o.optString("jcs"), o.optString("jcor"), o.optString("jc"));
            Matcher m = Pattern.compile("^(\\d{1,2})\\s*[-~]\\s*(\\d{1,2})").matcher(secRaw);
            int start, end;
            if (m.find()) {
                start = Integer.parseInt(m.group(1));
                end = Integer.parseInt(m.group(2));
            } else {
                Matcher one = Pattern.compile("^(\\d{1,2})").matcher(secRaw);
                if (!one.find()) continue;
                start = end = Integer.parseInt(one.group(1));
            }
            String courseName = clean(o.optString("kcmc"));
            if (courseName.isEmpty()) continue;
            String weekRaw = clean(o.optString("zcd"));
            String key = day + "|" + start + "|" + end + "|" + courseName + "|" + weekRaw + "|" + o.optString("jxb_id");
            if (!seen.add(key)) continue;
            Course c = new Course();
            c.day = day;
            c.startSec = start;
            c.endSec = end;
            c.name = courseName;
            c.teacher = clean(o.optString("xm"));
            c.room = clean(o.optString("cdmc"));
            c.weekRaw = weekRaw;
            c.weeks = parseWeeks(weekRaw);
            c.credit = clean(o.optString("xf"));
            c.courseId = clean(o.optString("jxb_id"));
            out.add(c);
        }
        if (out.isEmpty()) throw new PortalException("课表接口未返回课程数据，请稍后重试");
        return out;
    }

    public List<Score> fetchScores(String xnm, String xqm) throws PortalException {
        activate("N305005");
        request("GET", CJ_PAGE, null, CHECK);
        Map<String, String> form = new LinkedHashMap<>();
        form.put("xnm", xnm);
        form.put("xqm", xqm);
        form.put("sy_id", "");
        form.put("sq_id", "");
        form.put("page", "1");
        form.put("rows", "200");
        form.put("sidx", "");
        form.put("sord", "asc");
        Resp r = request("POST", CJ_API, form, CJ_PAGE);
        JSONArray items = optArray(r.body, "items");
        readStudentRows(items);
        List<Score> out = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            String courseName = clean(firstNonEmpty(o.optString("kcmc"), o.optString("course_name")));
            if (courseName.isEmpty()) continue;
            Score s = new Score();
            s.courseName = courseName;
            s.score = clean(firstNonEmpty(o.optString("cj"), o.optString("zcj"), o.optString("score")));
            s.credit = firstNumber(o.optString("xf"), o.optString("credit"));
            s.gpa = firstNumber(o.optString("jd"), o.optString("gpa"));
            s.teacher = clean(firstNonEmpty(o.optString("xm"), o.optString("jsxm")));
            s.examType = clean(firstNonEmpty(o.optString("ksfs"), o.optString("kclb")));
            s.term = o.optString("xnm", "") + "-" + o.optString("xqm", "");
            out.add(s);
        }
        return out;
    }

    /** 考试安排：/kwgl/kscx_cxXsksxxIndex.html（实测 2026-2027-1 返回 3 场考试）。 */
    public List<Exam> fetchExams(String xnm, String xqm) throws PortalException {
        activate("N358105");
        request("GET", PORTAL + KS_PATH, null, CHECK);
        Map<String, String> form = new LinkedHashMap<>();
        form.put("xnm", xnm);
        form.put("xqm", xqm);
        form.put("kcmc", "");
        form.put("_search", "false");
        form.put("nd", String.valueOf(System.currentTimeMillis()));
        form.put("queryModel.showCount", "100");
        form.put("queryModel.currentPage", "1");
        form.put("queryModel.sortName", "");
        form.put("queryModel.sortOrder", "asc");
        form.put("time", "1");
        Resp r = request("POST", PORTAL + KS_PATH, form, CHECK);
        JSONArray items = optArray(r.body, "items");
        readStudentRows(items);
        List<Exam> out = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            Exam e = new Exam();
            e.courseName = clean(o.optString("kcmc"));
            if (e.courseName.isEmpty()) continue;
            e.name = clean(o.optString("ksmc"));
            e.timeRaw = clean(o.optString("kssj"));
            parseExamTime(e);
            e.room = clean(o.optString("cdmc")).replaceAll("\\(\\d+人\\)$", "");
            e.campus = clean(o.optString("cdxqmc"));
            e.type = clean(o.optString("ksfs"));
            e.seat = clean(o.optString("zwh"));
            e.credit = clean(o.optString("xf"));
            out.add(e);
        }
        return out;
    }

    private static void parseExamTime(Exam e) {
        Matcher m = EXAM_TIME.matcher(e.timeRaw == null ? "" : e.timeRaw);
        if (!m.find()) return;
        e.date = String.format(Locale.ROOT, "%04d-%02d-%02d",
                Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        e.start = padTime(m.group(4));
        e.end = padTime(m.group(5));
    }

    private static String padTime(String t) {
        String[] p = t.split(":");
        if (p.length != 2) return t;
        try {
            return String.format(Locale.ROOT, "%02d:%02d", Integer.parseInt(p[0]), Integer.parseInt(p[1]));
        } catch (Exception e) {
            return t;
        }
    }

    // 按教务首页实际地址解析相对链接，同时兼容旧缓存里重复的 /xtgl/。
    static String noticeUrl(String href) {
        if (href == null) return "";
        String link = unescape(href).trim();
        if (link.isEmpty() || link.startsWith("#")) return "";
        if (link.startsWith("xtgl/")) link = "/" + link;
        try {
            URL u = new URL(new URL(NEWS_API), link);
            if (!"http".equals(u.getProtocol()) && !"https".equals(u.getProtocol())) return "";
            String host = u.getHost().toLowerCase(Locale.ROOT);
            if (u.getUserInfo() != null || link.contains("\\")) return "";
            if (!host.equals("lzzy.net") && !host.endsWith(".lzzy.net")
                    && !host.equals("lzpu.edu.cn") && !host.endsWith(".lzpu.edu.cn")) return "";
            String url = u.toExternalForm();
            if ("zfjw.lzzy.net".equals(host) && u.getPath().startsWith("/xtgl/xtgl/")) {
                url = url.replaceFirst("/xtgl/xtgl/", "/xtgl/");
            }
            return url;
        } catch (Exception ignored) {
            return "";
        }
    }

    public List<Notice> fetchNotices() throws PortalException {
        Resp r = request("GET", NEWS_API, null, CHECK);
        List<Notice> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Matcher m = ANCHOR.matcher(r.body);
        while (m.find()) {
            String href = m.group(1) != null ? m.group(1) : m.group(2);
            String title = stripTags(m.group(3));
            if (href == null || href.startsWith("javascript:") || "#".equals(href)) continue;
            if (title.length() < 6 || title.length() > 120) continue;
            String url = noticeUrl(href);
            if (url.isEmpty() || !seen.add(url)) continue;
            Notice n = new Notice();
            n.title = title;
            n.url = url;
            n.matched = isChangeNotice(title);
            out.add(n);
        }
        return out;
    }

    private static JSONArray optArray(String body, String key) {
        try {
            return new JSONObject(body).optJSONArray(key);
        } catch (Exception e) {
            try {
                return new JSONArray(body);
            } catch (Exception ignored) {
                return new JSONArray();
            }
        }
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; }
    }

    private static String clean(String s) { return s == null ? "" : s.replaceAll("\\s+", " ").trim(); }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) if (v != null && !v.trim().isEmpty()) return v;
        return "";
    }

    private static String firstNumber(String... vals) {
        for (String v : vals) {
            if (v == null) continue;
            Matcher m = Pattern.compile("\\d+(?:\\.\\d+)?").matcher(v);
            if (m.find()) return m.group();
        }
        return "";
    }

    private static boolean isChangeNotice(String title) {
        for (String k : Arrays.asList("调课", "停课", "补课", "代课", "变更", "调整", "补考", "考试")) {
            if (title.contains(k)) return true;
        }
        return false;
    }

    /** 解析正方周次："1-16周"、"1-8,10-16(双)"、"第3,5,7周" 等。 */
    public static List<Integer> parseWeeks(String text) {
        Set<Integer> weeks = new HashSet<>();
        if (text == null || text.trim().isEmpty()) return new ArrayList<>();
        String t = text.replace(" ", "").replace("周", "").replace("，", ",").replace("、", ",");
        boolean odd = t.contains("单");
        boolean even = t.contains("双");
        t = t.replaceAll("[单双()（）第]", "");
        for (String part : t.split(",")) {
            Matcher m = Pattern.compile("^(\\d+)-(\\d+)$").matcher(part);
            if (m.find()) {
                int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2));
                if (a >= 1 && a <= 30 && b >= 1 && b <= 30) {
                    for (int w = Math.min(a, b); w <= Math.max(a, b); w++) weeks.add(w);
                }
            } else if (part.matches("^\\d+$")) {
                int w = Integer.parseInt(part);
                if (w >= 1 && w <= 30) weeks.add(w);
            }
        }
        List<Integer> out = new ArrayList<>();
        for (int w : weeks) {
            if (odd && w % 2 == 0) continue;
            if (even && w % 2 == 1) continue;
            out.add(w);
        }
        java.util.Collections.sort(out);
        return out;
    }

    // ---------- 更新检测：139 云盘公开分享接口（匿名可读，只列文件名、不下载） ----------

    public static final String YUN_SHARE_PAGE = "https://yun.139.com/shareweb/#/w/i/2zZhr5aB6ztwu";
    private static final String YUN_SHARE_API =
            "https://share-kd-njs.yun.139.com/yun-share/richlifeApp/devapp/IOutLink/getOutLinkInfoV6";
    private static final String YUN_LINK_ID = "2zZhr5aB6ztwu";

    public static class LatestVersion {
        public String version = "";
        public String fileName = "";
    }

    private JSONObject yunShareList(String pcaId) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(YUN_SHARE_API).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Origin", "https://yun.139.com");
            conn.setRequestProperty("User-Agent", UA);
            String body = "{\"getOutLinkInfoReq\":{\"linkID\":\"" + YUN_LINK_ID + "\",\"passwd\":\"\",\"pCaID\":\""
                    + pcaId + "\",\"bNum\":1,\"eNum\":50,\"srtDr\":1,\"caSrt\":\"\",\"coSrt\":\"\"}}";
            OutputStream os = conn.getOutputStream();
            os.write(body.getBytes(StandardCharsets.UTF_8));
            os.flush();
            os.close();
            int status = conn.getResponseCode();
            InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = readBody(in);
            if (status != 200) throw new PortalException("更新服务返回 " + status);
            JSONObject j = new JSONObject(text);
            if (!j.optBoolean("success", false)) {
                throw new PortalException("更新服务异常：" + j.optString("desc", j.optString("resultCode", "")));
            }
            return j.optJSONObject("data");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String pickFileName(JSONObject o) {
        if (o == null) return "";
        String[] keys = {"coName", "fileName", "fName", "name", "fname", "coFname"};
        for (String k : keys) {
            String v = o.optString(k, "");
            if (!v.isEmpty()) return v;
        }
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String v = o.optString(it.next(), "");
            if (v != null && v.toLowerCase(Locale.ROOT).endsWith(".apk")) return v;
        }
        return "";
    }

    private static void scanYunFiles(JSONObject data, LatestVersion[] best) {
        if (data == null) return;
        JSONArray co = data.optJSONArray("coLst");
        if (co == null) return;
        for (int i = 0; i < co.length(); i++) {
            JSONObject o = co.optJSONObject(i);
            if (o == null) continue;
            String name = pickFileName(o);
            Matcher m = Pattern.compile("(?i)liuke[-_ ]?v?(\\d+(?:\\.\\d+){1,3})\\.apk(?:\\.\\w+)?$").matcher(name);
            if (!m.find()) continue;
            String v = m.group(1);
            if (best[0] == null || Logic.compareVersion(v, best[0].version) > 0) {
                LatestVersion lv = new LatestVersion();
                lv.version = v;
                lv.fileName = name;
                best[0] = lv;
            }
        }
    }

    /** 读取云盘分享里名为 liuke-版本号.apk 的安装包文件名，返回版本号最高的一个；没有则返回 null。 */
    public LatestVersion checkLatestVersion() throws PortalException {
        try {
            LatestVersion[] best = new LatestVersion[1];
            JSONObject root = yunShareList("root");
            if (root == null) return null;
            scanYunFiles(root, best);
            JSONArray folders = root.optJSONArray("caLst");
            int n = folders == null ? 0 : Math.min(folders.length(), 8);
            for (int i = 0; i < n; i++) {
                JSONObject f = folders.optJSONObject(i);
                if (f == null) continue;
                String id = f.optString("caID", "");
                if (id.isEmpty()) continue;
                try {
                    scanYunFiles(yunShareList(id), best);
                } catch (Exception ignored) { }
            }
            return best[0];
        } catch (PortalException pe) {
            throw pe;
        } catch (Exception e) {
            throw new PortalException("检测更新失败：" + (e.getMessage() == null ? "网络异常" : e.getMessage()));
        }
    }

    public static class Course {
        public int day, startSec, endSec;
        public String name = "", teacher = "", room = "", weekRaw = "", credit = "", courseId = "";
        public List<Integer> weeks = new ArrayList<>();

        public boolean sameSlot(Course o) {
            return day == o.day && startSec == o.startSec && endSec == o.endSec;
        }

        public boolean sameDetail(Course o) {
            return room.equals(o.room) && teacher.equals(o.teacher) && weekRaw.equals(o.weekRaw);
        }
    }

    public static class Score {
        public String courseName = "", score = "", credit = "", gpa = "", teacher = "", examType = "", term = "";
    }

    public static class Exam {
        public String courseName = "", name = "", timeRaw = "", date = "", start = "", end = "",
                room = "", campus = "", type = "", seat = "", credit = "";
    }

    public static class Notice {
        public String title = "", url = "";
        public boolean matched;
    }
}
