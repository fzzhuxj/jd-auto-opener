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
}
