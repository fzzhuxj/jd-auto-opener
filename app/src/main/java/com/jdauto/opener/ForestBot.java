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

    private static final String[] TASK_KW = {"签到", "市集", "淘宝", "找不停", "果园", "快手", "逛一逛", "守护"};
    private static final String[] SKIP_KW = {"兑换", "游戏", "消耗", "限时", "居民订单", "去下单", "今日头条"};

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
        String title = "";
        Btn(String kind, double x, double y) { this.kind = kind; this.x = x; this.y = y; }
        Btn(String kind, double x, double y, String title) { this(kind, x, y); this.title = title; }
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
        if (n == null || counter[0] > 1500 || depth > 32) return;
        counter[0]++;
        try {
            if (!n.isVisibleToUser()) return;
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
        int[] counter = new int[1];
        try {
            // 只遍历当前 App（支付宝）窗口，跳过通知栏等其它窗口，避免跨进程遍历几千节点卡死
            for (AccessibilityNodeInfo root : svc.allWindowRoots()) {
                if (root == null || root.getPackageName() == null) continue;
                if (!ALIPAY_PKG.contentEquals(root.getPackageName())) continue;
                collectNodes(root, out, counter, 0);
            }
        } catch (Exception ignored) {}
        List<N> uniq = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        for (N n : out) {
            String k = n.t + "@" + (int) (n.cx / 8) + "," + (int) (n.cy / 8);
            if (keys.add(k)) uniq.add(n);
        }
        return uniq;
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
            // 「为小队找能量」橙色横幅是好友能量页入口（不是左下角「队伍」图标，那个只会开队伍管理弹窗）
            if (!tapFriendEnergyEntry()) tapV(1110, 1860);
            sleep(2800);
            screenshot();
            if (!find(curImg, "btn_yijianshou_core.png", 0.70).found) {
                sleep(1500);
                screenshot();
            }
            // 若没进到好友能量页（例如停在森林主页或误开弹窗），回主页重试一次固定横幅位置
            if (!find(curImg, "btn_yijianshou_core.png", 0.70).found) {
                status("步骤3/5：首次未确认进入好友能量页，回森林主页重试…");
                if (ensureForestHome("s3r")) {
                    tapV(1110, 1860);
                    sleep(3000);
                    screenshot();
                }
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
        // 干净任务栈冷启动，避免恢复残留的外跳 H5/促销弹窗
        AppOpener.launchPkgViaProxy(ctx, ALIPAY_PKG, true);
        sleep(4500);
    }

    private boolean tapFriendEnergyEntry() {
        Hit team = find(curImg, "team_entry.png", TH_TEAM);
        if (team.found && team.y > 1500 && team.y < 2150) {
            tapV(team.x, team.y);
            return true;
        }
        // 橙色横幅 OCR 常读成「力小队 / L我能量」，认「能量」二字加右侧区域即可
        for (OcrEngine.Line l : lotteryOcrLines()) {
            if (l.cx() > 850 && l.cy() > 1680 && l.cy() < 2050
                    && (l.text.contains("找能量") || l.text.contains("我能量") || l.text.contains("能量"))) {
                tapV(Math.max(980, l.cx()), l.cy());
                return true;
            }
        }
        return false;
    }

    private boolean ensureForestHome(String tag) {
        for (int i = 0; i < 14; i++) {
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
            List<OcrEngine.Line> ls = lotteryOcrLines();
            // 只用当前屏幕实际渲染出的文字判断，避免被覆盖在森林主页上的弹窗骗过
            if (isForestHomeLines(ls)) return true;

            // 支付宝首页特征：「扫一扫 + 收付款」同时可见（顶部横幅浮动不影响这两个固定入口）
            if (ocrHas(ls, "扫一扫") && ocrHas(ls, "收付款")) {
                N entryNode = null;
                for (N n : allTextNodes()) {
                    if ("蚂蚁森林".equals(n.t) && n.cy > 450 && n.cy < 1800) { entryNode = n; break; }
                }
                if (entryNode != null) {
                    status(tag + "：在支付宝首页，点击蚂蚁森林入口…");
                    tapV(entryNode.cx, entryNode.cy);
                    sleep(3800);
                    continue;
                }
                boolean tappedOcr = false;
                for (OcrEngine.Line l : ls) {
                    if (l.text.contains("蚁森林") && l.cx() < 600 && l.cy() > 450 && l.cy() < 1800) {
                        status(tag + "：按屏幕文字点击蚂蚁森林入口…");
                        tapV(l.cx(), l.cy());
                        sleep(3800);
                        tappedOcr = true;
                        break;
                    }
                }
                if (tappedOcr) continue;
                status(tag + "：支付宝首页未找到蚂蚁森林入口，重新拉起支付宝…");
                openAlipay();
                sleep(3000);
                continue;
            }

            // 外跳确认弹窗先点「残忍放弃」留下
            boolean handledDialog = false;
            for (OcrEngine.Line l : ls) {
                if (l.text.contains("残忍放弃")) { tapV(l.cx(), l.cy()); sleep(1200); handledDialog = true; break; }
            }
            if (handledDialog) continue;

            // 覆盖弹窗（绿洲乐园/队伍/奖励）或外部 H5：逐级返回，不频繁杀进程重启
            back();
            sleep(1500);
            if (i >= 5 && i % 3 == 2) {
                status(tag + "：连续返回仍未到森林主页，重启支付宝回首页…");
                restartAlipayHome();
            }
        }
        return false;
    }

    private boolean ocrHas(List<OcrEngine.Line> ls, String kw) {
        if (ls == null) return false;
        for (OcrEngine.Line l : ls) if (l.text != null && l.text.contains(kw)) return true;
        return false;
    }

    /** 森林主页判定：按屏幕上的「森林广场 + 背包/领奖励」，排除弹窗遮挡后的背景残留 */
    private boolean isForestHome() {
        if (!ALIPAY_PKG.equals(pkg())) return false;
        return isForestHomeLines(lotteryOcrLines());
    }

    private boolean isForestHomeLines(List<OcrEngine.Line> ls) {
        if (ls == null || ls.isEmpty() || isRewardPopupLines(ls)) return false;
        if (ocrHas(ls, "成员管理") || ocrHas(ls, "绿洲乐园") || ocrHas(ls, "今日已开绿洲宝箱")) return false;
        boolean square = ocrHas(ls, "森林广场");
        boolean bag = ocrHas(ls, "背包");
        boolean reward = ocrHas(ls, "领奖励");
        return square && (bag || reward) || (bag && reward);
    }

    private boolean isRewardPopupLines(List<OcrEngine.Line> ls) {
        if (ls == null || ls.isEmpty()) return false;
        // 实测「活力值奖励」常被 OCR 读成「活カ偵奖励」，但「小队奖励」标签固定可见；森林寻宝字样又可能被能量挂件遮挡
        if (ocrHas(ls, "我的活力值") || ocrHas(ls, "小队奖励")) return true;
        return ocrHas(ls, "森林寻宝") && ocrHas(ls, "去抽奖");
    }

    /** 可见原生节点兜底：关闭奖励弹窗按钮、活力值奖励+小队奖励双页签只在奖励弹窗打开时出现 */
    private boolean isRewardPopupNodes(List<N> all) {
        boolean tabA = false, tabB = false;
        for (N n : all) {
            if (n.t.contains("关闭奖励弹窗")) return true;
            if (n.t.trim().equals("活力值奖励")) tabA = true;
            if (n.t.trim().equals("小队奖励")) tabB = true;
        }
        return tabA && tabB;
    }

    private boolean isRewardPopupNow(List<OcrEngine.Line> ls) {
        if (isRewardPopupLines(ls)) return true;
        if (!ALIPAY_PKG.equals(pkg())) return false;
        return isRewardPopupNodes(allTextNodes());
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
        return isRewardPopupNow(lotteryOcrLines());
    }

    private boolean enterRewardPopup(String tag) {
        if (!ensureForestHome(tag)) return false;
        for (int i = 0; i < 4; i++) {
            checkStop();
            List<OcrEngine.Line> ls = lotteryOcrLines();
            if (isRewardPopupNow(ls)) return true;
            if (!isForestHomeLines(ls)) {
                if (!ensureForestHome(tag)) return false;
                ls = lotteryOcrLines();
            }
            if (openRewardPopupOnce(ls)) return true;
            // 兜底：森林主页底部「领奖励」图标固定位置（OCR 偶尔漏读白色小字）
            tapV(700, 1850);
            sleep(2300);
            if (onRewardPopup()) return true;
            status(tag + "：未能打开「领奖励」弹窗（第 " + (i + 1) + " 次），回主页重试");
            if (!ensureForestHome(tag)) return false;
        }
        status(tag + "：未能打开「领奖励」弹窗");
        return false;
    }

    /** 用 OCR 找森林主页「领奖励」文字并点击其上方图标一次（不用旧模板，避免误点跳到别的 App） */
    private boolean openRewardPopupOnce() {
        return openRewardPopupOnce(lotteryOcrLines());
    }

    private boolean openRewardPopupOnce(List<OcrEngine.Line> ls) {
        double tx = -1, ty = -1;
        for (OcrEngine.Line l : ls) {
            if (l.text.contains("领奖励") && l.cy() > 1500 && l.cy() < 2200) { tx = l.cx(); ty = l.cy(); break; }
        }
        if (tx < 0) return false;
        tapV(tx, ty - 45);
        sleep(2300);
        return onRewardPopup();
    }

    /** 只清支付宝任务栈回首页，不杀进程（比重启支付宝快，也不动无障碍授权） */
    private void resetAlipayTaskHome() {
        try {
            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
        } catch (Exception ignored) {}
        sleep(500);
        AppOpener.launchPkgViaProxy(ctx, ALIPAY_PKG, true);
        sleep(3500);
    }

    private boolean waitBackToPopup(String tag, int timeoutSec) {
        // 轻量恢复优先：先按返回试 2~3 次；外部 H5 套娃页回不去就直接清任务栈回首页重进
        long end = System.currentTimeMillis() + timeoutSec * 1000L;
        int backCount = 0;
        while (System.currentTimeMillis() < end && backCount < 4) {
            checkStop();
            if (!ALIPAY_PKG.equals(pkg())) {
                status("切回支付宝…");
                openAlipay();
                sleep(2800);
                continue;
            }
            List<OcrEngine.Line> ls = lotteryOcrLines();
            if (isRewardPopupNow(ls)) return true;
            // 已退回支付宝首页：按首页入口重新进森林，不要乱按返回退出支付宝
            if (ocrHas(ls, "扫一扫") && ocrHas(ls, "收付款")) {
                if (!ensureForestHome(tag + "_home")) return false;
                if (openRewardPopupOnce()) return true;
                tapV(700, 1850);
                sleep(2300);
                if (onRewardPopup()) return true;
                continue;
            }
            if (isForestHomeLines(ls)) {
                if (openRewardPopupOnce(ls)) return true;
                tapV(700, 1850);
                sleep(2300);
                if (onRewardPopup()) return true;
                continue;
            }
            boolean handled = false;
            for (OcrEngine.Line l : ls) {
                if (l.text.contains("残忍放弃")) { tapV(l.cx(), l.cy()); sleep(1000); handled = true; break; }
            }
            if (handled) continue;
            back();
            backCount++;
            sleep(1300);
        }
        status(tag + "：返回未直达弹窗，清任务栈回首页重进（不杀进程）");
        resetAlipayTaskHome();
        if (enterRewardPopup(tag + "_re")) return true;
        restartAlipayHome();
        return enterRewardPopup(tag + "_re2");
    }

    private void popupResetScroll() {
        for (int i = 0; i < 2; i++) {
            swipeV(VW / 2.0, VH * 0.30, VW / 2.0, VH * 0.72, 350);
            sleep(250);
        }
    }

    private void popupScrollDown() {
        // 每行高约 250px，单次只滚约 2.5 行，避免一次跨 6 行漏掉中间任务
        swipeV(VW / 2.0, VH * 0.72, VW / 2.0, VH * 0.51, 450);
        sleep(750);
    }

    private static final String[] POPUP_ACTIONS = {
            "立即领取", "去领取", "去看看", "去浇水", "去参与", "逛一逛"
    };

    /** 奖励弹窗按钮：绿色/橙色实心胶囊都算，灰白「已领取/今日完成」不算。 */
    private boolean isPopupActionButton(double cx, double cy) {
        int x = (int) cx, y = (int) cy, r = 20;
        int x0 = Math.max(0, x - r), y0 = Math.max(0, y - r);
        int rw = Math.min(VW, x + r) - x0, rh = Math.min(VH, y + r) - y0;
        if (rw <= 0 || rh <= 0 || curImg == null) return false;
        Mat roi = new Mat(curImg, new org.opencv.core.Rect(x0, y0, rw, rh));
        Mat hsv = new Mat(), gm = new Mat(), om = new Mat();
        double gratio = 0, oratio = 0;
        try {
            Imgproc.cvtColor(roi, hsv, Imgproc.COLOR_BGR2HSV);
            Core.inRange(hsv, new Scalar(35, 90, 110), new Scalar(95, 255, 255), gm);
            Core.inRange(hsv, new Scalar(5, 130, 160), new Scalar(35, 255, 255), om);
            gratio = Core.countNonZero(gm) / (double) (rw * rh);
            oratio = Core.countNonZero(om) / (double) (rw * rh);
        } finally {
            release(roi); release(hsv); release(gm); release(om);
        }
        return gratio > 0.35 || oratio > 0.35;
    }

    private List<Btn> popupCurrentButtons(boolean includeLotteryTpl, List<OcrEngine.Line> ocr) {
        List<Btn> out = new ArrayList<>();
        // 按钮文字与坐标用原生节点（干净准确），标题用同一帧 OCR 文字（标题无原生节点）
        for (N n : allTextNodes()) {
            if (!n.click || n.cx < 850 || n.cy < 500 || n.cy > 2720) continue;
            String t = n.t.trim();
            boolean matched = false;
            for (String k : POPUP_ACTIONS) if (t.equals(k)) { matched = true; break; }
            if (matched && isPopupActionButton(n.cx, n.cy)) {
                out.add(new Btn(t, n.cx, n.cy, findRowTitleOcr(ocr, n.cx, n.cy)));
            }
        }
        if (includeLotteryTpl) {
            // 顶部「森林寻宝 → 去抽奖」在固定卡片右上角；列表里同名的「去抽奖」是小游戏，不能点
            Hit q = find(curImg, "btn_quchoujiang.png", TH_QUCHOUCJIANG);
            if (q.found && q.y < 1500) out.add(new Btn("去抽奖", q.x, q.y));
            else if (ocrHas(ocr, "森林寻宝")) {
                out.add(new Btn("去抽奖", 1078, 1015));
            }
        }
        return out;
    }

    /** 奖励弹窗的任务标题没有原生节点，从同一帧 OCR 结果里找按钮左侧同一行的标题 */
    private String findRowTitleOcr(List<OcrEngine.Line> ocr, double bx, double by) {
        if (ocr == null) return "";
        String best = "";
        double bestScore = 1e9;
        for (OcrEngine.Line l : ocr) {
            String s = l.text == null ? "" : l.text.trim();
            if (s.length() < 4 || s.length() > 28) continue;
            if (l.x2 > bx - 90 || by < 1450) continue;
            double dy = Math.abs(l.cy() - by);
            if (dy > 95) continue;
            boolean btnWord = false;
            for (String k : POPUP_ACTIONS) if (s.equals(k)) { btnWord = true; break; }
            if (btnWord) continue;
            if (s.contains("活力值") || s.contains("森林寻宝") || s.contains("绿色承诺") || s.contains("继续赚能量")
                    || s.contains("小队奖励") || s.contains("去抽奖")) continue;
            if (s.matches(".*[+＋]\\d+g.*") && s.length() <= 8) continue;
            double score = dy + Math.max(0, 240 - l.x1) * 0.3;
            if (score < bestScore) { bestScore = score; best = s; }
        }
        return best.replaceAll("\\([^)]*\\)", "").trim();
    }

    /** 外部浏览页只等「带秒数的倒计时领奖」，绝不盲点页面上的普通「领取」按钮 */
    private void handleAwardCountdown(int maxWaitSec) {
        long deadline = System.currentTimeMillis() + maxWaitSec * 1000L;
        while (System.currentTimeMillis() < deadline) {
            checkStop();
            List<OcrEngine.Line> ls = lotteryOcrLines();
            if (isRewardPopupLines(ls)) return;
            boolean sawCountdown = false;
            for (OcrEngine.Line l : ls) {
                Matcher m = Pattern.compile("(\\d+)\\s*[sS秒]").matcher(l.text);
                if (m.find() && (l.text.contains("领奖") || l.text.contains("领取"))) {
                    sawCountdown = true;
                    int sec = Integer.parseInt(m.group(1));
                    sleep(Math.min(Math.max(sec, 1), 10) * 1000L + 500);
                    // 倒计时结束后只点明确的领奖短按钮
                    for (OcrEngine.Line b : lotteryOcrLines()) {
                        String t = b.text.trim();
                        if ((t.equals("领奖") || t.equals("领取奖励") || t.equals("立即领奖") || t.equals("去领奖"))
                                && b.cy() > 1300) {
                            tapV(b.cx(), b.cy());
                            sleep(1500);
                            break;
                        }
                    }
                    return;
                }
            }
            if (!sawCountdown) sleep(1100);
        }
    }

    private boolean isToutiaoRow(List<OcrEngine.Line> ls, Btn cand) {
        if (cand.title != null && cand.title.contains("今日头条")) return true;
        if (ls == null) return false;
        for (OcrEngine.Line l : ls) {
            if (l.text.contains("今日头条") && Math.abs(l.cy() - cand.y) <= 130) return true;
        }
        return false;
    }

    /** 标题清洗：取最长中文段滤掉 OCR 混入的角标噪声，并纠正常见错字 */
    private String cleanTitleKey(String s) {
        if (s == null) return "";
        Matcher m = Pattern.compile("[\\u4e00-\\u9fa5]{3,}").matcher(s);
        String best = "";
        while (m.find()) {
            String g = m.group();
            if (g.length() > best.length()) best = g;
        }
        if (best.isEmpty()) best = s;
        return best.replace("妈蚁", "蚂蚁").replace("蚂蚊", "蚂蚁").replace("蚂妈", "蚂蚁").trim();
    }

    /** 同一按钮文案下，标题只差 1~2 个识别错字也归并成同一个去重键 */
    private String matchTriedKey(Map<String, Integer> map, Btn cand) {
        String ct = cleanTitleKey(cand.title);
        if (!ct.isEmpty()) {
            String prefix = "T:" + cand.kind + ":";
            String exact = prefix + ct;
            if (map.containsKey(exact)) return exact;
            for (String k : map.keySet()) {
                if (k.startsWith(prefix)) {
                    String old = k.substring(prefix.length());
                    if (Math.abs(old.length() - ct.length()) <= 2 && editDistanceLe(old, ct, 2)) return k;
                }
            }
            return exact;
        }
        return cand.kind + "@" + ((int) cand.x / 40) + "_" + ((int) cand.y / 45);
    }

    private boolean editDistanceLe(String a, String b, int maxD) {
        int n = a.length(), m = b.length();
        int[][] dp = new int[n + 1][m + 1];
        for (int i = 0; i <= n; i++) dp[i][0] = i;
        for (int j = 0; j <= m; j++) dp[0][j] = j;
        for (int i = 1; i <= n; i++) {
            int rowMin = Integer.MAX_VALUE;
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                dp[i][j] = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
                if (dp[i][j] < rowMin) rowMin = dp[i][j];
            }
            if (rowMin > maxD) return false;
        }
        return dp[n][m] <= maxD;
    }

    private void runRewardStage() {
        if (!enterRewardPopup("s5")) {
            status(summaryText() + "（未进入奖励弹窗，已跳过领奖步骤）");
            return;
        }
        Map<String, Integer> btnTries = new HashMap<>();
        int recoverFails = 0, lotteryRuns = 0, emptyScrolls = 0;
        String lastEmptySig = null;
        popupResetScroll();

        for (int rnd = 0; rnd < 150; rnd++) {
            checkStop();
            List<OcrEngine.Line> ls = lotteryOcrLines();
            if (!ALIPAY_PKG.equals(pkg()) || !isRewardPopupNow(ls)) {
                if (ALIPAY_PKG.equals(pkg())) handleAwardCountdown(8);
                if (!isRewardPopupNow(lotteryOcrLines())) {
                    if (!waitBackToPopup("y" + rnd, 12)) {
                        recoverFails++;
                        if (recoverFails >= 3) {
                            status("领奖恢复多次未回到弹窗，提前结束领奖。" + summaryText());
                            return;
                        }
                    } else {
                        recoverFails = 0;
                    }
                } else {
                    recoverFails = 0;
                }
                lastEmptySig = null;
                emptyScrolls = 0;
                continue;
            }
            recoverFails = 0;

            // 每轮奖励阶段最多进 2 次「森林寻宝」，避免任务做完后反复空进抽奖页
            List<Btn> btns = popupCurrentButtons(lotteryRuns < 2, ls);
            Btn pick = null;
            for (Btn cand : btns) {
                // 用户明确不做今日头条：标题漏读时按同一行附近的「今日头条」字样兜底排除
                if (isToutiaoRow(ls, cand)) continue;
                String key = matchTriedKey(btnTries, cand);
                boolean hasTitle = cand.title != null && !cleanTitleKey(cand.title).isEmpty();
                int maxTry = hasTitle ? 2 : 1; // 空标题任务最多试一次，避免反复在外部页打转
                int cnt = btnTries.containsKey(key) ? btnTries.get(key) : 0;
                if (cnt < maxTry) { pick = cand; btnTries.put(key, cnt + 1); break; }
            }

            if (pick == null) {
                StringBuilder sb = new StringBuilder();
                for (Btn b : btns) sb.append(b.kind).append('@').append((int) b.y / 30).append(',');
                String sig = sb.toString();
                if (sig.equals(lastEmptySig) || emptyScrolls >= 10) {
                    status("领奖弹窗已无新的可做按钮，结束领奖");
                    break;
                }
                lastEmptySig = sig;
                emptyScrolls++;
                popupScrollDown();
                continue;
            }

            lastEmptySig = null;
            emptyScrolls = 0;
            Btn b = pick;
            status("领奖中：处理「" + b.kind + "」" + (b.title.isEmpty() ? "" : "（" + b.title + "）") + "…");
            if ("立即领取".equals(b.kind)) {
                tapV(b.x, b.y);
                totLq++;
                sleep(1400);
            } else if ("去领取".equals(b.kind)) {
                tapV(b.x, b.y);
                totQlq++;
                sleep(2000);
                if (!onRewardPopup()) {
                    handleAwardCountdown(8);
                    if (!onRewardPopup()) waitBackToPopup("qlq" + totQlq, 12);
                }
            } else if ("去抽奖".equals(b.kind)) {
                lotteryRuns++;
                // 先回弹窗顶部确保「森林寻宝」卡片可见，避免滚动后点偏
                popupResetScroll();
                screenshot();
                double lx = 1078, ly = 1015;
                Hit q = find(curImg, "btn_quchoujiang.png", TH_QUCHOUCJIANG);
                if (q.found && q.y > 750 && q.y < 1250) { lx = q.x; ly = q.y; }
                if (doLotteryPage(lx, ly)) totLottery++;
                else waitBackToPopup("lot_fail", 12);
            } else {
                // 去看看 / 逛一逛 / 去浇水 / 去参与：跳过去做简单浏览再回来
                tapV(b.x, b.y);
                totQk++;
                sleep(2500);
                if (!onRewardPopup()) {
                    swipeV(VW / 2.0, VH * 0.68, VW / 2.0, VH * 0.36, 600);
                    handleAwardCountdown(7);
                    if (!onRewardPopup()) waitBackToPopup("qk" + totQk, 13);
                }
            }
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
        // 抽奖页判定只用 OCR 认屏幕上的「立即抽奖/一键连抽」按钮；
        // 背景隐藏节点里也有「抽奖机会」等字样，用节点判断会在跳转市集页后仍误判为抽奖页
        for (OcrEngine.Line l : lotteryOcrLines()) {
            if (l.text.contains("立即抽奖") || l.text.contains("一键连抽")) return true;
        }
        return false;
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

    /** 森林寻宝是 H5 浮层，无障碍节点树读不到，用本地离线中文 OCR 识别任务列表与按钮 */
    private List<OcrEngine.Line> lotteryOcrLines() {
        screenshot();
        Bitmap bmp = null;
        Mat rgb = null;
        try {
            if (curImg == null) return new ArrayList<>();
            rgb = new Mat();
            Imgproc.cvtColor(curImg, rgb, Imgproc.COLOR_BGR2RGB);
            bmp = Bitmap.createBitmap(VW, VH, Bitmap.Config.ARGB_8888);
            Utils.matToBitmap(rgb, bmp);
            return OcrEngine.ocr(bmp);
        } catch (Exception ignored) {
            return new ArrayList<>();
        } finally {
            release(rgb);
            if (bmp != null) bmp.recycle();
        }
    }

    private static final String[] LOTTERY_BTN_KW = {
            "签到", "去逛逛", "去逛", "马上玩", "去完成", "去领取", "去参与", "去看看", "去抽奖"
    };

    private N[] lotteryFindTaskOcr(Set<String> skipKeys) {
        List<OcrEngine.Line> lines = lotteryOcrLines();
        if (lines.isEmpty()) return null;
        List<OcrEngine.Line> sorted = new ArrayList<>(lines);
        sorted.sort((a, b) -> Integer.compare(a.y1, b.y1));
        for (OcrEngine.Line t : sorted) {
            if (t.cy() < 600 || t.cy() > 2720) continue;
            String ts = t.text;
            if (ts.contains("已签到") || ts.contains("已领取") || ts.contains("已完成") || ts.contains("今日完成")) continue;
            // 排除卡片副标题（如「浏览市集15s,可得1次机会」），避免与主标题重复匹配同一个按钮
            if (ts.contains("次机会") || ts.contains("可得")) continue;
            String ck = cleanTitleKey(ts);
            if (skipKeys != null && !ck.isEmpty() && skipKeys.contains(ck)) continue;
            boolean skip = false;
            for (String s : SKIP_KW) if (ts.contains(s)) { skip = true; break; }
            if (skip) continue;
            boolean hit = false;
            for (String k : TASK_KW) if (ts.contains(k)) { hit = true; break; }
            if (!hit || ts.contains("完成")) continue;
            // 按钮在任务标题右侧同一行（约 x=1040），垂直偏差不超过 120
            OcrEngine.Line best = null;
            double bestD = 1e9;
            for (OcrEngine.Line b : sorted) {
                if (b == t || b.cx() < t.cx() + 180) continue;
                if (b.text.contains("已") || b.text.length() > 6) continue;
                double dy = Math.abs(b.cy() - t.cy());
                if (dy > 120) continue;
                boolean btnHit = false;
                for (String k : LOTTERY_BTN_KW) if (b.text.contains(k)) { btnHit = true; break; }
                if (!btnHit) continue;
                if (dy < bestD) { bestD = dy; best = b; }
            }
            if (best != null) {
                return new N[]{
                        new N(ts, t.cx(), t.cy(), false),
                        new N(best.text, best.cx(), best.cy(), true)
                };
            }
        }
        return null;
    }

    private N[] lotteryFindTask(Set<String> skipKeys) {
        // H5 节点里的按钮 bounds 常是未布局的同一个假坐标，优先用 OCR 的真实坐标定位按钮
        return lotteryFindTaskOcr(skipKeys);
    }

    private static final String[] LOT_NODE_BTN = {
            "签到", "去逛逛", "去逛", "去看看", "去完成", "去领取", "去参与", "去抽奖", "马上玩"
    };

    private N[] lotteryFindTaskNodes() {
        List<N> nodes = allTextNodes();
        // 标题按从上到下排序，每次处理屏幕最上面的一个可做任务
        List<N> titles = new ArrayList<>();
        for (N n : nodes) {
            String ts = n.t == null ? "" : n.t.trim();
            if (ts.isEmpty() || n.cy < 600 || n.cy > 2720) continue;
            if (ts.length() > 24) continue;
            if (ts.contains("已签到") || ts.contains("已领取") || ts.contains("已完成") || ts.contains("今日完成")) continue;
            boolean skip = false;
            for (String s : SKIP_KW) if (ts.contains(s)) { skip = true; break; }
            if (skip) continue;
            boolean hit = false;
            for (String k : TASK_KW) if (ts.contains(k)) { hit = true; break; }
            // 按钮自身文案（如「签到」）不当标题
            if (ts.equals("签到") || ts.equals("去逛逛")) hit = false;
            if (hit) titles.add(new N(ts, n.cx, n.cy, n.click));
        }
        titles.sort((a, b) -> Double.compare(a.cy, b.cy));

        for (N t : titles) {
            N best = null;
            int bestScore = -1;
            for (N cb : nodes) {
                String cs = cb.t == null ? "" : cb.t.trim();
                if (cs.isEmpty() || cs.length() > 5 || cs.equals(t.t)) continue;
                boolean btnHit = false;
                for (String k : LOT_NODE_BTN) if (cs.equals(k) || cs.equals(k + ">>")) { btnHit = true; break; }
                if (!btnHit) continue;
                // 按钮在标题右侧同一行（H5 里文字节点本身不一定 clickable，用坐标点击即可）
                if (cb.cx < t.cx + 150) continue;
                double dy = Math.abs(cb.cy - t.cy);
                if (dy > 95) continue;
                int score = (cb.click ? 1000 : 0) - (int) (dy * 5) - (int) (Math.abs(cb.cx - 1080) * 0.2);
                if (score > bestScore) { bestScore = score; best = cb; }
            }
            if (best != null) return new N[]{t, best};
        }
        return null;
    }

    /** 任务卡片是否已加载出来（H5 异步渲染较慢，刚进入时需要先等） */
    private boolean lotteryTaskAreaReady() {
        String s = joinedTexts();
        if (s.contains("每日签到") || s.contains("去森林市集") || s.contains("已签到")) return true;
        return false;
    }

    private boolean lotteryClaim() {
        // 只按 OCR 屏幕坐标点「领取」：节点树里「去领取」常混进来且 H5 按钮 bounds 是假坐标
        for (OcrEngine.Line l : lotteryOcrLines()) {
            String s = l.text.trim();
            if ((s.equals("领取") || s.equals("领奖励") || s.equals("可领取") || (s.startsWith("领取") && s.length() <= 5))
                    && l.cx() > 700 && l.cy() > 600) {
                tapV(l.cx(), l.cy());
                sleep(1800);
                for (OcrEngine.Line b : lotteryOcrLines()) {
                    String bs = b.text.trim();
                    if ((bs.equals("开心收下") || bs.equals("收下奖励") || bs.equals("知道了")) && b.cx() < 1100) {
                        tapV(b.cx(), b.cy());
                        sleep(1200);
                        break;
                    }
                }
                return true;
            }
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
        sleep(3000);
        // 点击后若还在抽奖页说明没跳走（可能被弹窗挡住），直接返回，避免空等
        if (lotteryPageReady()) {
            status("森林寻宝：点击后未进入市集页，跳过本次");
            return;
        }
        long deadline = System.currentTimeMillis() + 20_000;
        int couponTries = 0;
        while (System.currentTimeMillis() < deadline) {
            checkStop();
            if (lotteryGuessPopup()) lotteryCloseGuessPopup();
            StringBuilder all = new StringBuilder();
            List<OcrEngine.Line> ls = lotteryOcrLines();
            for (OcrEngine.Line l : ls) all.append(l.text);
            boolean couponClicked = false;
            if (couponTries < 3 && all.toString().contains("开心收下")) {
                for (OcrEngine.Line l : ls) {
                    if (l.text.contains("开心收下")) { tapV(l.cx(), l.cy()); sleep(1800); couponTries++; couponClicked = true; break; }
                }
            }
            if (couponClicked) continue;
            if (all.toString().contains("已完成") || all.toString().contains("可领奖励")) break;
            // 用能真正滚动商品流的大行程慢滑，模拟手动浏览
            swipeV(640, 2200, 640, 950, 650);
            sleep(2800);
        }
        // 最多退 3 次回到抽奖页
        for (int i = 0; i < 3 && !lotteryPageReady(); i++) {
            back();
            sleep(2000);
            if (onRewardPopup()) { lotteryEnter(null, null); break; }
        }
        lotteryClaim();
    }

    /** 读取当前剩余抽奖次数（屏幕「还有X次机会」），读不到则回退节点文本，仍读不到返回 -1 */
    private int lotteryChances(List<OcrEngine.Line> ls) {
        java.util.regex.Matcher m = null;
        for (OcrEngine.Line l : ls) {
            String norm = l.text.replace('O', '0').replace('o', '0');
            m = Pattern.compile("还有\\s*(\\d+)\\s*次机会").matcher(norm);
            if (m.find()) return Integer.parseInt(m.group(1));
        }
        for (N n : allTextNodes()) {
            if (n.t.contains("还有") && n.t.contains("次机会")) {
                m = Pattern.compile("(\\d+)").matcher(n.t);
                if (m.find()) return Integer.parseInt(m.group(1));
            }
        }
        return -1;
    }

    private void lotteryDraw() {
        int draws = 0, blindDraws = 0;
        for (int i = 0; i < 40 && draws < 20; i++) {
            checkStop();
            List<OcrEngine.Line> ls = lotteryOcrLines(); // 同时刷新 curImg

            // 结算页优先点「收下奖励/开心收下」，领完再看剩余次数
            OcrEngine.Line closeBtn = null;
            for (OcrEngine.Line l : ls) {
                String s = l.text;
                if (s.contains("收下奖励") || s.contains("开心收下")) { closeBtn = l; break; }
            }
            if (closeBtn != null) {
                tapV(closeBtn.cx(), closeBtn.cy());
                sleep(2200);
                continue;
            }

            int chances = lotteryChances(ls);
            if (chances == 0) {
                status("森林寻宝：抽奖机会已用完（还有0次机会），结束抽奖");
                break;
            }
            if (chances < 0 && blindDraws >= 1) {
                status("森林寻宝：剩余抽奖次数未能识别，为避免空点已停止自动抽奖");
                break;
            }

            OcrEngine.Line drawBtn = null;
            for (OcrEngine.Line l : ls) {
                if (l.text.contains("立即抽奖")) { drawBtn = l; break; }
            }
            if (drawBtn != null) {
                if (chances < 0) blindDraws++;
                draws++;
                status("森林寻宝：点击「立即抽奖」（第 " + draws + " 次）…");
                tapV(drawBtn.cx(), drawBtn.cy());
                sleep(3500);
                continue;
            }
            Hit liji = find(curImg, "btn_liji_choujiang.png", 0.80);
            if (liji.found) {
                if (chances < 0) blindDraws++;
                draws++;
                tapV(liji.x, liji.y);
                sleep(3500);
                continue;
            }
            // 找不到抽奖按钮：若机会未知也稳妥退出，绝不盲点「一键连抽」开关
            break;
        }
        status("森林寻宝抽奖结束：本轮触发抽奖 " + draws + " 次");
    }

    private boolean lotteryEnter(Double clickX, Double clickY) {
        if (clickX != null && clickY != null) {
            tapV(clickX, clickY);
            sleep(3000);
        } else {
            boolean clicked = false;
            if (onRewardPopup()) {
                // 奖励弹窗顶部卡片固定按钮位置，避开列表里同名的小游戏「去抽奖」
                tapV(1078, 1015);
                sleep(3000);
                clicked = true;
            } else {
                screenshot();
                Hit q = find(curImg, "btn_quchoujiang.png", TH_QUCHOUCJIANG);
                if (q.found && q.y < 1500) {
                    tapV(q.x, q.y);
                    sleep(3000);
                    clicked = true;
                }
            }
            if (!clicked) return false;
        }
        for (int i = 0; i < 10; i++) {
            if (lotteryPageReady()) return true;
            if (i == 2 || i == 9) {
                String t = joinedTexts().replace(" ", "");
                android.util.Log.i("JdAutoBot", "[森林] lotteryEnter等待中 i=" + i
                        + " 文本=" + t.substring(0, Math.min(140, t.length())));
            }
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
        // H5 任务列表异步加载慢：用屏幕文字确认识别，最多等约 20 秒
        boolean loaded = false;
        for (int i = 0; i < 8; i++) {
            checkStop();
            List<OcrEngine.Line> ls = lotteryOcrLines();
            if (ocrHas(ls, "每日签到") || ocrHas(ls, "去森林市集") || ocrHas(ls, "已签到")) { loaded = true; break; }
            if (lotteryTaskAreaReady()) { loaded = true; break; }
            sleep(1800);
        }
        status("森林寻宝任务列表" + (loaded ? "已加载" : "未确认加载，进入简短尝试"));
        if (!loaded) {
            // 页面未正常渲染任务区：不下滑乱翻，直接做一次安全的次数检查抽奖后返回
            lotteryDraw();
            return;
        }
        int noTaskScreens = 0;
        Map<String, Integer> triedMap = new HashMap<>();
        Set<String> skipKeys = new HashSet<>();
        for (int rnd = 0; rnd < 40; rnd++) {
            checkStop();
            // 找任务时直接跳过已放弃项，优先点同屏下一个能做的任务，不被单个卡死任务挡住
            N[] task = lotteryFindTask(skipKeys);
            if (task == null) {
                if (lotteryClaim()) { sleep(1200); continue; }
                swipeV(VW / 2.0, VH * 0.74, VW / 2.0, VH * 0.46, 500);
                sleep(1100);
                noTaskScreens++;
                if (noTaskScreens >= 3) {
                    status("森林寻宝：连续下滑均无可做任务，结束任务阶段");
                    break;
                }
                continue;
            }
            N title = task[0], action = task[1];
            // 按钮太靠上（贴近顶部导航栏，容易被遮挡）时，先把内容往下拖一点再重新定位
            if (action.cy < 1350) {
                swipeV(VW / 2.0, VH * 0.38, VW / 2.0, VH * 0.56, 450);
                sleep(900);
                continue;
            }
            String baseKey = cleanTitleKey(title.t);
            if (baseKey.isEmpty()) baseKey = title.t.replaceAll("[\\(（][^\\)）]*[\\)）]", "").trim();
            int tc = triedMap.containsKey(baseKey) ? triedMap.get(baseKey) : 0;
            triedMap.put(baseKey, tc + 1);
            if (tc >= 2) {
                status("森林寻宝：「" + baseKey + "」尝试未推进，跳过改做其它任务");
                skipKeys.add(baseKey);
                continue;
            }
            noTaskScreens = 0;
            status("森林寻宝：执行「" + title.t + "」→「" + action.t + "」@" + (int) action.cx + "," + (int) action.cy);
            if (title.t.contains("市集") || title.t.contains("逛逛")) {
                lotteryMarketFlow(action.cx, action.cy);
                if (!lotteryPageReady() && onRewardPopup()) lotteryEnter(null, null);
            } else {
                tapV(action.cx, action.cy);
                sleep(2500);
                // 签到/领取后的奖励小弹窗：优先点收下/知道了，不行再返回（返回后确认仍在抽奖页）
                for (int k = 0; k < 6; k++) {
                    checkStop();
                    if (onRewardPopup()) break;
                    if (lotteryTaskAreaReady()) break;
                    boolean closed = false;
                    for (String kw : new String[]{"开心收下", "收下奖励", "知道了", "确定", "领取"}) {
                        List<N> l = textNodes(kw, false, false);
                        for (N n : l) {
                            if (n.t.length() <= 6) { tapV(n.cx, n.cy); sleep(1500); closed = true; break; }
                        }
                        if (closed) break;
                    }
                    if (closed) continue;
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
        // 新版森林寻宝页已无旧版左右页签，直接做任务列表并抽奖；不再点顶部坐标避免误触装扮横幅
        lotteryDoTab("森林寻宝");
        back();
        sleep(2200);
        if (!onRewardPopup()) waitBackToPopup("lot_out", 12);
        return true;
    }
}
