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

        if ("forest".equals(task)) {
            if (Prefs.isForestEnabled(context)) {
                Prefs.setForestStatus(context, "定时到点（" + timeLabel + "），正在拉起支付宝…");
                AppOpener.wakeScreenOnly(context);
                Intent runIntent = new Intent(context, ForestRunActivity.class);
                runIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(runIntent);
                } catch (Exception e) {
                    AppOpener.postFullScreen(context, runIntent, "该收森林能量啦", "点这里开始运行支付宝蚂蚁森林");
                }
            }
            Scheduler.scheduleAll(context);
            return;
        }

        if (Prefs.isEnabled(context)) {
            AppOpener.triggerByAlarm(context, timeLabel);
        }
        // 重新计算下一次触发时间
        Scheduler.scheduleAll(context);
    }
}
