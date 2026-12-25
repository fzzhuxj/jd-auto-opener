package com.jdauto.opener;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * 专用拉起跳板：当前台 Activity 立即拉起目标第三方 App，保留约1.5秒待目标到前台后再关闭自身。
 * 处理 onCreate 与 onNewIntent，避免连续调用时只复用旧实例而不执行拉起。
 */
public class LaunchPkgActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());

    private void handleLaunch(Intent it) {
        if (it == null) return;
        String pkg = it.getStringExtra("launch_pkg");
        if (pkg == null || pkg.trim().isEmpty()) return;
        final String targetPkg = pkg.trim();
        // 同步立即拉起（此时本 Activity 正在前台创建，具备启动权限）
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(targetPkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                // 仅用于卡死活动页强恢复：清掉目标任务栈，从干净首页重进
                if (it.getBooleanExtra("launch_clean", false)) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
                }
                startActivity(launch);
            }
        } catch (Exception e) {
            android.util.Log.e("JdAutoBot", "LaunchPkgActivity 拉起失败 " + targetPkg, e);
        }
        // 延迟关闭，给目标 App 足够时间切到前台，避免本透明窗口提前销毁导致目标被判后台
        handler.postDelayed(() -> {
            finish();
            overridePendingTransition(0, 0);
        }, 1200);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        handleLaunch(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunch(intent);
    }
}
