package com.jdauto.opener;

import android.graphics.Bitmap;

import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.Rect;
import org.opencv.core.Scalar;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 移植 alipay_farm_bot.py：支付宝芭芭农场「做任务集肥料」列表 + 「做任务得抽奖机会」页。 */
public class AlipayFarmBot extends BaseTaskBot {
    private static final String ALIPAY_PKG = "com.eg.android.AlipayGphone";
    private static boolean cvReady = false;
    private static final Pattern P_TEN = Pattern.compile("[（(](\\d+)\\s*/\\s*10[）)]");

    private static final String[] SKIP_KEYWORDS = {
            "充值", "任意下单", "添加农场小组件", "刮刮乐", "召唤队友",
            "分享给好友", "邀请好友", "浪漫餐厅", "三国冰河", "砸蛋",
            "看一看短剧", "我叫MT", "去天猫领红包", "旧衣回收",
            "继续玩农场上车车", "继续玩浪漫餐厅"
    };

    private static class TaskCfg {
        String name;
        String[] btns;
        String kind;
        int sec;
        TaskCfg(String n, String[] b, String k, int s) { name = n; btns = b; kind = k; sec = s; }
    }

    private static final TaskCfg[] TASKS = {
        new TaskCfg("逛一逛签到领现金", new String[]{"去完成"}, "browse", 6),
        new TaskCfg("逛一逛支付宝会员", new String[]{"去逛逛", "去完成"}, "stay", 5),
        new TaskCfg("逛助农好货得肥料", new String[]{"去完成", "去逛逛"}, "browse", 16),
        new TaskCfg("逛一逛金豆乐园", new String[]{"去完成", "去逛逛"}, "stay", 5),
        new TaskCfg("逛一逛快手", new String[]{"去完成", "去逛逛"}, "external", 6),
        // 支付宝金豆/金豆夺宝：任务文案会带 (0/1) 进度，OCR 偶发把「攒」读成「赞」，按前缀识别
        new TaskCfg("去支付宝金豆夺宝签到", new String[]{"去完成", "去逛逛"}, "jd_sign", 3),
        new TaskCfg("从支付宝首页访问金豆", new String[]{"去完成", "去逛逛"}, "jd_home", 3),
        new TaskCfg("去金豆夺宝", new String[]{"去完成", "去逛逛"}, "jd_collect", 3),
        new TaskCfg("逛一逛美团领福利", new String[]{"去逛逛", "去完成"}, "external", 5),
        // 逛好物：落地页是「浏览得奖励」，必须先浏览满 15 秒再点「立即领」，只浏览不下单
        new TaskCfg("逛好物最高得", new String[]{"去逛逛", "去完成", "继续逛"}, "haowu", 0),
        new TaskCfg("逛好物立得1000肥料", new String[]{"去完成", "去逛逛", "继续逛"}, "haowu", 0),
        // 兜底：OCR 把「1500肥料」拆行或读错时，仍能靠「逛好物」前缀命中
        new TaskCfg("逛好物", new String[]{"去逛逛", "去完成", "继续逛"}, "haowu", 0),
        new TaskCfg("玩一玩农场上车车", new String[]{"去完成"}, "play30", 32),
        new TaskCfg("玩30s奖励500肥", new String[]{"去完成"}, "play30", 32),
        new TaskCfg("上新啦！抽千元红包", new String[]{"继续玩"}, "stay", 7),
        new TaskCfg("逛5秒可得500肥料", new String[]{"去完成", "去元成"}, "browse5", 6),
        new TaskCfg("逛5s可得500肥", new String[]{"去完成", "去逛逛"}, "stay", 7),
        new TaskCfg("蚂蚁庄园小鸡肥料", new String[]{"领取"}, "claim", 0),
        new TaskCfg("合种/帮帮种多人施肥", new String[]{"领取"}, "claim", 0),
        new TaskCfg("去淘宝农场得肥料", new String[]{"去逛逛", "去完成"}, "tb_farm_visit", 0)
    };

    private static class Hit {
        double x, y;
        String btn;
        Hit(double x, double y, String b) { this.x = x; this.y = y; btn = b; }
    }

