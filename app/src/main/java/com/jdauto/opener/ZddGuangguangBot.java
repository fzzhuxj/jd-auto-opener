package com.jdauto.opener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 移植 zdd_guangguang.py：种豆得豆任务弹窗里逐个完成剩余的「逛一逛」浏览任务。 */
public class ZddGuangguangBot extends BaseTaskBot {
    private static final String JD_PKG = "com.jingdong.app.mall";
    private final int dwellSec = 13;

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

    private String txtOf(List<Item> bs) {
        StringBuilder sb = new StringBuilder();
        for (Item b : bs) if (b.label != null) sb.append(b.label.replace(" ", ""));
        return sb.toString();
    }

    private List<double[]> findGg(List<Item> bs) {
        List<double[]> items = new ArrayList<>();
        for (Item b : bs) {
            String t = b.label.replace(" ", "");
            if ("逛一逛".equals(t) && b.x1 > 900) items.add(new double[]{b.cx(), b.cy()});
        }
        Collections.sort(items, (a, b) -> Double.compare(a[1], b[1]));
        List<double[]> uniq = new ArrayList<>();
        for (double[] p : items) {
            if (uniq.isEmpty() || Math.abs(p[1] - uniq.get(uniq.size() - 1)[1]) > 30) uniq.add(p);
        }
        return uniq;
    }

