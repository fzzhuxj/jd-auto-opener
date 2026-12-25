package com.jdauto.opener;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.os.PowerManager;
import android.view.accessibility.AccessibilityNodeInfo;

import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Point;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 支付宝蚂蚁森林手机端独立执行器（移植自 full_harvest.py，用无障碍截图+手势替代电脑 ADB）。
 * 内部统一使用原脚本的虚拟画布坐标 1280x2772，执行手势时再按真实屏幕分辨率换算。
 */
public class ForestBot {
    public static final String ALIPAY_PKG = "com.eg.android.AlipayGphone";
    private static final int VW = 1280;
    private static final int VH = 2772;

    private static final double TH_ONEKEY = 0.85, TH_X2 = 0.75, TH_ZHUBAO = 0.75, TH_TEAM = 0.68;
    private static final double TH_REVIVE = 0.80, TH_REVIVE_CONFIRM = 0.75, TH_LINGJIANG = 0.70, TH_QUCHOUCJIANG = 0.75;

    private static final String[] TASK_KW = {"签到", "市集", "淘宝", "找不停", "果园"};
    private static final String[] SKIP_KW = {"兑换", "游戏", "消耗", "限时"};

    private final JdAccessibilityService svc;
    private final Context ctx;
    private volatile boolean running = false;
    private volatile boolean stopRequested = false;

    private int realW = 1280, realH = 2772;
    private Mat curImg = null;
    private final Map<String, Mat> tplCache = new HashMap<>();
    private PowerManager.WakeLock cpuLock, screenLock;

    // 统计计数
    private int ownCount = 0, totOk = 0, totX2 = 0, totZb = 0, totRevive = 0, totLq = 0, totQlq = 0, totLottery = 0, totQk = 0;

    private static class StopException extends RuntimeException {}

    private static class Hit {
        boolean found;
        double x, y, score;
        Hit(boolean f, double x, double y, double s) { this.found = f; this.x = x; this.y = y; this.score = s; }
    }

    private static class N {
        String t;
        double cx, cy;
        boolean click;
        N(String t, double cx, double cy, boolean click) { this.t = t; this.cx = cx; this.cy = cy; this.click = click; }
    }

    private static class Btn {
        String kind;
        double x, y;
        Btn(String kind, double x, double y) { this.kind = kind; this.x = x; this.y = y; }
    }

    private static class Ball {
        int x, y, area;
        Ball(int x, int y, int area) { this.x = x; this.y = y; this.area = area; }
    }

    public ForestBot(JdAccessibilityService svc) {
        this.svc = svc;
        this.ctx = svc.getApplicationContext();
        int[] sz = svc.getRealScreenSize();
        this.realW = sz[0];
        this.realH = sz[1];
    }

    public boolean isRunning() { return running; }
    public void requestStop() { stopRequested = true; }

    private void checkStop() {
        if (stopRequested || JdAccessibilityService.globalStopFlag) throw new StopException();
    }