    public AlipayFarmBot(JdAccessibilityService svc) {
        super(svc, Prefs.KEY_ALI_STATUS);
    }

    private boolean isAlipay() { return pkg().contains("AlipayGphone"); }

    private boolean onAlipayHome() {
        List<Item> nodes = uiNodes();
        // 只认首页顶部「扫一扫/收付款」和首页宫格「支付宝会员」：
        // 「芭芭农场」「蚂蚁庄园」「蚂蚁森林」在各内页标题/入口里都会出现，不能当首页标记
        return findText(nodes, 0, 600, 350, 620, "扫一扫", "收付款") != null
                || findText(nodes, 0, 300, 680, 850, "支付宝会员") != null;
    }

    /** 已在支付宝芭芭农场主页（未打开任务弹窗）时为真，避免在此页误点首页宫格坐标。 */
    private boolean onAlipayFarmHome() {
        List<Item> nodes = uiNodes();
        boolean title = findText(nodes, 0, 450, 0, 350, "支付宝·芭芭农场", "芭芭农场") != null
                || findText(ocr(), 0, 450, 0, 350, "支付宝·芭芭农场", "芭芭农场") != null;
        if (!title) return false;
        return findText(nodes, "做任务集肥料") == null && findText(ocr(), "做任务集肥料") == null;
    }

    private Item findText(List<Item> bl, int xMin, int xMax, int yMin, int yMax, String... kws) {
        for (Item b : bl) {
            double cx = b.cx(), cy = b.cy();
            if (cx < xMin || cx > xMax || cy < yMin || cy > yMax) continue;
            for (String k : kws) if (b.label.contains(k)) return b;
        }
        return null;
    }

    private Item findText(List<Item> bl, String... kws) {
        return findText(bl, 0, 1280, 0, 2772, kws);
    }

    private Hit findButtonNearTitle(List<Item> bl, String titleKw, String[] btnKws) {
        return findButtonNearTitle(bl, new String[]{titleKw}, btnKws);
    }

