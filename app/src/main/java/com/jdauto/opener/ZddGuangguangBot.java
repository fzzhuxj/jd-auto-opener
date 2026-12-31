package com.jdauto.opener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 种豆得豆任务弹窗里逐个完成剩余的「逛一逛」浏览任务（原生节点优先，OCR 兜底）。 */
public class ZddGuangguangBot extends BaseTaskBot {
    private static final String JD_PKG = "com.jingdong.app.mall";
    /** 小游戏、邀请、下单、百度跳转等不适合纯浏览自动化的任务，一律跳过 */
    private static final String[] SKIP_KW = {
            "玩一玩", "玩AI", "通过1关", "通过一关", "向僵尸开炮", "烧脑挪车", "掼蛋",
            "斗地主", "冲关", "消消", "挪车", "旅行", "邀请好友", "去下单", "买好物",
            "百度", "桌面小组件", "PLUS会员",
            // 用户确认排除：下载京东健康 app 类任务
            "京东健康", "下载京东", "下载APP", "下载app"
    };
    private static final String[] BROWSE_KW = {"浏览", "逛", "精选", "好物推荐", "每日领钱", "东东农场"};

    private static class GgTarget {
        double x, y;
        String key;
        GgTarget(double x, double y, String key) { this.x = x; this.y = y; this.key = key; }
    }

    private final boolean ballsOnly;

    public ZddGuangguangBot(JdAccessibilityService svc) {
        this(svc, false);
    }

