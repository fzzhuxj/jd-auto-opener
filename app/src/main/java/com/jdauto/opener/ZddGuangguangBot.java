package com.jdauto.opener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 种豆得豆任务弹窗里逐个完成剩余的「逛一逛」浏览任务（原生节点优先，OCR 兜底）。 */
public class ZddGuangguangBot extends BaseTaskBot {
    private static final String JD_PKG = "com.jingdong.app.mall";
    private final int dwellSec = 13;

    private static class GgTarget {
        double x, y;
        String key;
        GgTarget(double x, double y, String key) { this.x = x; this.y = y; this.key = key; }
    }

    public ZddGuangguangBot(JdAccessibilityService svc) {
        super(svc, Prefs.KEY_JD_STATUS);
    }

    private List<Item> blocks() {
        for (int attempt = 0; attempt < 3; attempt++) {
            List<Item> out = ocr();
            if (!out.isEmpty()) return out;
            sleep(0.4);
        }
        return new ArrayList<>();
    }

    private List<Item> validNodes() {
        List<Item> out = new ArrayList<>();
        for (Item n : uiNodes()) if (n.valid()) out.add(n);
        return out;
    }

    private String txtOf(List<Item> bs) {
        StringBuilder sb = new StringBuilder();
        for (Item b : bs) if (b.label != null) sb.append(b.label.replace(" ", ""));
        return sb.toString();
    }

    /** 弹窗标题是「做任务 得更多收获值」，主界面的「我的收获值/赚取更多收获值」不算。 */
    private boolean isTaskPanelIn(List<Item> ns, List<Item> os) {
        for (Item n : ns) {
            String t = n.label.replace(" ", "");
            if (t.contains("做任务") && t.contains("收获值")) return true;
        }
        for (Item o : os) {
            String t = o.label.replace(" ", "");
            if (t.contains("做任务") && t.contains("收获值")) return true;
        }
        return false;
    }

    private boolean isTaskPanelNow() {
        List<Item> ns = validNodes();
        List<Item> os = null;
        for (Item n : ns) {
            String t = n.label.replace(" ", "");
            if (t.contains("做任务") && t.contains("收获值")) return true;
        }
        os = blocks();
        return isTaskPanelIn(ns, os);
    }

    private boolean isZddMainIn(List<Item> ns) {
        String j = txtOf(ns);
        return j.contains("瓜分5千万京豆") || (j.contains("瓜分") && j.contains("种豆"))
                || (j.contains("种豆得豆") && j.contains("收获值") && !j.contains("秒送"));
    }

    private boolean isZddMainNow() {
        return isZddMainIn(validNodes());
    }

    private double[] findTextX(List<Item> bs, String kw, double xMin, double xMax) {
        for (Item b : bs) {
            if (b.label.replace(" ", "").contains(kw) && b.x1 >= xMin && b.x1 <= xMax) {
                return new double[]{b.cx(), b.cy()};
            }
        }
        return null;
    }

    private double[] findTextX(List<Item> bs, String kw) {
        return findTextX(bs, kw, 0, 1280);
    }

    private boolean isJd() { return JD_PKG.equals(pkg()); }

    private double[] findInRect(List<Item> bs, int xMin, int xMax, int yMin, int yMax, String kw) {
        for (Item b : bs) {
            if (!b.valid()) continue;
            double cx = b.cx(), cy = b.cy();
            if (cx >= xMin && cx <= xMax && cy >= yMin && cy <= yMax && b.label.contains(kw)) {
                return new double[]{cx, cy};
            }
        }
        return null;
    }

    private boolean onJdHome() {
        if (!isJd()) return false;
        List<Item> ns = validNodes();
        if (findInRect(ns, 200, 750, 120, 340, "秒送") != null) return true;
        return findInRect(blocks(), 200, 750, 120, 340, "秒送") != null;
    }

