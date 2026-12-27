package com.lzpu.liuke;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** 桌面小组件：今日课表 + 下一节课（TodayCourse 没有的能力，也是柳课的差异化之一）。 */
public class TodayWidget extends AppWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        RemoteViews rv = build(context);
        for (int id : appWidgetIds) appWidgetManager.updateAppWidget(id, rv);
    }

    public static void refresh(Context context) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            int[] ids = mgr.getAppWidgetIds(new ComponentName(context, TodayWidget.class));
            if (ids == null || ids.length == 0) return;
            RemoteViews rv = build(context);
            for (int id : ids) mgr.updateAppWidget(id, rv);
        } catch (Exception ignored) { }
    }

    private static RemoteViews build(Context ctx) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_today);
        StringBuilder sb = new StringBuilder();
        Store store = new Store(ctx);
        try {
            Calendar now = Calendar.getInstance();
            String[] t = Logic.termFor(now);
            String label = t[2];
            String w1s = store.prefStr("week1_" + label, "");
            Calendar week1 = Logic.parseDate(w1s);
            if (week1 == null) week1 = Logic.defaultWeek1(t[0], t[1]);
            int week = Logic.weekOf(week1, now);
            int dow = Logic.dayOfWeek(now);

            List<PortalClient.Course> all = store.loadCourses(label);
            List<PortalClient.Course> today = new ArrayList<>();
            for (PortalClient.Course c : all) {
                if (c.day == dow && (c.weeks.isEmpty() || c.weeks.contains(week))) today.add(c);
            }
            java.util.Collections.sort(today, new java.util.Comparator<PortalClient.Course>() {
                @Override
                public int compare(PortalClient.Course a, PortalClient.Course b) {
                    return Integer.compare(a.startSec, b.startSec);
                }
            });

            sb.append((now.get(Calendar.MONTH) + 1)).append("月").append(now.get(Calendar.DAY_OF_MONTH))
                    .append("日 ").append(Logic.WEEKDAYS[dow - 1]).append(" · 第").append(week).append("周\n");
            if (all.isEmpty()) {
                sb.append("还没有课表数据\n打开柳课登录教务并同步");
            } else if (today.isEmpty()) {
                sb.append("今天没有课");
                Logic.NextInfo ni = Logic.nextClass(all, week1, now);
                if (ni != null && ni.offsetDays > 0) {
                    sb.append("\n下一节：").append(ni.offsetDays == 1 ? "明天" : Logic.WEEKDAYS[Logic.dayOfWeek(Logic.addDays(now, ni.offsetDays)) - 1])
                            .append(" ").append(ni.course.name);
                }
            } else {
                int limit = Math.min(today.size(), 4);
                for (int i = 0; i < limit; i++) {
                    PortalClient.Course c = today.get(i);
                    sb.append(Logic.timeRange(c)).append("  ").append(c.name).append("\n");
                    if (!c.room.isEmpty()) sb.append("        ").append(c.room);
                    if (i != limit - 1) sb.append("\n");
                }
                if (today.size() > limit) sb.append("\n…共 ").append(today.size()).append(" 门课");
            }
        } catch (Exception e) {
            sb.setLength(0);
            sb.append("柳课 · 今日课表\n打开应用同步");
        } finally {
            store.close();
        }
        rv.setTextViewText(R.id.widget_text, sb.toString());
        Intent launch = new Intent(ctx, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_root, pi);
        return rv;
    }
}
