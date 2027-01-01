package com.jdauto.opener;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.PowerManager;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * 5 个新移植脚本的共用基座：
 * - 坐标统一使用虚拟画布 1280x2772，与电脑原脚本完全一致；
 * - 支持「界面节点 + 离线 OCR」双通道感知；
 * - 所有睡眠和动作前都会检查停止标记，点停止后几秒内退出。
 */
public abstract class BaseTaskBot {
    public static final int VW = 1280;
    public static final int VH = 2772;

    protected static class StopException extends RuntimeException {}

    /** 返回码：0 正常完成，1 导航/进入失败，2 遇到安全验证（或原脚本约定的退出码 2），130 手动停止。 */
    public static class Item {
        public String text = "";
        public String desc = "";
        public String label = "";
        public int x1, y1, x2, y2;
        public boolean fromOcr;

        public Item(String text, String desc, int x1, int y1, int x2, int y2, boolean fromOcr) {
            this.text = text == null ? "" : text;
            this.desc = desc == null ? "" : desc;
            this.label = this.text.isEmpty() ? this.desc : this.text;
            this.x1 = x1; this.y1 = y1; this.x2 = x2; this.y2 = y2;
            this.fromOcr = fromOcr;
        }

        public double cx() { return (x1 + x2) / 2.0; }
        public double cy() { return (y1 + y2) / 2.0; }
        public int w() { return x2 - x1; }
        public int h() { return y2 - y1; }
        public boolean valid() { return w() > 8 && h() > 8; }

        public boolean hit(String kw) {
            return (label != null && label.contains(kw)) || (desc != null && desc.contains(kw));
        }

        public boolean exact(String kw) {
            return label.trim().equals(kw) || text.trim().equals(kw) || desc.trim().equals(kw);
        }
    }

    public static class Pos {
        public final double x, y;
        public Pos(double x, double y) { this.x = x; this.y = y; }
    }

    protected final JdAccessibilityService svc;
    protected final Context ctx;
    protected volatile boolean running = false;
    protected volatile boolean stopRequested = false;
    public volatile int lastExitCode = 0;

    protected int realW, realH;
    private PowerManager.WakeLock cpuLock, screenLock;

    protected String statusKey = Prefs.KEY_JD_STATUS;
    protected String mirrorKey = null;
    protected String mirrorPrefix = "";

    private List<Item> senseCache = null;

    public BaseTaskBot(JdAccessibilityService svc, String statusKey) {
        this.svc = svc;
        this.ctx = svc.getApplicationContext();
        this.statusKey = statusKey;
        int[] sz = svc.getRealScreenSize();
        this.realW = sz[0];
        this.realH = sz[1];
    }

    public boolean isRunning() { return running; }
    public void requestStop() { stopRequested = true; }
    public String currentStatusText() { return Prefs.getStatusKey(ctx, statusKey, "运行中"); }

    public void setMirror(String mirrorKey, String mirrorPrefix) {
        this.mirrorKey = mirrorKey;
        this.mirrorPrefix = mirrorPrefix;
    }

    protected abstract int runCode();

