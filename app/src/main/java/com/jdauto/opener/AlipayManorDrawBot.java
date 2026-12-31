package com.jdauto.opener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 移植 alipay_manor_draw.py：支付宝蚂蚁庄园「装扮抽抽乐」签到 + 浏览 + 外卖红包 + 抽奖。 */
public class AlipayManorDrawBot extends BaseTaskBot {
    private static final String ALIPAY_PKG = "com.eg.android.AlipayGphone";
    private static final Pattern P_NUM = Pattern.compile("(\\d+)");

    private static class Hit {
        double x, y;
        String t;
        Hit(double x, double y, String t) { this.x = x; this.y = y; this.t = t; }
    }

    private static class Tab {
        double x, y;
        String name;
        Tab(double x, double y, String n) { this.x = x; this.y = y; name = n; }
    }

    public AlipayManorDrawBot(JdAccessibilityService svc) {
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
        return findText(bl, 0, 1280, 0, 2772, kws);
    }

    private Hit rowButton(List<Item> bl, String[] titleKws, String[] btnKws, int yTol, int xMin) {
        for (Item b : bl) {
            boolean tHit = false;
            for (String k : titleKws) if (b.label.contains(k)) { tHit = true; break; }
            if (!tHit) continue;
            double tx = b.cx(), ty = b.cy();
            if (tx > 960) continue;
            List<double[]> cands = new ArrayList<>();
            for (Item c : bl) {
                double cx = c.cx(), cy = c.cy();
                String ct = c.label;
                if (ct.contains("已领取") || ct.contains("已完成")) continue;
                boolean bHit = false;
                for (String k : btnKws) if (ct.contains(k)) { bHit = true; break; }
                if (bHit && cx >= xMin && Math.abs(cy - ty) <= yTol) {
                    cands.add(new double[]{Math.abs(cy - ty), cx, cy, 0});
                    // 用临时映射存文本：借助列表索引
                    cands.get(cands.size() - 1)[3] = bl.indexOf(c);
                }
            }
            if (!cands.isEmpty()) {
                Collections.sort(cands, (a, c) -> Double.compare(a[0], c[0]));
                double[] best = cands.get(0);
                Item cb = bl.get((int) best[3]);
                return new Hit(best[1], best[2], cb.label);
            }
        }
        return null;
    }

    private void swipeStd(int y1, int y2, long durMs, double waitSec) {
        swipeVertical(y1, y2, durMs, waitSec);
    }

    private boolean onChouchoule() {
        List<Item> bl = ocr();
        return findText(bl, "装扮抽抽乐") != null && findText(bl, "立即抽奖") != null;
    }

    private boolean ensureAlipay() {
        return ensurePkgForeground(ALIPAY_PKG, 3, 5.0);
    }

