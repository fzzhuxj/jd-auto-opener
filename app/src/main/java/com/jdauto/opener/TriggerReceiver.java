package com.jdauto.opener;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class TriggerReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        // 纯手动版本：不再响应任何定时闹钟触发，所有任务仅由用户手动点击运行
    }
}
