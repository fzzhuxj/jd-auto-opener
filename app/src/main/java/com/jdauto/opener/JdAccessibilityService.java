package com.jdauto.opener;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

/**
 * 只在「刚打开京东」的 90 秒时间窗内工作，做完两步立刻停工，不干扰日常使用。
 * 阶段 0：跳过开屏广告（若有）→ 点击底部「我的」
 * 阶段 1：在「我的」页面点击「我的京豆 / 京豆」→ 完工退出
 */
public class JdAccessibilityService extends AccessibilityService {

    public static volatile JdAccessibilityService instance;
    public volatile String foregroundPackage = "";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile ForestBot runningBot;
    private volatile TaobaoFarmBot runningTbBot;
    private volatile BaseTaskBot activeSubBot;
    private volatile Thread botThread;
    private volatile Thread jobThread;
    private volatile boolean suiteStopRequested = false;
    private volatile boolean jobPaused = false;
    private volatile boolean userPaused = false;
    private volatile boolean callAutoPaused = false;
    private volatile long callGoneSince = 0L;
    private volatile long lastCallCheckAt = 0L;
    private volatile long lastStatusAt = 0L;

    public boolean isJobPaused() { return jobPaused; }

    public synchronized void pauseJob() {
        userPaused = true;
        callAutoPaused = false;
        jobPaused = true;
        android.util.Log.i("JdAutoBot", "任务已暂停");
        setFloating("⏸ 已暂停 · 点「继续」恢复\n" + currentStatusText());
        try { FloatingWindow.get(this).syncPause(true, null); } catch (Exception ignored) {}
    }

    public synchronized void resumeJob() {
        userPaused = false;
        callAutoPaused = false;
        callGoneSince = 0L;
        jobPaused = false;
        android.util.Log.i("JdAutoBot", "任务已继续");
        lastStatusAt = System.currentTimeMillis();
        setFloating("▶ 运行中 · " + currentStatusText());
        try { FloatingWindow.get(this).syncPause(false, null); } catch (Exception ignored) {}
    }

    /** 检测到来电/通话时自动暂停；用户手动暂停优先，不被自动恢复覆盖。 */
    private synchronized void pauseByCall(String reason) {
        if (callAutoPaused || (jobPaused && userPaused)) return;
        callAutoPaused = true;
        jobPaused = true;
        callGoneSince = 0L;
        String msg = "📞 检测到" + reason + "，已自动暂停任务（通话结束后自动继续）";
        android.util.Log.i("JdAutoBot", msg);
        Prefs.setStatusKey(this, Prefs.KEY_SUITE_STATUS, msg);
        setFloating(msg);
        try { FloatingWindow.get(this).syncPause(true, "📞 通话中·已暂停"); } catch (Exception ignored) {}
    }

    private synchronized void resumeAfterCall() {
        if (!callAutoPaused || userPaused) return;
        callAutoPaused = false;
        callGoneSince = 0L;
        jobPaused = false;
        lastStatusAt = System.currentTimeMillis();
        android.util.Log.i("JdAutoBot", "📞 通话结束，任务自动继续");
        setFloating("▶ 通话结束，任务已继续 · " + currentStatusText());
        try { FloatingWindow.get(this).syncPause(false, null); } catch (Exception ignored) {}
    }

    public String currentStatusText() {
        BaseTaskBot sub = activeSubBot;
        if (sub != null) return sub.currentStatusText();
        if (runningBot != null) return Prefs.getForestStatus(this);
        if (runningTbBot != null) return Prefs.getTbStatus(this);
        return Prefs.getStatusKey(this, Prefs.KEY_SUITE_STATUS,
                Prefs.getStatusKey(this, Prefs.KEY_JD_STATUS, "运行中"));
    }

    public void touchStatus() {
        lastStatusAt = System.currentTimeMillis();
    }

    private void setFloating(String text) {
        try {
            FloatingWindow fw = FloatingWindow.get(this);
            if (fw.isVisible()) fw.update(text);
        } catch (Exception ignored) {}
    }

    private final Runnable heartbeat = new Runnable() {
        @Override
        public void run() {
            try {
                FloatingWindow fw = FloatingWindow.get(JdAccessibilityService.this);
                if (fw.isVisible()) {
                    boolean busy = (activeSubBot != null && activeSubBot.isRunning())
                            || (runningBot != null && runningBot.isRunning())
                            || (runningTbBot != null && runningTbBot.isRunning());
                    if (busy && !jobPaused) {
                        long stale = System.currentTimeMillis() - lastStatusAt;
                        if (lastStatusAt > 0L && stale > 90_000L) {
                            fw.update("⚠️ 可能卡住：无新动作 " + (stale / 1000) + " 秒\n" + currentStatusText());
                        } else {
                            fw.update("▶ 运行中 · " + currentStatusText());
                        }
                    }
                }
            } catch (Exception ignored) {}
            mainHandler.postDelayed(this, 5000L);
        }
    };

