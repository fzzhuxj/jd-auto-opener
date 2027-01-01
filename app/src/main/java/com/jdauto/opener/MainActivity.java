package com.jdauto.opener;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 一屏精简版主界面：所有模块与按钮在一屏内展示，无需滑动。 */
public class MainActivity extends Activity {
    private TextView accessStatusView;
    private TextView suiteStatusView, forestStatusView, tbStatusView, jdStatusView, aliStatusView, aliMemberStatusView;
    private Button permBtn;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable uiTick = new Runnable() {
        @Override
        public void run() {
            if (accessStatusView != null) refreshAccessStatus();
            setSt(suiteStatusView, Prefs.getStatusKey(MainActivity.this, Prefs.KEY_SUITE_STATUS, "待运行 · 点「一键全跑」开始全套"));
            setSt(forestStatusView, Prefs.getForestStatus(MainActivity.this));
            setSt(tbStatusView, Prefs.getTbStatus(MainActivity.this));
            setSt(jdStatusView, Prefs.getStatusKey(MainActivity.this, Prefs.KEY_JD_STATUS, "待运行"));
            setSt(aliStatusView, Prefs.getStatusKey(MainActivity.this, Prefs.KEY_ALI_STATUS, "待运行"));
            setSt(aliMemberStatusView, Prefs.getStatusKey(MainActivity.this, "ali_member_status", "待运行"));
            uiHandler.postDelayed(this, 1500);
        }
    };

