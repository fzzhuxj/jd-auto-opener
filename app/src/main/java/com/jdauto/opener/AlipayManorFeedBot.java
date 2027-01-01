package com.jdauto.opener;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 蚂蚁庄园「领饲料」每日任务：
 * 庄园小课堂（答题）、看庄园小视频、去杂货铺逛一逛、去快手逛一逛、家庭新活动、
 * 小鸡厨房领取等逐项做完，并把可领的饲料全部领掉。
 * 安全红线：游戏闯关（疯狂水世界/几何王国/试玩新游）、需要花钱（捐赠/满1元）、
 * 消耗饲料换机会的任务一律跳过。
 */
public class AlipayManorFeedBot extends BaseTaskBot {
    private static final String ALIPAY_PKG = "com.eg.android.AlipayGphone";
    private static final Pattern P_NUM = Pattern.compile("\\d{3,6}");

    private static class Hit {
        double x, y; String title;
        Hit(double x, double y, String t) { this.x = x; this.y = y; this.title = t; }
    }

    public AlipayManorFeedBot(JdAccessibilityService svc) {
        super(svc, Prefs.KEY_ALI_STATUS);
    }

    private boolean isAlipay() { return pkg().contains("AlipayGphone"); }

    private Item findText(List<Item> bl, int xMin, int xMax, int yMin, int yMax, String... kws) {
        for (Item b : bl) {
            double cx = b.cx(), cy = b.cy();
            if (cx < xMin || cx > xMax || cy < yMin || cy > yMax) continue;
            for (String k : kws) if (b.label.contains(k)) return b;
        }
        return null;
    }

    private Item findText(List<Item> bl, String... kws) {
        return findText(bl, 0, VW, 0, VH, kws);
    }

    private boolean ensureAlipay() {
        if (isAlipay()) return true;
        return ensurePkgForeground(ALIPAY_PKG, 3, 5.0);
    }

    private boolean onAlipayHome() {
        List<Item> nodes = uiNodes();
        return findText(nodes, 0, 600, 350, 620, "扫一扫", "收付款") != null
                || findText(nodes, 0, 300, 680, 850, "支付宝会员") != null;
    }

    private boolean toAlipayHome() {
        for (int i = 0; i < 10; i++) {
            checkStop();
            if (!isAlipay()) {
                home();
                sleep(1.0);
                if (!ensurePkgForeground(ALIPAY_PKG, 1, 5.0)) {
                    restartPkg(ALIPAY_PKG, 5.0);
                }
                sleep(1.0);
                continue;
            }
            if (onAlipayHome()) return true;
            back();
            sleep(1.2);
        }
        return false;
    }

    private boolean onManorHome(List<Item> bl) {
        return findText(bl, 0, 500, 2300, 2772, "领饲料") != null
                && (findText(bl, "蚂蚁庄园") != null || findText(bl, "小鸡乐园", "去捐蛋") != null
                || findText(bl, 0, 400, 0, 350, "蚂蚁庄园") != null);
    }

    private boolean onFeedPanel(List<Item> bl) {
        return findText(bl, "饲料任务") != null
                || (findText(bl, "去完成", "去答题", "去逛逛", "去领取") != null
                && findText(bl, "领取", "饲料") != null);
    }

    /** 支付宝 → 蚂蚁庄园；参考抽抽乐机器人，首页宫格随活动横幅浮动，优先读原生节点。 */
    private boolean enterManor() {
        if (!ensureAlipay()) return false;
        if (!toAlipayHome()) return false;
        Item b = findText(uiNodes(), 800, 1280, 500, 1900, "蚂蚁庄园");
        if (b == null) b = findText(sense(), 800, 1280, 500, 1900, "蚂蚁庄园");
        if (b != null) {
            tapV(b.cx(), b.cy() - 60);
        } else if (onAlipayHome()) {
            status("【领饲料】按首页固定坐标进入蚂蚁庄园…");
            tapV(1132, 769);
        } else {
            return false;
        }
        sleep(4.5);
        List<Item> after = sense();
        return onManorHome(after) || findText(after, "领饲料", "去捐蛋", "小鸡乐园") != null;
    }

    /** 点庄园主页底部「领饲料」打开任务面板。 */
    private boolean openFeedPanel() {
        for (int i = 0; i < 4; i++) {
            checkStop();
            List<Item> bl = sense();
            if (onFeedPanel(bl)) return true;
            if (onManorHome(bl)) {
                Item btn = findText(bl, 200, 550, 2400, 2772, "领饲料");
                if (btn != null) {
                    status("【领饲料】打开饲料任务面板…");
                    tapV(btn.cx(), btn.cy());
                } else {
                    tapV(347, 2558);
                }
                sleep(2.8);
                continue;
            }
            if (!isAlipay() || !enterManor()) return false;
        }
        return onFeedPanel(sense());
    }

