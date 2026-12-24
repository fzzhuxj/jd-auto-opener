package com.jdauto.opener;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class TriggerReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String timeLabel = intent != null ? intent.getStringExtra("time") : null;
        if (timeLabel == null) timeLabel = "";
        if (Prefs.isEnabled(context)) {
            AppOpener.triggerByAlarm(context, timeLabel);
        }
        // 重新计算下一次触发时间
        Scheduler.scheduleAll(context);
    }
}