    private void setSt(TextView tv, String s) {
        tv.setText(s);
        tv.setTag(s);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppOpener.ensureChannel(this);
        // 纯手动模式：清空旧版本可能残留的定时闹钟
        Prefs.setEnabled(this, false);
        Prefs.setForestEnabled(this, false);
        Prefs.setTbEnabled(this, false);
        Prefs.setBool(this, Prefs.KEY_JD_CHAIN_ENABLED, false);
        Prefs.setBool(this, Prefs.KEY_ALI_CHAIN_ENABLED, false);
        Prefs.setBool(this, Prefs.KEY_ALL_ENABLED, false);
        Scheduler.scheduleAll(this);
        Prefs.clearNav(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int statusBarH = getStatusBarHeight();
        root.setPadding(dp(10), statusBarH + dp(4), dp(10), dp(6));
        root.setBackgroundColor(Color.parseColor("#F3F4F6"));

        // 顶部紧凑一行：标题 + 无障碍开关状态 + 权限弹窗入口
        LinearLayout topRow = hrow(root, 0, 0);
        TextView title = text("日常任务助手", 16, true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        topRow.addView(title);

        accessStatusView = text("去开无障碍", 12, true);
        accessStatusView.setGravity(Gravity.CENTER);
        accessStatusView.setPadding(dp(8), dp(5), dp(8), dp(5));
        accessStatusView.setOnClickListener(v -> openAccessibility());
        topRow.addView(accessStatusView);

        Button permBtn = smallBtn("权限设置", "#455A64", "#FFFFFF");
        permBtn.setOnClickListener(v -> {
            if (!FloatingWindow.canDraw(this)) requestOverlayPerm();
            else showPermDialog();
        });
        topRow.addView(permBtn);
        this.permBtn = permBtn;

        LinearLayout tipRow = hrow(root, 0, 2);
        TextView subTip = text("保持解锁亮屏、勿手动碰屏幕（点状态框看完整日志）", 11, false);
        subTip.setTextColor(Color.parseColor("#777777"));
        subTip.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        tipRow.addView(subTip);
        Button updateBtn = smallBtn("检查更新", "#1565C0", "#FFFFFF");
        updateBtn.setOnClickListener(v -> checkUpdate(false));
        tipRow.addView(updateBtn);

        // 一键全跑卡片（红色主按钮与停止按钮并排）
        LinearLayout allCard = card(root);
        TextView allTitle = text("全套顺序：森林 → 淘宝农场 → 京东 → 支付宝", 12, true);
        allTitle.setTextColor(Color.parseColor("#B71C1C"));
        allCard.addView(allTitle);

        LinearLayout allBtnRow = hrow(allCard, 3, 0);
        Button allRunBtn = btn("▶ 一键全跑", "#C62828", "#FFFFFF", 14);
        allRunBtn.setOnClickListener(v -> launchJob("all", "已开始一键全跑全套任务"));
        LinearLayout.LayoutParams lpRun = new LinearLayout.LayoutParams(0, dp(40), 2.4f);
        lpRun.setMargins(0, 0, dp(6), 0);
        allRunBtn.setLayoutParams(lpRun);
        allBtnRow.addView(allRunBtn);

        Button allStopBtn = btn("■ 停止", "#424242", "#FFFFFF", 14);
        allStopBtn.setOnClickListener(v -> stopAll());
        LinearLayout.LayoutParams lpStop = new LinearLayout.LayoutParams(0, dp(40), 1f);
        allStopBtn.setLayoutParams(lpStop);
        allBtnRow.addView(allStopBtn);

        suiteStatusView = statusBox(allCard, "#FFF3E0");

        // 1 森林：左按钮右状态
        LinearLayout fCard = card(root);
        fCard.addView(moduleTitle("1  蚂蚁森林（收能量+领奖+抽奖）", "#2E7D32"));
        LinearLayout fRow = hrow(fCard, 0, 0);
        addLeftBtn(fRow, "立即运行", "#2E7D32", v -> launchJob("forest", "开始运行蚂蚁森林"));
        forestStatusView = sideStatusBox(fRow);

        // 2 淘宝农场：左按钮右状态
        LinearLayout tbCard = card(root);
        tbCard.addView(moduleTitle("2  淘宝芭芭农场（完整四阶段）", "#E65100"));
        LinearLayout tbRow = hrow(tbCard, 0, 0);
        addLeftBtn(tbRow, "立即运行", "#EF6C00", v -> launchJob("taobao", "开始运行淘宝芭芭农场"));
        tbStatusView = sideStatusBox(tbRow);

        // 3 京东：整链按钮+状态同排，下排三个小按钮单跑
        LinearLayout jdCard = card(root);
        jdCard.addView(moduleTitle("3  京东任务（京豆+秒杀+种豆得豆）", "#C62828"));
        LinearLayout jdMainRow = hrow(jdCard, 0, 0);
        addLeftBtn(jdMainRow, "京东3项整链", "#D32F2F", v -> launchJob("jdchain", "开始京东任务链"));
        jdStatusView = sideStatusBox(jdMainRow);
        LinearLayout jdSubRow = hrow(jdCard, 3, 0);
        addSmallSubBtn(jdSubRow, "单跑·京豆刮卡", v -> launchJob("jd_bean", "单跑京豆+刮卡"));
        addSmallSubBtn(jdSubRow, "单跑·秒杀京豆", v -> launchJob("jd_ms", "单跑秒杀京豆"));
        addSmallSubBtn(jdSubRow, "单跑·种豆逛一逛", v -> launchJob("zdd", "单跑种豆得豆"));

        // 4 支付宝：整链按钮+状态同排，下排两个小按钮单跑
        LinearLayout aliCard = card(root);
        aliCard.addView(moduleTitle("4  支付宝庄园抽抽乐 + 支付宝农场", "#1565C0"));
        LinearLayout aliMainRow = hrow(aliCard, 0, 0);
        addLeftBtn(aliMainRow, "支付宝2项整链", "#1976D2", v -> launchJob("alichain", "开始支付宝庄园与农场整链"));
        aliStatusView = sideStatusBox(aliMainRow);
        LinearLayout aliSubRow = hrow(aliCard, 3, 0);
        addSmallSubBtn(aliSubRow, "单跑·庄园抽抽乐", v -> launchJob("manor", "单跑庄园抽抽乐"));
        addSmallSubBtn(aliSubRow, "单跑·支付宝农场", v -> launchJob("alifarm", "单跑支付宝农场"));
        addSmallSubBtn(aliSubRow, "单跑·庄园领饲料", v -> launchJob("manorfeed", "单跑蚂蚁庄园领饲料"));

        // 5 支付宝会员：签到领积分福利任务
        LinearLayout amCard = card(root);
        amCard.addView(moduleTitle("5  支付宝会员（福利任务 + 换一换）", "#6A1B9A"));
        LinearLayout amRow = hrow(amCard, 0, 0);
        addLeftBtn(amRow, "立即运行", "#7B1FA2", v -> launchJob("alimember", "开始支付宝会员十轮任务"));
        aliMemberStatusView = sideStatusBox(amRow);

        TextView foot = text("需安卓11+。京东遇安全验证会停，手动验证后点单跑补跑。", 11, false);
        foot.setTextColor(Color.parseColor("#777777"));
        foot.setPadding(0, dp(2), 0, 0);
        root.addView(foot);

        setContentView(root);
        checkUpdate(true);
    }

    private void checkUpdate(final boolean silent) {
        long last = getSharedPreferences("update", MODE_PRIVATE).getLong("last_check", 0L);
        long now = System.currentTimeMillis();
        if (silent && now - last < 6 * 3600_000L) return;
        getSharedPreferences("update", MODE_PRIVATE).edit().putLong("last_check", now).apply();
        if (!silent) AppOpener.toast(this, "正在检查新版本…");
        Updater.check(this, new Updater.Callback() {
            @Override public void onProgress(int percent) {}
            @Override public void onReady(Uri uri, String err) {}

            @Override
            public void onCheck(final Updater.Info info, String err) {
                if (err != null) {
                    if (!silent) AppOpener.toast(MainActivity.this, err);
                    return;
                }
                if (info == null) {
                    if (!silent) AppOpener.toast(MainActivity.this, "当前 v" + Updater.localVersion(MainActivity.this) + " 已是最新版本");
                    return;
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("发现新版本 v" + info.version)
                        .setMessage("当前 v" + Updater.localVersion(MainActivity.this)
                                + " → v" + info.version + "\n将从 GitHub 下载同签名安装包的正式版，是否更新？")
                        .setPositiveButton("立即更新", (d, w) -> startUpdate(info))
                        .setNegativeButton("稍后", null)
                        .show();
            }
        });
    }

    private void startUpdate(final Updater.Info info) {
        final AlertDialog pd = new AlertDialog.Builder(this)
                .setTitle("下载新版本 v" + info.version)
                .setMessage("准备下载…")
                .setCancelable(false)
                .show();
        Updater.downloadAndInstall(this, info, new Updater.Callback() {
            @Override public void onCheck(Updater.Info i, String e) {}
            @Override public void onReady(Uri uri, String err) {
                try { pd.dismiss(); } catch (Exception ignored) {}
                if (err != null) { AppOpener.toast(MainActivity.this, err); return; }
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(uri, "application/vnd.android.package-archive");
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(i);
                } catch (Exception e) {
                    AppOpener.toast(MainActivity.this, "无法拉起安装器：" + e.getMessage());
                }
            }
            @Override public void onProgress(int percent) {
                try { ((android.widget.TextView) pd.findViewById(android.R.id.message)).setText("已下载 " + percent + "%"); }
                catch (Exception ignored) {}
            }
        });
    }

    private int getStatusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    // ==================== 交互逻辑 ====================

    private void stopAll() {
        JdAccessibilityService svc = JdAccessibilityService.instance;
        if (svc != null) svc.stopAnyBot();
        else AppOpener.toast(this, "无障碍未开启或当前没有运行中的任务");
    }

    private void launchJob(String job, String hint) {
        if (JdAccessibilityService.instance == null) {
            AppOpener.toast(this, "请先开启无障碍权限");
            openAccessibility();
            return;
        }
        Intent i = new Intent(this, BotRunnerActivity.class);
        i.putExtra("job", job);
        startActivity(i);
        AppOpener.toast(this, hint);
    }

    private void openAccessibility() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            AppOpener.toast(this, "在列表里找到「日常任务助手（任务自动点击）」并打开");
        } catch (Exception e) {
            AppOpener.toast(this, "请去系统设置 → 无障碍 手动开启");
        }
    }