    public boolean isAnyBotRunning() {
        return (runningBot != null && runningBot.isRunning())
                || (runningTbBot != null && runningTbBot.isRunning())
                || (activeSubBot != null && activeSubBot.isRunning())
                || (jobThread != null && jobThread.isAlive());
    }

    public static volatile boolean globalStopFlag = false;

    public void stopAnyBot() {
        globalStopFlag = true;
        jobPaused = false;
        userPaused = false;
        callAutoPaused = false;
        callGoneSince = 0L;
        try { FloatingWindow.get(this).syncPause(false, null); } catch (Exception ignored) {}
        android.util.Log.i("JdAutoBot", "收到停止指令 runningBot=" + runningBot + " runningTbBot=" + runningTbBot + " activeSubBot=" + activeSubBot);
        synchronized (this) {
            suiteStopRequested = true;
            if (runningBot != null) runningBot.requestStop();
            if (runningTbBot != null) runningTbBot.requestStop();
            if (activeSubBot != null) activeSubBot.requestStop();
        }
        Prefs.setForestStatus(this, "已收到停止指令，正在收尾退出…");
        Prefs.setTbStatus(this, "已收到停止指令，正在收尾退出…");
        Prefs.setStatusKey(this, Prefs.KEY_JD_STATUS, "已收到停止指令，正在收尾退出…");
        Prefs.setStatusKey(this, Prefs.KEY_ALI_STATUS, "已收到停止指令，正在收尾退出…");
        Prefs.setStatusKey(this, Prefs.KEY_SUITE_STATUS, "已收到停止指令，正在收尾退出…");
    }

    private android.os.PowerManager.WakeLock suiteCpuLock, suiteScrLock;

    private void suiteStatus(String s) {
        android.util.Log.i("JdAutoBot", "[全套] " + s);
        Prefs.setStatusKey(this, Prefs.KEY_SUITE_STATUS, s);
    }

    public synchronized void startJob(final String job) {
        if (isAnyBotRunning()) {
            AppOpener.toast(this, "已有自动任务在运行，请先点停止或稍候");
            return;
        }
        if (android.os.Build.VERSION.SDK_INT < 30) {
            AppOpener.toast(this, "任务识图功能需要安卓 11 及以上系统");
            Prefs.setStatusKey(this, Prefs.KEY_SUITE_STATUS, "当前系统低于安卓 11，无法运行识图任务");
            return;
        }
        Prefs.clearNav(this);
        suiteStopRequested = false;
        globalStopFlag = false;
        dangerStop = false;
        dangerScreen = false;
        jobPaused = false;
        userPaused = false;
        callAutoPaused = false;
        callGoneSince = 0L;
        lastStatusAt = System.currentTimeMillis();
        jobThread = new Thread(() -> runJobLoop(job), "jdauto-job-" + job);
        jobThread.start();
        try {
            FloatingWindow.get(this).show("▶ 运行中 · " + job);
            mainHandler.removeCallbacks(heartbeat);
            mainHandler.postDelayed(heartbeat, 5000L);
            mainHandler.removeCallbacks(callGuard);
            mainHandler.postDelayed(callGuard, 1500L);
        } catch (Exception ignored) {}
    }

    private int runSubChild(BaseTaskBot b, boolean mirror, String prefix) {
        if (suiteStopRequested) { b.requestStop(); return 130; }
        b.setMirror(mirror ? Prefs.KEY_SUITE_STATUS : null, mirror ? prefix : "");
        activeSubBot = b;
        try {
            b.run();
        } catch (Throwable t) {
            android.util.Log.e("JdAutoBot", "sub bot error", t);
        } finally {
            activeSubBot = null;
        }
        return b.lastExitCode;
    }

    private void runForestChild() {
        FloatingWindow.get(this).show("▶ 森林任务运行中…");
        ForestBot fb = new ForestBot(this);
        runningBot = fb;
        try { fb.run(); } catch (Throwable ignored) {} finally { runningBot = null; }
    }

    private void runTbChild() {
        TaobaoFarmBot tb = new TaobaoFarmBot(this);
        runningTbBot = tb;
        try { tb.run(); } catch (Throwable ignored) {} finally { runningTbBot = null; }
    }

