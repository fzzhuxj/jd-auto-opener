package com.jdauto.opener;

import android.app.Activity;
import android.app.AlarmManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Color;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.TimePicker;

import java.util.List;

public class MainActivity extends Activity {
    private TextView statusView;
    private TextView lastFireView;
    private EditText pkgInput;
    private TimePicker timePicker;
    private LinearLayout timesContainer;
    private Switch enableSwitch;
    private Switch autoBeanSwitch;
    private TextView accessStatusView;
    private Switch forestSwitch;
    private TimePicker forestTimePicker;
    private LinearLayout forestTimesContainer;
    private TextView forestNextView, forestStatusView;
    private Switch tbSwitch;
    private TimePicker tbTimePicker;
    private LinearLayout tbTimesContainer;
    private TextView tbNextView, tbStatusView;
    private final android.os.Handler uiHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable uiTick = new Runnable() {
        @Override
        public void run() {
            if (forestStatusView != null) forestStatusView.setText("森林实时状态：" + Prefs.getForestStatus(MainActivity.this));
            if (forestNextView != null) {
                String next = Scheduler.describeNextForest(MainActivity.this);
                if (Build.VERSION.SDK_INT < 30) next += "\n注意：森林识图需要安卓 11 及以上系统";
                forestNextView.setText(next);
            }
            if (tbStatusView != null) tbStatusView.setText("淘宝农场实时状态：" + Prefs.getTbStatus(MainActivity.this));
            if (tbNextView != null) tbNextView.setText(Scheduler.describeNextTb(MainActivity.this));
            uiHandler.postDelayed(this, 2000);
        }
    };
    private boolean binding = false;

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppOpener.ensureChannel(this);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.WHITE);
        scroll.addView(root);

        TextView title = text("自动开京东", 24, true);
        root.addView(title);
        TextView sub = text("装在手机里自己跑，不用连电脑。到点自动拉起京东；若被系统拦截，会弹全屏提醒，点一下就能进。", 14, false);
        sub.setTextColor(Color.parseColor("#666666"));
        root.addView(sub);

        statusView = text("", 16, true);
        statusView.setTextColor(Color.parseColor("#E1251B"));
        statusView.setPadding(0, dp(14), 0, dp(4));
        root.addView(statusView);

        lastFireView = text("", 13, false);
        lastFireView.setTextColor(Color.parseColor("#666666"));
        root.addView(lastFireView);

        // 开关
        enableSwitch = new Switch(this);
        enableSwitch.setText("启用定时自动打开");
        enableSwitch.setTextSize(18);
        enableSwitch.setPadding(0, dp(12), 0, dp(4));
        enableSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (binding) return;
            Prefs.setEnabled(this, isChecked);
            Scheduler.scheduleAll(this);
            refreshStatus();
            if (isChecked) checkPermissionsAndPrompt();
        });
        root.addView(enableSwitch);

        // 自动点「我的 → 我的京豆」开关
        autoBeanSwitch = new Switch(this);
        autoBeanSwitch.setText("打开后自动点进「我的 → 我的京豆」");
        autoBeanSwitch.setTextSize(16);
        autoBeanSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (binding) return;
            Prefs.setAutoBean(this, isChecked);
        });
        root.addView(autoBeanSwitch);

        accessStatusView = text("", 13, true);
        root.addView(accessStatusView);
        Button accessBtn = button("开启无障碍权限（自动点「我的」「京豆」必须先开这个）");
        accessBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                AppOpener.toast(this, "请在列表里找到「自动开京东（自动点我的京豆）」并打开开关");
            } catch (Exception e) {
                AppOpener.toast(this, "请去系统设置 → 无障碍 里手动开启");
            }
        });
        root.addView(accessBtn);

        // 包名设置
        root.addView(text("要打开的 App 包名（默认就是京东）", 14, true));
        pkgInput = new EditText(this);
        pkgInput.setSingleLine(true);
        pkgInput.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        pkgInput.setText(Prefs.getPackageName(this));
        pkgInput.setPadding(dp(8), dp(8), dp(8), dp(8));
        root.addView(pkgInput);
        TextView pkgTip = text("京东官方版：com.jingdong.app.mall　｜　京喜/极速版可在京东内查包名替换", 12, false);
        pkgTip.setTextColor(Color.parseColor("#888888"));
        root.addView(pkgTip);

        // 时间点
        root.addView(text("每天自动打开的时间点（可添加多个）", 15, true));
        timePicker = new TimePicker(this);
        timePicker.setIs24HourView(true);
        timePicker.setHour(8);
        timePicker.setMinute(0);
        root.addView(timePicker);

        Button addBtn = button("＋ 添加这个时间点");
        addBtn.setOnClickListener(v -> {
            Prefs.addTime(this, timePicker.getHour(), timePicker.getMinute());
            Prefs.setEnabled(this, true);
            Scheduler.scheduleAll(this);
            renderTimes();
            refreshStatus();
            AppOpener.toast(this, "已添加并开启定时");
        });
        root.addView(addBtn);

        timesContainer = new LinearLayout(this);
        timesContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(timesContainer);

        // ================= 支付宝蚂蚁森林区块 =================
        root.addView(divider());
        TextView fTitle = text("支付宝蚂蚁森林（手机独立运行，不用电脑）", 20, true);
        fTitle.setTextColor(Color.parseColor("#2E7D32"));
        root.addView(fTitle);
        TextView fSub = text("自动完成：进森林 → 收自己能量 → 遍历好友（一键收/X2/猪宝/复活）→ 领奖励与森林寻宝抽奖。", 13, false);
        fSub.setTextColor(Color.parseColor("#666666"));
        root.addView(fSub);

        forestSwitch = new Switch(this);
        forestSwitch.setText("启用森林每天定时自动收能量");
        forestSwitch.setTextSize(16);
        forestSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (binding) return;
            Prefs.setForestEnabled(this, isChecked);
            Scheduler.scheduleAll(this);
            uiTick.run();
        });
        root.addView(forestSwitch);

        forestTimePicker = new TimePicker(this);
        forestTimePicker.setIs24HourView(true);
        forestTimePicker.setHour(7);
        forestTimePicker.setMinute(30);
        root.addView(forestTimePicker);

        Button fAddBtn = button("＋ 添加森林运行时间点");
        fAddBtn.setOnClickListener(v -> {
            Prefs.addForestTime(this, forestTimePicker.getHour(), forestTimePicker.getMinute());
            Prefs.setForestEnabled(this, true);
            Scheduler.scheduleAll(this);
            renderForestTimes();
            uiTick.run();
            AppOpener.toast(this, "已添加森林定时并开启");
        });
        root.addView(fAddBtn);

        forestTimesContainer = new LinearLayout(this);
        forestTimesContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(forestTimesContainer);

        forestNextView = text("", 14, true);
        forestNextView.setTextColor(Color.parseColor("#2E7D32"));
        root.addView(forestNextView);

        Button fRunBtn = button("立即运行蚂蚁森林（收能量 + 领奖励）");
        fRunBtn.setOnClickListener(v -> startActivity(new Intent(this, ForestRunActivity.class)));
        root.addView(fRunBtn);

        Button fStopBtn = button("停止正在运行的自动任务（森林/农场通用）");
        fStopBtn.setOnClickListener(v -> {
            JdAccessibilityService svc = JdAccessibilityService.instance;
            if (svc != null) svc.stopAnyBot();
            else AppOpener.toast(this, "当前没有正在运行的任务");
        });
        root.addView(fStopBtn);

        forestStatusView = text("", 13, false);
        forestStatusView.setBackgroundColor(Color.parseColor("#F5F5F5"));
        forestStatusView.setPadding(dp(10), dp(10), dp(10), dp(10));
        root.addView(forestStatusView);

        TextView fTip = text("运行注意：\n"
                + "· 首次请点上方「立即运行」测试，运行期间不要手动碰屏幕（约 5~8 分钟）。\n"
                + "· 定时自动跑时需要手机已登录支付宝；若手机有锁屏密码，到点会点亮屏幕，但需你解锁后才继续（无密码锁屏可直接自动跑）。\n"
                + "· 抽奖页里 4 个需 OCR 识别的特殊浏览任务暂自动跳过，不点任何购买/游戏按钮。", 12, false);
        fTip.setTextColor(Color.parseColor("#666666"));
        root.addView(fTip);
        // ================= 森林区块结束 =================

        // ================= 淘宝芭芭农场区块 =================
        root.addView(divider());
        TextView tbTitle = text("淘宝芭芭农场（对应桌面「芭芭农场一键任务.bat」）", 20, true);
        tbTitle.setTextColor(Color.parseColor("#E65100"));
        root.addView(tbTitle);
        TextView tbSub = text("完整四阶段：进芭芭农场开任务弹窗 → 签到+领肥料礼包 → 进度驱动浏览任务 → 外部点击/绿色外部/红色外部任务。内置离线中文识别。", 13, false);
        tbSub.setTextColor(Color.parseColor("#666666"));
        root.addView(tbSub);

        tbSwitch = new Switch(this);
        tbSwitch.setText("启用淘宝芭芭农场每天定时运行");
        tbSwitch.setTextSize(16);
        tbSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (binding) return;
            Prefs.setTbEnabled(this, isChecked);
            Scheduler.scheduleAll(this);
            uiTick.run();
        });
        root.addView(tbSwitch);

        tbTimePicker = new TimePicker(this);
        tbTimePicker.setIs24HourView(true);
        tbTimePicker.setHour(12);
        tbTimePicker.setMinute(30);
        root.addView(tbTimePicker);

        Button tbAddBtn = button("＋ 添加淘宝农场时间点");
        tbAddBtn.setOnClickListener(v -> {
            Prefs.addTbTime(this, tbTimePicker.getHour(), tbTimePicker.getMinute());
            Prefs.setTbEnabled(this, true);
            Scheduler.scheduleAll(this);
            renderTbTimes();
            uiTick.run();
            AppOpener.toast(this, "已添加淘宝农场定时并开启");
        });
        root.addView(tbAddBtn);

        tbTimesContainer = new LinearLayout(this);
        tbTimesContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(tbTimesContainer);

        tbNextView = text("", 14, true);
        tbNextView.setTextColor(Color.parseColor("#E65100"));
        root.addView(tbNextView);

        Button tbRunBtn = button("立即运行淘宝芭芭农场（完整任务链）");
        tbRunBtn.setOnClickListener(v -> startActivity(new Intent(this, TaobaoRunnerActivity.class)));
        root.addView(tbRunBtn);

        tbStatusView = text("", 13, false);
        tbStatusView.setBackgroundColor(Color.parseColor("#F5F5F5"));
        tbStatusView.setPadding(dp(10), dp(10), dp(10), dp(10));
        root.addView(tbStatusView);
        // ================= 淘宝区块结束 =================

        // 立即打开 & 桌面快捷方式
        root.addView(divider());
        Button nowBtn = button("立即测试完整流程（开京东 → 我的 → 京豆）");
        nowBtn.setOnClickListener(v -> {
            String pkg = pkgInput.getText().toString().trim();
            Prefs.setPackageName(this, pkg);
            Intent i = new Intent(this, OpenAppActivity.class);
            startActivity(i);
        });
        root.addView(nowBtn);

        Button shortcutBtn = button("在手机桌面生成「一键打开京东」图标");
        shortcutBtn.setOnClickListener(v -> pinShortcut());
        root.addView(shortcutBtn);

        // 权限引导
        root.addView(divider());
        TextView permTitle = text("国产手机必做的 4 步设置（不做可能会被系统拦）", 16, true);
        root.addView(permTitle);

        Button p1 = button("1. 允许发通知（安卓 13+ 要点）");
        p1.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 100);
            } else {
                AppOpener.toast(this, "当前系统无需单独申请通知权限");
            }
        });
        root.addView(p1);

        Button p2 = button("2. 允许精确闹钟（安卓 12+ 要点）");
        p2.setOnClickListener(v -> openExactAlarmSettings());
        root.addView(p2);

        Button p3 = button("3. 允许后台运行 / 关闭电池优化");
        p3.setOnClickListener(v -> {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        });
        root.addView(p3);

        Button p4 = button("4. 去开启「自启动」和「后台弹出界面」");
        p4.setOnClickListener(v -> openAutoStartSettings());
        root.addView(p4);

        TextView footer = text("小提示：\n"
                + "· 小米/红米：在「应用管理 → 自动开京东」里把【自启动】和【后台弹出界面】都设为允许，锁屏定时也能直接弹出京东。\n"
                + "· 华为/荣耀/OPPO/vivo：在应用详情里允许「自启动 / 后台活动」，并把耗电管理设为「不限制」。\n"
                + "· 若到点只弹了通知而没直接进京东，点通知即可秒进（这是系统对后台拉起的限制）。\n"
                + "· 自动点「我的京豆」原理：无障碍服务只在每次刚打开京东的 90 秒内帮你点这两下，做完就停工，平时刷京东完全不受干扰。", 13, false);
        footer.setTextColor(Color.parseColor("#555555"));
        footer.setPadding(0, dp(14), 0, dp(30));
        root.addView(footer);

        setContentView(scroll);
        renderTimes();
        renderForestTimes();
        renderTbTimes();
    }

    @Override
    protected void onResume() {
        super.onResume();
        binding = true;
        enableSwitch.setChecked(Prefs.isEnabled(this));
        autoBeanSwitch.setChecked(Prefs.isAutoBean(this));
        forestSwitch.setChecked(Prefs.isForestEnabled(this));
        tbSwitch.setChecked(Prefs.isTbEnabled(this));
        binding = false;
        refreshStatus();
        renderTimes();
        renderForestTimes();
        renderTbTimes();
        refreshAccessStatus();
        uiHandler.removeCallbacks(uiTick);
        uiHandler.post(uiTick);
    }

    private void renderTbTimes() {
        if (tbTimesContainer == null) return;
        tbTimesContainer.removeAllViews();
        List<String> times = Prefs.getTbTimes(this);
        if (times.isEmpty()) {
            TextView empty = text("（还没添加淘宝农场时间点）", 13, false);
            empty.setTextColor(Color.parseColor("#888888"));
            tbTimesContainer.addView(empty);
            return;
        }
        for (String t : times) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));
            TextView tv = text("淘宝农场 每天 " + t, 18, true);
            tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(tv);
            Button del = new Button(this);
            del.setText("删除");
            del.setOnClickListener(v -> {
                Prefs.removeTbTime(MainActivity.this, t);
                Scheduler.scheduleAll(MainActivity.this);
                renderTbTimes();
                uiTick.run();
            });
            row.addView(del);
            tbTimesContainer.addView(row);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(uiTick);
    }

    private void renderForestTimes() {
        if (forestTimesContainer == null) return;
        forestTimesContainer.removeAllViews();
        List<String> times = Prefs.getForestTimes(this);
        if (times.isEmpty()) {
            TextView empty = text("（还没添加森林时间点，选好时间后点「添加森林运行时间点」）", 13, false);
            empty.setTextColor(Color.parseColor("#888888"));
            forestTimesContainer.addView(empty);
            return;
        }
        for (String t : times) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));
            TextView tv = text("森林 每天 " + t, 18, true);
            tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(tv);
            Button del = new Button(this);
            del.setText("删除");
            del.setOnClickListener(v -> {
                Prefs.removeForestTime(MainActivity.this, t);
                Scheduler.scheduleAll(MainActivity.this);
                renderForestTimes();
                uiTick.run();
            });
            row.addView(del);
            forestTimesContainer.addView(row);
        }
    }

    private void refreshAccessStatus() {
        if (accessStatusView == null) return;
        boolean on = isAccessibilityOn();
        accessStatusView.setText(on ? "✓ 无障碍已开启：到点会自动帮你点进「我的京豆」" : "✗ 无障碍未开启：开了才能自动点「我的」和「京豆」");
        accessStatusView.setTextColor(on ? Color.parseColor("#2E7D32") : Color.parseColor("#D32F2F"));
    }

    private boolean isAccessibilityOn() {
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        String pkg = getPackageName();
        for (String comp : enabled.split(":")) {
            if (comp.startsWith(pkg + "/")) return true;
        }
        return false;
    }

    private void checkPermissionsAndPrompt() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 100);
        }
    }

    private void openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am != null && am.canScheduleExactAlarms()) {
                AppOpener.toast(this, "精确闹钟权限已开启，无需再设置");
                return;
            }
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException e) {
                AppOpener.toast(this, "请在系统设置里搜索「闹钟和提醒」权限");
            }
        } else {
            AppOpener.toast(this, "当前系统默认支持精确闹钟");
        }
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
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
            AppOpener.toast(this, "请在应用详情里找到「自启动 / 后台弹出界面」并开启");
        } catch (Exception e) {
            AppOpener.toast(this, "请手动去系统设置里开启自启动和后台弹出界面");
        }
    }

    private void pinShortcut() {
        Intent target = new Intent(this, OpenAppActivity.class);
        target.setAction(Intent.ACTION_VIEW);
        target.setData(Uri.parse("jdauto://shortcut/" + System.currentTimeMillis()));

        if (Build.VERSION.SDK_INT >= 26) {
            ShortcutManager sm = (ShortcutManager) getSystemService(SHORTCUT_SERVICE);
            if (sm != null && sm.isRequestPinShortcutSupported()) {
                ShortcutInfo info = new ShortcutInfo.Builder(this, "jd_shortcut")
                        .setShortLabel("一键京东")
                        .setLongLabel("一键打开京东")
                        .setIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))
                        .setIntent(target)
                        .build();
                sm.requestPinShortcut(info, null);
                return;
            }
        }
        // 老机型走传统广播方式
        Intent shortcut = new Intent("com.android.launcher.action.INSTALL_SHORTCUT");
        shortcut.putExtra(Intent.EXTRA_SHORTCUT_NAME, "一键京东");
        shortcut.putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE,
                Intent.ShortcutIconResource.fromContext(this, R.mipmap.ic_launcher));
        shortcut.putExtra(Intent.EXTRA_SHORTCUT_INTENT, target);
        sendBroadcast(shortcut);
        AppOpener.toast(this, "已尝试添加到桌面，部分桌面需在系统设置允许「桌面快捷方式」");
    }

    private void renderTimes() {
        timesContainer.removeAllViews();
        List<String> times = Prefs.getTimes(this);
        if (times.isEmpty()) {
            TextView empty = text("（还没设置时间点，用上面的时间选择器加一个吧）", 13, false);
            empty.setTextColor(Color.parseColor("#888888"));
            timesContainer.addView(empty);
            return;
        }
        for (String t : times) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));

            TextView tv = text("每天 " + t, 20, true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tv.setLayoutParams(lp);
            row.addView(tv);

            Button del = new Button(this);
            del.setText("删除");
            del.setOnClickListener(v -> {
                Prefs.removeTime(MainActivity.this, t);
                Scheduler.scheduleAll(MainActivity.this);
                renderTimes();
                refreshStatus();
            });
            row.addView(del);
            timesContainer.addView(row);
        }
    }

    private void refreshStatus() {
        statusView.setText(Scheduler.describeNext(this));
        lastFireView.setText("上次触发记录：" + Prefs.getLastFireDesc(this));
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        if (bold) tv.getPaint().setFakeBoldText(true);
        tv.setTextColor(Color.parseColor("#222222"));
        tv.setPadding(0, dp(6), 0, dp(4));
        return tv;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        b.setLayoutParams(lp);
        return b;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(Color.parseColor("#EEEEEE"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(0, dp(16), 0, dp(10));
        v.setLayoutParams(lp);
        return v;
    }
}
