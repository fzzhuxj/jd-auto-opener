package com.jdauto.opener;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 支付宝会员「签到领积分」福利任务：
 * 当前页的「去完成」任务逐项做一遍，点底部「换一换」换一批，默认执行 10 轮（可用 --ei rounds N 覆盖）。
 * 安全红线：涉及转入资金、开户、下单、充值、使用红包、连续签到、
 * 猜价格、加入群组、理财、蚂蚁财富、游戏试玩/闯关的任务一律跳过；
 * 进入页面后只做浏览/领取，不点任何购买、转入、开通按钮。
 */
public class AlipayMemberBot extends BaseTaskBot {
    /** 可通过 BotRunnerActivity 的 rounds extra 临时指定轮数，跑完恢复默认 10 轮。 */
    public static int requestedRounds = 10;
    private static final String ALIPAY_PKG = "com.eg.android.AlipayGphone";
    private static final Pattern P_NUM = Pattern.compile("\\d+");
    private static class Hit {
        double x, y; String title;
        Hit(double x, double y, String t) { this.x = x; this.y = y; this.title = t; }
    }

    public AlipayMemberBot(JdAccessibilityService svc) {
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

    private boolean onAlipayHome() {
        List<Item> nodes = uiNodes();
        return findText(nodes, 0, 600, 350, 620, "扫一扫", "收付款") != null
                || findText(nodes, 0, 300, 680, 850, "支付宝会员") != null;
    }

    private boolean onSignPage(List<Item> bl) {
        int go = 0;
        for (Item b : bl) if (b.label.replace(" ", "").contains("去完成") && b.cx() > 950) go++;
        if (findText(bl, "福利任务") != null
                && (findText(bl, "已完成", "连签", "换一换") != null
                || findText(bl, "/12") != null)) return true;
        // OCR 漏读标题时，用 3 个以上右侧「去完成」按钮 + 签到页特征兜底
        return go >= 3 || (go >= 2 && findText(bl, "兑好物", "浇水领绿植", "领取", "/12", "金豆夺宝") != null);
    }

    private int points() {
        List<Item> bl = sense();
        for (Item it : bl) {
            if (it.cy() > 160 && it.cy() < 320 && it.cx() > 150 && it.cx() < 500
                    && it.label.matches("\\d{3,6}")) {
                try { return Integer.parseInt(it.label); } catch (Exception ignored) {}
            }
        }
        return -1;
    }

    /** 带 CLEAR_TASK 回到支付宝干净首页，避免恢复到上次的中途 H5 页。 */
    private void resetAlipayHome() {
        status("【支付宝会员】回到支付宝首页…");
        home();
        sleep(0.8);
        launchPkgClean(ALIPAY_PKG);
        sleep(3.5);
    }

    /** 支付宝首页 → 支付宝会员 → 签到领积分；中途页一律干净拉起回首页，避免连按返回退穿桌面。 */
    private boolean enterSignPage() {
        int restarts = 0;
        for (int i = 0; i < 12; i++) {
            checkStop();
            if (!isAlipay()) {
                if (restarts++ < 3) {
                    resetAlipayHome();
                } else if (!ensurePkgForeground(ALIPAY_PKG, 2, 4.0)) return false;
                continue;
            }
            List<Item> bl = sense();
            if (onSignPage(bl)) return true;
            if (handleDialogs()) { sleep(1.0); continue; }
            // 会员主页：找「签到领积分」
            Item sign = findText(bl, 350, 1200, 650, 1200, "签到领积分");
            if (sign != null) {
                status("【支付宝会员】点「签到领积分」…");
                tapV(sign.cx(), sign.cy());
                sleep(3.2);
                continue;
            }
            // 支付宝首页：直接点应用区「支付宝会员」图标
            if (onAlipayHome()) {
                Item mem = findText(bl, 60, 300, 680, 850, "支付宝会员");
                if (mem != null) {
                    status("【支付宝会员】点首页「支付宝会员」…");
                    tapV(mem.cx(), mem.cy());
                    sleep(3.0);
                    continue;
                }
                Item mine = findText(uiNodes(), 1000, 1280, 2450, 2772, "我的");
                if (mine == null) mine = findText(bl, 1000, 1280, 2450, 2772, "我的");
                status("【支付宝会员】进入「我的」…");
                tapV(mine != null ? mine.cx() : 1140, mine != null ? mine.cy() : 2642);
                sleep(3.0);
                continue;
            }
            // 我的页：找「支付宝会员」
            Item mem2 = findText(bl, 150, 900, 450, 900, "支付宝会员");
            if (mem2 != null && findText(bl, 150, 900, 950, 1400, "账单", "总资产") != null) {
                status("【支付宝会员】点「支付宝会员」…");
                tapV(mem2.cx(), mem2.cy());
                sleep(3.0);
                continue;
            }
            if (restarts++ < 3) {
                resetAlipayHome();
            } else {
                back();
                sleep(1.2);
            }
        }
        return onSignPage(sense());
    }

    /** 安全红线：涉及资金、开户、下单、充值、连续签到、游戏试玩/闯关的任务不碰。 */
    private static final String[] BLOCK = {
            "下单", "订单", "转入", "体验1笔", "2000元", "开通", "开户", "充值",
            "黄金账户", "使用红包", "去签到", "连签", "支付金额", "付款", "购买",
            "借款", "贷款", "投资", "体验短期理财", "加入购物车", "领券购买",
            "猜价格", "猜一", "去答题", "商品价格", "猜对得奖励",
            "理财", "一键签到", "闲鱼", "群组", "入群", "蚂蚁财富",
            "蚂蚊", "妈蚁", "财富", "体验金", "账户", "黄全", "詳组", "群組", "逼银行",
            "游戏", "斗地主", "玩一玩", "试玩", "闯关", "小游戏", "消消",
            "打个螺丝", "玩30秒", "玩一局", "去玩", "麻将", "棋牌", "合成", "消除"
    };

    /** OCR 偶发在标题前后多读一两个字，按最长公共子串去重，避免同一任务重复点。 */
    private boolean alreadyTried(Set<String> tried, String t) {
        for (String k : tried) {
            int best = 0;
            for (int i = 0; i < k.length(); i++) {
                for (int j = 0; j < t.length(); j++) {
                    int n = 0;
                    while (i + n < k.length() && j + n < t.length()
                            && k.charAt(i + n) == t.charAt(j + n)) n++;
                    if (n > best) best = n;
                }
            }
            if (best >= 5) return true;
        }
        return false;
    }

    private boolean blocked(String s) {
        for (String kw : BLOCK) if (s.contains(kw)) return true;
        return false;
    }

    /**
     * 以右侧「去完成」按钮为锚，向上找同一行的主标题。
     * 行结构（实测）：左侧「福利任务」紫底徽标 x≈124；主标题在按钮上方约 35px；
     * 下一行是「+N积分 副标题」在按钮下方约 38px。
     */
    private Hit findTarget(Set<String> tried) {
        List<Item> bl = sense();
        List<Item> btns = new ArrayList<>();
        for (Item b : bl) {
            String s = b.label.replace(" ", "");
            if (s.contains("去完成") && b.cx() > 950 && b.cy() > 1150 && b.cy() < 2700) btns.add(b);
        }
        for (Item btn : btns) {
            String best = null;
            double bestScore = -1e9;
            for (Item t : bl) {
                String s = t.label.replace(" ", "");
                if (t.cx() < 180 || t.cx() > 930) continue;
                double dy = t.cy() - btn.cy();
                if (dy < -62 || dy > -12) continue;
                if (s.length() < 4) continue;
                if (s.contains("福利任务") || s.contains("去完成") || s.startsWith("+")) continue;
                if (blocked(s) || alreadyTried(tried, s)) continue;
                double score = 100.0 - Math.abs(dy + 36.0) * 2.0 + t.cx() / 100.0;
                if (score > bestScore) { bestScore = score; best = s; }
            }
            if (best != null) return new Hit(btn.cx(), btn.cy(), best);
        }
        return null;
    }

    /** 处理「确认离开吗？」「放弃奖励」之类挡路弹窗。 */
    private boolean handleDialogs() {
        List<Item> bl = sense();
        if (findText(bl, "确认离开吗", "继续猜价格") != null) {
            Item leave = findText(bl, 200, 640, 1680, 2000, "确认离开");
            if (leave != null) {
                status("【支付宝会员】点「确认离开」退出答题页…");
                tapV(leave.cx(), leave.cy());
                sleep(1.2);
                return true;
            }
        }
        Item giveUp = findText(bl, "放弃奖励");
        if (giveUp != null) {
            tapV(giveUp.cx(), giveUp.cy());
            sleep(1.0);
            return true;
        }
        return false;
    }

    /** 阶段积分「领取」按钮（注意排除「已领取」）。 */
    private void claimMilestone() {
        List<Item> bl = sense();
        for (Item it : bl) {
            String s = it.label.replace(" ", "");
            if (s.equals("领取") && it.cx() > 250 && it.cx() < 1200 && it.cy() > 350 && it.cy() < 1300) {
                status("【支付宝会员】领取阶段积分奖励…");
                tapV(it.cx(), it.cy());
                sleep(1.8);
                return;
            }
        }
    }

    /** 执行一项浏览/金豆夺宝/猜价格任务，然后回到「签到领积分」页。 */
    private void doOne(Hit h) {
        status("【支付宝会员】做任务：" + h.title);
        tapV(h.x, h.y);
        sleep(3.2);
        handleDialogs();
        List<Item> bl = sense();

        if (h.title.contains("金豆") || h.title.contains("夺宝")) {
            // 金豆夺宝：进页后点「签到领豆」，再点弹窗「去完成」进入 15 秒浏览
            Item signBean = findText(bl, 400, 900, 1200, 1700, "签到领豆");
            if (signBean != null) {
                status("【支付宝会员】金豆夺宝点「签到领豆」…");
                tapV(signBean.cx(), signBean.cy());
                sleep(2.0);
                Item go = findText(sense(), 350, 950, 1600, 2100, "去完成");
                if (go != null) { tapV(go.cx(), go.cy()); sleep(3.0); }
            }
            browse(4);
        } else {
            browse(5);
        }

        // 回签到页：最多试 2 次返回，仍不在支付宝就交给 enterSignPage 冷启动回首页
        for (int i = 0; i < 2 && !isAlipay(); i++) {
            back();
            sleep(1.0);
        }
        if (enterSignPage()) claimMilestone();
    }

    private void browse(int rounds) {
        for (int s = 0; s < rounds; s++) {
            checkStop();
            swipeV(640, 2200, 640, 1000, 420);
            sleep(2.5);
            handleDialogs();
        }
        sleep(3.0);
    }

    /** 滑到列表底部点「换一换」，换一批任务。 */
    private boolean refreshTasks() {
        for (int s = 0; s < 8; s++) {
            checkStop();
            List<Item> bl = sense();
            Item swap = findText(bl, 200, 1000, 1100, 2700, "换一换");
            if (swap != null) {
                status("【支付宝会员】点「换一换」换一批任务…");
                tapV(swap.cx(), swap.cy());
                sleep(2.8);
                return true;
            }
            // 实测「换一换」在「下滑浏览15秒」横幅上方约 164px，OCR 漏读时可据此兜底
            Item banner = findText(bl, 200, 1000, 1800, 2400, "下滑浏览15秒");
            if (banner != null) {
                status("【支付宝会员】点「换一换」（按横幅位置兜底）…");
                tapV(612, banner.cy() - 164);
                sleep(2.8);
                return true;
            }
            swipeV(640, 2350, 640, 1250, 450);
            sleep(1.2);
        }
        status("【支付宝会员】未找到「换一换」按钮");
        return false;
    }

    private void scrollTop() {
        for (int i = 0; i < 3; i++) swipeV(640, 900, 640, 2400, 380);
        sleep(0.6);
    }

    @Override
    protected int runCode() {
        if (!enterSignPage()) {
            status("【支付宝会员】未能进入「签到领积分」页");
            return 2;
        }
        int before = points();
        int totalDone = 0;
        int rounds = Math.max(1, Math.min(20, requestedRounds));
        requestedRounds = 10;
        for (int round = 1; round <= rounds; round++) {
            checkStop();
            if (!enterSignPage()) {
                status("【支付宝会员】第 " + round + " 轮无法回到任务页，结束");
                break;
            }
            scrollTop();
            Set<String> tried = new HashSet<>();
            int done = 0;
            for (int i = 0; i < 12; i++) {
                checkStop();
                Hit h = findTarget(tried);
                if (h == null) {
                    swipeV(640, 2300, 640, 1300, 450);
                    sleep(1.0);
                    h = findTarget(tried);
                    if (h == null) break;
                }
                tried.add(h.title);
                doOne(h);
                done++;
                totalDone++;
                scrollTop();
            }
            status("【支付宝会员】第 " + round + "/" + rounds + " 轮完成 " + done + " 项，累计 " + totalDone + " 项"
                    + (before > 0 ? "，积分 " + before + "→" + points() : ""));
            if (round < rounds) {
                refreshTasks();
                scrollTop();
            }
        }
        status("【支付宝会员】" + rounds + " 轮结束，共完成 " + totalDone + " 项"
                + (before > 0 ? "，积分 " + before + "→" + points() : ""));
        return 0;
    }
}
