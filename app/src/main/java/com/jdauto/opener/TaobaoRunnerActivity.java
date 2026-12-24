package com.jdauto.opener;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Window;
import android.view.WindowManager;

public class TaobaoRunnerActivity extends Activity {
    private PowerManager.WakeLock wakeLock;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                            | PowerManager.ACQUIRE_CAUSES_WAKEUP
                            | PowerManager.ON_AFTER_RELEASE, "jdauto:tbScreen");
            wakeLock.acquire(20_000);
        } catch (Exception ignored) {}

        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(TaobaoFarmBot.TB_PKG);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
            } else {
                AppOpener.toast(this, "没找到手机淘宝，请确认已安装");
            }
        } catch (Exception e) {
            AppOpener.toast(this, "拉起淘宝失败：" + e.getMessage());
        }

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            JdAccessibilityService svc = JdAccessibilityService.instance;
            if (svc == null) {
                Prefs.setTbStatus(this, "启动中止：无障碍服务未开启，请回小工具重新开启无障碍");
                AppOpener.toast(this, "请先在小工具里开启无障碍权限");
            } else {
                svc.startTaobaoBot();
            }
            finish();
            overridePendingTransition(0, 0);
        }, 2000);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Exception ignored) {}
    }
}