    /** 从京东深层活动页逐级返回到首页。 */
    private void backToJdHome() {
        for (int i = 0; i < 10; i++) {
            checkStop();
            if (onJdHome()) return;
            if (!isJd()) {
                if (!ensurePkgForeground(JD_PKG, 1, 4.5)) continue;
                sleep(1.5);
                continue;
            }
            dismissCouponPopup();
            back();
            sleep(1.0);
            dismissZddPopup();
        }
    }

    /** 仅在外部页面多次返回均无效时的最后恢复手段：清任务栈拉起京东，不杀进程。 */
    private void lightResetJd() {
        status("【种豆得豆】页面停留异常，轻量拉回京东首页…");
        home();
        sleep(1.0);
        launchPkgClean(JD_PKG);
        sleep(4.0);
        backToJdHome();
    }

    /** 关闭种豆得豆主页的「连续签到奖励」弹窗（只在确认识别到弹窗时点击右上角叉）。 */
    private boolean dismissZddPopup() {
        List<Item> ns = validNodes();
        String nj = txtOf(ns);
        boolean inNode = nj.contains("连续签到奖励") || nj.contains("连签7天最高得");
        List<Item> os = null;
        boolean hit = inNode;
        if (!hit) {
            os = blocks();
            String oj = txtOf(os);
            hit = oj.contains("连续签到奖励") || oj.contains("连签7天最高得");
        }
        if (!hit) return false;
        status("【种豆得豆】关闭连续签到奖励弹窗…");
        // 优先找右上角关闭图标节点
        for (Item n : ns) {
            String d = (n.desc == null ? "" : n.desc).replace(" ", "");
            String t = n.label.replace(" ", "");
            if ((d.equalsIgnoreCase("close") || d.contains("关闭") || t.equals("×") || t.equals("X"))
                    && n.cx() > 900 && n.cy() < 1000) {
                tapV(n.cx(), n.cy());
                sleep(1.5);
                return true;
            }
        }
        tapV(1162, 716);
        sleep(1.5);
        return true;
    }

    /** 点击种豆主页右下角的黄色「赚收获值」按钮（文字可能画在图里，三级兜底）。 */
    private boolean tapEarnHarvest() {
        List<Item> ns = validNodes();
        for (Item n : ns) {
            String t = n.label.replace(" ", "");
            if (t.equals("赚收获值") && n.cx() > 800 && n.cy() > 1600) {
                tapV(n.cx(), n.cy());
                sleep(2.0);
                return true;
            }
        }
        List<Item> os = blocks();
        for (Item o : os) {
            String t = o.label.replace(" ", "");
            if (t.contains("赚收获值") && !t.contains("更多") && o.cx() > 850 && o.cy() > 1600) {
                tapV(o.cx(), o.cy());
                sleep(2.0);
                return true;
            }
        }
        if (isZddMainIn(ns)) {
            tapV(1148, 1890);
            sleep(2.0);
            return true;
        }
        return false;
    }

    /** 在京东首页点击「种豆得豆」入口。只点展开态正常行位置（y 600..780），避开搜索框重叠区的屏外假坐标。 */
    private boolean tapZddEntry() {
        List<Item> ns = validNodes();
        for (Item n : ns) {
            String t = n.label.replace(" ", "");
            if (t.equals("种豆得豆") && n.cy() >= 600 && n.cy() <= 780) {
                tapV(n.cx(), n.cy());
                sleep(3.0);
                return true;
            }
        }
        for (Item o : blocks()) {
            if (o.label.replace(" ", "").equals("种豆得豆") && o.cy() >= 600 && o.cy() <= 780) {
                tapV(o.cx(), o.cy());
                sleep(3.0);
                return true;
            }
        }
        return false;
    }

    /** 外部页常见的优惠券挽留弹窗会吞掉返回键，优先点「放弃优惠」关掉它。 */
    private boolean dismissCouponPopup() {
        return dismissCouponRetention();
    }

