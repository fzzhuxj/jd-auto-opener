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

    private boolean backToTask(int maxPress) {
        for (int i = 0; i < maxPress; i++) {
            checkStop();
            back();
            sleep(1.3);
            String joined = txtOf(blocks());
            if (joined.contains("做任务得更多收获值")) return true;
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
        launchPkg(JD_PKG);
        sleep(5);
    }

    private boolean enterTaskPage(int maxTry) {
        for (int attempt = 0; attempt < maxTry; attempt++) {
            checkStop();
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

            killPkg(JD_PKG);
            home();
            sleep(1);
            launchJd();
        }
        return txtOf(blocks()).contains("做任务得更多收获值");
    }

    @Override
    protected int runCode() {
        if (!pkg().contains(JD_PKG)) { launchJd(); }
        if (!enterTaskPage(3)) {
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
            boolean ok = backToTask(2);
            if (!ok) enterTaskPage(3);
            done++;
        }
        status("【种豆得豆】逛一逛结束，共完成 " + done + " 项");
        return 0;
    }
}