    private void showPermDialog() {
        String[] items = {
                (FloatingWindow.canDraw(this) ? "✓ " : "✗ ") + "悬浮窗权限（浮窗暂停/继续/停止必需）",
                "允许发通知", "电池优化白名单", "自启动 / 后台弹出", "应用详情权限页"
        };
        new AlertDialog.Builder(this)
                .setTitle("权限设置")
                .setItems(items, (dialog, which) -> {
                    if (which == 0) requestOverlayPerm();
                    else if (which == 1) requestNotificationPerm();
                    else if (which == 2) openBatterySettings();
                    else if (which == 3) openAutoStartSettings();
                    else openAppDetail();
                })
                .show();
    }

    private void requestOverlayPerm() {
        FloatingWindow.requestPermission(this);
        AppOpener.toast(this, "找到「显示在其他应用上层 / 悬浮窗」并打开，然后回来重新运行任务");
    }

    @Override
    protected void onResume() {
        super.onResume();
        uiHandler.removeCallbacks(uiTick);
        uiHandler.post(uiTick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(uiTick);
    }

    // ==================== 紧凑 UI 组件 ====================

    private LinearLayout hrow(LinearLayout parent, int topMarginDp, int bottomMarginDp) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(topMarginDp), 0, dp(bottomMarginDp));
        r.setLayoutParams(lp);
        parent.addView(r);
        return r;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(8));
        c.setBackground(bg);
        c.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        c.setLayoutParams(lp);
        parent.addView(c);
        return c;
    }

    private TextView moduleTitle(String s, String color) {
        TextView tv = text(s, 13, true);
        tv.setTextColor(Color.parseColor(color));
        tv.setPadding(0, 0, 0, dp(3));
        return tv;
    }

    private Button btn(String label, String bgHex, String fgHex, int textSp) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(textSp);
        b.setTextColor(Color.parseColor(fgHex));
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor(bgHex)));
        b.setPadding(dp(4), 0, dp(4), 0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        return b;
    }

    private Button smallBtn(String label, String bgHex, String fgHex) {
        Button b = btn(label, bgHex, fgHex, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(32));
        lp.setMargins(dp(6), 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void addLeftBtn(LinearLayout row, String label, String bgHex, View.OnClickListener l) {
        Button b = btn(label, bgHex, "#FFFFFF", 13);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(108), dp(38));
        lp.setMargins(0, 0, dp(8), 0);
        b.setLayoutParams(lp);
        row.addView(b);
    }

    private void addSmallSubBtn(LinearLayout row, String label, View.OnClickListener l) {
        Button b = btn(label, "#78909C", "#FFFFFF", 11);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(31), 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        b.setLayoutParams(lp);
        row.addView(b);
    }

    private TextView statusBox(LinearLayout parent, String bgHex) {
        TextView tv = baseStatus(bgHex);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(5), 0, 0);
        tv.setLayoutParams(lp);
        parent.addView(tv);
        return tv;
    }

    private TextView sideStatusBox(LinearLayout row) {
        TextView tv = baseStatus("#F5F5F5");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tv.setLayoutParams(lp);
        row.addView(tv);
        return tv;
    }

    private TextView baseStatus(String bgHex) {
        TextView tv = text("待运行", 11, false);
        tv.setTextColor(Color.parseColor("#444444"));
        tv.setMaxLines(2);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(5));
        tv.setBackground(bg);
        tv.setPadding(dp(6), dp(4), dp(6), dp(4));
        tv.setOnClickListener(v -> {
            Object tag = tv.getTag();
            String full = tag != null ? tag.toString() : tv.getText().toString();
            new AlertDialog.Builder(this).setTitle("完整状态").setMessage(full).setPositiveButton("知道了", null).show();
        });
        return tv;
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        if (bold) tv.getPaint().setFakeBoldText(true);
        tv.setTextColor(Color.parseColor("#222222"));
        tv.setPadding(0, dp(1), 0, dp(1));
        return tv;
    }

    // ==================== 权限相关 ====================

    private void refreshAccessStatus() {
        boolean on = isAccessibilityOn() && JdAccessibilityService.instance != null;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(6));
        if (on) {
            accessStatusView.setText("✓ 无障碍已开");
            accessStatusView.setTextColor(Color.parseColor("#FFFFFF"));
            bg.setColor(Color.parseColor("#2E7D32"));
        } else {
            accessStatusView.setText("去开无障碍");
            accessStatusView.setTextColor(Color.parseColor("#FFFFFF"));
            bg.setColor(Color.parseColor("#E1251B"));
        }
        accessStatusView.setBackground(bg);
        if (permBtn != null) {
            boolean overlayOn = FloatingWindow.canDraw(this);
            permBtn.setText(overlayOn ? "权限设置" : "开悬浮窗");
            permBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    Color.parseColor(overlayOn ? "#455A64" : "#E65100")));
        }
    }

    private boolean isAccessibilityOn() {
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        String pkg = getPackageName();
        for (String comp : enabled.split(":")) if (comp.startsWith(pkg + "/")) return true;
        return false;
    }

    private void requestNotificationPerm() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 100);
        } else {
            AppOpener.toast(this, "通知权限已开启或无需申请");
        }
    }

    private void openBatterySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    private void openAppDetail() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception ignored) {}
    }

    private void openAutoStartSettings() {
        String[] candidates = {
                "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
                "com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity",
                "com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
        };
        for (String comp : candidates) {
            try {
                Intent i = new Intent();
                i.setClassName(comp.split("/")[0], comp.split("/")[1]);
                i.putExtra("packageName", getPackageName());
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
        }
        openAppDetail();
        AppOpener.toast(this, "请在应用详情里开启「自启动」和「后台弹出界面」");
    }
}