    private boolean backToTask(int maxPress) {
        for (int i = 0; i < maxPress; i++) {
            checkStop();
            if (isTaskPanelNow()) return true;
            dismissCouponPopup();
            if (isTaskPanelNow()) return true;
            if (!isJd()) {
                if (!ensurePkgForeground(JD_PKG, 1, 4.5)) continue;
                sleep(1.5);
            } else {
                back();
                sleep(1.3);
            }
            dismissZddPopup();
            if (isTaskPanelNow()) return true;
            if (onJdHome()) return false;
            if (isZddMainNow()) {
                if (tapEarnHarvest() && isTaskPanelNow()) return true;
            }
        }
        return isTaskPanelNow();
    }

    private boolean refusePopup(List<Item> bs) {
        String joined = txtOf(bs);
        if (containsAny(joined, "允许", "同意", "授权", "安装", "下载", "打开应用")) {
            for (Item b : bs) {
                String t = b.label.replace(" ", "");
                if (t.equals("拒绝") || t.equals("取消") || t.equals("不允许")
                        || t.equals("暂不") || t.equals("以后再说")) {
                    tapV(b.cx(), b.cy());
                    sleep(1.0);
                    return true;
                }
            }
        }
        return false;
    }

    private void launchJd() {
        ensurePkgForeground(JD_PKG, 2, 5.0);
        sleep(2);
    }

    private boolean enterTaskPage(int maxTry) {
        boolean cleanDone = false;
        for (int attempt = 0; attempt < maxTry; attempt++) {
            checkStop();
            if (!isJd()) {
                launchJd();
                if (!isJd()) continue;
            }
            if (isTaskPanelNow()) return true;
            dismissZddPopup();
            if (isTaskPanelNow()) return true;

            List<Item> ns = validNodes();
            List<Item> os = blocks();
            String j = txtOf(ns) + txtOf(os);
            if (j.contains("活动太火爆")) {
                double[] p = findTextX(os, "重新加载");
                if (p != null) tapV(p[0], p[1]);
                status("【种豆得豆】页面提示活动火爆，等待 10 秒重载…");
                sleep(10);
                continue;
            }

            // 已在种豆得豆主界面：点右下角「赚收获值」打开任务弹窗
            if (isZddMainIn(ns) || j.contains("瓜分5千万京豆")) {
                tapEarnHarvest();
                if (isTaskPanelNow()) return true;
                dismissZddPopup();
                if (isTaskPanelNow()) return true;
                continue;
            }

            refusePopup(os);
            dismissCouponPopup();

            // 只在展开态干净首页点图标；其它乱七八糟的活动页/搜索页直接清任务栈回首页顶部（不杀进程）
            boolean canTapIcon = false;
            for (Item n : ns) {
                if (n.label.replace(" ", "").equals("种豆得豆") && n.cy() >= 600 && n.cy() <= 780) {
                    canTapIcon = true; break;
                }
            }
            if (onJdHome() && canTapIcon) {
                if (tapZddEntry()) {
                    dismissZddPopup();
                    if (isTaskPanelNow()) return true;
                    if (isZddMainNow()) {
                        tapEarnHarvest();
                        if (isTaskPanelNow()) return true;
                    }
                    continue;
                }
            }

            if (!cleanDone || attempt >= 2) {
                cleanDone = true;
                home();
                sleep(0.8);
                launchPkgClean(JD_PKG);
                sleep(5.0);
            } else {
                back();
                sleep(1.2);
            }
        }
        return isTaskPanelNow();
    }

