package com.lzpu.liuke;

import java.util.Calendar;

/** Run after assembleDebug. These checks do not contact the school. */
public final class RegressionCheck {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void checkCalendar() {
        Calendar first = Logic.defaultWeek1("2026", "3");
        check("2026-08-31".equals(Logic.fmtDate(first)), "Autumn term start");
        for (int offset = -7; offset < 147; offset++) {
            Calendar day = Logic.addDays(first, offset);
            int week = Logic.teachingWeek(first, day, 20);
            int expected = offset < 0 || offset >= 140 ? 0 : offset / 7 + 1;
            check(week == expected, "Teaching week on " + Logic.fmtDate(day));
            if (week == 0) continue;
            Calendar monday = Logic.mondayOf(first, week);
            check(Logic.dayOfWeek(monday) == 1, "Week must start on Monday");
            check(Logic.daysBetween(monday, day) == Logic.dayOfWeek(day) - 1, "Day column");
        }
        check(Logic.teachingWeek(first, Logic.parseDate("2026-12-27"), 20) == 17, "December 27");
        check(Logic.teachingWeek(first, Logic.parseDate("2027-01-01"), 20) == 18, "New year");
        check(Logic.teachingWeek(first, Logic.parseDate("2027-01-18"), 21) == 21, "Extended term");

        PortalClient.Exam exam = new PortalClient.Exam();
        exam.date = "2027-01-07";
        exam.start = "09:00";
        exam.end = "11:00";
        check(Logic.examSlot(first, 18, exam) == null, "Exam in wrong week");
        check(Logic.examSlot(first, 19, exam).day == 4, "Thursday exam");
        Calendar now = Logic.parseDate(exam.date);
        now.set(Calendar.HOUR_OF_DAY, 10);
        check(!Logic.examPast(exam, now), "Ongoing exam");
        now.set(Calendar.HOUR_OF_DAY, 11);
        check(Logic.examPast(exam, now), "Completed exam");
    }

    private static void checkNotices() {
        String path = "xwck_ckXw.html?xwbh=example";
        String expected = PortalClient.PORTAL + "/xtgl/" + path;
        for (String prefix : new String[]{"", "xtgl/", "/xtgl/", PortalClient.PORTAL + "/xtgl/xtgl/"}) {
            check(expected.equals(PortalClient.noticeUrl(prefix + path)), "Notice URL " + prefix);
        }
        for (String invalid : new String[]{"", "#", "file:///example", "https://lzzy.net.example.org/"}) {
            check(PortalClient.noticeUrl(invalid).isEmpty(), "Unsupported notice link");
        }
    }

    public static void main(String[] args) {
        checkCalendar();
        checkNotices();
        check("00123456789".equals(PortalClient.studentNumber(" 00123456789 ")), "Leading zeros");
        check(PortalClient.studentNumber("***6789").isEmpty(), "Masked student number");
        System.out.println("All offline checks passed.");
    }
}
