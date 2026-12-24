package com.jdauto.opener;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

public class Prefs {
    private static final String FILE = "jd_auto_prefs";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PACKAGE = "package_name";
    private static final String KEY_TIMES = "times";
    private static final String KEY_LAST_FIRE = "last_fire_desc";
    private static final String KEY_AUTO_BEAN = "auto_bean";
    private static final String KEY_NAV_DEADLINE = "nav_deadline";
    private static final String KEY_NAV_PHASE = "nav_phase";
    private static final String KEY_NAV_CLICK_AT = "nav_click_at";
    private static final String KEY_NAV_FALLBACKS = "nav_fallbacks";
    private static final String KEY_FOREST_ENABLED = "forest_enabled";
    private static final String KEY_FOREST_TIMES = "forest_times";
    private static final String KEY_FOREST_STATUS = "forest_status";
    private static final String KEY_TB_ENABLED = "tb_enabled";
    private static final String KEY_TB_TIMES = "tb_times";
    private static final String KEY_TB_STATUS = "tb_status";

    public static final String DEFAULT_PKG = "com.jingdong.app.mall";

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context c) {
        return sp(c).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context c, boolean enabled) {
        sp(c).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static String getPackageName(Context c) {
        String p = sp(c).getString(KEY_PACKAGE, DEFAULT_PKG);
        return (p == null || p.trim().isEmpty()) ? DEFAULT_PKG : p.trim();
    }

    public static void setPackageName(Context c, String pkg) {
        sp(c).edit().putString(KEY_PACKAGE, pkg == null ? DEFAULT_PKG : pkg.trim()).apply();
    }

    public static List<String> getTimes(Context c) {
        String raw = sp(c).getString(KEY_TIMES, "");
        TreeSet<String> set = new TreeSet<>();
        if (raw != null && !raw.isEmpty()) {
            for (String item : raw.split(",")) {
                String t = item.trim();
                if (t.matches("\\d{2}:\\d{2}")) {
                    set.add(t);
                }
            }
        }
        return new ArrayList<>(set);
    }

    public static void setTimes(Context c, List<String> times) {
        TreeSet<String> set = new TreeSet<>(times);
        StringBuilder sb = new StringBuilder();
        for (String t : set) {
            if (sb.length() > 0) sb.append(",");
            sb.append(t);
        }
        sp(c).edit().putString(KEY_TIMES, sb.toString()).apply();
    }

    public static void addTime(Context c, int hour, int minute) {
        List<String> list = getTimes(c);
        String t = String.format(java.util.Locale.US, "%02d:%02d", hour, minute);
        if (!list.contains(t)) {
            list.add(t);
            Collections.sort(list);
            setTimes(c, list);
        }
    }

    public static void removeTime(Context c, String time) {
        List<String> list = getTimes(c);
        list.remove(time);
        setTimes(c, list);
    }

    public static void setLastFireDesc(Context c, String desc) {
        sp(c).edit().putString(KEY_LAST_FIRE, desc).apply();
    }

    public static String getLastFireDesc(Context c) {
        return sp(c).getString(KEY_LAST_FIRE, "还没有触发过");
    }

    public static boolean isAutoBean(Context c) {
        return sp(c).getBoolean(KEY_AUTO_BEAN, true);
    }

    public static void setAutoBean(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_AUTO_BEAN, v).apply();
    }

    public static void armNav(Context c) {
        if (!isAutoBean(c)) return;
        sp(c).edit()
                .putLong(KEY_NAV_DEADLINE, System.currentTimeMillis() + 90_000L)
                .putInt(KEY_NAV_PHASE, 0)
                .putLong(KEY_NAV_CLICK_AT, System.currentTimeMillis())
                .putInt(KEY_NAV_FALLBACKS, 0)
                .apply();
    }

    public static void clearNav(Context c) {
        sp(c).edit()
                .putLong(KEY_NAV_DEADLINE, 0L)
                .putInt(KEY_NAV_PHASE, 0)
                .apply();
    }

    public static long getNavDeadline(Context c) {
        return sp(c).getLong(KEY_NAV_DEADLINE, 0L);
    }

    public static int getNavPhase(Context c) {
        return sp(c).getInt(KEY_NAV_PHASE, 0);
    }

    public static void setNavPhase(Context c, int phase) {
        sp(c).edit().putInt(KEY_NAV_PHASE, phase).apply();
    }

    public static long getNavClickAt(Context c) {
        return sp(c).getLong(KEY_NAV_CLICK_AT, 0L);
    }

    public static void setNavClickAt(Context c, long t) {
        sp(c).edit().putLong(KEY_NAV_CLICK_AT, t).apply();
    }

    public static int getNavFallbacks(Context c) {
        return sp(c).getInt(KEY_NAV_FALLBACKS, 0);
    }

    public static void incNavFallbacks(Context c) {
        sp(c).edit().putInt(KEY_NAV_FALLBACKS, getNavFallbacks(c) + 1).apply();
    }

    public static boolean isForestEnabled(Context c) {
        return sp(c).getBoolean(KEY_FOREST_ENABLED, false);
    }

    public static void setForestEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_FOREST_ENABLED, v).apply();
    }

    public static List<String> getForestTimes(Context c) {
        String raw = sp(c).getString(KEY_FOREST_TIMES, "");
        TreeSet<String> set = new TreeSet<>();
        if (raw != null && !raw.isEmpty()) {
            for (String item : raw.split(",")) {
                String t = item.trim();
                if (t.matches("\\d{2}:\\d{2}")) set.add(t);
            }
        }
        return new ArrayList<>(set);
    }

    public static void setForestTimes(Context c, List<String> times) {
        TreeSet<String> set = new TreeSet<>(times);
        StringBuilder sb = new StringBuilder();
        for (String t : set) {
            if (sb.length() > 0) sb.append(",");
            sb.append(t);
        }
        sp(c).edit().putString(KEY_FOREST_TIMES, sb.toString()).apply();
    }

    public static void addForestTime(Context c, int hour, int minute) {
        List<String> list = getForestTimes(c);
        String t = String.format(java.util.Locale.US, "%02d:%02d", hour, minute);
        if (!list.contains(t)) {
            list.add(t);
            Collections.sort(list);
            setForestTimes(c, list);
        }
    }

    public static void removeForestTime(Context c, String time) {
        List<String> list = getForestTimes(c);
        list.remove(time);
        setForestTimes(c, list);
    }

    public static void setForestStatus(Context c, String s) {
        String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
        sp(c).edit().putString(KEY_FOREST_STATUS, ts + "  " + s).apply();
    }

    public static String getForestStatus(Context c) {
        return sp(c).getString(KEY_FOREST_STATUS, "还没运行过蚂蚁森林任务");
    }

    public static boolean isTbEnabled(Context c) {
        return sp(c).getBoolean(KEY_TB_ENABLED, false);
    }

    public static void setTbEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_TB_ENABLED, v).apply();
    }

    public static List<String> getTbTimes(Context c) {
        String raw = sp(c).getString(KEY_TB_TIMES, "");
        TreeSet<String> set = new TreeSet<>();
        if (raw != null && !raw.isEmpty()) {
            for (String item : raw.split(",")) {
                String t = item.trim();
                if (t.matches("\\d{2}:\\d{2}")) set.add(t);
            }
        }
        return new ArrayList<>(set);
    }

    public static void setTbTimes(Context c, List<String> times) {
        TreeSet<String> set = new TreeSet<>(times);
        StringBuilder sb = new StringBuilder();
        for (String t : set) {
            if (sb.length() > 0) sb.append(",");
            sb.append(t);
        }
        sp(c).edit().putString(KEY_TB_TIMES, sb.toString()).apply();
    }

    public static void addTbTime(Context c, int hour, int minute) {
        List<String> list = getTbTimes(c);
        String t = String.format(java.util.Locale.US, "%02d:%02d", hour, minute);
        if (!list.contains(t)) {
            list.add(t);
            Collections.sort(list);
            setTbTimes(c, list);
        }
    }

    public static void removeTbTime(Context c, String time) {
        List<String> list = getTbTimes(c);
        list.remove(time);
        setTbTimes(c, list);
    }

    public static void setTbStatus(Context c, String s) {
        String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
        sp(c).edit().putString(KEY_TB_STATUS, ts + "  " + s).apply();
    }

    public static String getTbStatus(Context c) {
        return sp(c).getString(KEY_TB_STATUS, "还没运行过淘宝芭芭农场任务");
    }

    // ==================== 通用时间点 / 开关 / 状态（新模块复用） ====================

    public static List<String> getStrList(Context c, String key) {
        String raw = sp(c).getString(key, "");
        TreeSet<String> set = new TreeSet<>();
        if (raw != null && !raw.isEmpty()) {
            for (String item : raw.split(",")) {
                String t = item.trim();
                if (t.matches("\\d{2}:\\d{2}")) set.add(t);
            }
        }
        return new ArrayList<>(set);
    }

    public static void setStrList(Context c, String key, List<String> times) {
        TreeSet<String> set = new TreeSet<>(times);
        StringBuilder sb = new StringBuilder();
        for (String t : set) {
            if (sb.length() > 0) sb.append(",");
            sb.append(t);
        }
        sp(c).edit().putString(key, sb.toString()).apply();
    }

    public static void addStrTime(Context c, String key, int hour, int minute) {
        List<String> list = getStrList(c, key);
        String t = String.format(java.util.Locale.US, "%02d:%02d", hour, minute);
        if (!list.contains(t)) {
            list.add(t);
            Collections.sort(list);
            setStrList(c, key, list);
        }
    }

    public static void removeStrTime(Context c, String key, String time) {
        List<String> list = getStrList(c, key);
        list.remove(time);
        setStrList(c, key, list);
    }

    public static boolean getBool(Context c, String key, boolean def) {
        return sp(c).getBoolean(key, def);
    }

    public static void setBool(Context c, String key, boolean v) {
        sp(c).edit().putBoolean(key, v).apply();
    }

    public static void setStatusKey(Context c, String key, String s) {
        String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
        sp(c).edit().putString(key, ts + "  " + s).apply();
    }

    public static String getStatusKey(Context c, String key, String def) {
        return sp(c).getString(key, def);
    }

    public static final String KEY_JD_CHAIN_ENABLED = "jdchain_enabled";
    public static final String KEY_JD_CHAIN_TIMES = "jdchain_times";
    public static final String KEY_JD_STATUS = "jd_status";

    public static final String KEY_ALI_CHAIN_ENABLED = "alichain_enabled";
    public static final String KEY_ALI_CHAIN_TIMES = "alichain_times";
    public static final String KEY_ALI_STATUS = "ali_status";

    public static final String KEY_ALL_ENABLED = "all_enabled";
    public static final String KEY_ALL_TIMES = "all_times";
    public static final String KEY_SUITE_STATUS = "suite_status";
}
