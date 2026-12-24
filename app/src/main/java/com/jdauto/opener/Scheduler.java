package com.jdauto.opener;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;

import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class Scheduler {
    private static final String SCHEDULED_FILE = "scheduled_times";

    public static void scheduleAll(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        SharedPreferences schedSp = context.getSharedPreferences(SCHEDULED_FILE, Context.MODE_PRIVATE);
        Set<String> oldTimes = new HashSet<>(schedSp.getStringSet("times", new HashSet<String>()));

        // 先取消旧闹钟
        for (String t : oldTimes) {
            PendingIntent pi = buildTriggerPi(context, t, PendingIntent.FLAG_NO_CREATE);
            if (pi != null) {
                am.cancel(pi);
                pi.cancel();
            }
        }

        Set<String> newTimes = new HashSet<>();
        if (Prefs.isEnabled(context)) {
            List<String> times = Prefs.getTimes(context);
            for (String time : times) {
                long triggerAt = nextTriggerMillis(time);
                if (triggerAt <= 0) continue;
                PendingIntent pi = buildTriggerPi(context, time, PendingIntent.FLAG_UPDATE_CURRENT);
                try {
                    if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                    } else {
                        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                    }
                    newTimes.add(time);
                } catch (SecurityException e) {
                    try {
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                        newTimes.add(time);
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        schedSp.edit().putStringSet("times", newTimes).apply();
        scheduleForest(context);
        scheduleTb(context);
    }

    private static void scheduleTb(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        SharedPreferences fSp = context.getSharedPreferences("scheduled_tb", Context.MODE_PRIVATE);
        Set<String> oldTimes = new HashSet<>(fSp.getStringSet("times", new HashSet<String>()));
        for (String t : oldTimes) {
            PendingIntent pi = buildTaskPi(context, t, "taobao", PendingIntent.FLAG_NO_CREATE);
            if (pi != null) { am.cancel(pi); pi.cancel(); }
        }
        Set<String> newTimes = new HashSet<>();
        if (Prefs.isTbEnabled(context)) {
            for (String time : Prefs.getTbTimes(context)) {
                long triggerAt = nextTriggerMillis(time);
                if (triggerAt <= 0) continue;
                PendingIntent pi = buildTaskPi(context, time, "taobao", PendingIntent.FLAG_UPDATE_CURRENT);
                try {
                    if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                    } else {
                        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                    }
                    newTimes.add(time);
                } catch (Exception ignored) {}
            }
        }
        fSp.edit().putStringSet("times", newTimes).apply();
    }

    private static PendingIntent buildTaskPi(Context context, String time, String task, int flags) {
        Intent intent = new Intent(context, TriggerReceiver.class);
        intent.setAction("com.jdauto.opener." + task + "_TRIGGER_" + time);
        intent.setData(Uri.parse("jdauto://" + task + "/" + time));
        intent.putExtra("task", task);
        intent.putExtra("time", time);
        int req = (task + time).hashCode();
        if (flags == PendingIntent.FLAG_NO_CREATE) {
            return PendingIntent.getBroadcast(context, req, intent, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        }
        return PendingIntent.getBroadcast(context, req, intent, flags | PendingIntent.FLAG_IMMUTABLE);
    }

    public static String describeNextTb(Context context) {
        if (!Prefs.isTbEnabled(context)) return "淘宝芭芭农场定时未开启";
        List<String> times = Prefs.getTbTimes(context);
        if (times.isEmpty()) return "还没添加淘宝农场时间点";
        long best = Long.MAX_VALUE;
        String bestTime = null;
        for (String t : times) {
            long ms = nextTriggerMillis(t);
            if (ms > 0 && ms < best) { best = ms; bestTime = t; }
        }
        if (bestTime == null) return "暂无有效淘宝农场时间点";
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        String bestDay = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date(best));
        return "下次淘宝农场：" + (today.equals(bestDay) ? "今天" : "明天") + " " + bestTime;
    }

    private static void scheduleForest(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        SharedPreferences fSp = context.getSharedPreferences("scheduled_forest", Context.MODE_PRIVATE);
        Set<String> oldTimes = new HashSet<>(fSp.getStringSet("times", new HashSet<String>()));

        for (String t : oldTimes) {
            PendingIntent pi = buildForestPi(context, t, PendingIntent.FLAG_NO_CREATE);
            if (pi != null) {
                am.cancel(pi);
                pi.cancel();
            }
        }

        Set<String> newTimes = new HashSet<>();
        if (Prefs.isForestEnabled(context)) {
            for (String time : Prefs.getForestTimes(context)) {
                long triggerAt = nextTriggerMillis(time);
                if (triggerAt <= 0) continue;
                PendingIntent pi = buildForestPi(context, time, PendingIntent.FLAG_UPDATE_CURRENT);
                try {
                    if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                    } else {
                        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                    }
                    newTimes.add(time);
                } catch (Exception ignored) {
                }
            }
        }
        fSp.edit().putStringSet("times", newTimes).apply();
    }

    private static PendingIntent buildForestPi(Context context, String time, int flags) {
        Intent intent = new Intent(context, TriggerReceiver.class);
        intent.setAction("com.jdauto.opener.FOREST_TRIGGER_" + time);
        intent.setData(Uri.parse("jdauto://forest/" + time));
        intent.putExtra("task", "forest");
        intent.putExtra("time", time);
        if (flags == PendingIntent.FLAG_NO_CREATE) {
            return PendingIntent.getBroadcast(context, ("F" + time).hashCode(), intent, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        }
        return PendingIntent.getBroadcast(context, ("F" + time).hashCode(), intent, flags | PendingIntent.FLAG_IMMUTABLE);
    }

    public static String describeNextForest(Context context) {
        if (!Prefs.isForestEnabled(context)) return "森林定时未开启";
        List<String> times = Prefs.getForestTimes(context);
        if (times.isEmpty()) return "还没添加森林时间点";
        long best = Long.MAX_VALUE;
        String bestTime = null;
        for (String t : times) {
            long ms = nextTriggerMillis(t);
            if (ms > 0 && ms < best) { best = ms; bestTime = t; }
        }
        if (bestTime == null) return "暂无有效森林时间点";
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        String bestDay = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date(best));
        return "下次森林任务：" + (today.equals(bestDay) ? "今天" : "明天") + " " + bestTime;
    }

    private static PendingIntent buildTriggerPi(Context context, String time, int flags) {
        Intent intent = new Intent(context, TriggerReceiver.class);
        intent.setAction("com.jdauto.opener.TRIGGER_" + time);
        intent.setData(Uri.parse("jdauto://trigger/" + time));
        intent.putExtra("time", time);
        int flag = flags | PendingIntent.FLAG_IMMUTABLE;
        if (flags == PendingIntent.FLAG_NO_CREATE) {
            return PendingIntent.getBroadcast(context, time.hashCode(), intent, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        }
        return PendingIntent.getBroadcast(context, time.hashCode(), intent, flag);
    }

    public static long nextTriggerMillis(String hhmm) {
        try {
            String[] parts = hhmm.split(":");
            int hour = Integer.parseInt(parts[0]);
            int minute = Integer.parseInt(parts[1]);
            Calendar now = Calendar.getInstance();
            Calendar next = Calendar.getInstance();
            next.set(Calendar.HOUR_OF_DAY, hour);
            next.set(Calendar.MINUTE, minute);
            next.set(Calendar.SECOND, 0);
            next.set(Calendar.MILLISECOND, 0);
            if (next.getTimeInMillis() <= now.getTimeInMillis()) {
                next.add(Calendar.DAY_OF_YEAR, 1);
            }
            return next.getTimeInMillis();
        } catch (Exception e) {
            return -1;
        }
    }

    public static String describeNext(Context context) {
        if (!Prefs.isEnabled(context)) return "定时未开启（可手动点下方按钮打开）";
        List<String> times = Prefs.getTimes(context);
        if (times.isEmpty()) return "还没添加时间点";
        long best = Long.MAX_VALUE;
        String bestTime = null;
        for (String t : times) {
            long ms = nextTriggerMillis(t);
            if (ms > 0 && ms < best) {
                best = ms;
                bestTime = t;
            }
        }
        if (bestTime == null) return "暂无有效时间点";
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        String bestDay = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date(best));
        String dayLabel = today.equals(bestDay) ? "今天" : "明天";
        return "下次触发：" + dayLabel + " " + bestTime;
    }
}