    private boolean onAlipayHome() {
        List<Item> nodes = uiNodes();
        // 只认首页顶部的「扫一扫/收付款」和首页宫格「支付宝会员」；
        // 农场/庄园/森林内页也会出现「芭芭农场」「蚂蚁森林」等字样，不能拿来当首页标记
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

    /** 点左上角「IP抽抽乐」时弹出的「限定装扮来啦 / 去看看」宣传弹窗，点「去看看」直接进抽抽乐。 */
    private boolean enterViaPromo() {
        List<Item> bl = ocr();
        if (findText(bl, "限定装扮来啦", "解锁龙江冰雪奇遇") == null) return false;
        Item go = findText(bl, 100, 1000, 1500, 2000, "去看看");
        status("【庄园抽抽乐】点宣传弹窗「去看看」进入…");
        tapV(go != null ? go.cx() : 653, go != null ? go.cy() : 1773);
        sleep(4.5);
        return findText(ocr(), "立即抽奖", "一键连抽") != null;
    }

    private boolean enterManor() {
        if (!isAlipay() && !ensureAlipay()) return false;
        if (!toAlipayHome()) return false;
        // 首页宫格随顶部活动横幅高度上下浮动，放宽搜索范围并优先读原生节点
        Item b = findText(uiNodes(), 900, 1280, 600, 1750, "蚂蚁庄园");
        if (b == null) b = findText(ocr(), 900, 1280, 600, 1750, "蚂蚁庄园");
        if (b != null) {
            tapV(b.cx(), b.cy() - 60);
        } else if (onAlipayHome()) {
            status("【庄园抽抽乐】按首页固定坐标进入蚂蚁庄园…");
            tapV(1132, 769);
        } else {
            return false;
        }
        sleep(4.5);
        List<Item> after = ocr();
        List<Item> afterNodes = uiNodes();
        // 庄园页左上角标题是稳定原生节点，比底部按钮识图更可靠（首页的蚂蚁庄园入口在右上角，不会误匹配）
        return findText(after, "领饲料", "去捐蛋", "小鸡乐园") != null
                || findText(afterNodes, "领饲料", "去捐蛋", "小鸡乐园") != null
                || findText(afterNodes, 0, 400, 0, 350, "蚂蚁庄园") != null
                || findText(after, 0, 400, 0, 350, "蚂蚁庄园") != null;
    }

    private boolean enterChouchoule() {
        // 已在抽抽乐页
        if (findText(ocr(), "立即抽奖", "一键连抽") != null) return true;
        // 弹窗「限定装扮来啦 / 去看看」本身就是抽抽乐入口
        if (enterViaPromo()) return true;
        // 庄园左上角「IP抽抽乐」图标（主页中部抽抽乐图标常消失，此入口稳定；点后会再弹宣传弹窗）
        Item ip = findText(ocr(), 0, 350, 400, 800, "IP抽抽乐");
        if (ip != null) {
            status("【庄园抽抽乐】点左上角「IP抽抽乐」…");
            tapV(ip.cx(), ip.cy());
            sleep(2.5);
            if (enterViaPromo()) return true;
        }
        List<Item> bl = ocr();
        Item b = findText(bl, 0, 1280, 1100, 1600, "抽抽乐");
        if (b != null) { tapV(b.cx(), b.cy()); sleep(4.0); }
        else { tapV(467, 1322); sleep(4.0); }

        if (enterViaPromo()) return true;
        List<Item> bl2 = ocr();
        Item b2 = findText(bl2, 0, 1280, 2000, 2500, "抽抽乐");
        if (b2 != null) { tapV(b2.cx(), b2.cy() - 120); sleep(4.5); }
        else { tapV(592, 2150); sleep(4.5); }

        return findText(ocr(), "立即抽奖", "一键连抽") != null;
    }

    private void topOfPage(int n) {
        for (int i = 0; i < n; i++) swipeStd(800, 2400, 350, 0.4);
    }

    private void scrollToTasks(int n) {
        for (int i = 0; i < n; i++) swipeStd(2300, 1300, 450, 1.0);
    }

    private List<Tab> detectTabs() {
        List<Item> bl = ocr();
        List<Tab> tabs = new ArrayList<>();
        for (Item b : bl) {
            double cx = b.cx(), cy = b.cy();
            String t = b.label;
            if (cy < 280 || cy > 370 || cx < 150 || cx > 1150) continue;
            if (containsAny(t, "限定IP", "规则", "装扮抽抽乐")) continue;
            if (b.w() > 420 || t.length() < 2) continue;
            boolean dup = false;
            for (Tab o : tabs) if (Math.abs(cx - o.x) < 120) { dup = true; break; }
            if (!dup) tabs.add(new Tab(cx, cy, t));
        }
        Collections.sort(tabs, (a, c) -> Double.compare(a.x, c.x));
        return tabs;
    }

    private int chancesOf(List<Item> bl) {
        String all = "";
        for (Item b : bl) all += b.label + "|";
        if (all.contains("机会用完啦") || all.contains("没有抽奖机会") || all.contains("暂无抽奖机会")) return 0;
        for (Item b : bl) {
            if (!b.label.contains("还剩") && !b.label.contains("剩余")) continue;
            String t = b.label.replace("O", "0").replace("o", "0").replace("口", "0");
            Matcher m = P_NUM.matcher(t);
            if (m.find()) {
                try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
            }
        }
        return -1;
    }

    private int chances() {
        return chancesOf(ocr());
    }

    private String sigOf(List<Item> bl) {
        StringBuilder sb = new StringBuilder();
        for (Item b : bl) sb.append(b.label).append('|');
        return sb.toString();
    }

    private void doSign() {
        for (int i = 0; i < 3; i++) {
            checkStop();
            List<Item> bl = ocr();
            Hit hit = rowButton(bl, new String[]{"每日签到"}, new String[]{"领取"}, 90, 960);
            if (hit != null) { tapV(hit.x, hit.y); sleep(2.5); }
            else break;
        }
    }

    private Hit browseRow(List<Item> bl, String... btnKws) {
        Item task = findText(bl, 280, 950, 600, 2650, "逛一逛", "逛逛");
        if (task == null) return null;
        return rowButton(bl, new String[]{"逛一逛", "逛逛"}, btnKws, 90, 960);
    }

    private void doBrowse(int maxRounds) {
        for (int i = 0; i < maxRounds; i++) {
            checkStop();
            Hit hit = browseRow(ocr(), "去完成", "领取");
            if (hit == null) { status("【庄园抽抽乐】无待办浏览任务"); break; }
            if ("领取".equals(hit.t)) {
                tapV(hit.x, hit.y); sleep(2.5); continue;
            }
            status("【庄园抽抽乐】进入浏览任务，滑动浏览并关闭猜价格弹窗…");
            tapV(hit.x, hit.y);
            sleep(5.0);
            for (int s = 0; s < 8; s++) {
                swipeStd(2200, 900, 450, 3.0);
                Item giveUp = findText(ocr(), "放弃奖励");
                if (giveUp != null) { tapV(giveUp.cx(), giveUp.cy()); sleep(1.5); }
            }
            back();
            sleep(3.0);
            if (!isAlipay() && !ensureAlipay()) {
                status("【庄园抽抽乐】浏览后未能回到支付宝，提前结束浏览任务");
                return;
            }
            Hit hit2 = null;
            for (int extra = 0; extra < 3; extra++) {
                hit2 = browseRow(ocr(), "领取");
                if (hit2 != null) break;
                if (extra == 0) scrollToTasks(1);
                else { topOfPage(1); scrollToTasks(2); }
            }
            if (hit2 != null) { tapV(hit2.x, hit2.y); sleep(2.5); }
            else status("【庄园抽抽乐】浏览后未找到领取按钮");
        }
    }

    /** 只匹配浏览类赚机会任务行，跳过消耗饲料换机会、游戏充值等排除项。 */
    /** 关闭「苹果巴斯克（3份）/ 普通美食：喂食小鸡…」这类只有 ✕ 的中奖弹窗，避免遮罩挡住任务列表。 */
    private void dismissRewardPopups() {
        for (int i = 0; i < 3; i++) {
            List<Item> bl = ocr();
            boolean popup = false;
            for (Item b : bl) {
                if (b.label.contains("普通美食") || b.label.contains("喂食小鸡立产")
                        || (b.label.contains("份") && b.cy() > 400 && b.cy() < 900)) {
                    popup = true; break;
                }
            }
            if (!popup) return;
            status("【庄园抽抽乐】关闭中奖提示弹窗…");
            tapV(640, 1840);
            sleep(2.0);
        }
    }

    private Hit browseChanceRow(List<Item> bl) {
        for (Item b : bl) {
            String lb = b.label;
            if (lb.contains("饲料") || lb.contains("充值") || lb.contains("下单")) continue;
            if (b.cx() > 960) continue;
            if (!lb.contains("杂货铺") && !lb.contains("逛一逛") && !lb.contains("逛逛")) continue;
            double ty = b.cy();
            for (Item c : bl) {
                if (c.cx() < 960 || Math.abs(c.cy() - ty) > 110) continue;
                if (c.label.contains("领取")) return new Hit(c.cx(), c.cy(), "领取");
                if (c.label.contains("去完成")) return new Hit(c.cx(), c.cy(), "去完成");
            }
        }
        return null;
    }

    /** 兜底：逐屏扫描「做任务得机会」，完成允许的「去杂货铺逛一逛」浏览来攒抽奖机会。 */
    private void earnChances() {
        dismissRewardPopups();
        topOfPage(5);
        for (int round = 0; round < 4; round++) {
            checkStop();
            Hit hit = null;
            for (int s = 0; s < 4 && hit == null; s++) {
                hit = browseChanceRow(ocr());
                if (hit == null) scrollToTasks(1);
            }
            if (hit == null || !"去完成".equals(hit.t)) return;
            status("【庄园抽抽乐】做「去杂货铺逛一逛」赚抽奖机会…");
            tapV(hit.x, hit.y);
            sleep(4.0);
            for (int s = 0; s < 9; s++) {
                swipeStd(2300, 800, 500, 2.5);
                Item giveUp = findText(ocr(), "放弃奖励");
                if (giveUp != null) { tapV(giveUp.cx(), giveUp.cy()); sleep(1.5); }
            }
            back();
            sleep(3.5);
            if (!isAlipay() && !ensureAlipay()) return;
            topOfPage(5);
            Hit claim = null;
            for (int s = 0; s < 4; s++) {
                Hit h = browseChanceRow(ocr());
                if (h != null && "领取".equals(h.t)) { claim = h; break; }
                scrollToTasks(1);
            }
            if (claim != null) { tapV(claim.x, claim.y); sleep(2.5); }
            else status("【庄园抽抽乐】浏览后未找到机会领取按钮");
        }
    }

    private void doRedpacket() {
        List<Item> bl = ocr();
        if (findText(bl, "外卖红包", "领红包") == null) return;
        Hit hit = rowButton(bl, new String[]{"外卖红包", "领红包"}, new String[]{"去完成", "领取"}, 90, 960);
        if (hit == null) return;
        if ("领取".equals(hit.t)) { tapV(hit.x, hit.y); sleep(2.5); return; }
        status("【庄园抽抽乐】领取大额外卖红包（不点去使用/下单）…");
        tapV(hit.x, hit.y);
        sleep(5.0);
        Item one = findText(ocr(), "一键领取", "立即领取");
        if (one != null) { tapV(one.cx(), one.cy()); sleep(3.0); }
        back();
        sleep(3.0);
        if (!isAlipay() && !ensureAlipay()) return;
        Hit hit2 = rowButton(ocr(), new String[]{"外卖红包", "领红包"}, new String[]{"领取"}, 90, 960);
        if (hit2 == null) {
            scrollToTasks(1);
            hit2 = rowButton(ocr(), new String[]{"外卖红包", "领红包"}, new String[]{"领取"}, 90, 960);
        }
        if (hit2 != null) { tapV(hit2.x, hit2.y); sleep(2.5); }
    }

    private void doDraw() {
        dismissRewardPopups();
        topOfPage(5);
        int noChange = 0;
        for (int i = 0; i < 12; i++) {
            checkStop();
            List<Item> bl = ocr();
            Item cont = findText(bl, "继续抽");
            if (cont != null) { tapV(cont.cx(), cont.cy()); sleep(3.5); continue; }
            Item win = findText(bl, "开心收下");
            if (win != null) { tapV(win.cx(), win.cy()); sleep(2.0); continue; }
            Item got = findText(bl, "我知道了");
            if (got != null) { tapV(got.cx(), got.cy()); sleep(2.0); continue; }
            int c = chancesOf(bl);
            if (c == 0) { status("【庄园抽抽乐】剩余 0 次抽奖机会，跳过抽奖"); return; }
            Item b = findText(bl, 0, 1280, 1300, 1900, "立即抽奖");
            if (b == null) b = findText(bl, 0, 1280, 0, 500, "立即抽奖");
            if (b == null) { status("【庄园抽抽乐】未找到「立即抽奖」按钮"); return; }
            status("【庄园抽抽乐】点击立即抽奖（剩余约 " + (c < 0 ? "未知" : String.valueOf(c)) + " 次）…");
            String before = sigOf(bl);
            tapV(b.cx(), b.cy());
            sleep(3.5);
            List<Item> after = ocr();
            if (chancesOf(after) == 0) {
                status("【庄园抽抽乐】抽奖机会已用完");
                return;
            }
            if (before.equals(sigOf(after))) {
                noChange++;
                if (noChange >= 2) {
                    status("【庄园抽抽乐】抽奖按钮连续无响应，停止抽奖");
                    return;
                }
            } else noChange = 0;
        }
    }

    @Override
    protected int runCode() {
        if (!isAlipay() && !ensureAlipay()) {
            status("【庄园抽抽乐】无法拉起支付宝，结束本模块");
            return 2;
        }
        if (isAlipay() && onChouchoule()) {
            status("【庄园抽抽乐】已在装扮抽抽乐页，跳过导航");
        } else {
            status("【庄园抽抽乐】进入支付宝蚂蚁庄园…");
            boolean ok = false;
            for (int i = 0; i < 2; i++) if (enterManor()) { ok = true; break; }
            if (!ok) { status("【庄园抽抽乐】未能进入蚂蚁庄园"); return 2; }

            status("【庄园抽抽乐】进入装扮抽抽乐…");
            ok = false;
            for (int i = 0; i < 2; i++) {
                if (enterChouchoule()) { ok = true; break; }
                enterManor();
            }
            if (!ok) { status("【庄园抽抽乐】未能进入装扮抽抽乐"); return 3; }
        }

        List<Tab> tabs = detectTabs();
        status("【庄园抽抽乐】识别到 " + tabs.size() + " 个页签");
        if (tabs.isEmpty()) tabs.add(new Tab(0, 0, "默认"));
        for (int idx = 0; idx < tabs.size(); idx++) {
            checkStop();
            if (!isAlipay() && !ensureAlipay()) {
                status("【庄园抽抽乐】支付宝不在前台且拉不回，安全结束");
                return 1;
            }
            Tab t = tabs.get(idx);
            status("【庄园抽抽乐】处理页签 " + (idx + 1) + "/" + tabs.size() + "：" + t.name);
            dismissRewardPopups();
            topOfPage(5);
            if (t.x != 0) {
                List<Tab> cur = detectTabs();
                Tab match = null;
                for (Tab c : cur) if (c.name.equals(t.name)) { match = c; break; }
                if (match != null) { tapV(match.x, match.y); sleep(3.0); }
                else { tapV(t.x, t.y); sleep(3.0); }
            }
            scrollToTasks(1);
            doSign();
            doBrowse(3);
            doRedpacket();
            earnChances();
            doDraw();
            Item win = findText(ocr(), "开心收下");
            if (win != null) { tapV(win.cx(), win.cy()); sleep(2.0); }
        }
        status("【庄园抽抽乐】装扮抽抽乐任务已结束");
        return 0;
    }
}
