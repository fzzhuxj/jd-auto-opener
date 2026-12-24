package com.jdauto.opener;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.widget.Toast;

public class AppOpener {
    private static final String CHANNEL_ID = "jd_auto_channel";
    public static final int NOTIFY_ID = 1001;

    /** 直接尝试拉起目标应用（不经过通知）。返回是否找到应用。 */
    public static boolean launchDirect(Context context) {
        String pkg = Prefs.getPackageName(context);
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) {
            return false;
        }
        try {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            context.startActivity(launch);
            Prefs.armNav(context);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 定时触发入口：尝试直接拉起 + 发全屏/横幅通知兜底。 */
    public static void triggerByAlarm(Context context, String timeLabel) {
        ensureChannel(context);

        // 唤醒屏幕（只亮屏，不解锁）
        try {
            android.os.PowerManager pm = (android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                android.os.PowerManager.WakeLock wl = pm.newWakeLock(
                        android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | android.os.PowerManager.ON_AFTER_RELEASE,
                        "jdauto:trigger");
                wl.acquire(15000);
            }
        } catch (Exception ignored) {
        }

        boolean launched = launchDirect(context);
        Prefs.setLastFireDesc(context, new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date())
                + " 触发（计划 " + timeLabel + "）" + (launched ? "：已发起直接拉起" : "：直接拉起受限，请点通知"));

        // 兜底通知：带全屏意图 + 点击打开，国产 ROM 拦截后台拉起时点一下就能进京东
        Intent openIntent = new Intent(context, OpenAppActivity.class);
        openIntent.setAction("com.jdauto.opener.OPEN_FROM_NOTIFY");
        openIntent.putExtra("from_notify", true);
        PendingIntent openPi = PendingIntent.getActivity(
                context, 2001, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("该打开京东啦")
                .setContentText("计划时间 " + timeLabel + "，点这里立即进入京东")
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .setFullScreenIntent(openPi, true)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setColor(Color.parseColor("#E1251B"));

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFY_ID, builder.build());
        }
    }

    public static void wakeScreenOnly(Context context) {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                android.os.PowerManager.WakeLock wl = pm.newWakeLock(
                        android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | android.os.PowerManager.ON_AFTER_RELEASE,
                        "jdauto:forestWake");
                wl.acquire(15000);
            }
        } catch (Exception ignored) {
        }
    }

    public static void postFullScreen(Context context, Intent target, String title, String text) {
        ensureChannel(context);
        PendingIntent pi = PendingIntent.getActivity(
                context, target.hashCode(), target,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        b.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .setCategory(Notification.CATEGORY_ALARM);
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFY_ID + 1, b.build());
    }

    public static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "定时打开提醒", NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("到点提醒并打开京东");
                ch.enableVibration(true);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
        }
    }

    public static void toast(Context c, String msg) {
        Toast.makeText(c, msg, Toast.LENGTH_LONG).show();
    }
}