    private void sleep(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            checkStop();
            long remain = end - System.currentTimeMillis();
            try {
                Thread.sleep(Math.min(200, Math.max(20, remain)));
            } catch (InterruptedException e) {
                throw new StopException();
            }
        }
    }

    private void status(String s) {
        android.util.Log.i("JdAutoBot", "[森林] " + s);
        Prefs.setForestStatus(ctx, s);
    }

    private static void release(Mat m) {
        try { if (m != null) m.release(); } catch (Exception ignored) {}
    }

    private void setCur(Mat m) {
        if (curImg != null && curImg != m) release(curImg);
        curImg = m;
    }

    private Mat loadTpl(String name) {
        Mat cached = tplCache.get(name);
        if (cached != null) return cached;
        try {
            InputStream in = ctx.getAssets().open("forest_templates/" + name);
            Bitmap bmp = BitmapFactory.decodeStream(in);
            in.close();
            if (bmp == null) return null;
            Mat rgba = new Mat();
            Utils.bitmapToMat(bmp, rgba);
            bmp.recycle();
            Mat bgr = new Mat();
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR);
            release(rgba);
            tplCache.put(name, bgr);
            return bgr;
        } catch (Exception e) {
            return null;
        }
    }

    private Hit find(Mat img, String tpl, double th) {
        if (img == null) return new Hit(false, 0, 0, 0);
        Mat t = loadTpl(tpl);
        if (t == null || img.rows() < t.rows() || img.cols() < t.cols()) return new Hit(false, 0, 0, 0);
        Mat res = new Mat();
        try {
            Imgproc.matchTemplate(img, t, res, Imgproc.TM_CCOEFF_NORMED);
            Core.MinMaxLocResult mmr = Core.minMaxLoc(res);
            boolean ok = mmr.maxVal >= th;
            return new Hit(ok, mmr.maxLoc.x + t.cols() / 2.0, mmr.maxLoc.y + t.rows() / 2.0, mmr.maxVal);
        } catch (Exception e) {
            return new Hit(false, 0, 0, 0);
        } finally {
            release(res);
        }
    }

    private Mat screenshot() {
        checkStop();
        Bitmap raw = svc.takeScreenshotSync();
        if (raw == null) return curImg;
        realW = raw.getWidth();
        realH = raw.getHeight();
        Bitmap scaled = (raw.getWidth() == VW && raw.getHeight() == VH)
                ? raw.copy(Bitmap.Config.ARGB_8888, false)
                : Bitmap.createScaledBitmap(raw, VW, VH, true);
        raw.recycle();
        Mat rgba = new Mat();
        Mat bgr = new Mat();
        try {
            Utils.bitmapToMat(scaled, rgba);
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR);
            setCur(bgr);
        } finally {
            release(rgba);
            scaled.recycle();
        }
        return curImg;
    }

    private void tapV(double vx, double vy) {
        checkStop();
        svc.tapReal((float) (vx * realW / VW), (float) (vy * realH / VH));
    }

    private void swipeV(double vx1, double vy1, double vx2, double vy2, long durMs) {
        checkStop();
        svc.swipeReal((float) (vx1 * realW / VW), (float) (vy1 * realH / VH),
                (float) (vx2 * realW / VW), (float) (vy2 * realH / VH), durMs);
    }

    private void back() {
        checkStop();
        svc.pressBack();
    }

    private String pkg() {
        // 优先实时读取当前窗口根节点包名；但顶部通知横幅/控制中心（含 systemui）只是临时浮层，底层真实前台包名取 foregroundPackage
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

    private void openAlipay() {
        AppOpener.launchPkgViaProxy(ctx, ALIPAY_PKG);
    }

    private void ensureAlipay() {
        if (!ALIPAY_PKG.equals(pkg())) {
            status("切回支付宝…");
            openAlipay();
            sleep(2000);
        }
    }

    // ================= 无障碍节点读取（返回虚拟画布坐标） =================

    private void collectNodes(AccessibilityNodeInfo n, List<N> out, int[] counter, int depth) {
        if (n == null || counter[0] > 1200 || depth > 32) return;
        counter[0]++;
        try {
            CharSequence tc = n.getText();
            String t = tc != null ? tc.toString().trim() : "";
            if (t.isEmpty()) {
                CharSequence dc = n.getContentDescription();
                t = dc != null ? dc.toString().trim() : "";
            }
            if (!t.isEmpty()) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (r.width() > 0 && r.height() > 0) {
                    double vcx = r.centerX() * VW / (double) realW;
                    double vcy = r.centerY() * VH / (double) realH;
                    out.add(new N(t, vcx, vcy, n.isClickable()));
                }
            }
            int cc = n.getChildCount();
            for (int i = 0; i < cc && i < 50; i++) {
                collectNodes(n.getChild(i), out, counter, depth + 1);
            }
        } catch (Exception ignored) {}
    }

    private List<N> allTextNodes() {
        List<N> out = new ArrayList<>();
        try {
            AccessibilityNodeInfo root = svc.rootNode();
            collectNodes(root, out, new int[1], 0);
        } catch (Exception ignored) {}
        return out;
    }

    private List<N> textNodes(String kw, boolean exact, boolean clickableOnly) {
        List<N> out = new ArrayList<>();
        for (N n : allTextNodes()) {
            if (clickableOnly && !n.click) continue;
            boolean m = exact ? n.t.equals(kw) : n.t.contains(kw);
            if (m) out.add(n);
        }
        return out;
    }

    private boolean hasText(String text) {
        return !textNodes(text, true, false).isEmpty();
    }

    private boolean clickText(String text, boolean exact) {
        List<N> list = textNodes(text, exact, true);
        if (list.isEmpty()) list = textNodes(text, exact, false);
        if (list.isEmpty()) return false;
        N n = list.get(0);
        tapV(n.cx, n.cy);
        return true;
    }

    // ================= 图像识别 =================

    private double greenRatio(int x, int y, int r) {
        int x0 = Math.max(0, x - r), y0 = Math.max(0, y - r);
        int rw = Math.min(VW, x + r) - x0, rh = Math.min(VH, y + r) - y0;
        if (rw <= 0 || rh <= 0 || curImg == null) return 0;
        Mat roi = new Mat(curImg, new org.opencv.core.Rect(x0, y0, rw, rh));
        Mat hsv = new Mat(), m = new Mat();
        double ratio = 0;
        try {
            Imgproc.cvtColor(roi, hsv, Imgproc.COLOR_BGR2HSV);
            Core.inRange(hsv, new Scalar(35, 150, 179), new Scalar(58, 255, 255), m);
            ratio = Core.countNonZero(m) / (double) (rw * rh);
        } finally {
            release(roi); release(hsv); release(m);
        }
        return ratio;
    }

    private List<Ball> detectOwnBalls() {
        List<Ball> out = new ArrayList<>();
        if (curImg == null) return out;
        Mat hsv = new Mat(), mask = new Mat(), labels = new Mat(), stats = new Mat(), cents = new Mat();
        Mat kernel = null;
        try {
            Imgproc.cvtColor(curImg, hsv, Imgproc.COLOR_BGR2HSV);
            Core.inRange(hsv, new Scalar(35, 150, 179), new Scalar(58, 255, 255), mask);
            kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, new Size(5, 5));
            Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN, kernel);
            int num = Imgproc.connectedComponentsWithStats(mask, labels, stats, cents);
            for (int i = 1; i < num; i++) {
                double wx = stats.get(i, 0)[0], wy = stats.get(i, 1)[0];
                double w = stats.get(i, 2)[0], h = stats.get(i, 3)[0], area = stats.get(i, 4)[0];
                double cx = cents.get(i, 0)[0], cy = cents.get(i, 1)[0];
                if (area > 2500 && area < 40000 && w > 45 && h > 40 && (w / h) > 0.55 && (w / h) < 1.8 && cy < 2300) {
                    out.add(new Ball((int) Math.round(cx), (int) Math.round(cy), (int) area));
                }
            }
        } finally {
            release(hsv); release(mask); release(labels); release(stats); release(cents); release(kernel);
        }
        out.sort((a, b) -> Integer.compare(b.area, a.area));
        return out;
    }

    private boolean isYellowButton(double cx, double cy) {
        int x = (int) cx, y = (int) cy, r = 28;
        int x0 = Math.max(0, x - r), y0 = Math.max(0, y - r);
        int rw = Math.min(VW, x + r) - x0, rh = Math.min(VH, y + r) - y0;
        if (rw <= 0 || rh <= 0 || curImg == null) return false;
        Mat roi = new Mat(curImg, new org.opencv.core.Rect(x0, y0, rw, rh));
        Mat hsv = new Mat(), m = new Mat(), gm = new Mat();
        double ratio = 0, gratio = 0;
        try {
            Imgproc.cvtColor(roi, hsv, Imgproc.COLOR_BGR2HSV);
            Core.inRange(hsv, new Scalar(5, 140, 180), new Scalar(35, 255, 255), m);
            Core.inRange(hsv, new Scalar(45, 90, 110), new Scalar(92, 255, 255), gm);
            ratio = Core.countNonZero(m) / (double) (rw * rh);
            gratio = Core.countNonZero(gm) / (double) (rw * rh);
        } finally {
            release(roi); release(hsv); release(m); release(gm);
        }
        // 排除绿色胶囊按钮（防止「去看看」绿色按钮因节点偏移压到旁边的 +30g 黄色角标被误判为黄色）
        return gratio < 0.15 && ratio > 0.15;
    }

    // ================= 主流程 =================

    public void run() {
        running = true;
        stopRequested = false;
        try {
            status("正在加载识图引擎…");
            if (!ensureOpenCV()) {
                status("启动失败：OpenCV 识图库加载失败");
                return;
            }
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                try {
                    cpuLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jdauto:forestCpu");
                    cpuLock.acquire(20 * 60 * 1000L);
                    screenLock = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE, "jdauto:forestScr");
                    screenLock.acquire(18 * 60 * 1000L);
                } catch (Exception ignored) {}
            }

            status("步骤1/5：正在进入蚂蚁森林主页…");
            if (!ensureForestHome("s1")) {
                status("未能进入森林主页，任务终止（请确认已登录支付宝且已开启蚂蚁森林）");
                return;
            }

            // 步骤2：收自己的能量球
            status("步骤2/5：开始收自己的能量球…");
            Set<String> tried = new HashSet<>();
            for (int rnd = 0; rnd < 18; rnd++) {
                checkStop();
                if (rnd > 0 && !ensureForestHome("s2")) break;
                List<Ball> balls = detectOwnBalls();
                Ball target = null;
                String key = null;
                for (Ball b : balls) {
                    String k = (b.x / 45) + "_" + (b.y / 45);
                    if (tried.contains(k)) continue;
                    if (greenRatio(b.x, b.y, 28) > 0.40) {
                        target = b; key = k; break;
                    }
                }
                if (target == null) break;
                tried.add(key);
                tapV(target.x, target.y);
                ownCount++;
                status("步骤2/5：正在收自己的能量球（已点 " + ownCount + " 次）…");
                sleep(1300);
                screenshot();
                if (!find(curImg, "team_entry.png", TH_TEAM).found) sleep(200);
            }

            // 步骤3：进入好友能量页
            status("步骤3/5：进入好友能量页…");
            if (!ensureForestHome("s3")) {
                status("无法回到森林主页，已提前结束");
                return;
            }
            Hit team = find(curImg, "team_entry.png", TH_TEAM);
            tapV(team.x, team.y);
            sleep(2800);
            screenshot();
            if (!find(curImg, "btn_yijianshou_core.png", 0.70).found) {
                sleep(1500);
                screenshot();
            }

            // 步骤4：遍历好友
            int stale = 0;
            for (int friend = 0; friend < 120; friend++) {
                checkStop();
                status("步骤4/5：遍历好友收能量中（第 " + (friend + 1) + " 屏，已收 " + totOk + " 次）…");
                ensureAlipay();

                Hit zb = find(curImg, "mark_zhubao.png", TH_ZHUBAO);
                boolean zbFound = zb.found;
                if (zb.found) {
                    tapV(zb.x, Math.max(100, zb.y - 120));
                    sleep(1000);
                    totZb++;
                    screenshot();
                }

                for (int i = 0; i < 5; i++) {
                    ensureAlipay();
                    if (!handleReviveOnce()) break;
                    totRevive++;
                }

                int inner = 0;
                while (inner < 10) {
                    checkStop();
                    ensureAlipay();
                    Hit ok = find(curImg, "btn_yijianshou_core.png", TH_ONEKEY);
                    if (!ok.found) break;
                    boolean hasX2 = find(curImg, "mark_x2.png", TH_X2).found;
                    tapV(ok.x, ok.y);
                    sleep(900);
                    if (hasX2) {
                        tapV(ok.x, ok.y);
                        sleep(900);
                        totX2++;
                    }
                    totOk++;
                    inner++;
                    screenshot();
                    if (!ALIPAY_PKG.equals(pkg())) {
                        ensureAlipay();
                        screenshot();
                        break;
                    }
                }

                boolean rvNow = find(curImg, "mark_revive.png", TH_REVIVE).found;
                if (inner == 0 && !zbFound && !rvNow) stale++; else stale = 0;
                if (stale >= 4) break;

                swipeV(VW / 2.0, VH * 0.82, VW / 2.0, VH * 0.30, 600);
                sleep(1200);
                screenshot();
                if (!ALIPAY_PKG.equals(pkg())) {
                    ensureAlipay();
                    sleep(1000);
                    screenshot();
                }
            }

            // 步骤5：领奖励弹窗黄色按钮 + 森林寻宝抽奖
            status("步骤5/5：开始领取奖励与抽奖…");
            runRewardStage();

        } catch (StopException se) {
            status("已手动停止。累计：自球" + ownCount + " 好友收" + totOk + " 领奖弹窗已处理");
        } catch (Throwable t) {
            android.util.Log.e("JdAutoBot", "ForestBot 异常堆栈", t);
            status("异常中止：" + t.getClass().getSimpleName() + " " + String.valueOf(t.getMessage()).replace("\n", " ") + "（累计自球" + ownCount + " 好友收" + totOk + "）");
        } finally {
            setCur(null);
            for (Mat m : tplCache.values()) release(m);
            tplCache.clear();
            releaseLocks();
            running = false;
        }
    }

    private String summaryText() {
        return "已完成：自球" + ownCount + "，好友一键收" + totOk + "(X2:" + totX2 + ")，猪宝" + totZb
                + "，复活" + totRevive + "；领奖：立领" + totLq + "/去领" + totQlq + "/抽奖" + totLottery + "/看看" + totQk;
    }

    private void releaseLocks() {
        try { if (cpuLock != null && cpuLock.isHeld()) cpuLock.release(); } catch (Exception ignored) {}
        try { if (screenLock != null && screenLock.isHeld()) screenLock.release(); } catch (Exception ignored) {}
    }

    private boolean openCvReady = false;

    private boolean ensureOpenCV() {
        if (openCvReady) return true;
        try {
            if (OpenCVLoader.initLocal()) {
                Mat m = new Mat(2, 2, CvType.CV_8UC1);
                m.release();
                openCvReady = true;
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            System.loadLibrary("c++_shared");
            System.loadLibrary("opencv_java4");
            Mat m = new Mat(2, 2, CvType.CV_8UC1);
            m.release();
            openCvReady = true;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ================= 归一与森林导航 =================

    private void restartAlipayHome() {
        // 与原脚本 d.app_start(ALIPAY, stop=True) 一致：回桌面→杀后台进程→冷启动回首页，避免残留 H5 页面和退穿桌面
        try {
            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
        } catch (Exception ignored) {}
        sleep(900);
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) am.killBackgroundProcesses(ALIPAY_PKG);
        } catch (Exception ignored) {}
        sleep(1000);
        openAlipay();
        sleep(4500);
    }

    private boolean ensureForestHome(String tag) {
        for (int i = 0; i < 12; i++) {
            checkStop();
            if (svc.rootNode() == null && (pkg() == null || pkg().isEmpty())) {
                status(tag + "：无障碍连接不可用（rootNode为空），停止任务");
                return false;
            }
            if (!ALIPAY_PKG.equals(pkg())) {
                status(tag + "：当前不在支付宝(" + pkg() + ")，拉起支付宝…");
                openAlipay();
                sleep(3500);
                continue;
            }
            screenshot();
            if (curImg != null && find(curImg, "team_entry.png", TH_TEAM).found) return true;

            boolean onHome = hasText("扫一扫") && hasText("蚂蚁森林");
            if (onHome) {
                status(tag + "：在支付宝首页，点击蚂蚁森林入口…");
                clickText("蚂蚁森林", true);
                sleep(3200);
                continue;
            }
            if (i >= 2) {
                status(tag + "：非首页非森林，强制重启支付宝回首页 (第" + (i + 1) + "次)…");
                restartAlipayHome();
            } else {
                back();
                sleep(1200);
            }
        }
        return false;
    }

    private boolean handleReviveOnce() {
        Hit rv = find(curImg, "mark_revive.png", TH_REVIVE);
        if (!rv.found) return false;
        tapV(rv.x, Math.max(100, rv.y - 95));
        sleep(1400);
        screenshot();
        Hit conf = find(curImg, "btn_revive_confirm.png", TH_REVIVE_CONFIRM);
        if (conf.found) {
            tapV(VW * 0.5, VH * 0.645);
            sleep(1600);
        }
        screenshot();
        return !find(curImg, "mark_revive.png", 0.70).found;
    }

    // ================= 领奖励弹窗 =================

    private boolean onRewardPopup() {
        if (!ALIPAY_PKG.equals(pkg())) return false;
        screenshot();
        return curImg != null && find(curImg, "reward_popup_header.png", 0.65).found;
    }

    private boolean enterRewardPopup(String tag) {
        if (!ensureForestHome(tag)) return false;
        Hit lj = find(curImg, "btn_lingjiangli.png", TH_LINGJIANG);
        if (!lj.found) {
            status(tag + "：未找到「领奖励」按钮（可能已全部领完）");
            return false;
        }
        tapV(lj.x, lj.y);
        sleep(2300);
        return onRewardPopup();
    }

    private boolean waitBackToPopup(String tag, int timeoutSec) {
        // 与原脚本 wait_back_to_popup 一致：原地等待倒计时/跳转自动完成，超时再强制重启支付宝重进弹窗
        long end = System.currentTimeMillis() + timeoutSec * 1000L;
        while (System.currentTimeMillis() < end) {
            checkStop();
            if (onRewardPopup()) return true;
            sleep(800);
        }
        status(tag + "：等待超时未回到奖励弹窗，强制重启支付宝重进");
        restartAlipayHome();
        return enterRewardPopup(tag + "_re");
    }

    private void popupResetScroll() {
        for (int i = 0; i < 4; i++) {
            swipeV(VW / 2.0, VH * 0.25, VW / 2.0, VH * 0.86, 350);
            sleep(250);
        }
    }

    private void popupScrollDown() {
        swipeV(VW / 2.0, VH * 0.83, VW / 2.0, VH * 0.29, 550);
        sleep(700);
    }

    private List<Btn> popupCurrentButtons(boolean includeLotteryTpl) {
        List<Btn> out = new ArrayList<>();
        screenshot();
        for (String kind : new String[]{"立即领取", "去领取", "去看看"}) {
            for (N n : textNodes(kind, true, false)) {
                if (n.cy > 150 && n.cy < 2650 && isYellowButton(n.cx, n.cy)) {
                    out.add(new Btn(kind, n.cx, n.cy));
                }
            }
        }
        if (includeLotteryTpl) {
            Hit q = find(curImg, "btn_quchoujiang.png", TH_QUCHOUCJIANG);
            if (q.found) out.add(new Btn("去抽奖", q.x, q.y));
        }
        return out;
    }

    private void handleAwardCountdown(int maxWaitSec) {
        long deadline = System.currentTimeMillis() + maxWaitSec * 1000L;
        while (System.currentTimeMillis() < deadline) {
            checkStop();
            if (onRewardPopup()) break;
            List<N> list = textNodes("领奖", false, false);
            if (list.isEmpty()) list = textNodes("领取", false, false);
            if (list.isEmpty()) {
                Hit ybtn = find(curImg, "btn_liji_choujiang.png", 0.80);
                if (ybtn.found) {
                    tapV(ybtn.x, ybtn.y);
                    sleep(2000);
                    break;
                }
                sleep(800);
                continue;
            }
            N n = list.get(0);
            Matcher m = Pattern.compile("(\\d+)\\s*[sS秒]").matcher(n.t);
            if (m.find()) {
                int sec = Integer.parseInt(m.group(1));
                sleep(Math.min(sec, 10) * 1000L + 800);
                List<N> l2 = textNodes("领奖", false, false);
                if (l2.isEmpty()) l2 = textNodes("领取", false, false);
                N target = l2.isEmpty() ? n : l2.get(0);
                tapV(target.cx, target.cy);
                sleep(2000);
                break;
            } else {
                tapV(n.cx, n.cy);
                sleep(2000);
                break;
            }
        }
    }

    private void runRewardStage() {
        if (!enterRewardPopup("s5")) {
            status(summaryText() + "（未进入奖励弹窗，已跳过领奖步骤）");
            return;
        }
        Map<String, Integer> btnTries = new HashMap<>();
        for (int cycle = 0; cycle < 10; cycle++) {
            checkStop();
            popupResetScroll();
            int emptyScreens = 0;
            for (int rnd = 0; rnd < 120; rnd++) {
                checkStop();
                if (!ALIPAY_PKG.equals(pkg()) || !onRewardPopup()) {
                    if (ALIPAY_PKG.equals(pkg())) handleAwardCountdown(12);
                    if (!waitBackToPopup("y" + cycle + "_" + rnd, 12)) return;
                    popupResetScroll();
                    emptyScreens = 0;
                    continue;
                }

                List<Btn> btns = popupCurrentButtons(false);
                // 同一个屏幕位置的按钮最多处理 2 次；消不掉的按钮自动跳过，防止死循环
                Btn pick = null;
                for (Btn cand : btns) {
                    String k = cand.kind + "@" + ((int) cand.x / 40) + "_" + ((int) cand.y / 40);
                    int cnt = btnTries.containsKey(k) ? btnTries.get(k) : 0;
                    if (cnt < 2) { pick = cand; btnTries.put(k, cnt + 1); break; }
                }
                if (pick != null) {
                    emptyScreens = 0;
                    Btn b = pick;
                    status("领奖中：处理「" + b.kind + "」按钮 @(" + (int) b.x + "," + (int) b.y + ")…");
                    if ("立即领取".equals(b.kind)) {
                        tapV(b.x, b.y);
                        totLq++;
                        sleep(1400);
                    } else if ("去领取".equals(b.kind)) {
                        tapV(b.x, b.y);
                        totQlq++;
                        sleep(2000);
                        if (!onRewardPopup()) {
                            handleAwardCountdown(12);
                            if (!onRewardPopup()) waitBackToPopup("qlq" + totQlq, 12);
                        }
                    } else if ("去抽奖".equals(b.kind)) {
                        if (doLotteryPage("lot_list_" + totLottery)) totLottery++;
                        else waitBackToPopup("lot_fail", 12);
                    } else if ("去看看".equals(b.kind)) {
                        tapV(b.x, b.y);
                        totQk++;
                        sleep(2000);
                        if (!onRewardPopup()) {
                            handleAwardCountdown(12);
                            if (!onRewardPopup()) waitBackToPopup("qk" + totQk, 12);
                        }
                    }
                    popupResetScroll();
                    continue;
                }

                emptyScreens++;
                if (emptyScreens >= 4) break;
                popupScrollDown();
            }

            if (!ALIPAY_PKG.equals(pkg()) || !onRewardPopup()) {
                if (!waitBackToPopup("lot_re_" + cycle, 12)) break;
            }
            popupResetScroll();
            List<Btn> btns = popupCurrentButtons(true);
            Btn lot = null;
            for (Btn b : btns) if ("去抽奖".equals(b.kind)) { lot = b; break; }
            if (lot == null) break;
            if (doLotteryPage(lot.x, lot.y)) totLottery++;
            else waitBackToPopup("lot_top_fail", 12);
        }
        status(summaryText());
    }

    // ================= 森林寻宝（内层抽奖页） =================

    private String joinedTexts() {
        StringBuilder sb = new StringBuilder();
        for (N n : allTextNodes()) sb.append(n.t).append(' ');
        return sb.toString();
    }

    private boolean lotteryPageReady() {
        String s = joinedTexts();
        return s.contains("立即抽奖") || s.contains("一键连抽") || s.contains("抽奖机会");
    }

    private void lotteryScrollTop() {
        for (int i = 0; i < 6; i++) {
            swipeV(VW / 2.0, VH * 0.25, VW / 2.0, VH * 0.85, 400);
            sleep(400);
        }
    }

    private boolean lotteryTabChanged(Mat before) {
        Mat after = null;
        try {
            Bitmap raw = svc.takeScreenshotSync();
            if (raw == null || before == null) return true;
            Bitmap scaled = (raw.getWidth() == VW && raw.getHeight() == VH)
                    ? raw.copy(Bitmap.Config.ARGB_8888, false)
                    : Bitmap.createScaledBitmap(raw, VW, VH, true);
            raw.recycle();
            Mat rgba = new Mat();
            Utils.bitmapToMat(scaled, rgba);
            after = new Mat();
            Imgproc.cvtColor(rgba, after, Imgproc.COLOR_RGBA2BGR);
            release(rgba);
            scaled.recycle();

            Mat diff = new Mat();
            Core.absdiff(after, before, diff);
            Scalar m = Core.mean(diff);
            release(diff);
            double avg = (m.val[0] + m.val[1] + m.val[2]) / 3.0;
            return avg > 8.0;
        } catch (Exception e) {
            return true;
        } finally {
            release(after);
        }
    }

    private N[] lotteryFindTask() {
        List<N> nodes = allTextNodes();
        List<N> titles = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (N n : nodes) {
            String ts = n.t;
            if (ts.isEmpty() || seen.contains(ts)) continue;
            boolean skip = false;
            for (String s : SKIP_KW) if (ts.contains(s)) { skip = true; break; }
            if (skip) continue;
            boolean hit = false;
            for (String k : TASK_KW) if (ts.contains(k)) { hit = true; break; }
            if (hit && !ts.contains("完成")) {
                titles.add(n);
                seen.add(ts);
            }
        }
        if (titles.isEmpty()) return null;

        N bestBtn = null;
        double bestD = 1e9;
        for (N t : titles) {
            for (N cb : nodes) {
                if (!cb.click || cb.t.isEmpty()) continue;
                double dy = cb.cy - t.cy;
                if (dy > 0 && dy < 460 && Math.abs(cb.cx - t.cx) < 460) {
                    double dist = Math.abs(cb.cx - t.cx) + dy;
                    if (dist < bestD) {
                        bestD = dist;
                        bestBtn = cb;
                    }
                }
            }
        }
        if (bestBtn == null) return null;
        for (N t : titles) {
            if (Math.abs(t.cx - bestBtn.cx) < 460 && bestBtn.cy - t.cy > 0 && bestBtn.cy - t.cy < 460) {
                return new N[]{t, bestBtn};
            }
        }
        return new N[]{titles.get(0), bestBtn};
    }

    private boolean lotteryClaim() {
        for (N n : textNodes("领取", true, true)) {
            tapV(n.cx, n.cy);
            sleep(1800);
            return true;
        }
        return false;
    }

    private boolean lotteryGuessPopup() {
        String h = joinedTexts();
        return h.contains("哪个商品价格") || h.contains("猜价格");
    }

    private void lotteryCloseGuessPopup() {
        tapV(1129, 645);
        sleep(1000);
        if (lotteryGuessPopup()) {
            tapV(640, 2420);
            sleep(1000);
        }
    }

    private void lotteryMarketFlow(double ax, double ay) {
        tapV(ax, ay);
        sleep(2800);
        long deadline = System.currentTimeMillis() + 45_000;
        while (System.currentTimeMillis() < deadline) {
            checkStop();
            if (lotteryGuessPopup()) lotteryCloseGuessPopup();
            String s = joinedTexts();
            if (s.contains("已完成") || s.contains("可领奖励")) break;
            swipeV(640, 1800, 640, 1000, 500);
            sleep(1800);
        }
        sleep(1200);
        back();
        sleep(2200);
        lotteryClaim();
    }

    private void lotteryDraw() {
        for (int i = 0; i < 20; i++) {
            checkStop();
            screenshot();
            Hit liji = find(curImg, "btn_liji_choujiang.png", 0.80);
            if (liji.found) {
                tapV(liji.x, liji.y);
                sleep(3000);
            } else {
                List<N> l = textNodes("一键连抽", false, true);
                if (!l.isEmpty()) {
                    tapV(l.get(0).cx, l.get(0).cy);
                    sleep(3000);
                } else {
                    return;
                }
            }
            screenshot();
            Hit sx = find(curImg, "btn_shouxiajiangli.png", 0.80);
            if (!sx.found) sx = find(curImg, "btn_zuorenwujixuchou.png", 0.80);
            if (sx.found) {
                tapV(sx.x, sx.y);
                sleep(2500);
            } else {
                boolean clicked = false;
                for (String k : new String[]{"收下奖励", "开心收下", "做任务继续抽"}) {
                    List<N> l = textNodes(k, false, true);
                    if (!l.isEmpty()) {
                        tapV(l.get(0).cx, l.get(0).cy);
                        sleep(2500);
                        clicked = true;
                        break;
                    }
                }
                if (!clicked) sleep(2000);
            }
        }
    }

    private boolean lotteryEnter(Double clickX, Double clickY) {
        if (clickX != null && clickY != null) {
            tapV(clickX, clickY);
            sleep(3000);
        } else {
            boolean clicked = clickText("去抽奖", true);
            if (!clicked) {
                screenshot();
                Hit q = find(curImg, "btn_quchoujiang.png", TH_QUCHOUCJIANG);
                if (q.found) { tapV(q.x, q.y); clicked = true; }
                sleep(3000);
            }
            if (!clicked) return false;
        }
        for (int i = 0; i < 10; i++) {
            if (lotteryPageReady()) return true;
            sleep(1000);
        }
        return false;
    }

    private boolean lotteryRecoverPage() {
        for (int i = 0; i < 10; i++) {
            checkStop();
            if (lotteryPageReady()) return true;
            if (!ALIPAY_PKG.equals(pkg())) {
                openAlipay();
                sleep(4000);
                continue;
            }
            if (onRewardPopup()) {
                Hit q = find(curImg, "btn_quchoujiang.png", TH_QUCHOUCJIANG);
                if (q.found) {
                    tapV(q.x, q.y);
                    sleep(3000);
                    continue;
                }
            }
            back();
            sleep(1400);
        }
        return enterRewardPopup("recover") && lotteryEnter(null, null);
    }

    private void lotteryDoTab(String tag) {
        for (int rnd = 0; rnd < 40; rnd++) {
            checkStop();
            status("森林寻宝（" + tag + "）：处理任务中…");
            lotteryScrollTop();
            N[] task = lotteryFindTask();
            if (task == null) {
                swipeV(VW / 2.0, VH * 0.83, VW / 2.0, VH * 0.30, 550);
                sleep(800);
                task = lotteryFindTask();
            }
            if (task == null) break;

            N title = task[0], action = task[1];
            if (title.t.contains("市集") || title.t.contains("逛逛")) {
                lotteryMarketFlow(action.cx, action.cy);
            } else {
                tapV(action.cx, action.cy);
                sleep(2800);
                for (int k = 0; k < 8; k++) {
                    if (lotteryPageReady() || onRewardPopup()) break;
                    back();
                    sleep(1200);
                }
                if (onRewardPopup() && !lotteryPageReady()) {
                    if (!lotteryEnter(null, null)) break;
                }
                lotteryClaim();
            }
            sleep(1000);
        }
        status("森林寻宝（" + tag + "）：开始抽奖…");
        lotteryDraw();
    }

    private boolean doLotteryPage(double clickX, double clickY) {
        return doLotteryPageInner(new double[]{clickX, clickY});
    }

    private boolean doLotteryPage(String tag) {
        return doLotteryPageInner(null);
    }

    private boolean doLotteryPageInner(double[] clickXY) {
        Double cx = clickXY != null ? clickXY[0] : null;
        Double cy = clickXY != null ? clickXY[1] : null;
        if (!lotteryEnter(cx, cy)) return false;
        lotteryDoTab("页签1");

        double[][] tabs = {{350, 320}, {820, 320}};
        for (double[] xy : tabs) {
            checkStop();
            Mat before = curImg != null ? curImg.clone() : null;
            tapV(xy[0], xy[1]);
            sleep(1800);
            lotteryScrollTop();
            boolean changed = lotteryTabChanged(before);
            release(before);
            if (!changed) continue;
            lotteryDoTab(xy[0] < 500 ? "左页签" : "右页签");
        }
        back();
        sleep(2200);
        if (!onRewardPopup()) waitBackToPopup("lot_out", 12);
        return true;
    }
}