    private void runJdChainInternal(boolean mirrorSuite) {
        // 与桌面菜单 [3] 一致：京豆任务返回 2（安全验证）时跳过后面的秒杀和种豆
        suiteStatus("【京东任务 1/3】开始京豆全部任务…");
        int rc1 = runSubChild(new JdBeanBot(this, 30), mirrorSuite, "【京东·京豆】");
        if (suiteStopRequested) return;
        if (rc1 == 2) {
            String msg = "京东遇到安全验证（需手动完成滑块/轨迹验证），按菜单规则跳过秒杀和种豆得豆";
            suiteStatus(msg);
            Prefs.setStatusKey(this, Prefs.KEY_JD_STATUS, msg);
            return;
        }
        suiteStatus("【京东任务 2/3】开始秒杀 - 赚更多京豆…");
        runSubChild(new JdMiaoshaBot(this, 60), mirrorSuite, "【京东·秒杀】");
        if (suiteStopRequested) return;
        suiteStatus("【京东任务 3/3】开始种豆得豆「逛一逛」…");
        runSubChild(new ZddGuangguangBot(this), mirrorSuite, "【京东·种豆】");
        if (!mirrorSuite) {
            Prefs.setStatusKey(this, Prefs.KEY_JD_STATUS,
                    (suiteStopRequested ? "京东任务链已手动停止" : "京东任务链（京豆→秒杀→种豆得豆）执行完毕"));
        }
    }

    private void runAliChainInternal(boolean mirrorSuite) {
        suiteStatus("【支付宝任务 1/3】开始蚂蚁庄园装扮抽抽乐…");
        runSubChild(new AlipayManorDrawBot(this), mirrorSuite, "【支付宝·庄园】");
        if (suiteStopRequested) return;
        suiteStatus("【支付宝任务 2/3】开始蚂蚁庄园领饲料…");
        runSubChild(new AlipayManorFeedBot(this), mirrorSuite, "【支付宝·领饲料】");
        if (suiteStopRequested) return;
        suiteStatus("【支付宝任务 3/3】开始支付宝芭芭农场…");
        runSubChild(new AlipayFarmBot(this), mirrorSuite, "【支付宝·农场】");
        if (!mirrorSuite) {
            Prefs.setStatusKey(this, Prefs.KEY_ALI_STATUS,
                    suiteStopRequested ? "支付宝任务链已手动停止" : "支付宝任务链（庄园抽抽乐→领饲料→芭芭农场）执行完毕");
        }
    }

    private void runJobLoop(String job) {
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(android.content.Context.POWER_SERVICE);
        try {
            if (pm != null) {
                try {
                    suiteCpuLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "jdauto:suiteCpu");
                    suiteCpuLock.acquire(90 * 60 * 1000L);
                    suiteScrLock = pm.newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK | android.os.PowerManager.ON_AFTER_RELEASE, "jdauto:suiteScr");
                    suiteScrLock.acquire(85 * 60 * 1000L);
                } catch (Exception ignored) {}
            }

            if ("forest".equals(job)) { runForestChild(); return; }
            if ("lottery".equals(job)) {
                ForestBot fb = new ForestBot(this);
                runningBot = fb;
                try { fb.runLotteryOnly(); } catch (Throwable ignored) {} finally { runningBot = null; }
                return;
            }
            if ("taobao".equals(job)) { runTbChild(); return; }
            if ("jd_bean".equals(job)) { runSubChild(new JdBeanBot(this, 30), false, ""); return; }
            if ("jd_ms".equals(job)) { runSubChild(new JdMiaoshaBot(this, 60), false, ""); return; }
            if ("zdd".equals(job)) { runSubChild(new ZddGuangguangBot(this), false, ""); return; }
            if ("zdd_balls".equals(job)) { runSubChild(new ZddGuangguangBot(this, true), false, ""); return; }
            if ("manor".equals(job)) { runSubChild(new AlipayManorDrawBot(this), false, ""); return; }
            if ("manorfeed".equals(job)) { runSubChild(new AlipayManorFeedBot(this), false, ""); return; }
            if ("alimember".equals(job)) { runSubChild(new AlipayMemberBot(this), false, ""); return; }
            if ("alifarm".equals(job)) { runSubChild(new AlipayFarmBot(this), false, ""); return; }
            if ("jdchain".equals(job)) { runJdChainInternal(false); return; }
            if ("alichain".equals(job)) { runAliChainInternal(false); return; }

