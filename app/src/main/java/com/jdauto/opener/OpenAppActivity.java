package com.jdauto.opener;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/** 透明中转页：供全屏通知、点通知、桌面快捷方式调用，打开京东后立刻关闭自身。 */
public class OpenAppActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(AppOpener.NOTIFY_ID);
        }
        boolean ok = AppOpener.launchDirect(this);
        if (!ok) {
            AppOpener.toast(this, "没找到该应用，请确认已安装，或检查包名是否填对");
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
