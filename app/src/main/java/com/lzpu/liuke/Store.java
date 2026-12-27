package com.lzpu.liuke;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** 本地 SQLite 缓存 + Android Keystore AES-GCM 加密凭据，所有数据只存本机。 */
public class Store extends SQLiteOpenHelper {
    private static final String DB_NAME = "liuke.db";
    private static final int DB_VERSION = 1;
    private static final String ALIAS = "liuke_cred_key";
    private final SharedPreferences prefs;

    public Store(Context ctx) {
        super(ctx.getApplicationContext(), DB_NAME, null, DB_VERSION);
        prefs = ctx.getApplicationContext().getSharedPreferences("liuke_prefs", Context.MODE_PRIVATE);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE courses (id INTEGER PRIMARY KEY AUTOINCREMENT, term TEXT, day INTEGER, "
                + "start_sec INTEGER, end_sec INTEGER, name TEXT, teacher TEXT, room TEXT, "
                + "week_raw TEXT, weeks TEXT, credit TEXT, course_id TEXT)");
        db.execSQL("CREATE TABLE scores (id INTEGER PRIMARY KEY AUTOINCREMENT, term TEXT, course_name TEXT, "
                + "score TEXT, credit TEXT, gpa TEXT, teacher TEXT, exam_type TEXT)");
        db.execSQL("CREATE TABLE exams (id INTEGER PRIMARY KEY AUTOINCREMENT, term TEXT, kcmc TEXT, ksmc TEXT, "
                + "kssj TEXT, date TEXT, start_time TEXT, end_time TEXT, cdmc TEXT, cdxqmc TEXT, ksfs TEXT, "
                + "xf TEXT, zwh TEXT)");
        db.execSQL("CREATE TABLE notices (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, url TEXT, matched INTEGER)");
        db.execSQL("CREATE TABLE changes (id INTEGER PRIMARY KEY AUTOINCREMENT, term TEXT, kind TEXT, "
                + "title TEXT, detail TEXT, created_at INTEGER)");
        db.execSQL("CREATE TABLE meta (k TEXT PRIMARY KEY, v TEXT)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) { }

    // ---------- 设置 ----------
    public void saveSettings(String username, String password) {
        prefs.edit().putString("username", username).putString("enc_password", encrypt(password)).apply();
    }

    public String getUsername() { return prefs.getString("username", ""); }

    public String getPassword() {
        String enc = prefs.getString("enc_password", "");
        return enc.isEmpty() ? "" : decrypt(enc);
    }

    public boolean hasSavedLogin() {
        return !getUsername().isEmpty() && !getPassword().isEmpty();
    }

    public void clearCredentials() {
        prefs.edit().remove("username").remove("enc_password").apply();
    }

    /** 姓名与学号用于“我的”，与登录表单、密码分开存放。 */
    public String studentNumber() {
        String saved = prefs.getString("enc_student_no", "");
        return saved.isEmpty() ? "" : PortalClient.studentNumber(decrypt(saved));
    }

    public void saveStudentProfile(String studentName, String studentNo) {
        String number = PortalClient.studentNumber(studentNo);
        String old = studentNumber();
        SharedPreferences.Editor change = prefs.edit();
        if (!number.isEmpty() && !number.equals(old)) {
            change.putString("enc_student_no", encrypt(number));
            if (studentName.isEmpty()) change.remove("name");
        }
        if (!studentName.isEmpty()) {
            if (number.isEmpty() && !studentName.equals(prefStr("name", ""))) change.remove("enc_student_no");
            change.putString("name", studentName);
        }
        change.apply();
    }

    public void clearStudentProfile() {
        prefs.edit().remove("enc_student_no").remove("name").apply();
    }

    /** 登录成功后在本机加密保存教务会话。 */
    public void saveCookies(String cookies) {
        prefs.edit().putString("enc_cookies", encrypt(cookies)).apply();
    }

    public String getCookies() {
        String enc = prefs.getString("enc_cookies", "");
        if (enc.isEmpty()) return "";
        try {
            return decrypt(enc);
        } catch (Exception e) {
            return "";
        }
    }

    public boolean hasCookies() {
        return !getCookies().isEmpty();
    }

    public void clearCookies() {
        prefs.edit().remove("enc_cookies").remove("enc_student_no").remove("name").apply();
    }

    public boolean prefBool(String key, boolean def) { return prefs.getBoolean(key, def); }

    public void setPrefBool(String key, boolean v) { prefs.edit().putBoolean(key, v).apply(); }

    public String prefStr(String key, String def) { return prefs.getString(key, def); }

    public void setPrefStr(String key, String v) { prefs.edit().putString(key, v).apply(); }

    public long prefLong(String key, long def) { return prefs.getLong(key, def); }

    public void setPrefLong(String key, long v) { prefs.edit().putLong(key, v).apply(); }

    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.getKey(ALIAS, null) == null) {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(false)
                    .build());
            kg.generateKey();
        }
        return (SecretKey) ks.getKey(ALIAS, null);
    }

    private String encrypt(String plain) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] data = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + data.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(data, 0, out, iv.length, data.length);
            return Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Exception e) {
            Log.w("LiuKe", "encrypt failed", e);
            return "";
        }
    }

    private String decrypt(String encoded) {
        try {
            byte[] raw = Base64.decode(encoded, Base64.NO_WRAP);
            byte[] iv = new byte[12];
            byte[] data = new byte[raw.length - 12];
            System.arraycopy(raw, 0, iv, 0, 12);
            System.arraycopy(raw, 12, data, 0, data.length);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(c.doFinal(data), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.w("LiuKe", "decrypt failed", e);
            return "";
        }
    }

    // 主界面与桌面组件使用同一个学期起点。旧版保存过错误的默认值，只迁移一次。
    public Calendar semesterStart(String[] term) {
        String key = "week1_" + term[2];
        String saved = prefStr(key, "");
        if ("2026-2027-1".equals(term[2]) && !prefBool("calendar_2026_autumn_v2", false)) {
            SharedPreferences.Editor change = prefs.edit();
            if ("2026-09-07".equals(saved)) {
                saved = Logic.fmtDate(Logic.defaultWeek1(term[0], term[1]));
                change.putString(key, saved);
            }
            change.putBoolean("calendar_2026_autumn_v2", true).apply();
        }
        Calendar first = Logic.parseDate(saved);
        return first == null ? Logic.defaultWeek1(term[0], term[1]) : first;
    }

    public int semesterLength(String term, Calendar start) {
        int manual = (int) prefLong("term_weeks_" + term, 0);
        if (manual > 0 && manual <= 30) return manual;
        int length = 20;
        for (PortalClient.Course c : loadCourses(term)) {
            for (int n : c.weeks) if (n <= 30) length = Math.max(length, n);
        }
        for (PortalClient.Exam e : loadExams(term)) {
            Calendar date = Logic.parseDate(e.date);
            if (date != null) length = Math.max(length, Logic.teachingWeek(start, date, 30));
        }
        return length;
    }

    // ---------- 课程 ----------
    public void saveCourses(String term, List<PortalClient.Course> courses) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("courses", "term=?", new String[]{term});
            for (PortalClient.Course c : courses) {
                db.execSQL("INSERT INTO courses (term,day,start_sec,end_sec,name,teacher,room,week_raw,weeks,credit,course_id) "
                                + "VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{term, c.day, c.startSec, c.endSec, c.name, c.teacher, c.room,
                                c.weekRaw, weeksJson(c.weeks), c.credit, c.courseId});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static String weeksJson(List<Integer> weeks) {
        JSONArray a = new JSONArray();
        for (int w : weeks) a.put(w);
        return a.toString();
    }

    private static List<Integer> weeksFromJson(String s) {
        List<Integer> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(s);
            for (int i = 0; i < a.length(); i++) out.add(a.getInt(i));
        } catch (Exception ignored) { }
        return out;
    }

    public List<PortalClient.Course> loadCourses(String term) {
        List<PortalClient.Course> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT day,start_sec,end_sec,name,teacher,room,week_raw,weeks,credit,course_id FROM courses WHERE term=?",
                new String[]{term})) {
            while (c.moveToNext()) {
                PortalClient.Course x = new PortalClient.Course();
                x.day = c.getInt(0);
                x.startSec = c.getInt(1);
                x.endSec = c.getInt(2);
                x.name = c.getString(3);
                x.teacher = c.getString(4);
                x.room = c.getString(5);
                x.weekRaw = c.getString(6);
                x.weeks = weeksFromJson(c.getString(7));
                x.credit = c.getString(8);
                x.courseId = c.getString(9);
                out.add(x);
            }
        }
        return out;
    }

    // ---------- 成绩 ----------
    public void saveScores(String term, List<PortalClient.Score> scores) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("scores", "term=?", new String[]{term});
            for (PortalClient.Score s : scores) {
                db.execSQL("INSERT INTO scores (term,course_name,score,credit,gpa,teacher,exam_type) VALUES (?,?,?,?,?,?,?)",
                        new Object[]{term, s.courseName, s.score, s.credit, s.gpa, s.teacher, s.examType});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public List<PortalClient.Score> loadScores() {
        List<PortalClient.Score> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT course_name,score,credit,gpa,teacher,exam_type FROM scores ORDER BY id ASC", null)) {
            while (c.moveToNext()) {
                PortalClient.Score s = new PortalClient.Score();
                s.courseName = c.getString(0);
                s.score = c.getString(1);
                s.credit = c.getString(2);
                s.gpa = c.getString(3);
                s.teacher = c.getString(4);
                s.examType = c.getString(5);
                out.add(s);
            }
        }
        return out;
    }

    // ---------- 考试 ----------
    public void saveExams(String term, List<PortalClient.Exam> exams) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("exams", "term=?", new String[]{term});
            for (PortalClient.Exam e : exams) {
                db.execSQL("INSERT INTO exams (term,kcmc,ksmc,kssj,date,start_time,end_time,cdmc,cdxqmc,ksfs,xf,zwh) "
                                + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{term, e.courseName, e.name, e.timeRaw, e.date, e.start, e.end,
                                e.room, e.campus, e.type, e.credit, e.seat});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public List<PortalClient.Exam> loadExams(String term) {
        List<PortalClient.Exam> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT kcmc,ksmc,kssj,date,start_time,end_time,cdmc,cdxqmc,ksfs,xf,zwh FROM exams WHERE term=?",
                new String[]{term})) {
            while (c.moveToNext()) {
                PortalClient.Exam e = new PortalClient.Exam();
                e.courseName = c.getString(0);
                e.name = c.getString(1);
                e.timeRaw = c.getString(2);
                e.date = c.getString(3);
                e.start = c.getString(4);
                e.end = c.getString(5);
                e.room = c.getString(6);
                e.campus = c.getString(7);
                e.type = c.getString(8);
                e.credit = c.getString(9);
                e.seat = c.getString(10);
                out.add(e);
            }
        }
        return out;
    }

    // ---------- 通知 ----------
    public void saveNotices(List<PortalClient.Notice> notices) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("notices", null, null);
            for (PortalClient.Notice n : notices) {
                db.execSQL("INSERT INTO notices (title,url,matched) VALUES (?,?,?)",
                        new Object[]{n.title, n.url, n.matched ? 1 : 0});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public List<PortalClient.Notice> loadNotices(boolean matchedOnly) {
        List<PortalClient.Notice> out = new ArrayList<>();
        String sql = "SELECT title,url,matched FROM notices "
                + (matchedOnly ? "WHERE matched=1 " : "") + "ORDER BY matched DESC, id DESC";
        try (Cursor c = getReadableDatabase().rawQuery(sql, null)) {
            while (c.moveToNext()) {
                PortalClient.Notice n = new PortalClient.Notice();
                n.title = c.getString(0);
                n.url = c.getString(1);
                n.matched = c.getInt(2) == 1;
                out.add(n);
            }
        }
        return out;
    }

    // ---------- 基准与调课记录 ----------
    public String getBaseline(String term) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT v FROM meta WHERE k=?", new String[]{"baseline_" + term})) {
            return c.moveToNext() ? c.getString(0) : "";
        }
    }

    public void setBaseline(String term, String payload) {
        getWritableDatabase().execSQL("INSERT OR REPLACE INTO meta (k,v) VALUES (?,?)",
                new Object[]{"baseline_" + term, payload});
    }

    public void addChange(String term, String kind, String title, String detail) {
        ContentValues v = new ContentValues();
        v.put("term", term);
        v.put("kind", kind);
        v.put("title", title);
        v.put("detail", detail);
        v.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insert("changes", null, v);
    }

    public List<String[]> loadChanges() {
        List<String[]> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT kind,title,detail,created_at FROM changes ORDER BY id DESC LIMIT 100", null)) {
            while (c.moveToNext()) {
                out.add(new String[]{c.getString(0), c.getString(1), c.getString(2), String.valueOf(c.getLong(3))});
            }
        }
        return out;
    }

    public void clearChanges() {
        getWritableDatabase().delete("changes", null, null);
    }

    public int[] counts() {
        int[] out = new int[3];
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT (SELECT COUNT(*) FROM courses),(SELECT COUNT(*) FROM exams),(SELECT COUNT(*) FROM scores)", null)) {
            if (c.moveToNext()) {
                out[0] = c.getInt(0);
                out[1] = c.getInt(1);
                out[2] = c.getInt(2);
            }
        }
        return out;
    }

    public void clearCache() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("courses", null, null);
            db.delete("scores", null, null);
            db.delete("exams", null, null);
            db.delete("notices", null, null);
            db.delete("changes", null, null);
            db.delete("meta", null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public static String coursesJson(List<PortalClient.Course> courses) {
        JSONArray arr = new JSONArray();
        for (PortalClient.Course c : courses) {
            JSONObject o = new JSONObject();
            try {
                o.put("d", c.day);
                o.put("s", c.startSec);
                o.put("e", c.endSec);
                o.put("n", c.name);
                o.put("t", c.teacher);
                o.put("r", c.room);
                o.put("w", c.weekRaw);
            } catch (Exception ignored) { }
            arr.put(o);
        }
        return arr.toString();
    }

    public static List<PortalClient.Course> coursesFromJson(String json) {
        List<PortalClient.Course> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                PortalClient.Course c = new PortalClient.Course();
                c.day = o.getInt("d");
                c.startSec = o.getInt("s");
                c.endSec = o.getInt("e");
                c.name = o.optString("n");
                c.teacher = o.optString("t");
                c.room = o.optString("r");
                c.weekRaw = o.optString("w");
                out.add(c);
            }
        } catch (Exception ignored) { }
        return out;
    }
}
