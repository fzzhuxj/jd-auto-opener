package com.jdauto.opener;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Window;
import android.view.WindowManager;

/**
 * 通用任务启动器：唤醒屏幕并调用无障碍服务里的 startJob(job)。
 * 支持 job：all（全套）、jdchain / jd_bean / jd_ms / zdd、alichain / manor / manorfeed / alifarm / alimember、forest、taobao。
 */
public class BotRunnerActivity extends Activity {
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
                            | PowerManager.ON_AFTER_RELEASE, "jdauto:runnerScreen");
            wakeLock.acquire(30_000);
        } catch (Exception ignored) {
        }

        String launchPkg = getIntent() != null ? getIntent().getStringExtra("launch_pkg") : null;
        if (launchPkg != null && !launchPkg.trim().isEmpty()) {
            final String targetPkg = launchPkg.trim();
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                try {
                    android.content.Intent launch = getPackageManager().getLaunchIntentForPackage(targetPkg);
                    if (launch != null) {
                        launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(launch);
                    }
                } catch (Exception ignored) {}
                finish();
                overridePendingTransition(0, 0);
            }, 120);
            return;
        }

        String job = getIntent() != null ? getIntent().getStringExtra("job") : null;
        final String finalJob = (job == null || job.trim().isEmpty()) ? "all" : job.trim();
        if ("stop".equals(finalJob)) {
            JdAccessibilityService svc = JdAccessibilityService.instance;
            if (svc != null) svc.stopAnyBot();
            finish();
            overridePendingTransition(0, 0);
            return;
        }

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            JdAccessibilityService svc = JdAccessibilityService.instance;
            if (svc == null) {
                String msg = "启动中止：无障碍服务未开启或被系统回收，请先在小工具里开启无障碍权限";
                Prefs.setStatusKey(this, Prefs.KEY_SUITE_STATUS, msg);
                Prefs.setStatusKey(this, Prefs.KEY_JD_STATUS, msg);
                Prefs.setStatusKey(this, Prefs.KEY_ALI_STATUS, msg);
                AppOpener.toast(this, msg);
            } else {
                int r = getIntent() != null ? getIntent().getIntExtra("rounds", 0) : 0;
                if (r > 0) AlipayMemberBot.requestedRounds = r;
                svc.startJob(finalJob);
            }
            finish();
            overridePendingTransition(0, 0);
        }, 500);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {}
    }
}