    /** 回庄园主页读饲料存量（庄园主页左上角数字）。 */
    private int feedCount() {
        for (Item it : sense()) {
            if (it.cy() > 430 && it.cy() < 545 && it.cx() > 50 && it.cx() < 330) {
                Matcher m = P_NUM.matcher(it.label.replace(" ", ""));
                if (m.matches()) {
                    try { return Integer.parseInt(m.group()); } catch (Exception ignored) {}
                }
            }
        }
        return -1;
    }

    /** 安全红线：游戏闯关、花钱、捐蛋/公益捐助类任务不碰。 */
    private static final String[] SKIP = {
            "游戏", "试玩", "闯关", "打个螺丝", "去玩", "玩一玩", "玩个",
            "合成", "消除", "水世界", "几何王国", "甄传", "浓巧",
            "捐赠", "捐蛋", "伸出援手", "点亮希望", "满1元", "满一元",
            "花得", "充值", "下单", "开通"
    };

    private boolean skipped(String t) {
        for (String k : SKIP) if (t.contains(k)) return true;
        return false;
    }

    /** 以右侧动作按钮为锚找当前可见的任务行（H5 按钮文案会变，不能只认三种）。 */
    private static final String[] TASK_ACTIONS = {
            "去完成", "去答题", "去逛逛", "去领取", "立即领取", "去逛", "去看看",
            "去参与", "去浇水", "去收", "去体验", "领取"
    };

    private boolean isActionText(String s) {
        for (String a : TASK_ACTIONS) if (s.contains(a)) return true;
        return false;
    }

    private Hit findTask(java.util.Set<String> done) {
        List<Item> bl = sense();
        for (Item btn : bl) {
            String bs = btn.label.replace(" ", "");
            if (!isActionText(bs) || bs.length() > 8
                    || btn.cx() < 880 || btn.cy() < 950 || btn.cy() > 2700) continue;
            String best = null;
            double bestScore = -1e9;
            for (Item t : bl) {
                String s = t.label.replace(" ", "");
                if (t.cx() < 150 || t.cx() > 920) continue;
                double dy = t.cy() - btn.cy();
                if (dy < -105 || dy > -8) continue;
                if (s.length() < 3 || s.length() > 32) continue;
                if (s.equals("饲料任务") || s.equals("领饲料") || s.contains("饲料哦")
                        || s.contains("可获得") || s.endsWith("哦") || s.startsWith("x")
                        || s.startsWith("X") || s.matches("第\\d+天") || s.equals("今天")
                        || s.contains("签到") || isActionText(s)) continue;
                if (skipped(s) || done.contains(s)) continue;
                double score = 100.0 - Math.abs(dy + 45.0) * 2.0 + t.cx() / 100.0;
                if (score > bestScore) { bestScore = score; best = s; }
            }
            if (best != null) return new Hit(btn.cx(), btn.cy(), best);
        }
        return null;
    }

    /** 关掉常见挡路弹窗。 */
    private boolean handleDialogs() {
        List<Item> bl = sense();
        Item p = findText(bl, "放弃奖励", "确认离开", "放弃优惠");
        if (p != null) {
            tapV(p.cx(), p.cy());
            sleep(1.2);
            return true;
        }
        Item k = findText(bl, "我知道了", "知道啦", "知道了");
        if (k != null) {
            tapV(k.cx(), k.cy());
            sleep(1.0);
            return true;
        }
        return false;
    }

    /** 庄园小课堂：选一个答案 → 领取饲料 → 关弹窗返回。答对答错都有饲料。 */
    private void doQuiz() {
        status("【领饲料】做庄园小课堂答题…");
        sleep(3.5);
        handleDialogs();
        List<Item> bl = sense();
        Item opt = null;
        for (Item it : bl) {
            String s = it.label.replace(" ", "");
            if (it.cx() > 260 && it.cx() < 1060 && it.cy() > 1050 && it.cy() < 2150
                    && s.length() >= 2 && s.length() <= 16
                    && !s.contains("题") && !s.contains("庄园") && !s.contains("饲料")
                    && !s.contains("课堂") && !s.contains("今天") && !s.contains("答题")) {
                opt = it;
                break;
            }
        }
        if (opt != null) {
            status("【领饲料】选择答案：" + opt.label.replace(" ", ""));
            tapV(opt.cx(), opt.cy());
            sleep(2.5);
        }
        List<Item> bl2 = sense();
        Item claim = findText(bl2, 500, 1200, 1200, 2400, "去领取", "立即领取", "领取");
        if (claim == null) claim = findText(bl2, "去领取", "立即领取", "领取");
        if (claim != null) {
            tapV(claim.cx(), claim.cy());
            sleep(2.2);
        }
        handleDialogs();
        back();
        sleep(1.2);
    }