    /** 与原脚本一致：按文本左边缘 x1 限定范围，返回中心坐标。 */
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
        List<Item> bs = blocks();
        return findInRect(bs, 300, 650, 150, 320, "秒送") != null
                || findInRect(uiNodes(), 300, 650, 150, 320, "秒送") != null;
    }

    /** 从京东深层活动页逐级返回到首页，避免依赖 killBackgroundProcesses（澎湃常保活旧任务栈）。 */
    private void backToJdHome() {
        for (int i = 0; i < 8; i++) {
            checkStop();
            if (onJdHome()) return;
            if (!isJd()) {
                if (!ensurePkgForeground(JD_PKG, 1, 4.5)) continue;
                sleep(1.5);
                continue;
            }
            back();
            sleep(1.0);
        }
    }

    /** 外部 H5 活动页卡死（返回键与点击均无效）时的强恢复：回桌面杀后台再冷启动。 */
    private void forceJdHome() {
        status("【种豆得豆】外部活动页无响应，重启京东恢复…");
        home();
        sleep(1.2);
        killPkg(JD_PKG);
        sleep(1.5);
        launchPkgClean(JD_PKG);
        sleep(6.0);
        backToJdHome();
    }

    /** 关闭种豆得豆主页的「连续签到奖励」弹窗（× 在 0.914,0.261）。 */
    private boolean dismissZddPopup() {
        String j = txtOf(blocks());
        if (!j.contains("连续签到奖励") && !j.contains("连签7天最高得")
                && !j.contains("从京东首页进种豆得豆")) return false;
        status("【种豆得豆】关闭连续签到奖励弹窗…");
        tapV(1170, 724);
        sleep(1.5);
        return true;
    }

    private boolean backToTask(int maxPress) {
        for (int i = 0; i < maxPress; i++) {
            checkStop();
            if (isJd()) back();
            sleep(1.3);
            dismissZddPopup();
            if (!isJd()) {
                if (!ensurePkgForeground(JD_PKG, 1, 4.5)) continue;
                sleep(1.5);
            }
            String joined = txtOf(blocks());
            if (joined.contains("做任务得更多收获值")) return true;
            if (onJdHome()) return false;
            if (joined.contains("瓜分5千万京豆") || (joined.contains("种豆得豆") && joined.contains("赚收获值"))) {
                double[] p = findTextX(blocks(), "赚收获值");
                if (p != null) {
                    tapV(p[0], p[1]);
                    sleep(1.5);
                    return txtOf(blocks()).contains("做任务得更多收获值");
                }
            }
        }
        return false;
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
        for (int attempt = 0; attempt < maxTry; attempt++) {
            checkStop();
            if (!isJd()) {
                launchJd();
                if (!isJd()) continue;
            }
            dismissZddPopup();
            // 外部活动页/首页都没有种豆得豆入口时，先逐级退回京东首页
            List<Item> pre = blocks();
            String pj = txtOf(pre);
            if (!pj.contains("做任务得更多收获值") && !pj.contains("赚收获值")
                    && !pj.contains("种豆得豆") && !onJdHome()) {
                backToJdHome();
                if (!onJdHome() && attempt >= 1) forceJdHome();
            }
            List<Item> bs = blocks();
            String j = txtOf(bs);
            if (j.contains("活动太火爆")) {
                double[] p = findTextX(bs, "重新加载");
                if (p != null) tapV(p[0], p[1]);
                status("【种豆得豆】页面提示活动火爆，等待 10 秒重载…");
                sleep(10);
                continue;
            }
            if (j.contains("做任务得更多收获值")) return true;

            double[] p = findTextX(bs, "赚收获值");
            if (p != null) {
                tapV(p[0], p[1]);
                sleep(1.8);
                bs = blocks();
                if (txtOf(bs).contains("做任务得更多收获值")) return true;
            }

            refusePopup(blocks());

            p = findTextX(bs, "种豆得豆");
            if (p != null && p[1] > 300) {
                tapV(p[0], p[1]);
                sleep(2.2);
                continue;
            }

            double[] pm = findTextX(bs, "我的");
            boolean continued = false;
            if (pm != null) {
                tapV(pm[0], pm[1]);
                sleep(1.8);
                bs = blocks();
                double[] pg = findTextX(bs, "互动游戏");
                if (pg != null) {
                    tapV(pg[0], pg[1]);
                    sleep(1.8);
                    bs = blocks();
                    double[] pz = findTextX(bs, "种豆得豆");
                    if (pz != null) {
                        tapV(pz[0], pz[1]);
                        sleep(2.2);
                        continued = true;
                    }
                }
            }
            if (continued) continue;

            forceJdHome();
            sleep(1.5);
        }
        return isJd() && txtOf(blocks()).contains("做任务得更多收获值");
    }

    @Override
    protected int runCode() {
        if (!isJd() && !ensurePkgForeground(JD_PKG, 3, 5.0)) {
            status("【种豆得豆】无法拉起京东，跳过本段");
            return 1;
        }
        launchJd();
        if (!enterTaskPage(5)) {
            String j = txtOf(blocks());
            status(j.contains("活动太火爆") ? "【种豆得豆】服务端限流「活动太火爆」，本次跳过，稍后可单独重跑"
                    : "【种豆得豆】未能进入「做任务得更多收获值」弹窗，跳过本段");
            return 2;
        }
        for (int i = 0; i < 3; i++) {
            swipeV(640, 1000, 640, 2000, 350);
            sleep(0.7);
        }

        int done = 0, stalls = 0;
        Set<Integer> triedY = new HashSet<>();
        for (int page = 0; page < 20; page++) {
            checkStop();
            if (!isJd() && !enterTaskPage(5)) {
                status("【种豆得豆】不在京东且重进失败，结束本段");
                break;
            }
            List<Item> bs = blocks();
            String joined = txtOf(bs);
            if (!joined.contains("做任务得更多收获值")) {
                status("【种豆得豆】不在任务弹窗，尝试重新进入…");
                if (!enterTaskPage(3)) { status("【种豆得豆】重进任务弹窗失败，结束"); break; }
                bs = blocks();
            }
            List<double[]> targets = new ArrayList<>();
            for (double[] p : findGg(bs)) if (!triedY.contains((int) p[1])) targets.add(p);

            if (targets.isEmpty()) {
                stalls++;
                if (stalls >= 2) break;
                swipeV(640, 2350, 640, 1050, 500);
                sleep(1.2);
                continue;
            }
            stalls = 0;
            double x = targets.get(0)[0], y = targets.get(0)[1];
            triedY.add((int) y);
            status("【种豆得豆】第 " + (done + 1) + " 项「逛一逛」，停留 " + dwellSec + " 秒…");
            tapV(x, y);
            sleep(3);
            refusePopup(blocks());
            sleep(Math.max(2, dwellSec - 3));
            boolean ok = backToTask(4);
            if (!ok) {
                if (!onJdHome()) forceJdHome();
                enterTaskPage(5);
            }
            done++;
        }
        status("【种豆得豆】逛一逛结束，共完成 " + done + " 项");
        return 0;
    }
}