            if ("all".equals(job)) {
                // 菜单 [5]：1 森林 → 2 淘宝芭芭农场 → 3 京东三段 → 4 支付宝两段
                suiteStatus("【全套 1/4】蚂蚁森林：收能量 + 领奖励…");
                Prefs.setForestStatus(this, "一键全跑中：开始第 1 步蚂蚁森林");
                try { runForestChild(); } catch (Throwable t) { Prefs.setForestStatus(this, "森林异常结束，继续后续模块"); }

                if (!suiteStopRequested) {
                    sleepQuiet(3000);
                    Prefs.clearNav(this);
                    suiteStatus("【全套 2/4】淘宝芭芭农场：完整任务链…");
                    Prefs.setTbStatus(this, "一键全跑中：开始第 2 步淘宝芭芭农场");
                    try { runTbChild(); } catch (Throwable t) { Prefs.setTbStatus(this, "淘宝农场异常结束，继续后续模块"); }
                }

                if (!suiteStopRequested) {
                    sleepQuiet(3000);
                    Prefs.clearNav(this);
                    suiteStatus("【全套 3/4】京东：京豆 + 秒杀赚京豆 + 种豆得豆…");
                    try { runJdChainInternal(true); } catch (Throwable t) {
                        Prefs.setStatusKey(this, Prefs.KEY_JD_STATUS, "京东任务链异常结束：" + t.getMessage());
                    }
                }

                if (!suiteStopRequested) {
                    sleepQuiet(3000);
                    Prefs.clearNav(this);
                    suiteStatus("【全套 4/4】支付宝：庄园抽抽乐 + 领饲料 + 支付宝芭芭农场…");
                    try { runAliChainInternal(true); } catch (Throwable t) {
                        Prefs.setStatusKey(this, Prefs.KEY_ALI_STATUS, "支付宝任务链异常结束：" + t.getMessage());
                    }
                }

                suiteStatus(suiteStopRequested ? "一键全跑已手动停止（剩余模块不再执行）"
                        : "一键全跑全部结束：森林、淘宝农场、京东任务链、支付宝庄园与农场均已依次执行");
                Prefs.setStatusKey(this, Prefs.KEY_JD_STATUS, "全套流程结束（详情见上方一键全跑状态与各段末尾状态）");
                Prefs.setStatusKey(this, Prefs.KEY_ALI_STATUS, "全套流程结束（详情见上方一键全跑状态）");
            }
        } catch (Throwable t) {
            android.util.Log.e("JdAutoBot", "job loop error", t);
            suiteStatus("任务异常结束：" + t.getMessage());
        } finally {
            try { if (suiteCpuLock != null && suiteCpuLock.isHeld()) suiteCpuLock.release(); } catch (Exception ignored) {}
            try { if (suiteScrLock != null && suiteScrLock.isHeld()) suiteScrLock.release(); } catch (Exception ignored) {}
            runningBot = null;
            runningTbBot = null;
            activeSubBot = null;
            jobThread = null;
            jobPaused = false;
            userPaused = false;
            callAutoPaused = false;
            callGoneSince = 0L;
            mainHandler.removeCallbacks(heartbeat);
            mainHandler.removeCallbacks(callGuard);
            try { FloatingWindow.get(this).hide(); } catch (Exception ignored) {}
            try { performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME); } catch (Exception ignored) {}
        }
    }

    private void sleepQuiet(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end && !suiteStopRequested) {
            try { Thread.sleep(200); } catch (InterruptedException e) { break; }
        }
    }

    public synchronized void startTaobaoBot() {
        if (isAnyBotRunning()) {
            AppOpener.toast(this, "已有自动任务在运行，请先停止或稍候");
            return;
        }
        if (Build.VERSION.SDK_INT < 30) {
            Prefs.setTbStatus(this, "当前系统低于安卓 11，不支持无障碍后台截图识图");
            AppOpener.toast(this, "芭芭农场识图功能需要安卓 11 及以上系统");
            return;
        }
        TaobaoFarmBot bot = new TaobaoFarmBot(this);
        runningTbBot = bot;
        botThread = new Thread(() -> {
            try {
                bot.run();
            } catch (Throwable t) {
                Prefs.setTbStatus(JdAccessibilityService.this, "淘宝农场任务异常结束：" + t.getMessage());
            } finally {
                runningTbBot = null;
            }
        }, "taobao-farm-thread");
        lastStatusAt = System.currentTimeMillis();
        botThread.start();
    }

    public synchronized void startForestBot() {
        if (isAnyBotRunning()) {
            AppOpener.toast(this, "已有自动任务在运行，请稍候");
            return;
        }
        if (Build.VERSION.SDK_INT < 30) {
            Prefs.setForestStatus(this, "当前系统低于安卓 11，不支持无障碍后台截图识图");
            AppOpener.toast(this, "蚂蚁森林识图功能需要安卓 11 及以上系统");
            return;
        }
        ForestBot bot = new ForestBot(this);
        runningBot = bot;
        botThread = new Thread(() -> {
            try {
                bot.run();
            } catch (Throwable t) {
                Prefs.setForestStatus(JdAccessibilityService.this, "任务异常结束：" + t.getMessage());
            } finally {
                runningBot = null;
            }
        }, "forest-bot-thread");
        lastStatusAt = System.currentTimeMillis();
        botThread.start();
    }

    public synchronized void stopForestBot() {
        if (runningBot != null) {
            runningBot.requestStop();
            Prefs.setForestStatus(this, "已收到停止指令，正在收尾退出…");
        } else {
            AppOpener.toast(this, "当前没有正在运行的森林任务");
        }
    }

    /** 在任意线程调用：截取当前屏幕并转换为普通软件位图（调用方负责 recycle）。 */
    public android.graphics.Bitmap takeScreenshotSync() {
        if (Build.VERSION.SDK_INT < 30) return null;
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final android.graphics.Bitmap[] holder = new android.graphics.Bitmap[1];
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(),
                    new AccessibilityService.TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(ScreenshotResult screenshot) {
                            android.hardware.HardwareBuffer hw = screenshot.getHardwareBuffer();
                            try {
                                android.graphics.Bitmap hwBmp = android.graphics.Bitmap.wrapHardwareBuffer(
                                        hw, screenshot.getColorSpace());
                                if (hwBmp != null) {
                                    holder[0] = hwBmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                                    hwBmp.recycle();
                                }
                            } catch (Exception ignored) {
                            } finally {
                                hw.close();
                                latch.countDown();
                            }
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            if (android.util.Log.isLoggable("JdAutoBot", android.util.Log.WARN)) {
                                android.util.Log.w("JdAutoBot", "无障碍截图失败 errorCode=" + errorCode);
                            }
                            latch.countDown();
                        }
                    });
        } catch (Exception e) {
            android.util.Log.w("JdAutoBot", "无障碍截图异常 " + e);
            return null;
        }
        try {
            latch.await(4, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (holder[0] == null) {
            // 系统拒绝无障碍截图（errorCode=3）时，降级从电脑本地 ADB 桥接取实时屏幕。
            // 桥接未启动或不可达则返回 null，不影响其余无截图功能。
            return takeBridgeScreenshot();
        }
        return holder[0];
    }

    private volatile long lastBridgeLogAt = 0L;

    /** 本地调试兜底：按需请求电脑 ADB 桥接抓一帧实时屏幕，避免拿到过期画面。 */
    private synchronized android.graphics.Bitmap takeBridgeScreenshot() {
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir == null) return null;
            java.io.File shot = new java.io.File(dir, "shot.png");
            java.io.File req = new java.io.File(dir, "req.txt");
            if (shot.exists() && !shot.delete()) return null;
            java.io.FileOutputStream fos = new java.io.FileOutputStream(req, true);
            fos.write("1\n".getBytes());
            fos.close();
            for (int i = 0; i < 60; i++) {
                Thread.sleep(100);
                if (!shot.exists() || shot.length() < 10000) continue;
                android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(shot.getAbsolutePath());
                if (bmp == null) continue;
                if (System.currentTimeMillis() - lastBridgeLogAt > 5000) {
                    lastBridgeLogAt = System.currentTimeMillis();
                    android.util.Log.i("JdAutoBot", "按需桥接截图生效 " + bmp.getWidth() + "x" + bmp.getHeight()
                            + " wait=" + (i + 1) * 100 + "ms");
                }
                return bmp;
            }
            if (System.currentTimeMillis() - lastBridgeLogAt > 5000) {
                lastBridgeLogAt = System.currentTimeMillis();
                android.util.Log.w("JdAutoBot", "按需桥接截图超时（电脑桥接未启动？）");
            }
            return null;
        } catch (Exception e) {
            android.util.Log.w("JdAutoBot", "按需桥接截图异常 " + e);
            return null;
        }
    }

    public int[] getRealScreenSize() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                android.view.WindowManager wm = (android.view.WindowManager) getSystemService(android.content.Context.WINDOW_SERVICE);
                android.graphics.Rect r = wm.getCurrentWindowMetrics().getBounds();
                return new int[]{r.width(), r.height()};
            } catch (Exception ignored) {
            }
        }
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    // ============ 全局安全护栏：绝不允许自动化在支付/充值/下单页注入任何点击 ============
    public static volatile boolean dangerStop = false;
    private static final String[] DANGER_KW = {
            "付款方式", "支付密码", "确认支付", "立即付款", "确认付款", "充值号码",
            "内付款", "收银台", "选择支付方式", "订单支付", "快捷支付", "确认下单",
            "提交订单", "请付款", "支付金额", "支付订单",
            // 京东话费充值/面额页（曾误入 ¥200 充值倒计时页），提前拦住
            "使用京豆抵扣充值", "充话费享免单", "充多少免多少", "请选择优惠"
    };
    private volatile long lastDangerScanAt = 0L;
    private volatile boolean dangerScreen = false;

    /** 用当前窗口无障碍节点快速识别支付/充值结算页；命中即全局停机并拒绝手势。 */
    public boolean isDangerScreen() {
        if (dangerStop) return true;
        long now = System.currentTimeMillis();
        if (now - lastDangerScanAt < 450) return dangerScreen;
        lastDangerScanAt = now;
        try {
            StringBuilder sb = new StringBuilder(2048);
            int[] budget = new int[600]; // 最多遍历 600 个节点，保证每次点击前检测足够快
            for (AccessibilityNodeInfo root : allWindowRoots()) {
                if (root == null || budget[0] <= 0) break;
                collectTextFast(root, sb, budget, 0);
                if (budget[0] <= 0) break;
            }
            String all = sb.toString();
            for (String kw : DANGER_KW) {
                if (all.contains(kw)) {
                    dangerScreen = true;
                    dangerStop = true;
                    String msg = "⚠️ 安全护栏：检测到支付/充值页面（" + kw + "），已紧急停止全部任务，未执行任何付款";
                    android.util.Log.e("JdAutoBot", msg);
                    Prefs.setStatusKey(this, Prefs.KEY_SUITE_STATUS, msg);
                    Prefs.setStatusKey(this, Prefs.KEY_JD_STATUS, msg);
                    Prefs.setStatusKey(this, Prefs.KEY_ALI_STATUS, msg);
                    setFloating("⛔ " + msg);
                    stopAnyBot();
                    return true;
                }
            }
            dangerScreen = false;
        } catch (Throwable ignored) {}
        return false;
    }

    private void collectTextFast(AccessibilityNodeInfo n, StringBuilder sb, int[] budget, int depth) {
        if (n == null || budget[0] <= 0 || depth > 28) return;
        budget[0]--;
        CharSequence t = n.getText();
        if (t != null && t.length() > 0) sb.append(t).append('|');
        CharSequence d = n.getContentDescription();
        if (d != null && d.length() > 0) sb.append(d).append('|');
        int count = n.getChildCount();
        for (int i = 0; i < count && budget[0] > 0; i++) {
            collectTextFast(n.getChild(i), sb, budget, depth + 1);
        }
    }

    // ============ 来电/通话自动暂停：系统电话、微信电话、钉钉电话 ============
    /** 这类包只用于通话界面，出现即视为电话，不需要再找文字特征。 */
    private static final String[] CALL_PURE_PKGS = {
            "com.android.incallui", "com.android.phone", "com.android.server.telecom",
            "com.android.telecom", "com.miui.telephony.incallui"
    };
    /** 拨号盘/通讯录也用这些包，必须同时看到通话按钮文字才算正在通话，避免查号码误暂停。 */
    private static final String[] CALL_DIALER_PKGS = {
            "com.android.dialer", "com.google.android.dialer", "com.miui.dialer",
            "com.miui.telephony", "com.huawei.contacts", "com.oppo.contacts",
            "com.vivo.contacts", "com.samsung.android.dialer"
    };
    /** 通话页强特征，普通聊天页/拨号盘不会出现，避免误暂停。 */
    private static final String[] CALL_STRONG_KW = {
            "挂断", "结束通话", "通话中", "语音通话中", "视频通话中", "正在呼叫",
            "呼叫中", "正在拨号", "拨号中", "通话计时", "免提", "扬声器", "接听来电", "拒接"
    };

    private static boolean inArray(String[] arr, String p) {
        if (p == null || p.isEmpty()) return false;
        for (String s : arr) if (p.equals(s)) return true;
        return false;
    }

    /** 定时巡检当前窗口，识别到来电/通话就自动暂停，通话结束后自动恢复。 */
    private final Runnable callGuard = new Runnable() {
        @Override
        public void run() {
            try {
                if (isAnyBotRunning() || callAutoPaused) checkCallScreen();
            } catch (Throwable ignored) {}
            mainHandler.postDelayed(this, 1500L);
        }
    };

    private void checkCallScreen() {
        long now = System.currentTimeMillis();
        if (now - lastCallCheckAt < 1100L) return;
        lastCallCheckAt = now;
        String hit = findCallEvidence();
        if (hit != null) {
            callGoneSince = 0L;
            if (!callAutoPaused) pauseByCall(hit);
        } else if (callAutoPaused) {
            if (callGoneSince == 0L) callGoneSince = now;
            else if (now - callGoneSince >= 3500L) resumeAfterCall();
        }
    }

    private String findCallEvidence() {
        if (inArray(CALL_PURE_PKGS, foregroundPackage)) return "系统电话";
        try {
            java.util.List<AccessibilityWindowInfo> wins = getWindows();
            if (wins == null) return null;
            for (AccessibilityWindowInfo w : wins) {
                if (w == null || w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                String pkg = root.getPackageName() == null ? "" : root.getPackageName().toString();
                if (inArray(CALL_PURE_PKGS, pkg)) return "系统电话";
                boolean dialer = inArray(CALL_DIALER_PKGS, pkg);
                boolean wechat = "com.tencent.mm".equals(pkg);
                boolean dingtalk = "com.alibaba.android.dingtalk".equals(pkg)
                        || "com.dingtalk".equals(pkg);
                if (!dialer && !wechat && !dingtalk) continue;
                StringBuilder sb = new StringBuilder(1024);
                int[] budget = new int[400];
                collectTextFast(root, sb, budget, 0);
                String all = sb.toString();
                for (String kw : CALL_STRONG_KW) {
                    if (all.contains(kw)) {
                        String name = dialer ? "系统电话" : (wechat ? "微信电话" : "钉钉电话");
                        return name + "（" + kw + "）";
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** 暂停期间挂起手势注入，恢复后继续；停止/安全护栏命中则立即放弃本次手势。 */
    private boolean waitWhilePaused() {
        long waited = 0L;
        while (jobPaused && !dangerStop && !globalStopFlag) {
            try { Thread.sleep(200); } catch (InterruptedException e) { return false; }
            waited += 200L;
            if (waited > 30 * 60 * 1000L) return false;
        }
        return !dangerStop && !globalStopFlag;
    }

    public boolean tapReal(float x, float y) {
        if (isDangerScreen()) {
            android.util.Log.w("JdAutoBot", "安全护栏拦截点击 " + (int) x + "," + (int) y);
            return false;
        }
        if (!waitWhilePaused()) return false;
        Path path = new Path();
        path.moveTo(x, y);
        return dispatchSync(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 80)).build(), 1800);
    }

    public boolean swipeReal(float x1, float y1, float x2, float y2, long durationMs) {
        if (isDangerScreen()) return false;
        if (!waitWhilePaused()) return false;
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        return dispatchSync(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, durationMs)).build(),
                durationMs + 1800);
    }

    private boolean dispatchSync(GestureDescription g, long timeoutMs) {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        try {
            boolean ok = dispatchGesture(g, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    latch.countDown();
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    latch.countDown();
                }
            }, null);
            if (!ok) return false;
            latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public boolean pressBack() {
        return performGlobalAction(GLOBAL_ACTION_BACK);
    }

    public AccessibilityNodeInfo rootNode() {
        return getRootInActiveWindow();
    }

    /** 支付宝森林寻宝等 H5 活动常挂在独立浮层窗口，getRootInActiveWindow() 读不到，需要合并所有应用窗口 */
    public java.util.List<AccessibilityNodeInfo> allWindowRoots() {
        java.util.List<AccessibilityNodeInfo> roots = new java.util.ArrayList<>();
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null) roots.add(active);
        try {
            java.util.List<AccessibilityWindowInfo> wins = getWindows();
            if (wins != null) {
                for (AccessibilityWindowInfo w : wins) {
                    if (w == null) continue;
                    int type = w.getType();
                    if (type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    boolean dup = false;
                    for (AccessibilityNodeInfo old : roots) {
                        if (old == r) { dup = true; break; }
                    }
                    if (!dup) roots.add(r);
                }
            }
        } catch (Throwable ignored) {}
        return roots;
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacks(wakePathGuard);
        mainHandler.removeCallbacks(callGuard);
        mainHandler.removeCallbacks(heartbeat);
        if (instance == this) instance = null;
        super.onDestroy();
    }

        @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        // 只维护当前前台包名供任务脚本判断切回 App，不再自动点「我的/京豆」
        if (event.getPackageName() != null && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            foregroundPackage = event.getPackageName().toString();
        }
    }

    private void finishNav(String msg) {
        Prefs.clearNav(this);
        mainHandler.post(() -> Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
    }

    private static String nodeText(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        String s = t != null ? t.toString().trim() : "";
        if (!s.isEmpty()) return s;
        CharSequence d = n.getContentDescription();
        return d != null ? d.toString().trim() : "";
    }

    /** 在屏幕底部区域找「我的」标签。 */
    private AccessibilityNodeInfo findMineNode(AccessibilityNodeInfo root, int screenH) {
        AccessibilityNodeInfo exact = null;
        AccessibilityNodeInfo fuzzy = null;
        Rect r = new Rect();
        java.util.List<AccessibilityNodeInfo> all = flatten(root);
        for (AccessibilityNodeInfo n : all) {
            String s = nodeText(n);
            n.getBoundsInScreen(r);
            if (r.top < screenH * 0.6f || r.width() <= 0) continue;
            if ("我的".equals(s)) {
                if (exact == null) exact = n;
            } else if (s.startsWith("我的") && s.length() <= 5 && fuzzy == null) {
                fuzzy = n;
            }
        }
        return exact != null ? exact : fuzzy;
    }

    /** 找「我的京豆」/「京豆」入口：优先最短最精确的文字，避免误点长标题。 */
    private AccessibilityNodeInfo findBeanNode(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo best = null;
        int bestLen = Integer.MAX_VALUE;
        for (AccessibilityNodeInfo n : flatten(root)) {
            String s = nodeText(n);
            if (!s.contains("京豆") || s.length() > 12) continue;
            // 排除明显只是数字说明的节点
            if ("京豆".equals(s) || "我的京豆".equals(s)) {
                return n;
            }
            if (s.length() < bestLen) {
                bestLen = s.length();
                best = n;
            }
        }
        return best;
    }

    private AccessibilityNodeInfo findBestSkipNode(AccessibilityNodeInfo root) {
        for (AccessibilityNodeInfo n : flatten(root)) {
            String s = nodeText(n);
            if (s.contains("跳过") && s.length() <= 8) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (r.top < getResources().getDisplayMetrics().heightPixels * 0.3f) {
                    return n;
                }
            }
        }
        return null;
    }

    private java.util.List<AccessibilityNodeInfo> flatten(AccessibilityNodeInfo root) {
        java.util.List<AccessibilityNodeInfo> list = new java.util.ArrayList<>();
        java.util.List<AccessibilityNodeInfo> stack = new java.util.ArrayList<>();
        stack.add(root);
        int guard = 0;
        while (!stack.isEmpty() && guard++ < 800) {
            AccessibilityNodeInfo cur = stack.remove(stack.size() - 1);
            if (cur == null) continue;
            list.add(cur);
            int childCount;
            try {
                childCount = cur.getChildCount();
            } catch (Exception e) {
                continue;
            }
            for (int i = 0; i < childCount && i < 60; i++) {
                AccessibilityNodeInfo child = cur.getChild(i);
                if (child != null) stack.add(child);
            }
        }
        return list;
    }

    /** 优先找可点击的父节点执行点击；没有可点击父节点就点节点中心坐标。 */
    private static boolean clickNode(JdAccessibilityService service, AccessibilityNodeInfo node) {
        Rect nodeRect = new Rect();
        node.getBoundsInScreen(nodeRect);

        AccessibilityNodeInfo cur = node;
        for (int depth = 0; depth < 5 && cur != null; depth++) {
            try {
                if (cur.isClickable() && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
            } catch (Exception ignored) {
            }
            cur = cur.getParent();
        }

        if (nodeRect.width() > 0 && nodeRect.height() > 0) {
            return service.tapPoint(nodeRect.centerX(), nodeRect.centerY());
        }
        return false;
    }

    private void tapAtRatio(float rx, float ry) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        tapPoint(dm.widthPixels * rx, dm.heightPixels * ry);
    }

    private boolean tapPoint(float x, float y) {
        if (Build.VERSION.SDK_INT >= 26) {
            Path path = new Path();
            path.moveTo(x, y);
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, 100))
                    .build();
            try {
                return dispatchGesture(gesture, null, null);
            } catch (Exception e) {
                return false;
            }
        }
        return false;
    }

    @Override
    public void onInterrupt() {
    }

    private long lastWakePathAllowAt = 0L;

    /** 仅使用无障碍 ACTION_CLICK（不调用会阻塞主线程等待手势回调的 tapReal）。 */
    public boolean autoAllowWakePathDialog() {
        long now = System.currentTimeMillis();
        if (now - lastWakePathAllowAt < 1500L) return false;
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null) return false;
            CharSequence rp = root.getPackageName();
            String pkgStr = rp != null ? rp.toString() : "";
            if (!pkgStr.contains("securitycenter")) return false;
            StringBuilder allText = new StringBuilder();
            AccessibilityNodeInfo btn = findNodeByText(root, "始终允许", allText, new int[]{0});
            if (btn == null) return false;
            String joined = allText.toString();
            if (!joined.contains("想要打开") && !joined.contains("启动应用")) return false;
            lastWakePathAllowAt = now;
            android.util.Log.i("JdAutoBot", "检测到小米链式启动确认弹窗，自动点击「始终允许」放行");
            AccessibilityNodeInfo target = btn;
            for (int i = 0; i < 4 && target != null; i++) {
                if (target.isClickable() && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
                AccessibilityNodeInfo parent = target.getParent();
                target = parent;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private AccessibilityNodeInfo findNodeByText(AccessibilityNodeInfo n, String exact, StringBuilder allText, int[] cnt) {
        if (n == null || cnt[0] > 600) return null;
        cnt[0]++;
        try {
            CharSequence t = n.getText();
            if (t != null) {
                String s = t.toString().trim();
                allText.append(s).append(' ');
                if (exact.equals(s)) return n;
            }
            for (int i = 0; i < n.getChildCount() && i < 40; i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) {
                    AccessibilityNodeInfo hit = findNodeByText(c, exact, allText, cnt);
                    if (hit != null) return hit;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private final Runnable wakePathGuard = new Runnable() {
        @Override
        public void run() {
            try {
                if (isAnyBotRunning()) autoAllowWakePathDialog();
            } catch (Throwable ignored) {}
            mainHandler.postDelayed(this, 1200L);
        }
    };

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        lastStatusAt = System.currentTimeMillis();
        Prefs.clearNav(this);
        mainHandler.removeCallbacks(wakePathGuard);
        mainHandler.postDelayed(wakePathGuard, 1200L);
        mainHandler.removeCallbacks(callGuard);
        mainHandler.postDelayed(callGuard, 1500L);
    }
}
