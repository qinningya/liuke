package com.lzpu.liuke;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 柳课的全部本地计算：作息时间、周次、下一节课、考试映射、成绩统计、调课 diff。 */
public final class Logic {
    /** 柳州职业技术大学作息时间（12 节）。 */
    public static final String[][] BELL = {
            {"08:20", "09:00"}, {"09:05", "09:45"}, {"10:05", "10:45"}, {"10:50", "11:30"},
            {"11:35", "12:15"}, {"14:30", "15:10"}, {"15:15", "15:55"}, {"16:15", "16:55"},
            {"17:00", "17:40"}, {"19:30", "20:10"}, {"20:15", "20:55"}, {"21:00", "21:40"}
    };
    public static final String[] WEEKDAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private Logic() {
    }

    // ---------- 学期 ----------
    /** 返回 {xnm, xqm, label, season}。8-12 月与 1 月为秋季，2-7 月为春季。 */
    public static String[] termFor(Calendar c) {
        int y = c.get(Calendar.YEAR);
        int m = c.get(Calendar.MONTH) + 1;
        String xnm;
        String xqm;
        if (m == 1) {
            xnm = String.valueOf(y - 1);
            xqm = "3";
        } else if (m <= 7) {
            xnm = String.valueOf(y - 1);
            xqm = "12";
        } else {
            xnm = String.valueOf(y);
            xqm = "3";
        }
        String label = xnm + "-" + (Integer.parseInt(xnm) + 1) + ("3".equals(xqm) ? "-1" : "-2");
        return new String[]{xnm, xqm, label, "3".equals(xqm) ? "秋" : "春"};
    }

    /** 已校准的学期按校历起算，其他学期仍可手动设定第 1 周。 */
    public static Calendar defaultWeek1(String xnm, String xqm) {
        // 2026-12-21 到 12-27 是第 17 周，故第 1 周从 8 月 31 日起算。
        if ("2026".equals(xnm) && "3".equals(xqm)) return parseDate("2026-08-31");
        Calendar c = Calendar.getInstance();
        c.clear();
        if ("3".equals(xqm)) {
            c.set(Integer.parseInt(xnm), Calendar.SEPTEMBER, 1);
        } else {
            c.set(Integer.parseInt(xnm) + 1, Calendar.MARCH, 1);
        }
        while (c.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) c.add(Calendar.DAY_OF_MONTH, 1);
        return c;
    }

