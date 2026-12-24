package com.jdauto.opener;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class TriggerReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String timeLabel = intent != null ? intent.getStringExtra("time") : null;
        if (timeLabel == null) timeLabel = "";
        String task = intent != null ? intent.getStringExtra("task") : null;

        if ("forest".equals(task) || "taobao".equals(task)) {
            boolean isTb = "taobao".equals(task);
            boolean enabled = isTb ? Prefs.isTbEnabled(context) : Prefs.isForestEnabled(context);
            if (enabled) {
                String msg = (isTb ? "淘宝农场定时到点（" : "森林定时到点（") + timeLabel + "），正在拉起应用…";
                if (isTb) Prefs.setTbStatus(context, msg); else Prefs.setForestStatus(context, msg);
                AppOpener.wakeScreenOnly(context);
                Intent runIntent = new Intent(context, isTb ? TaobaoRunnerActivity.class : ForestRunActivity.class);
                runIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(runIntent);
                } catch (Exception e) {
                    AppOpener.postFullScreen(context, runIntent,
                            isTb ? "该跑芭芭农场啦" : "该收森林能量啦", "点这里开始自动运行任务");
                }
            }
            Scheduler.scheduleAll(context);
            return;
        }

        if (Prefs.isEnabled(context)) {
            AppOpener.triggerByAlarm(context, timeLabel);
        }
        Scheduler.scheduleAll(context);
    }
}