    /** 找出当前屏幕可见的「逛一逛」按钮及其所在行标题键，用于按任务去重。 */
    private List<GgTarget> findGgTargets() {
        List<Item> ns = validNodes();
        List<Item> src = new ArrayList<>();
        for (Item n : ns) {
            if ("逛一逛".equals(n.label.replace(" ", "")) && n.cx() > 900 && n.cy() > 1100 && n.cy() < 2710) {
                src.add(n);
            }
        }
        List<Item> os = null;
        if (src.isEmpty()) {
            os = blocks();
            for (Item b : os) {
                if ("逛一逛".equals(b.label.replace(" ", "")) && b.x1 > 900 && b.cy() > 1100 && b.cy() < 2710) {
                    src.add(b);
                }
            }
        }
        Collections.sort(src, (a, b) -> Double.compare(a.cy(), b.cy()));

        List<GgTarget> out = new ArrayList<>();
        for (Item b : src) {
            // 找按钮左侧同一行的文本作为任务标识（节点优先，OCR 兜底）
            List<Item> pool = ns;
            StringBuilder left = new StringBuilder();
            for (int pass = 0; pass < 2; pass++) {
                if (pass == 1) {
                    if (left.length() > 0) break;
                    if (os == null) os = blocks();
                    pool = os;
                }
                List<Item> rows = new ArrayList<>();
                for (Item t : pool) {
                    if (t == b) continue;
                    String s = t.label.replace(" ", "").trim();
                    if (s.isEmpty() || "逛一逛".equals(s)) continue;
                    if (t.x2 <= b.x1 + 10 && Math.abs(t.cy() - b.cy()) <= 70) rows.add(t);
                }
                Collections.sort(rows, (a, c) -> {
                    int dy = Integer.compare(a.y1, c.y1);
                    return dy != 0 ? dy : Double.compare(a.x1, c.x1);
                });
                StringBuilder sb = new StringBuilder();
                for (Item r : rows) sb.append(r.label.replace(" ", "").trim()).append("|");
                left = sb;
            }
            String key = left.length() > 0 ? left.toString() : ("pos@" + ((int) b.cy() / 45));
            // 与上一个目标太近则跳过重复项
            if (!out.isEmpty() && Math.abs(out.get(out.size() - 1).y - b.cy()) < 35) continue;
            out.add(new GgTarget(b.cx(), b.cy(), key));
        }
        return out;
    }

    @Override
    protected int runCode() {
        if (!isJd() && !ensurePkgForeground(JD_PKG, 3, 5.0)) {
            status("【种豆得豆】无法拉起京东，跳过本段");
            return 1;
        }
        launchJd();
        if (!enterTaskPage(6)) {
            String j = txtOf(blocks());
            status(j.contains("活动太火爆") ? "【种豆得豆】服务端限流「活动太火爆」，本次跳过，稍后可单独重跑"
                    : "【种豆得豆】未能进入「做任务得更多收获值」弹窗，跳过本段");
            return 2;
        }

        int done = 0, stalls = 0, scrolls = 0;
        Set<String> triedKeys = new HashSet<>();
        for (int page = 0; page < 32; page++) {
            checkStop();
            if (!isTaskPanelNow()) {
                status("【种豆得豆】不在任务弹窗，尝试重新进入…");
                if (!backToTask(3) && !enterTaskPage(4)) {
                    status("【种豆得豆】重进任务弹窗失败，结束");
                    break;
                }
            }
            List<GgTarget> all = findGgTargets();
            List<GgTarget> targets = new ArrayList<>();
            for (GgTarget t : all) if (!triedKeys.contains(t.key)) targets.add(t);

            if (targets.isEmpty()) {
                if (scrolls >= 14 || stalls >= 4) break;
                stalls++;
                scrolls++;
                swipeV(640, 2300, 640, 1350, 550);
                sleep(1.3);
                continue;
            }
            stalls = 0;
            GgTarget g = targets.get(0);
            triedKeys.add(g.key);
            done++;
            String shortKey = g.key.length() > 18 ? g.key.substring(0, 18) : g.key;
            status("【种豆得豆】第 " + done + " 项「逛一逛」(" + shortKey + ")，停留 " + dwellSec + " 秒…");
            tapV(g.x, g.y);
            sleep(3);
            refusePopup(blocks());
            sleep(Math.max(2, dwellSec - 3));
            boolean ok = backToTask(5);
            if (!ok) {
                if (!enterTaskPage(4)) {
                    status("【种豆得豆】返回任务弹窗失败，结束本段");
                    break;
                }
            }
        }
        status("【种豆得豆】逛一逛结束，共完成 " + done + " 项");
        return 0;
    }
}