    // ---------- 日期 ----------
    public static Calendar parseDate(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
            f.setLenient(false);
            Date d = f.parse(s.trim());
            Calendar c = Calendar.getInstance();
            c.setTime(d);
            c.set(Calendar.HOUR_OF_DAY, 0);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            return c;
        } catch (Exception e) {
            return null;
        }
    }

    public static String fmtDate(Calendar c) {
        return String.format(Locale.ROOT, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    public static Calendar addDays(Calendar c, int days) {
        Calendar n = (Calendar) c.clone();
        n.add(Calendar.DAY_OF_MONTH, days);
        return n;
    }

    public static int daysBetween(Calendar a, Calendar b) {
        Calendar x = startOfDay(a), y = startOfDay(b);
        return (int) Math.round((y.getTimeInMillis() - x.getTimeInMillis()) / 86400000.0);
    }

    static Calendar startOfDay(Calendar c) {
        Calendar n = (Calendar) c.clone();
        n.set(Calendar.HOUR_OF_DAY, 0);
        n.set(Calendar.MINUTE, 0);
        n.set(Calendar.SECOND, 0);
        n.set(Calendar.MILLISECOND, 0);
        return n;
    }

    public static String fmtMd(Calendar c) {
        return (c.get(Calendar.MONTH) + 1) + "月" + c.get(Calendar.DAY_OF_MONTH) + "日";
    }

    public static String fmMdSlash(Calendar c) {
        return (c.get(Calendar.MONTH) + 1) + "/" + c.get(Calendar.DAY_OF_MONTH);
    }

    /** 周一=1 … 周日=7 */
    public static int dayOfWeek(Calendar c) {
        int d = c.get(Calendar.DAY_OF_WEEK);
        return d == Calendar.SUNDAY ? 7 : d - 1;
    }

    public static String weekdayOf(Calendar c) {
        return WEEKDAYS[dayOfWeek(c) - 1];
    }

    // ---------- 周次 ----------
    public static int weekOf(Calendar week1, Calendar day) {
        int d = daysBetween(week1, day);
        if (d < 0) return 1;
        return d / 7 + 1;
    }

    /** 0 表示不在教学周内，避免假期把首周或末周误标成今天。 */
    public static int teachingWeek(Calendar start, Calendar date, int limit) {
        int days = daysBetween(start, date);
        return days < 0 || days >= 7 * limit ? 0 : days / 7 + 1;
    }

    public static Calendar mondayOf(Calendar week1, int week) {
        return addDays(week1, (week - 1) * 7);
    }

    public static String weekRangeText(Calendar week1, int week) {
        Calendar mon = mondayOf(week1, week);
        Calendar sun = addDays(mon, 6);
        return fmtMd(mon) + " – " + fmtMd(sun);
    }

    // ---------- 作息 ----------
    public static int minutes(String hhmm) {
        if (hhmm == null) return -1;
        String[] p = hhmm.trim().split(":");
        if (p.length != 2) return -1;
        try {
            return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
        } catch (Exception e) {
            return -1;
        }
    }

    public static int bellStartMin(int sec) {
        if (sec < 1 || sec > 12) return -1;
        return minutes(BELL[sec - 1][0]);
    }

    public static int bellEndMin(int sec) {
        if (sec < 1 || sec > 12) return -1;
        return minutes(BELL[sec - 1][1]);
    }

    public static int courseStart(PortalClient.Course c) {
        return bellStartMin(c.startSec);
    }

    public static int courseEnd(PortalClient.Course c) {
        return bellEndMin(c.endSec);
    }

    public static String secLabel(PortalClient.Course c) {
        return c.startSec == c.endSec ? "第" + c.startSec + "节" : "第" + c.startSec + "-" + c.endSec + "节";
    }

    public static String timeRange(PortalClient.Course c) {
        if (c.startSec < 1 || c.startSec > 12 || c.endSec < 1 || c.endSec > 12) return "";
        return BELL[c.startSec - 1][0] + "–" + BELL[c.endSec - 1][1];
    }

    public static String dayLabel(int day) {
        return WEEKDAYS[Math.max(1, Math.min(7, day)) - 1];
    }

    // ---------- 下一节 / 正在上 ----------
    public static class NextInfo {
        public boolean current;
        public int offsetDays;
        public PortalClient.Course course;
        public int startMin, endMin;
    }

    public static NextInfo nextClass(List<PortalClient.Course> all, Calendar week1, Calendar now, int limit) {
        int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        NextInfo current = null, next = null;
        for (int off = 0; off <= 7; off++) {
            Calendar day = addDays(now, off);
            int w = teachingWeek(week1, day, limit);
            if (w == 0) continue;
            int dow = dayOfWeek(day);
            for (PortalClient.Course c : all) {
                if (c.day != dow) continue;
                if (!c.weeks.isEmpty() && !c.weeks.contains(w)) continue;
                int s = courseStart(c), e = courseEnd(c);
                if (s < 0 || e < 0) continue;
                if (off == 0 && e <= nowMin) continue;
                if (off == 0 && s <= nowMin && nowMin < e) {
                    if (current == null || e < current.endMin) {
                        NextInfo ni = new NextInfo();
                        ni.current = true;
                        ni.offsetDays = 0;
                        ni.course = c;
                        ni.startMin = s;
                        ni.endMin = e;
                        current = ni;
                    }
                } else {
                    if (next == null || off < next.offsetDays || (off == next.offsetDays && s < next.startMin)) {
                        NextInfo ni = new NextInfo();
                        ni.offsetDays = off;
                        ni.course = c;
                        ni.startMin = s;
                        ni.endMin = e;
                        next = ni;
                    }
                }
            }
            if (off == 0 && current != null) break;
            if (next != null && next.offsetDays <= off) break;
        }
        return current != null ? current : next;
    }

    // ---------- 考试 ----------
    public static class ExamSlot {
        public int day, startSec, endSec;
        public String courseName, time, room;
        public PortalClient.Exam exam;
    }

    /** 把考试按日期与起止时间映射到某一周的星期与节次。 */
    public static ExamSlot examSlot(Calendar week1, int week, PortalClient.Exam e) {
        Calendar d = parseDate(e.date);
        if (d == null) return null;
        int sm = minutes(e.start), em = minutes(e.end);
        if (sm < 0 || em < 0) return null;
        int off = daysBetween(mondayOf(week1, week), d);
        if (off < 0 || off > 6) return null;
        if (sm > bellEndMin(12)) return null;
        int startSec = 12, endSec = 12;
        for (int i = 1; i <= 12; i++) {
            if (bellEndMin(i) >= sm) {
                startSec = i;
                break;
            }
        }
        for (int i = 12; i >= 1; i--) {
            if (bellStartMin(i) <= em) {
                endSec = i;
                break;
            }
        }
        if (endSec < startSec) endSec = startSec;
        ExamSlot s = new ExamSlot();
        s.day = off + 1;
        s.startSec = startSec;
        s.endSec = endSec;
        s.courseName = e.courseName;
        s.time = e.start + "–" + e.end;
        s.room = e.room;
        s.exam = e;
        return s;
    }

    public static boolean examPast(PortalClient.Exam e, Calendar today) {
        Calendar d = parseDate(e.date);
        if (d == null) return false;
        int days = daysBetween(today, d);
        if (days != 0) return days < 0;
        int end = minutes(e.end);
        return end >= 0 && today.get(Calendar.HOUR_OF_DAY) * 60 + today.get(Calendar.MINUTE) >= end;
    }

    public static void sortExams(List<PortalClient.Exam> list, final boolean ascending) {
        Collections.sort(list, new Comparator<PortalClient.Exam>() {
            @Override
            public int compare(PortalClient.Exam a, PortalClient.Exam b) {
                boolean ea = a.date == null || a.date.isEmpty();
                boolean eb = b.date == null || b.date.isEmpty();
                if (ea && eb) return 0;
                if (ea) return 1;
                if (eb) return -1;
                int c = (a.date + " " + a.start).compareTo(b.date + " " + b.start);
                return ascending ? c : -c;
            }
        });
    }

    public static int daysUntil(Calendar today, PortalClient.Exam e) {
        Calendar d = parseDate(e.date);
        if (d == null) return Integer.MIN_VALUE;
        return daysBetween(startOfDay(today), d);
    }

    // ---------- 成绩 ----------
    public static class GradeStats {
        public boolean hasAvg, hasGpa;
        public double weightedAvg, avgGpa;
        public double totalCredits, passedCredits;
        public int passedCount, failedCount, numericCount;
        public int[] dist = new int[5]; // 90+ / 80-89 / 70-79 / 60-69 / <60
    }

    private static final Pattern NUM_ONLY = Pattern.compile("^\\d{1,3}(?:\\.\\d+)?$");
    private static final Pattern FIRST_NUM = Pattern.compile("\\d+(?:\\.\\d+)?");

    public static double numericScore(String s) {
        if (s == null) return Double.NaN;
        String t = s.trim();
        if (!NUM_ONLY.matcher(t).matches()) return Double.NaN;
        try {
            return Double.parseDouble(t);
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    public static double firstNum(String s) {
        if (s == null) return Double.NaN;
        Matcher m = FIRST_NUM.matcher(s);
        if (!m.find()) return Double.NaN;
        try {
            return Double.parseDouble(m.group());
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    public static boolean isPassText(String s) {
        if (s == null || s.trim().isEmpty()) return false;
        String t = s.trim();
        if (t.contains("不及格") || t.contains("不合格") || t.contains("未通过")
                || t.contains("缺考") || t.contains("作弊") || t.contains("缓考")) return false;
        return t.contains("及格") || t.contains("合格") || t.contains("通过")
                || t.contains("优秀") || t.contains("良好") || t.contains("中等");
    }

    public static GradeStats gradeStats(List<PortalClient.Score> list) {
        GradeStats g = new GradeStats();
        double scoreW = 0, creditW = 0, gpaW = 0, gpaC = 0, scoreSum = 0, gpaSum = 0;
        int gpaN = 0;
        for (PortalClient.Score s : list) {
            double credit = firstNum(s.credit);
            boolean hasCredit = !Double.isNaN(credit) && credit > 0;
            if (hasCredit) g.totalCredits += credit;
            String sc = s.score == null ? "" : s.score.trim();
            if (!sc.isEmpty()) {
                double v = numericScore(sc);
                boolean passed;
                if (!Double.isNaN(v)) {
                    g.numericCount++;
                    scoreSum += v;
                    if (hasCredit) {
                        scoreW += v * credit;
                        creditW += credit;
                    }
                    passed = v >= 60;
                    int idx = v >= 90 ? 0 : v >= 80 ? 1 : v >= 70 ? 2 : v >= 60 ? 3 : 4;
                    g.dist[idx]++;
                } else {
                    passed = isPassText(sc);
                }
                if (passed) {
                    g.passedCount++;
                    if (hasCredit) g.passedCredits += credit;
                } else {
                    g.failedCount++;
                }
            }
            double gp = firstNum(s.gpa);
            if (!Double.isNaN(gp)) {
                gpaN++;
                gpaSum += gp;
                if (hasCredit) {
                    gpaW += gp * credit;
                    gpaC += credit;
                }
            }
        }
        if (g.numericCount > 0) {
            g.hasAvg = true;
            g.weightedAvg = creditW > 0 ? scoreW / creditW : scoreSum / g.numericCount;
        }
        if (gpaN > 0) {
            g.hasGpa = true;
            g.avgGpa = gpaC > 0 ? gpaW / gpaC : gpaSum / gpaN;
        }
        return g;
    }

    public static String termName(String raw) {
        if (raw == null) return "";
        if (raw.endsWith("-3")) return raw.substring(0, Math.max(0, raw.length() - 2)) + " 秋";
        if (raw.endsWith("-12")) return raw.substring(0, Math.max(0, raw.length() - 3)) + " 春";
        return raw;
    }

    // ---------- 调课 diff ----------
    public static String courseKey(PortalClient.Course c) {
        return c.day + "|" + c.startSec + "|" + c.endSec + "|" + c.name + "|" + c.weekRaw;
    }

    public static String describeCourse(PortalClient.Course c) {
        StringBuilder sb = new StringBuilder();
        sb.append(dayLabel(c.day)).append(" ").append(secLabel(c)).append(" ").append(timeRange(c));
        if (!c.room.isEmpty()) sb.append(" · ").append(c.room);
        if (!c.teacher.isEmpty()) sb.append(" · ").append(c.teacher);
        if (!c.weekRaw.isEmpty()) sb.append(" · ").append(c.weekRaw);
        return sb.toString();
    }

    private static String orDash(String s) {
        return s == null || s.isEmpty() ? "未填" : s;
    }

    /** 返回 {kind, title, detail} 列表；kind = added / modified / removed。 */
    public static List<String[]> diffCourses(List<PortalClient.Course> oldList, List<PortalClient.Course> newList) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        Map<String, PortalClient.Course> oldByKey = new LinkedHashMap<>();
        Map<String, PortalClient.Course> newByKey = new LinkedHashMap<>();
        for (PortalClient.Course c : oldList) oldByKey.put(courseKey(c), c);
        for (PortalClient.Course c : newList) newByKey.put(courseKey(c), c);

        java.util.Set<String> usedOld = new java.util.HashSet<>();
        // 1) 同一时间地点的课程：比较教室 / 教师 / 周次
        for (PortalClient.Course c : newList) {
            String k = courseKey(c);
            PortalClient.Course o = oldByKey.get(k);
            if (o == null) continue;
            usedOld.add(k);
            java.util.List<String> d = new java.util.ArrayList<>();
            if (!o.room.equals(c.room)) d.add("教室 " + orDash(o.room) + " → " + orDash(c.room));
            if (!o.teacher.equals(c.teacher)) d.add("教师 " + orDash(o.teacher) + " → " + orDash(c.teacher));
            if (!d.isEmpty()) out.add(new String[]{"modified", "课程调整：" + c.name, join(d, "；")});
        }
        // 2) 同一门课换了时间：报告为调整
        for (PortalClient.Course c : newList) {
            String k = courseKey(c);
            if (newByKey.containsKey(k) && oldByKey.containsKey(k)) continue;
            if (oldByKey.containsKey(k)) continue;
            PortalClient.Course match = null;
            String matchKey = null;
            for (PortalClient.Course o : oldList) {
                String ok = courseKey(o);
                if (usedOld.contains(ok)) continue;
                if (o.name.equals(c.name)) {
                    match = o;
                    matchKey = ok;
                    break;
                }
            }
            if (match != null) {
                usedOld.add(matchKey);
                StringBuilder sb = new StringBuilder();
                if (match.day != c.day) sb.append("星期 ").append(dayLabel(match.day)).append(" → ").append(dayLabel(c.day));
                if (match.startSec != c.startSec || match.endSec != c.endSec) {
                    if (sb.length() > 0) sb.append("；");
                    sb.append("节次 ").append(secLabel(match)).append(" → ").append(secLabel(c));
                }
                if (!match.room.equals(c.room)) {
                    if (sb.length() > 0) sb.append("；");
                    sb.append("教室 ").append(orDash(match.room)).append(" → ").append(orDash(c.room));
                }
                if (!match.weekRaw.equals(c.weekRaw)) {
                    if (sb.length() > 0) sb.append("；");
                    sb.append("周次 ").append(orDash(match.weekRaw)).append(" → ").append(orDash(c.weekRaw));
                }
                if (sb.length() == 0) sb.append("时间调整");
                out.add(new String[]{"modified", "课程调整：" + c.name, sb.toString()});
            } else {
                out.add(new String[]{"added", "新增课程：" + c.name, describeCourse(c)});
            }
        }
        // 3) 旧课表有、新课表没有：取消
        for (PortalClient.Course o : oldList) {
            String ok = courseKey(o);
            if (usedOld.contains(ok)) continue;
            if (newByKey.containsKey(ok)) continue;
            out.add(new String[]{"removed", "取消课程：" + o.name, describeCourse(o)});
        }
        return out;
    }

    private static String join(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(p);
        }
        return sb.toString();
    }

    public static int colorIndex(String name) {
        if (name == null) return 0;
        return Math.floorMod(name.hashCode(), 6);
    }

    /** 比较形如 1.2.0 / v1.10.3 的版本号：a>b 返回 1，a<b 返回 -1，相等返回 0。 */
    public static int compareVersion(String a, String b) {
        String[] x = (a == null ? "" : a).replaceAll("[^0-9.]", "").split("\\.");
        String[] y = (b == null ? "" : b).replaceAll("[^0-9.]", "").split("\\.");
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int xi = 0, yi = 0;
            try { if (i < x.length && !x[i].isEmpty()) xi = Integer.parseInt(x[i]); } catch (Exception ignored) { }
            try { if (i < y.length && !y[i].isEmpty()) yi = Integer.parseInt(y[i]); } catch (Exception ignored) { }
            if (xi != yi) return xi > yi ? 1 : -1;
        }
        return 0;
    }
}