    /** 浏览类任务：滑动 + 停留约 15 秒。 */
    private void doBrowse() {
        for (int s = 0; s < 4; s++) {
            checkStop();
            swipeV(640, 2200, 640, 1100, 420);
            sleep(2.6);
            handleDialogs();
        }
        sleep(4.0);
    }

    /** 执行一项任务并回到任务面板。 */
    private void doOne(Hit h) {
        status("【领饲料】做任务：" + h.title);
        tapV(h.x, h.y);
        sleep(3.2);
        handleDialogs();
        if (h.title.contains("小课堂")) {
            doQuiz();
        } else if (h.title.contains("厨房")) {
            sleep(3.5);
            handleDialogs();
        } else {
            doBrowse();
        }
        returnToPanel();
    }

    private boolean returnToPanel() {
        for (int i = 0; i < 5; i++) {
            checkStop();
            if (isAlipay() && onFeedPanel(sense())) return true;
            if (!isAlipay()) {
                if (!enterManor()) return false;
            } else {
                back();
                sleep(1.2);
            }
        }
        return openFeedPanel();
    }

    /**
     * 把面板里所有可「领取」的饲料都领掉。dir=1 从顶部往下翻（面板刚打开时用），
     * dir=-1 从底部往上翻（任务循环结束后面板在底部时用）。
     * 注意：底部弹层在顶部时继续下拉会整个关闭，所以往上翻只在从底部开始时使用，
     * 并用顶部签到行的「X180」标记判断是否到顶。
     */
    private int claimAll(int dir) {
        int claimed = 0;
        int maxScreens = dir > 0 ? 6 : 10;
        for (int screen = 0; screen < maxScreens; screen++) {
            checkStop();
            List<Item> bl = sense();
            Item claim = null;
            for (Item it : bl) {
                String s = it.label.replace(" ", "");
                if (s.contains("领取") && s.length() <= 8
                        && it.cx() > 880 && it.cy() > 800) { claim = it; break; }
            }
            if (claim != null) {
                status("【领饲料】领取饲料奖励…");
                tapV(claim.cx(), claim.cy());
                sleep(2.2);
                claimed++;
                List<Item> bl2 = sense();
                Item ok = findText(bl2, "开心收下", "知道啦", "知道了", "我知道了");
                if (ok != null) { tapV(ok.cx(), ok.cy()); sleep(1.5); }
                handleDialogs();
                continue;
            }
            if (dir < 0 && findText(bl, 50, 950, 1080, 1200, "X180") != null) break;
            if (dir > 0) swipeV(640, 2300, 640, 1300, 400);
            else swipeV(640, 1200, 640, 2200, 400);
            sleep(1.2);
        }
        if (claimed > 0) status("【领饲料】本轮共领取 " + claimed + " 次奖励");
        return claimed;
    }

    @Override
    protected int runCode() {
        if (!enterManor()) {
            status("【领饲料】未能进入蚂蚁庄园");
            return 2;
        }
        int before = feedCount();
        if (!openFeedPanel()) {
            status("【领饲料】未能打开饲料任务面板");
            return 2;
        }
        int claimedTop = claimAll(1);
        java.util.Set<String> done = new java.util.HashSet<>();
        int total = 0;
        for (int i = 0; i < 14; i++) {
            checkStop();
            Hit h = findTask(done);
            if (h == null) {
                swipeV(640, 2350, 640, 1150, 420);
                sleep(1.2);
                h = findTask(done);
                if (h == null) break;
            }
            done.add(h.title);
            doOne(h);
            total++;
            if (!openFeedPanel()) break;
        }
        int claimedBottom = openFeedPanel() ? claimAll(-1) : 0;
        // 回庄园主页收尾，读饲料存量对比
        for (int i = 0; i < 5 && !(onManorHome(sense())); i++) {
            checkStop();
            back();
            sleep(1.2);
        }
        int after = feedCount();
        int claimed = claimedTop + claimedBottom;
        if (total == 0 && claimed == 0) {
            // 没有识别到任何任务/领取按钮时给出明确诊断，避免只报「完成 0 项任务」让人以为已做完
            String sample = joinText(sense(), " ");
            status("【领饲料】未识别到任务或领取按钮（可能是系统拒绝截图权限导致识图为空，或面板改版）；画面文字："
                    + (sample.length() > 160 ? sample.substring(0, 160) : sample));
            return 2;
        }
        status("【领饲料】完成 " + total + " 项任务，领取 " + claimed + " 次"
                + (before > 0 && after > 0 ? "，饲料 " + before + "→" + after + " 克" : ""));
        return 0;
    }
}