    /** ballsOnly=true 时只领主界面能量球，不进任务面板做浏览（仅命令行专项验证用）。 */
    public ZddGuangguangBot(JdAccessibilityService svc, boolean ballsOnly) {
        super(svc, Prefs.KEY_JD_STATUS);
        this.ballsOnly = ballsOnly;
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

    /** 只用屏幕像素 OCR 判断，避免背景隐藏节点造成「连签弹窗挡着也以为在任务面板」的误判 */
    private boolean isTaskPanelNow() {
        return isTaskPanelIn(new ArrayList<Item>(), blocks());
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

    /** 处理「连续签到奖励」弹窗：先领「点击领奖」，没领奖按钮或领完仍在则点右上角叉关闭。 */
    private boolean dismissZddPopup() {
        List<Item> os = blocks();
        String oj = txtOf(os);
        List<Item> ns = validNodes();
        String nj = txtOf(ns);
        // 弹窗盖在主界面上时，背景「瓜分5千万京豆」仍会被 OCR 读到，不能拿它当「没有弹窗」的依据
        boolean signReward = oj.contains("连续签到奖励") || oj.contains("连签7天最高得")
                || nj.contains("连续签到奖励") || nj.contains("连签7天最高得");
        // 「明天继续来领」在主界面礼盒下方本来就有（屏幕上部），只有出现在弹窗区（下半屏）才算弹窗
        boolean tomorrow = false;
        for (Item o : os) {
            String t = o.label.replace(" ", "");
            if ((t.contains("明天继续来领") || t.contains("明天继续领奖") || t.contains("坚持签到"))
                    && o.cy() >= 1300) {
                tomorrow = true;
                break;
            }
        }
        if (!signReward && !tomorrow) return false;
        // 用户明确不做连续打卡/签到：只关弹窗，不点「点击领奖」「领取」「明天继续来领」
        status("【种豆得豆】关闭连续签到奖励弹窗（不领签到）…");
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
        tapV(1190, 716);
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
        status("【种豆得豆】关闭连续签到奖励弹窗…");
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
        tapV(1190, 716);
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

    /** 外部页常见的优惠券挽留弹窗会吞掉返回键，优先点「放弃优惠」关掉它。 */
    private boolean dismissCouponPopup() {
        return dismissCouponRetention();
    }

    private boolean zddPopupShown() {
        String s = txtOf(blocks());
        return s.contains("连续签到奖励") || s.contains("连签7天最高得");
    }

    /** 误入小程序游戏页（创建角色/服务器选择/参加AI掼蛋赛）：返回键被拦截，必须清栈重开京东。 */
    private boolean inMiniGame() {
        if (!isJd()) return false;
        String s = txtOf(blocks());
        return s.contains("创建角色") || s.contains("服务器选择") || s.contains("选择服务器")
                || s.contains("开始游戏") || s.contains("进入游戏")
                || s.contains("参加AI掼蛋") || s.contains("赢海量京豆");
    }

    private boolean backToTask(int maxPress) {
        for (int i = 0; i < maxPress + 3; i++) {
            checkStop();
            // 小程序游戏页（创建角色/服务器选择）会拦截返回键，只能清任务栈重开京东
            if (inMiniGame()) {
                status("【种豆得豆】误入小程序游戏页，清任务栈重开京东…");
                home();
                sleep(0.8);
                launchPkgClean(JD_PKG);
                sleep(5.5);
                return false;
            }
            if (dismissZddPopup()) {
                if (isTaskPanelNow() && !zddPopupShown()) return true;
                continue;
            }
            if (isTaskPanelNow() && !zddPopupShown()) return true;
            dismissCouponPopup();
            if (isTaskPanelNow() && !zddPopupShown()) return true;
            if (!isJd()) {
                if (!ensurePkgForeground(JD_PKG, 1, 4.5)) continue;
                sleep(1.5);
            } else {
                back();
                sleep(1.3);
            }
            dismissZddPopup();
            if (isTaskPanelNow() && !zddPopupShown()) return true;
            if (onJdHome()) return false;
            if (isZddMainNow()) {
                if (tapEarnHarvest() && isTaskPanelNow() && !zddPopupShown()) return true;
            }
        }
        return isTaskPanelNow() && !zddPopupShown();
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

    /** 只挑明确的「浏览页面 Xs 可得」类浏览任务，排除小游戏/下单/邀请/百度跳转。 */
    private List<GgTarget> findGgTargets() {
        List<Item> os = blocks();
        List<Item> src = new ArrayList<>();
        for (Item o : os) {
            String t = o.label.replace(" ", "");
            // 面板里的可逛按钮有「逛一逛 / 去完成 / 继续逛」三种，灰色「已完成」不算
            if (("逛一逛".equals(t) || "去完成".equals(t) || "继续逛".equals(t))
                    && o.cx() > 900 && o.cy() > 1000 && o.cy() < 2710) {
                src.add(o);
            }
        }
        Collections.sort(src, (a, b) -> Double.compare(a.cy(), b.cy()));

        List<GgTarget> out = new ArrayList<>();
        for (Item b : src) {
            List<Item> rows = new ArrayList<>();
            for (Item t : os) {
                if (t == b) continue;
                String s = t.label.replace(" ", "").trim();
                if (s.isEmpty() || "逛一逛".equals(s) || "去完成".equals(s) || "继续逛".equals(s)) continue;
                // 上下两行（标题+副标题）都纳入，避免标题被漏读而误把相邻小游戏当浏览任务
                if (t.x2 <= b.x1 - 20 && Math.abs(t.cy() - b.cy()) <= 95) rows.add(t);
            }
            Collections.sort(rows, (a, c) -> Double.compare(a.x1, c.x1));
            StringBuilder rowText = new StringBuilder();
            String longest = "";
            for (Item r : rows) {
                String s = r.label.replace(" ", "").trim();
                rowText.append(s).append("|");
                if (s.length() > longest.length()) longest = s;
            }
            String rt = rowText.toString();
            if (containsAny(rt, SKIP_KW)) continue;
            boolean browseHit = false;
            for (String kw : BROWSE_KW) if (rt.contains(kw)) { browseHit = true; break; }
            if (!browseHit) continue;
            String key = longest.isEmpty() ? ("pos@" + ((int) b.cy() / 45)) : longest;
            if (!out.isEmpty() && Math.abs(out.get(out.size() - 1).y - b.cy()) < 35) continue;
            out.add(new GgTarget(b.cx(), b.cy(), key));
        }
        return out;
    }

    /** 浏览页右下角有「继续浏览 N 秒」倒计时，满时长会显示「已完成 点击立即返回」。 */
    private void waitBrowseDone() {
        int waited = 0;
        while (waited < 22) {
            checkStop();
            String s = txtOf(blocks());
            // 误点进小游戏/外部应用时立刻退出，不空等倒计时
            if (containsAny(s, "参加AI掼蛋", "立即前往", "开始游戏", "创建角色", "赢海量京豆")) {
                status("【种豆得豆】识别到误入小游戏页，立即返回");
                return;
            }
            if (waited >= 5 && (s.contains("已完成") || s.contains("点击立即返回") || s.contains("浏览完成"))) {
                sleep(0.8);
                return;
            }
            sleep(1.0);
            waited++;
        }
    }

    /** 任务面板顶部的「去签到」（+5 收获值），只点一次。 */
    private void tapDailySignIn() {
        // 用户明确不做连续打卡/签到，直接跳过
        return;
    }

    private void tapDailySignInLegacy() {
        for (Item o : blocks()) {
            String t = o.label.replace(" ", "");
            if (t.equals("去签到") && o.cx() > 900 && o.cy() > 700 && o.cy() < 1700) {
                status("【种豆得豆】点击「去签到」领取收获值…");
                tapV(o.cx(), o.cy());
                sleep(1.8);
                dismissZddPopup();
                return;
            }
        }
    }

    /** 读取主界面「我的收获值 N」当前数值，用于判断能量球是否真的到账。 */
    private int harvestValue(List<Item> ns) {
        for (Item n : ns) {
            if (!n.label.contains("我的收获值")) continue;
            for (Item m : ns) {
                String s = m.label.replace(" ", "").trim();
                if (s.matches("\\d+") && Math.abs(m.cy() - n.cy()) <= 35 && m.cx() > n.cx()) {
                    try { return Integer.parseInt(s); } catch (Exception ignored) {}
                }
            }
        }
        return -1;
    }

    /** 领取种豆得豆主界面顶部「+N」绿色能量球（已完成任务的收获值奖励）。
     *  只认 y 450..900 的原生节点，避开下方 y≈1759 的「+20/+50/+10/+200」购物外链入口；
     *  领完会刷新出新的球，设 24 次上限 + 连续 2 次收获值不涨即停，防止死循环。 */
    private int collectEnergyBalls() {
        int got = 0, stagnant = 0;
        for (int i = 0; i < 24; i++) {
            checkStop();
            if (!isZddMainNow()) break;
            List<Item> ns = validNodes();
            Item ball = null;
            int best = 0;
            for (Item n : ns) {
                if (!n.valid()) continue;
                String t = n.label.replace(" ", "").trim();
                if (!t.matches("\\+\\d+")) continue;
                double cx = n.cx(), cy = n.cy();
                if (cy < 450 || cy > 900 || cx < 40 || cx > 780) continue;
                int v;
                try { v = Integer.parseInt(t.substring(1)); } catch (Exception ignored) { continue; }
                if (v <= 0) continue; // +0 是倒计时中的空球，点它没用
                if (v > best) { best = v; ball = n; }
            }
            if (ball == null) break;
            int before = harvestValue(ns);
            status("【种豆得豆】领取已完成任务的能量球 " + ball.label.trim() + "…");
            tapV(ball.cx(), ball.cy());
            sleep(1.5);
            refusePopup(blocks());
            int after = harvestValue(validNodes());
            got++;
            if (before >= 0 && after >= 0 && after <= before) stagnant++;
            else stagnant = 0;
            if (stagnant >= 2) break;
        }
        return got;
    }

    @Override
    protected int runCode() {
        if (!isJd() && !ensurePkgForeground(JD_PKG, 3, 5.0)) {
            status("【种豆得豆】无法拉起京东，跳过本段");
            return 1;
        }
        launchJd();
        if (ballsOnly) {
            if (!isZddMainNow()) {
                enterTaskPage(3);
                back();
                sleep(1.2);
            }
            int n = collectEnergyBalls();
            status("【种豆得豆】能量球领取结束，共领取 " + n + " 个");
            return 0;
        }
        collectEnergyBalls();
        if (!enterTaskPage(6)) {
            String j = txtOf(blocks());
            status(j.contains("活动太火爆") ? "【种豆得豆】服务端限流「活动太火爆」，本次跳过，稍后可单独重跑"
                    : "【种豆得豆】未能进入「做任务得更多收获值」弹窗，跳过本段");
            return 2;
        }
        tapDailySignIn();
        if (!isTaskPanelNow()) enterTaskPage(4);

        int done = 0, stalls = 0, scrolls = 0;
        Set<String> triedKeys = new HashSet<>();
        for (int page = 0; page < 32; page++) {
            checkStop();
            if (!isTaskPanelNow() || zddPopupShown()) {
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
            status("【种豆得豆】第 " + done + " 项浏览任务(" + shortKey + ")，等待页面倒计时完成…");
            tapV(g.x, g.y);
            sleep(2.5);
            refusePopup(blocks());
            waitBrowseDone();
            boolean ok = backToTask(5);
            if (!ok) {
                if (!enterTaskPage(4)) {
                    status("【种豆得豆】返回任务弹窗失败，结束本段");
                    break;
                }
            }
        }
        if (isTaskPanelNow()) { back(); sleep(1.5); }
        int balls = collectEnergyBalls();
        status("【种豆得豆】逛一逛结束，共完成 " + done + " 项，领取能量球 " + balls + " 个");
        return 0;
    }
}
