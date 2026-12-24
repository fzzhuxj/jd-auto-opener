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

/** 点亮屏幕并把支付宝切到前台，随后把后续识图操作交给无障碍服务里的后台线程执行。 */
public class ForestRunActivity extends Activity {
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
                            | PowerManager.ON_AFTER_RELEASE, "jdauto:forestScreen");
            wakeLock.acquire(20_000);
        } catch (Exception ignored) {
        }

        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(ForestBot.ALIPAY_PKG);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
            } else {
                AppOpener.toast(this, "没找到支付宝，请确认手机已安装支付宝");
            }
        } catch (Exception e) {
            AppOpener.toast(this, "拉起支付宝失败：" + e.getMessage());
        }

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            JdAccessibilityService svc = JdAccessibilityService.instance;
            if (svc == null) {
                Prefs.setForestStatus(this, "启动中止：无障碍服务未开启或已被系统回收，请回小工具重新开启无障碍");
                AppOpener.toast(this, "请先在小工具里开启无障碍权限");
            } else {
                svc.startForestBot();
            }
            finish();
            overridePendingTransition(0, 0);
        }, 2000);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {
        }
    }
}