    private Hit findButtonNearTitle(List<Item> bl, String[] titleKws, String[] btnKws) {
        for (Item b : bl) {
            boolean tHit = false;
            for (String k : titleKws) if (b.label.contains(k)) { tHit = true; break; }
            if (!tHit) continue;
            double tx = b.cx(), ty = b.cy();
            if (tx > 940) continue;
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < bl.size(); i++) {
                Item c = bl.get(i);
                double cx = c.cx(), cy = c.cy();
                boolean bHit = false;
                for (String k : btnKws) if (c.label.contains(k)) { bHit = true; break; }
                if (bHit && cx > 880 && Math.abs(cy - ty) <= 80) idx.add(i);
            }
            if (!idx.isEmpty()) {
                final int chosenIdx;
                int best = idx.get(0);
                for (int i : idx) if (Math.abs(bl.get(i).cy() - ty) < Math.abs(bl.get(best).cy() - ty)) best = i;
                chosenIdx = best;
                Item cb = bl.get(chosenIdx);
                return new Hit(cb.cx(), cb.cy(), cb.label);
            }
        }
        return null;
    }

    private boolean toAlipayHome() {
        // 与原脚本一致：在支付宝内逐级返回到首页；若已退出支付宝则通过跳板重新拉起
        for (int i = 0; i < 10; i++) {
            checkStop();
            if (!isAlipay()) {
                home();
                sleep(1.0);
                for (int k = 0; k < 3 && !isAlipay(); k++) {
                    if (ensurePkgForeground(ALIPAY_PKG, 1, 5.0)) break;
                    if (k == 1) restartPkg(ALIPAY_PKG, 5.0);
                }
                sleep(1.0);
                continue;
            }
            if (onAlipayHome()) return true;
            back();
            sleep(1.2);
        }
        return isAlipay() && onAlipayHome();
    }

    private void upToTop(int n) {
        for (int i = 0; i < n; i++) {
            swipeV(640, 1300, 640, 2450, 650);
            sleep(0.45);
        }
        sleep(1.0);
    }

    /** 关闭支付宝芭芭农场冷启动的「农场抽抽乐上新啦 / 大额红包加码」宣传弹窗。 */
    private boolean dismissFarmPromo() {
        Item b = findText(uiNodes(), 1000, 1280, 450, 850, "关闭");
        if (b == null && findText(ocr(), "农场抽抽乐上新啦", "大额红包加码") != null) {
            status("【支付宝农场】关闭农场宣传弹窗…");
            tapV(1155, 641);
            sleep(1.5);
            return true;
        }
        if (b == null) return false;
        status("【支付宝农场】关闭农场宣传弹窗…");
        tapV(b.cx(), b.cy());
        sleep(1.5);
        return true;
    }

    private boolean ensureFarmTaskList(int maxTry) {
        for (int i = 0; i < maxTry; i++) {
            checkStop();
            if (!isAlipay() && !toAlipayHome()) continue;
            dismissFarmPromo();
            List<Item> bl = ocr();
            List<Item> nodes = uiNodes();
            boolean found = findText(bl, "做任务集肥料") != null || findText(nodes, "做任务集肥料") != null;
            if (found) return true;
            Item b = findText(bl, 900, 1280, 1800, 2600, "领肥料");
            if (b != null) { tapItem(b, 3.0); continue; }
            // 农场主页右下「领肥料」小字 OCR 常漏识，用实测坐标点开「做任务集肥料」弹窗
            if (onAlipayFarmHome()) {
                status("【支付宝农场】点击右下「领肥料」打开任务列表…");
                tapV(1134, 2266);
                sleep(3.0);
                continue;
            }
            b = findText(bl, 400, 850, 300, 1600, "芭芭农场");
            if (b == null) b = findText(nodes, 400, 850, 300, 1600, "芭芭农场");
            if (b != null && isAlipay()) { tapV(b.cx(), b.cy() - 70); sleep(4.0); continue; }
            if (isAlipay() && onAlipayHome()) {
                status("【支付宝农场】按首页固定坐标进入芭芭农场…");
                tapV(638, 769);
                sleep(4.0);
                continue;
            }
            if (!isAlipay()) { toAlipayHome(); continue; }
            back(2.0);
        }
        return findText(ocr(), "做任务集肥料") != null || findText(uiNodes(), "做任务集肥料") != null;
    }

    private boolean openFarmFromHome() {
        if (!toAlipayHome()) return false;
        for (int i = 0; i < 12; i++) {
            checkStop();
            if (!isAlipay() && !toAlipayHome()) continue;
            dismissFarmPromo();
            if (findText(uiNodes(), "支付宝·芭芭农场") != null) return ensureFarmTaskList(6);
            Item b = findText(ocr(), 400, 850, 300, 1600, "芭芭农场");
            if (b == null) b = findText(uiNodes(), 400, 850, 300, 1600, "芭芭农场");
            if (b != null) {
                tapV(b.cx(), b.cy() - 70);
                sleep(4.0);
                return ensureFarmTaskList(6);
            }
            if (i >= 2 && onAlipayHome()) {
                status("【支付宝农场】按首页固定坐标进入芭芭农场…");
                tapV(638, 769);
                sleep(4.0);
                return ensureFarmTaskList(6);
            }
            swipeVertical(1900, 800, 400, 1.0);
        }
        return ensureFarmTaskList(6);
    }

    private void doAction(String kind, int sec) {
        if ("browse".equals(kind)) {
            int steps = Math.max(2, (int) (sec / 2.5));
            for (int i = 0; i < steps; i++) swipeVertical(2100, 900, 400, sec / (double) steps);
        } else if ("stay".equals(kind)) {
            sleep(sec);
            swipeVertical(2100, 900, 400, 1.0);
        } else if ("browse5".equals(kind)) {
            sleep(sec);
        } else if ("external".equals(kind)) {
            sleep(sec);
            swipeVertical(2100, 900, 400, 1.0);
            toAlipayHome();
        } else if ("play30".equals(kind)) {
            sleep(sec);
        } else if ("jd_sign".equals(kind)) {
            Item b = findText(ocr(), 0, 1280, 2200, 2772, "跳过");
            if (b != null) tapItem(b, 2.0);
            b = findText(ocr(), 0, 1280, 1000, 2000, "签到领豆", "领支金豆");
            if (b != null) tapItem(b, 2.5);
            // 签到后可能弹出「浪漫餐厅完成9个订单…去完成」推广，按返回关掉，绝不点去完成
            if (findText(ocr(), "完成9个订单") != null) back(1.5);
            sleep(1.5);
            returnToFarmPanel();
        } else if ("jd_collect".equals(kind)) {
            Item b = findText(ocr(), 0, 1280, 1000, 2000, "签到领豆", "领支金豆");
            if (b != null) tapItem(b, 2.5);
            // 「攒金豆免费拿好礼」子页里全是游戏/充值/抽签入口，直接退回，不碰任何按钮
            if (findText(ocr(), "攒金豆免费拿好礼") != null) back(1.5);
            sleep(1.5);
            returnToFarmPanel();
        } else if ("haowu".equals(kind)) {
            // 「浏览得奖励」页：多档连续浏览奖励，光停留不计时要持续滑动，
            // 每档满了点一次顶部「立即领/后领取」，最后离开页面让农场刷新任务进度。
            // 红线：只滑动和点顶部领奖，绝不点商品卡或「下单立得…」。
            for (int k = 1; k <= 14; k++) {
                checkStop();
                swipeVertical(2100, 900, 450, 3.5);
                if (k == 6) runBrowseClaim();
            }
            runBrowseClaim();
            back(1.5);
            returnToFarmPanel();
        } else if ("jd_home".equals(kind)) {
            Item b = findText(ocr(), 0, 1280, 2100, 2772, "从常用访问金豆");
            if (b != null) tapItem(b, 3.0);
            b = findText(ocr(), 0, 1280, 1500, 2772, "金豆夺宝");
            if (b != null) tapItem(b, 3.0);
            sleep(2);
            toAlipayHome();
        } else if ("claim10".equals(kind)) {
            runBrowseClaim();
        } else if ("browse15".equals(kind)) {
            for (int i = 0; i < 5; i++) swipeVertical(2200, 900, 450, 4.5);
        } else if ("browse15_multi".equals(kind)) {
            for (int i = 1; i <= 16; i++) {
                swipeVertical(2200, 900, 450, 4.2);
                if (i < 4 && i % 2 != 0) continue;
                String txt = ocrRegionText(500, 180, 1280, 380, 2.0f).replace(" ", "");
                int cnt = 0, idx = 0;
                while ((idx = txt.indexOf("已领取", idx)) >= 0) { cnt++; idx += 3; }
                if (cnt >= 2 || (txt.contains("已领取") && !txt.contains("后领取") && !txt.contains("以计时"))) {
                    status("【支付宝农场】连续浏览档位已全部领取");
                    break;
                }
            }
        } else if ("tb_farm_visit".equals(kind)) {
            sleep(5.0);
            Item b = findText(ocr(), 1000, 1280, 900, 1100, "点击领取");
            if (b != null) { status("【支付宝农场】领取淘宝农场回访肥料"); tapItem(b, 3.0); }
            sleep(1.5);
            toAlipayHome();
        }
    }

    /** 从金豆夺宝/逛好物等落地页逐级退回「做任务集肥料」面板，不经过支付宝首页。 */
    private void returnToFarmPanel() {
        for (int i = 0; i < 6; i++) {
            checkStop();
            List<Item> bl = ocr();
            if (findText(bl, "做任务集肥料") != null) return;
            if (findText(bl, "支付宝·芭芭农场") != null) {
                Item b = findText(bl, 900, 1280, 1800, 2600, "领肥料");
                if (b != null) tapItem(b, 2.5);
                else { tapV(1134, 2266); sleep(2.5); }
                continue;
            }
            back(1.5);
        }
    }

    /** 橙色「领取」按钮颜色+矩形检测：白字橙底，无障碍节点与 OCR 都常漏读，按颜色最可靠。 */
    private List<Item> orangeClaimButtons() {
        List<Item> out = new ArrayList<>();
        if (!cvReady) {
            try { cvReady = OpenCVLoader.initLocal(); } catch (Exception ignored) {}
            if (!cvReady) return out;
        }
        Bitmap bmp = shotScaled();
        if (bmp == null) return out;
        Mat rgba = null, hsv = null, mask = null;
        try {
            rgba = new Mat();
            Utils.bitmapToMat(bmp, rgba);
            hsv = new Mat();
            Imgproc.cvtColor(rgba, hsv, Imgproc.COLOR_RGBA2RGB);
            Imgproc.cvtColor(hsv, hsv, Imgproc.COLOR_RGB2HSV);
            mask = new Mat();
            Core.inRange(hsv, new Scalar(10, 120, 180), new Scalar(28, 255, 255), mask);
            List<MatOfPoint> cnts = new ArrayList<>();
            Imgproc.findContours(mask, cnts, new Mat(), Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE);
            double sx = VW / (double) bmp.getWidth(), sy = VH / (double) bmp.getHeight();
            for (MatOfPoint c : cnts) {
                Rect r = Imgproc.boundingRect(c);
                int w = (int) (r.width * sx), h = (int) (r.height * sy);
                int x1 = (int) (r.x * sx), y1 = (int) (r.y * sy);
                int cx = x1 + w / 2, cy = y1 + h / 2;
                if (w >= 100 && w <= 300 && h >= 45 && h <= 125
                        && cx > 900 && cy >= 950 && cy <= VH - 60) {
                    // 实心橙底「领取」内部橙色占比约 0.83；描边「继续玩 / 更多肥料」约 0.22
                    Mat inner = null;
                    try {
                        inner = new Mat(mask, new Rect(r.x + r.width / 5, r.y + r.height / 4,
                                r.width * 3 / 5, r.height / 2));
                        double ratio = inner.total() > 0 ? Core.countNonZero(inner) / (double) inner.total() : 0;
                        if (ratio > 0.6) out.add(new Item("领取", "", x1, y1, x1 + w, y1 + h, false));
                    } finally {
                        if (inner != null) inner.release();
                    }
                }
            }
        } catch (Exception ignored) {} finally {
            if (rgba != null) rgba.release();
            if (hsv != null) hsv.release();
            if (mask != null) mask.release();
            bmp.recycle();
        }
        return out;
    }

    /** 面板绿色标题栏「做任务集肥料」是否可见（节点/OCR 漏读时的颜色兜底）。 */
    private boolean panelTitleVisible() {
        if (findText(uiNodes(), "关闭做任务集肥料弹窗") != null
                || findText(ocr(), "做任务集肥料") != null) return true;
        if (!cvReady) return false;
        Bitmap bmp = shotScaled();
        if (bmp == null) return false;
        Mat rgba = null, hsv = null, sub = null, mask = null;
        try {
            double sx = bmp.getWidth() / (double) VW, sy = bmp.getHeight() / (double) VH;
            rgba = new Mat();
            Utils.bitmapToMat(bmp, rgba);
            hsv = new Mat();
            Imgproc.cvtColor(rgba, hsv, Imgproc.COLOR_RGBA2RGB);
            Imgproc.cvtColor(hsv, hsv, Imgproc.COLOR_RGB2HSV);
            sub = new Mat(hsv, new Rect((int) (350 * sx), (int) (860 * sy),
                    (int) (600 * sx), (int) (120 * sy)));
            mask = new Mat();
            Core.inRange(sub, new Scalar(45, 90, 100), new Scalar(95, 255, 255), mask);
            return mask.total() > 0 && Core.countNonZero(mask) / (double) mask.total() > 0.20;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (rgba != null) rgba.release();
            if (hsv != null) hsv.release();
            if (sub != null) sub.release();
            if (mask != null) mask.release();
            bmp.recycle();
        }
    }

    /** 收集当前屏面板区所有橙色「领取」按钮：颜色检测优先，无障碍节点与 OCR 兜底并按 y 去重。 */
    private List<Item> visibleClaimButtons() {
        List<Item> out = new ArrayList<>();
        // 必须确认「做任务集肥料」面板打开，否则农场主页的橙色按钮会被误当领取点掉
        if (!panelTitleVisible()) return out;
        out.addAll(orangeClaimButtons());
        for (Item b : uiNodes()) {
            if ("领取".equals(b.label) && b.cx() > 900 && b.cy() >= 950 && b.cy() <= VH - 60) out.add(b);
        }
        for (Item b : ocr()) {
            String s = b.label.replace(" ", "");
            if (b.cx() <= 900 || b.cy() < 950 || b.cy() > VH - 60) continue;
            if (!s.contains("领取") || s.contains("已领取") || s.contains("领肥料") || s.contains("去领取")) continue;
            out.add(b);
        }
        List<Item> merged = new ArrayList<>();
        for (Item b : out) {
            boolean dup = false;
            for (Item t : merged) if (Math.abs(t.cy() - b.cy()) < 60) { dup = true; break; }
            if (!dup) merged.add(b);
        }
        Collections.sort(merged, (a, b) -> Double.compare(a.cy(), b.cy()));
        return merged;
    }

    /** 领掉当前屏所有「领取」按钮（带二次重试，防止点空/被悬浮球挡住）。 */
    private int claimAllVisible() {
        if (!isAlipay()) return 0;
        int n = 0;
        for (Item b : visibleClaimButtons()) {
            checkStop();
            tapV(b.cx(), b.cy());
            sleep(1.3);
            boolean still = false;
            for (Item c : visibleClaimButtons()) if (Math.abs(c.cy() - b.cy()) < 60) { still = true; break; }
            if (still) {
                tapV(b.cx(), b.cy());
                sleep(1.3);
            }
            n++;
        }
        return n;
    }

    /** 逐屏把整个「做任务集肥料」列表里的「领取」全部领掉，回顶再复查一遍。 */
    private int claimAllScreens() {
        int total = 0;
        Set<Integer> stuck = new HashSet<>();
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 1) upToTop(10);
            for (int page = 0; page < 10; page++) {
                checkStop();
                if (!isAlipay()) break;
                List<Item> btns = visibleClaimButtons();
                for (Item b : btns) {
                    int key = (int) (b.cy() / 60);
                    if (stuck.contains(key)) continue;
                    tapV(b.cx(), b.cy());
                    sleep(1.2);
                    boolean still = false;
                    for (Item c : visibleClaimButtons()) if (Math.abs(c.cy() - b.cy()) < 60) { still = true; break; }
                    if (still) {
                        tapV(b.cx(), b.cy());
                        sleep(1.2);
                        still = false;
                        for (Item c : visibleClaimButtons()) if (Math.abs(c.cy() - b.cy()) < 60) { still = true; break; }
                    }
                    if (still) stuck.add(key);
                    else total++;
                    dismissChallengeReward();
                }
                if (!panelTitleVisible()) ensureFarmTaskList(4);
                swipeVertical(2200, 900, 420, 0.9);
            }
        }
        if (total > 0) status("【支付宝农场】领取按钮已领 " + total + " 次");
        return total;
    }

    /** 关闭「恭喜获得xxx肥 / 开心收下」领奖弹窗（挑战横幅领取后弹出）。 */
    private void dismissChallengeReward() {
        for (int i = 0; i < 3; i++) {
            checkStop();
            List<Item> bl = ocr();
            boolean reward = findText(bl, "恭喜获得", "开心收下") != null;
            if (!reward) return;
            Item btn = findText(bl, 100, 1180, 1600, 2200, "开心收下");
            status("【支付宝农场】领取挑战奖励…");
            if (btn != null) tapV(btn.cx(), btn.cy());
            else tapV(640, 1836);
            sleep(1.8);
        }
    }

    /** 面板上方「挑战失败送你200肥 / 领取」横幅按钮同样要领。 */
    private void claimBanner() {
        if (!isAlipay()) return;
        Item b = findText(uiNodes(), 900, 1280, 650, 860, "领取");
        if (b == null) b = findText(ocr(), 900, 1280, 650, 860, "领取");
        if (b == null) return;
        status("【支付宝农场】领取挑战横幅奖励…");
        tapV(b.cx(), b.cy());
        sleep(2.0);
        dismissChallengeReward();
    }

    private void runBrowseClaim() {
        List<Item> bl = ocr();
        boolean inPage = false;
        for (Item b : bl) if (b.label.contains("浏览得奖励")) { inPage = true; break; }
        if (!inPage) return;
        upToTop(10);
        int clicked = 0;
        for (int i = 0; i < 8; i++) {
            checkStop();
            bl = ocr();
            List<Item> ts = new ArrayList<>();
            for (Item b : bl) {
                String t = b.label;
                if (!(t.contains("立即领") || t.contains("后领取")) || t.contains("立即领取") || t.contains("已领取")) continue;
                if (b.cx() < 260) continue;
                ts.add(b);
            }
            Collections.sort(ts, (a, b) -> Double.compare(a.cy(), b.cy()));
            if (ts.isEmpty()) { swipeVertical(2200, 900, 420, 1.5); continue; }
            for (Item it : ts) {
                checkStop();
                tapV(it.cx(), it.cy());
                sleep(0.5);
                String txt = ocrRegionText(0, 2380, 1280, 2772, 2.0f).replace(" ", "");
                Matcher m = P_TEN.matcher(txt);
                if (m.find()) {
                    try {
                        if (Integer.parseInt(m.group(1)) >= 10) {
                            status("【支付宝农场】浏览得奖励已领满 10/10");
                            return;
                        }
                    } catch (Exception ignored) {}
                }
                clicked++;
            }
            swipeVertical(2200, 900, 420, 1.5);
        }
        status("【支付宝农场】浏览得奖励点击 " + clicked + " 次后结束");
    }

    private void runTaskList() {
        for (int i = 0; i < 3; i++) {
            checkStop();
            if (!ensureFarmTaskList(6)) break;
            upToTop(8);
            Hit hit = findButtonNearTitle(ocr(), "看精选商品得肥料", new String[]{"去完成", "去逛逛"});
            if (hit == null || "已领取".equals(hit.btn) || "已完成".equals(hit.btn)) break;
            status("【支付宝农场】做「看精选商品得肥料」（15 秒档）");
            tapV(hit.x, hit.y);
            sleep(3.0);
            doAction("browse15", 0);
            if (!isAlipay() && !toAlipayHome()) break;
            if (!ensureFarmTaskList(6)) break;
        }

        Set<String> done = new HashSet<>();
        for (int roundNo = 1; roundNo <= 15; roundNo++) {
            checkStop();
            status("【支付宝农场】任务列表第 " + roundNo + " 轮…");
            if (!ensureFarmTaskList(6)) break;
            upToTop(8);
            boolean progress = false;
            for (int page = 0; page < 9; page++) {
                checkStop();
                if (!isAlipay()) {
                    if (!toAlipayHome() || !ensureFarmTaskList(4)) break;
                }
                List<Item> bl = ocr();
                if (claimAllVisible() > 0) { progress = true; bl = ocr(); }

                TaskCfg pickedCfg = null;
                Hit pickedHit = null;
                for (TaskCfg cfg : TASKS) {
                    if (done.contains(cfg.name)) continue;
                    if (containsAny(cfg.name, SKIP_KEYWORDS)) continue;
                    Hit hit = findButtonNearTitle(bl, cfg.name, cfg.btns);
                    if (hit != null && !hit.btn.equals("已领取") && !hit.btn.equals("已完成")
                            && !hit.btn.contains("生产中")) {
                        pickedCfg = cfg;
                        pickedHit = hit;
                        break;
                    }
                }
                if (pickedCfg != null) {
                    status("【支付宝农场】执行任务：" + pickedCfg.name);
                    tapV(pickedHit.x, pickedHit.y + ("browse5".equals(pickedCfg.kind) ? 22 : 0));
                    sleep(3.0);
                    doAction(pickedCfg.kind, pickedCfg.sec);
                    if (!isAlipay()) toAlipayHome();
                    ensureFarmTaskList(6);
                    claimAllVisible();
                    done.add(pickedCfg.name);
                    progress = true;
                    break;
                }
                swipeVertical(2200, 900, 420, 1.3);
            }
            if (!progress) break;
        }
        upToTop(6);
        claimAllScreens();
        status("【支付宝农场】任务列表处理完毕");
    }

    private void runLottery() {
        if (!isAlipay()) return;
        List<Item> bl = ocr();
        boolean inLottery = false;
        for (Item b : bl) if (b.label.contains("做任务得抽奖机会") || b.label.contains("立即抽奖")) { inLottery = true; break; }
        if (!inLottery) return;
        status("【支付宝农场】进入做任务得抽奖机会页…");
        upToTop(8);
        String[][] want = {
                {"每日签到", "签到"},
                {"逛一逛精选好物", "去完成"},
                {"玩一玩奇幻果园", "去完成"},
                {"去淘金币逛一逛", "去完成"}
        };
        for (String[] w : want) {
            checkStop();
            if (!isAlipay() && !toAlipayHome()) continue;
            Hit hit = findButtonNearTitle(ocr(), w[0], new String[]{w[1]});
            if (hit == null) {
                for (int k = 0; k < 8; k++) {
                    swipeVertical(2200, 900, 420, 1.3);
                    hit = findButtonNearTitle(ocr(), w[0], new String[]{w[1]});
                    if (hit != null) break;
                }
            }
            if (hit == null) continue;
            status("【支付宝农场】抽奖页任务：" + w[0]);
            tapV(hit.x, hit.y);
            sleep(3.0);
            if (w[0].contains("签到")) {
                sleep(1.5);
            } else if (w[0].contains("15秒") || w[0].contains("精选好物")) {
                for (int k = 0; k < 8; k++) swipeVertical(2100, 900, 400, 2.0);
            } else if (w[0].contains("30s") || w[0].contains("奇幻果园")) {
                for (int k = 0; k < 10; k++) swipeVertical(2100, 900, 400, 3.2);
            } else {
                for (int k = 0; k < 7; k++) swipeVertical(2100, 900, 400, 2.5);
                toAlipayHome();
            }
            if (!isAlipay()) toAlipayHome();
            else {
                for (int k = 0; k < 3; k++) {
                    boolean backOk = false;
                    for (Item b : ocr()) if (b.label.contains("做任务得抽奖机会") || b.label.contains("立即抽奖")) { backOk = true; break; }
                    if (backOk) break;
                    back(2.0);
                }
            }
            if (isAlipay()) {
                Item claimBtn = null;
                List<Item> cur = ocr();
                for (Item b : cur) if ("领取".equals(b.label) && b.cx() >= 900 && b.cy() >= 100) { claimBtn = b; break; }
                if (claimBtn == null) {
                    for (Item b : cur) if (b.label.contains("领取") && !b.label.contains("已领取") && b.cx() >= 900 && b.cy() >= 100) { claimBtn = b; break; }
                }
                if (claimBtn != null) tapItem(claimBtn, 2.0);
            }
            upToTop(8);
        }
        Item b = findText(ocr(), 400, 850, 0, 2772, "立即抽奖");
        if (b != null) { status("【支付宝农场】点击立即抽奖"); tapItem(b, 3.5); back(2.0); }
    }

    @Override
    protected int runCode() {
        if (!isAlipay() && !ensurePkgForeground(ALIPAY_PKG, 3, 5.0)) {
            status("【支付宝农场】无法拉起支付宝，结束本模块");
            return 1;
        }
        status("【支付宝农场】开始打开支付宝芭芭农场…");
        if (!openFarmFromHome()) {
            status("【支付宝农场】未能进入农场任务列表，结束本模块");
            return 1;
        }
        claimBanner();
        claimAllScreens();
        runTaskList();
        upToTop(6);
        Item b = findText(ocr(), 0, 1280, 300, 600, "做任务领肥挑战");
        if (b != null) tapItem(b, 3.0);
        runLottery();
        status("【支付宝农场】支付宝芭芭农场任务结束");
        return 0;
    }
}