    public final void run() {
        running = true;
        stopRequested = false;
        try {
            FloatingWindow.get(svc).show((mirrorPrefix != null ? mirrorPrefix + " " : "") + "运行中…");
        } catch (Exception ignored) {}
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        try {
            if (pm != null) {
                try {
                    cpuLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jdauto:taskCpu");
                    cpuLock.acquire(40 * 60 * 1000L);
                } catch (Exception ignored) {}
                try {
                    screenLock = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE, "jdauto:taskScr");
                    screenLock.acquire(38 * 60 * 1000L);
                } catch (Exception ignored) {}
            }
            lastExitCode = runCode();
        } catch (StopException se) {
            lastExitCode = 130;
            status("已手动停止");
        } catch (Throwable t) {
            lastExitCode = 3;
            status("异常结束：" + t.getClass().getSimpleName() + (t.getMessage() != null ? " " + t.getMessage() : ""));
            Log.e("JdAutoBot", "bot error", t);
        } finally {
            try { if (cpuLock != null && cpuLock.isHeld()) cpuLock.release(); } catch (Exception ignored) {}
            try { if (screenLock != null && screenLock.isHeld()) screenLock.release(); } catch (Exception ignored) {}
            running = false;
            senseCache = null;
        }
    }

    protected void status(String s) {
        Log.i("JdAutoBot", mirrorPrefix + s);
        Prefs.setStatusKey(ctx, statusKey, s);
        if (mirrorKey != null && !mirrorKey.equals(statusKey)) {
            Prefs.setStatusKey(ctx, mirrorKey, (mirrorPrefix != null ? mirrorPrefix : "") + s);
        }
        try { svc.touchStatus(); } catch (Exception ignored) {}
    }

    protected void checkStop() {
        if (stopRequested || JdAccessibilityService.globalStopFlag || JdAccessibilityService.dangerStop) throw new StopException();
    }

    protected void sleep(double sec) {
        sleepMs((long) (sec * 1000L));
    }

    protected void sleepMs(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            checkStop();
            // 暂停时等待恢复；若期间点了「停止」或命中安全护栏，立即退出等待
            while (svc.isJobPaused() && !JdAccessibilityService.globalStopFlag && !JdAccessibilityService.dangerStop) {
                try { Thread.sleep(500); } catch (InterruptedException e) { throw new StopException(); }
            }
            checkStop();
            long remain = end - System.currentTimeMillis();
            try { Thread.sleep(Math.min(150, Math.max(20, remain))); }
            catch (InterruptedException e) { throw new StopException(); }
        }
        invalidate();
    }

    // ==================== 基础动作 ====================

    protected String pkg() {
        // 优先实时读根节点包名；但通知横幅/控制中心(systemui)只是浮层，此时回退非 systemui 的前台包名
        String p = null;
        try {
            AccessibilityNodeInfo r = svc.rootNode();
            if (r != null && r.getPackageName() != null) p = r.getPackageName().toString();
        } catch (Exception ignored) {}
        if (p != null && p.toLowerCase().contains("systemui")) {
            String fg = svc.foregroundPackage;
            if (fg != null && !fg.isEmpty() && !fg.toLowerCase().contains("systemui")) return fg;
        }
        if (p == null || p.isEmpty()) p = svc.foregroundPackage;
        return p == null ? "" : p;
    }

    protected boolean isPkg(String pkgName) {
        return pkgName != null && pkgName.equals(pkg());
    }

    protected void launchPkg(String pkgName) {
        AppOpener.launchPkgViaProxy(ctx, pkgName);
        invalidate();
    }

    protected void launchPkgClean(String pkgName) {
        AppOpener.launchPkgViaProxy(ctx, pkgName, true);
        invalidate();
    }

    protected void killPkg(String pkgName) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) am.killBackgroundProcesses(pkgName);
        } catch (Exception ignored) {}
        invalidate();
    }

    /**
     * 通过前台跳板拉起并确认目标包名真正到前台（内部 4 秒节流，每次重试间隔 >= waitSec 不会互相吞掉）。
     * 返回 true 后才允许调用方做 OCR 查找或点击，杜绝拉起失败时在别的应用上乱点。
     */
    protected boolean ensurePkgForeground(String pkgName, int maxTry, double waitSec) {
        for (int i = 0; i < maxTry; i++) {
            checkStop();
            if (isPkg(pkgName)) return true;
            launchPkg(pkgName);
            long end = System.currentTimeMillis() + (long) (waitSec * 1000L);
            while (System.currentTimeMillis() < end) {
                sleep(0.7);
                if (isPkg(pkgName)) {
                    sleep(1.0);
                    return true;
                }
            }
        }
        return isPkg(pkgName);
    }

    /**
     * 冷重启指定应用：killBackgroundProcesses 只能杀后台进程，必须先回桌面再杀，最后跳板拉起并确认前台。
     */
    protected boolean restartPkg(String pkgName, double waitSec) {
        home();
        sleep(1.0);
        killPkg(pkgName);
        sleep(1.2);
        return ensurePkgForeground(pkgName, 3, Math.max(5.0, waitSec));
    }

    /** 暂停期间所有动作（含返回/回桌面）一并挂起，避免来电时页面被继续切换。 */
    protected void waitIfPaused() {
        while (svc.isJobPaused() && !JdAccessibilityService.globalStopFlag && !JdAccessibilityService.dangerStop) {
            try { Thread.sleep(300); } catch (InterruptedException e) { throw new StopException(); }
        }
        checkStop();
    }

    protected void tapV(double vx, double vy) {
        checkStop();
        waitIfPaused();
        float x = (float) (vx * realW / VW), y = (float) (vy * realH / VH);
        // 无障碍节点里偶发屏外/负坐标假节点，直接忽略，避免 GestureDescription 抛异常中断整条链
        if (x < 0 || y < 0 || x >= realW || y >= realH) {
            android.util.Log.w("JdAutoBot", "忽略屏外点击坐标 " + x + "," + y);
            return;
        }
        svc.tapReal(x, y);
        invalidate();
    }

    protected void tapItem(Item b) {
        if (b != null) tapV(b.cx(), b.cy());
    }

    protected void tapItem(Item b, double waitSec) {
        if (b != null) tapV(b.cx(), b.cy());
        sleep(waitSec);
    }

    protected void tapPos(Pos p, double waitSec) {
        if (p != null) tapV(p.x, p.y);
        sleep(waitSec);
    }

    protected void swipeV(double vx1, double vy1, double vx2, double vy2, long durMs) {
        checkStop();
        waitIfPaused();
        svc.swipeReal((float) (vx1 * realW / VW), (float) (vy1 * realH / VH),
                (float) (vx2 * realW / VW), (float) (vy2 * realH / VH), durMs);
        invalidate();
    }

    /** 与原脚本 swipe(y1, y2, dur, wait) 一致：从 (640, y1) 滑到 (640, y2)。 */
    protected void swipeVertical(int y1, int y2, long durMs, double waitSec) {
        swipeV(VW / 2.0, y1, VW / 2.0, y2, durMs);
        sleep(waitSec);
    }

    protected void back() {
        checkStop();
        waitIfPaused();
        svc.pressBack();
        invalidate();
    }

    protected void back(double waitSec) {
        back();
        sleep(waitSec);
    }

    protected void home() {
        checkStop();
        waitIfPaused();
        svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
        invalidate();
    }

    // ==================== 感知 ====================

    protected void invalidate() {
        senseCache = null;
    }

    /** 京东顶部频道栏切到「特价」等页签时仍有「秒送」字样但无图标宫格，需点回顶部「首页」页签（非底部导航）。 */
    protected boolean tapJdTopHomeTab() {
        for (Item n : uiNodes()) {
            if (n.valid() && "首页".equals(n.label.trim()) && n.cx() > 170 && n.cx() < 400 && n.cy() > 150 && n.cy() < 300) {
                tapV(n.cx(), n.cy());
                sleep(1.2);
                return true;
            }
        }
        return false;
    }

    /** 外部活动页按返回时常弹出「放弃优惠 / 继续逛逛」挽留弹窗吞掉返回键；优先点「放弃优惠」。 */
    protected boolean dismissCouponRetention() {
        for (Item n : uiNodes()) {
            if (!n.valid()) continue;
            String t = n.label.replace(" ", "").trim();
            if (t.contains("放弃优") && t.length() <= 8 && n.cy() > 800) {
                tapV(n.cx(), n.cy());
                sleep(1.2);
                return true;
            }
        }
        for (Item o : ocr()) {
            String t = o.label.replace(" ", "").trim();
            if (t.contains("放弃优") && t.length() <= 8 && o.cy() > 800) {
                tapV(o.cx(), o.cy());
                sleep(1.2);
                return true;
            }
        }
        return false;
    }

    protected Bitmap shotScaled() {
        checkStop();
        Bitmap raw = svc.takeScreenshotSync();
        if (raw == null) return null;
        realW = raw.getWidth();
        realH = raw.getHeight();
        Bitmap scaled = null;
        try {
            scaled = (raw.getWidth() == VW && raw.getHeight() == VH)
                    ? raw.copy(Bitmap.Config.ARGB_8888, false)
                    : Bitmap.createScaledBitmap(raw, VW, VH, true);
        } catch (Exception ignored) {
        } finally {
            raw.recycle();
        }
        return scaled;
    }

    /** 对当前屏幕做一次离线中文 OCR（坐标已换算到 1280x2772 虚拟画布）。 */
    protected List<Item> ocr() {
        List<Item> out = new ArrayList<>();
        Bitmap bmp = shotScaled();
        if (bmp == null) return out;
        try {
            List<OcrEngine.Line> lines = OcrEngine.ocr(bmp);
            for (OcrEngine.Line l : lines) {
                if (l.text == null || l.text.isEmpty()) continue;
                out.add(new Item(l.text, "", l.x1, l.y1, l.x2, l.y2, true));
            }
        } catch (Exception ignored) {
        } finally {
            bmp.recycle();
        }
        return out;
    }

    /** 对 1280x2772 截图的指定区域裁剪放大后 OCR，返回拼接文字（用于小字计数、横幅「已领取」判定）。 */
    protected String ocrRegionText(int x1, int y1, int x2, int y2, float scale) {
        Bitmap bmp = shotScaled();
        if (bmp == null) return "";
        Bitmap crop = null, big = null;
        StringBuilder sb = new StringBuilder();
        try {
            int l = Math.max(0, Math.min(VW - 1, x1));
            int t = Math.max(0, Math.min(VH - 1, y1));
            int w = Math.min(VW - l, x2 - l);
            int h = Math.min(VH - t, y2 - t);
            if (w <= 0 || h <= 0) return "";
            crop = Bitmap.createBitmap(bmp, l, t, w, h);
            big = Bitmap.createScaledBitmap(crop, (int) (w * scale), (int) (h * scale), true);
            List<OcrEngine.Line> lines = OcrEngine.ocr(big);
            for (OcrEngine.Line line : lines) sb.append(line.text).append(" ");
        } catch (Exception ignored) {
        } finally {
            if (big != null) big.recycle();
            if (crop != null) crop.recycle();
            bmp.recycle();
        }
        return sb.toString();
    }

    protected void walkNode(AccessibilityNodeInfo n, List<Item> out, int[] counter, int depth) {
        if (n == null || counter[0] > 1500 || depth > 32) return;
        counter[0]++;
        try {
            CharSequence tc = n.getText();
            String t = tc != null ? tc.toString().trim() : "";
            CharSequence dc = n.getContentDescription();
            String d = dc != null ? dc.toString().trim() : "";
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.width() > 0 && r.height() > 0 && (!t.isEmpty() || !d.isEmpty())) {
                int vx1 = (int) (r.left * VW / (double) realW);
                int vy1 = (int) (r.top * VH / (double) realH);
                int vx2 = (int) (r.right * VW / (double) realW);
                int vy2 = (int) (r.bottom * VH / (double) realH);
                out.add(new Item(t, d, vx1, vy1, vx2, vy2, false));
            }
            int cc = n.getChildCount();
            for (int i = 0; i < cc && i < 80; i++) {
                AccessibilityNodeInfo child = n.getChild(i);
                if (child != null) walkNode(child, out, counter, depth + 1);
            }
        } catch (Exception ignored) {}
    }

    protected List<Item> uiNodes() {
        List<Item> out = new ArrayList<>();
        try {
            AccessibilityNodeInfo root = svc.rootNode();
            if (root != null) walkNode(root, out, new int[1], 0);
        } catch (Exception ignored) {}
        return out;
    }

    /** UI 节点 + OCR 合并感知，动作前复用缓存（与 jd_bean_bot.py 的 sense() 一致）。 */
    protected List<Item> sense() {
        if (senseCache == null) {
            List<Item> merged = new ArrayList<>(uiNodes());
            merged.addAll(ocr());
            senseCache = merged;
        }
        return senseCache;
    }

    // ==================== 通用查找小工具 ====================

    protected static String joinText(List<Item> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (Item it : items) {
            if (it.label == null || it.label.isEmpty() || !it.valid()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(it.label);
        }
        return sb.toString();
    }

    protected static String joinAll(List<Item> items) {
        StringBuilder sb = new StringBuilder();
        for (Item it : items) if (it.label != null) sb.append(it.label);
        return sb.toString();
    }

    protected static boolean containsAny(String text, String... kws) {
        if (text == null) return false;
        for (String k : kws) if (text.contains(k)) return true;
        return false;
    }

    protected static boolean containsAny(String text, List<String> kws) {
        if (text == null) return false;
        for (String k : kws) if (text.contains(k)) return true;
        return false;
    }
}
