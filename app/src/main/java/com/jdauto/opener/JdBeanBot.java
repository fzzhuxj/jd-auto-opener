package com.jdauto.opener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 移植 jd_bean_bot.py：京东「我的→京豆→全部任务」去浏览/去完成/去刮卡/领取 + 刮开刮卡。 */
public class JdBeanBot extends BaseTaskBot {
    public static final String JD_PKG = "com.jingdong.app.mall";
    private static final Pattern P_LEAD_BEAN = Pattern.compile("领\\d+京豆");

    private final int maxRounds;
    private final List<String> skipKeywords = new ArrayList<>();
    private final Map<String, Integer> stats = new LinkedHashMap<>();
    private final String[] POPUP_KWS = {"如已使用请忽略", "我知道了", "开心收下", "领取成功", "知道了"};

    private static class SecurityCheckException extends RuntimeException {}

    private static class Pending {
        int prio;
        String act, name;
        double x, y;
        Pending(int p, String a, String n, double x, double y) { prio = p; act = a; name = n; this.x = x; this.y = y; }
    }

    public JdBeanBot(JdAccessibilityService svc, int maxRounds) {
        super(svc, Prefs.KEY_JD_STATUS);
        this.maxRounds = maxRounds;
        Collections.addAll(skipKeywords, "添加桌面小组件", "添加小组件", "桌面小组件",
                "挪车竞技场", "消消大玩家", "玩一玩", "通过1关", "通过一关", "百度", "百度地图",
                "金条", "提额", "可分超长期", "我的黄金", "领现金", "邀好友", "邀请好友",
                "今日必领权益", "PLUS", "领权益", "访问互动游戏", "一步两步", "盲盒", "小游戏",
                "游戏", "掼蛋", "斗地主", "挪车", "消消", "下单", "借款", "贷款", "基金",
                "理财", "开卡", "开通", "签到", "连签", "双签",
                // 白条只排除开通/提额/借款类操作；「逛白条频道页」是纯浏览任务，允许做
                "开白条", "白条提额", "白条借款", "白条取现", "白条开通", "白条申请",
                // 与秒杀段同一张面板：用户确认排除的加购/领券类任务（需真实加购5件商品）
                "领券享全场优惠", "浏览优选好物专场", "逛页面浏览商品", "浏览活动页商品",
                "加购5款商品", "加购5个商品", "选择5个商品", "选擇5个商品", "挑选商品",
                "5个商品", "5款商品", "浏览15秒", "加购", "选择5", "选擇5", "浏览会场并加购",
                // 用户确认排除：下载京东健康 app 类任务
                "京东健康", "下载京东", "逛好物京豆抵钱花");
        stats.put("browse", 0); stats.put("complete", 0); stats.put("scratch_card", 0);
        stats.put("scratched", 0); stats.put("skipped", 0);
    }

    private String statSummary() {
        return "浏览" + stats.get("browse") + " 去完成" + stats.get("complete")
                + " 刮卡任务" + stats.get("scratch_card") + " 已刮开" + stats.get("scratched");
    }

    private void bump(String k) { stats.put(k, stats.get(k) + 1); }

    private boolean isSecurityCheck(List<Item> nodes) {
        String s = joinText(nodes, " | ");
        String fg = pkg();
        return s.contains("京东验证") || s.contains("快速验证") || s.contains("请按照图中轨迹")
                || s.contains("请点击下方按钮完成安全验证")
                || fg.contains("JDRiskHandle") || fg.contains("RiskVerify");
    }

    private void checkSecurity() {
        if (isSecurityCheck(sense())) throw new SecurityCheckException();
    }

    private boolean isBeanPage() {
        if (!pkg().contains(JD_PKG)) return false;
        String all = joinAll(sense());
        // 京豆余额卡「4250京豆 / 可抵42.50元」是最稳的特征：「查看明细」「做任务解锁刮卡」OCR 常漏读
        return all.contains("可抵") && all.contains("京豆")
                || (all.contains("查看明细") && (all.contains("刮卡") || all.contains("京豆")))
                || all.contains("做任务解锁刮卡");
    }

    private boolean isGamePage() {
        List<Item> nodes = sense();
        String all = joinAll(nodes);
        if (all.contains("开始游戏") || all.contains("每日道具") || all.contains("速度升级")) return true;
        for (Item it : nodes) {
            if ((it.label.contains("关闭") || it.desc.contains("关闭")) && it.x1 > VW * 0.85 && it.y1 < 400) return true;
        }
        return false;
    }

    private Pos findItem(List<Item> nodes, String kw, boolean exact) {
        for (Item it : nodes) {
            if (!it.valid()) continue;
            boolean hit = exact ? it.label.trim().equals(kw) : it.hit(kw);
            if (hit) return new Pos(it.cx(), it.cy());
        }
        return null;
    }

    private void closePopups() {
        for (int i = 0; i < 4; i++) {
            checkStop();
            if (!pkg().contains(JD_PKG)) return;
            List<Item> nodes = sense();
            // 「路径：点击[我的]-互动游戏」是小游戏引导弹窗，没有关闭按钮，用返回键退出
            String all = joinAll(nodes);
            if (all.contains("路径：点击") || all.contains("路径:点击")
                    || all.contains("点击[我的]") || all.contains("点击 [我的]")) {
                back();
                sleep(1.0);
                continue;
            }
            if (dismissMyGuidePopup(nodes)) continue;
            boolean acted = false;
            for (String kw : POPUP_KWS) {
                Pos pos = findItem(nodes, kw, false);
                if (pos != null) {
                    tapV(pos.x, pos.y);
                    sleep(0.8);
                    acted = true;
                    break;
                }
            }
            if (!acted) break;
        }
    }

    /** 京豆页「从【我的】-【京豆】进入」引导弹窗：点「前往【我的】页面」完成引导，再从「我的」重进就不再弹。 */
    private boolean dismissMyGuidePopup(List<Item> nodes) {
        String all = joinAll(nodes);
        boolean hit = all.contains("前往【我的】") || all.contains("前往[我的]")
                || all.contains("从【我的】") || all.contains("从[我的]")
                || all.contains("每天最高得88京豆");
        if (!hit) return false;
        for (Item it : nodes) {
            if (!it.valid()) continue;
            String t = it.label.replace(" ", "");
            String d = (it.desc == null ? "" : it.desc).replace(" ", "");
            if ((d.equalsIgnoreCase("close") || d.contains("关闭") || t.equals("×") || t.equals("X"))
                    && it.cx() > 900 && it.cy() < 1000) {
                tapV(it.cx(), it.cy());
                sleep(1.2);
                return true;
            }
        }
        Pos go = findItem(nodes, "前往【我的】页面", false);
        if (go == null) go = findItem(nodes, "前往[我的]页面", false);
        if (go == null) go = findItem(nodes, "前往【我的】", false);
        if (go != null) {
            status("【京豆】点「前往我的页面」完成引导…");
            tapV(go.x, go.y);
            sleep(2.0);
            return true;
        }
        status("【京豆】关闭「前往我的页面」引导弹窗…");
        back();
        sleep(1.2);
        return true;
    }

    private boolean ensureJd() {
        if (!pkg().contains(JD_PKG)) {
            status("正在拉起京东…");
        }
        return ensurePkgForeground(JD_PKG, 3, 5.0);
    }

    private boolean navigateToBean() {
        if (!pkg().contains(JD_PKG)) {
            if (!ensureJd()) return false;
            sleep(2.0);
        }
        dismissCouponRetention();
        List<Item> nodes = sense();
        Pos me = null;
        for (Item it : nodes) {
            if (it.label.trim().equals("我的") && it.y1 > VH * 0.85 && it.valid()) {
                me = new Pos(it.cx(), it.cy());
                break;
            }
        }
        if (me == null) {
            for (Item it : nodes) {
                if ((it.label.contains("我的") || it.label.contains("个人中心")) && it.y1 > VH * 0.85 && it.valid()) {
                    me = new Pos(it.cx(), it.cy());
                    break;
                }
            }
        }
        if (me != null) {
            tapV(me.x, me.y);
            sleep(2.0);
        }
        nodes = sense();
        List<Pos> cands = new ArrayList<>();
        for (Item it : nodes) {
            // 加屏内坐标限制：OCR 偶发把「京豆」读出几万的屏外 x，白等 2 秒还会刷屏
            if (it.label.contains("京豆") && it.y1 > VH * 0.1 && it.y1 < VH * 0.45 && it.valid()
                    && it.cx() > 0 && it.cx() < VW && it.cy() > 0 && it.cy() < VH) {
                cands.add(new Pos(it.cx(), it.cy()));
            }
        }
        for (Pos p : cands) {
            tapV(p.x, p.y);
            sleep(2.0);
            if (isBeanPage()) return true;
        }
        return isBeanPage();
    }

    /** 京东在前台时 killBackgroundProcesses 杀不掉旧任务栈；用 CLEAR_TASK 清栈回到干净首页。 */
    private void cleanJdTaskHome() {
        home();
        sleep(1.0);
        launchPkgClean(JD_PKG);
        sleep(5.5);
        dismissCouponRetention();
    }

    private boolean backToBean(int maxSteps) {
        checkSecurity();
        if (isBeanPage()) { closePopups(); if (isBeanPage()) return true; }
        for (int step = 0; step < maxSteps; step++) {
            checkStop();
            if (!pkg().contains(JD_PKG) && !ensureJd()) continue;
            checkSecurity();
            if (dismissCouponRetention()) {
                if (isBeanPage()) { closePopups(); if (isBeanPage()) return true; continue; }
                continue;
            }
            if (isGamePage()) {
                Pos pos = null;
                for (Item it : uiNodes()) {
                    if ((it.label.contains("关闭") || it.desc.contains("关闭")) && it.x1 > VW * 0.85 && it.y1 < 400) {
                        pos = new Pos(it.cx(), it.cy());
                        break;
                    }
                }
                if (pos != null) tapV(pos.x, pos.y);
                else tapV(VW * 0.926, VH * 0.084);
                sleep(2.0);
                continue;
            }
            if (isBeanPage()) { closePopups(); if (isBeanPage()) return true; continue; }
            List<Item> nodes = sense();
            boolean hasMineBottom = false;
            for (Item it : nodes) {
                if (it.label.contains("我的") && it.y1 > VH * 0.85) { hasMineBottom = true; break; }
            }
            if (hasMineBottom) {
                if (navigateToBean()) { closePopups(); if (isBeanPage()) return true; }
            }
            back();
            sleep(1.0);
        }
        status("多次未回到京豆页，清任务栈回干净首页重进（不杀进程）…");
        for (int retry = 0; retry < 2; retry++) {
            cleanJdTaskHome();
            closePopups();
            if (isBeanPage()) return true;
            for (int k = 0; k < 3; k++) {
                if (navigateToBean()) { closePopups(); if (isBeanPage()) return true; }
                dismissCouponRetention();
                back();
                sleep(1.0);
            }
        }
        return isBeanPage();
    }

    private String rowLabel(List<Item> nodes, Item b) {
        double cy = b.cy();
        StringBuilder sb = new StringBuilder();
        for (Item nb : nodes) {
            if (nb.label.isEmpty() || !nb.valid()) continue;
            if (nb.label.contains("javascript") || nb.label.contains("void(0)")) continue;
            if (nb.x2 > Math.min(b.x1 - 10, 980)) continue;
            if (Math.abs(nb.cy() - cy) <= 75) {
                if (sb.length() > 0) sb.append(" ");
                sb.append(nb.label);
            }
        }
        return sb.toString();
    }

    private List<Pending> getPending(List<Item> nodes) {
        LinkedHashMap<String, Integer> prio = new LinkedHashMap<>();
        prio.put("去刮卡", 0); prio.put("去浏览", 0); prio.put("逛一逛", 0);
        // 「点2个商品」是主页右下角悬浮球（领3京豆 点2个商品），不是面板任务行，点它只会原地循环
        // 「去完成」几乎都是小游戏/订阅/桌面小组件，安全边界内一律不做
        prio.put("立即领取", 3); prio.put("去领取", 3); prio.put("领取", 3);

        List<Pending> result = new ArrayList<>();
        for (Item it : nodes) {
            if (!it.valid()) continue;
            String t = it.label;
            if (t.length() > 12) continue;
            double cx = it.cx(), cy = it.cy();
            // 只认面板列表区（第一行约 y=1535），主页元素/顶部浮层不算
            if (cx < VW * 0.72 || cx > VW || cy < 1400 || cy > VH) continue;
            // 悬浮球「领3京豆 点2个商品」本身不能当任务动作
            if (t.contains("个商品") || (t.contains("点") && t.contains("商品"))) continue;
            String act = null;
            for (Map.Entry<String, Integer> e : prio.entrySet()) {
                if (t.contains(e.getKey())) { act = e.getKey(); break; }
            }
            String name = rowLabel(nodes, it);
            // 「从我的-京豆访问」是纯访问任务，安全可做；其余「去完成」仍一律不碰
            if (act == null && t.contains("去完成") && name.contains("从我的-京豆访问")) act = "去完成";
            if (act == null && P_LEAD_BEAN.matcher(t).find()) act = "领取";
            if (act == null) continue;
            // 主页「点击领取」浮标没有同行任务标题，不能当成任务行；真实领取任务一定有左侧描述
            if (name.isEmpty() && ("领取".equals(act) || "立即领取".equals(act)
                    || "去领取".equals(act))) continue;
            // 「签到日历」是页面顶部入口不是任务按钮；「秒杀×天天刮京豆/天天领豆」是页面标题，不是任务名
            if (t.contains("日历")) continue;
            if (name.contains("天天刮京豆") || name.contains("天天领豆")
                    || name.contains("秒杀×") || name.contains("秒杀x")) continue;
            // 悬浮球盖住面板按钮时，OCR 会把旁边主页分类栏（京豆抵现金 临期低价 生鲜 粮油）拼进任务名
            if (name.contains("临期低价") || name.contains("粮油") || name.contains("生鲜")
                    || name.contains("日用")) continue;
            boolean skip = false;
            for (String kw : skipKeywords) {
                if (name.contains(kw) || t.contains(kw)) { skip = true; break; }
            }
            if (skip) continue;
            result.add(new Pending(prio.getOrDefault(act, 3), act, name.isEmpty() ? t : name, cx, cy));
        }
        Collections.sort(result, (a, b) -> Integer.compare(a.prio, b.prio));
        return result;
    }

    private List<Pending> collectPending() {
        Map<String, Pending> seen = new LinkedHashMap<>();
        int empty = 0;
        for (int i = 0; i < 6; i++) {
            int before = seen.size();
            List<Item> frame = ocr();
            if (frame.isEmpty()) frame = sense();
            for (Pending p : getPending(frame)) {
                String key = p.act + "|" + ((int) (p.y / 60));
                if (!seen.containsKey(key)) seen.put(key, p);
            }
            empty = seen.size() == before ? empty + 1 : 0;
            if (empty >= 2 || seen.size() >= 8) break;
            swipeV(VW * 0.5, VH * 0.87, VW * 0.5, VH * 0.50, 450);
            sleep(0.7);
        }
        List<Pending> out = new ArrayList<>(seen.values());
        Collections.sort(out, (a, b) -> a.prio != b.prio ? Integer.compare(a.prio, b.prio) : Double.compare(a.y, b.y));
        return out;
    }

    private long lastPanelTapMs = 0;
    private double lastPanelTapX = -1, lastPanelTapY = -1;

    /** 同一入口 1.5 秒内不重复点，避免面板在开/关之间来回震荡。 */
    private boolean tapPanelEntry(Pos p) {
        long now = System.currentTimeMillis();
        if (now - lastPanelTapMs < 1500 && Math.abs(p.x - lastPanelTapX) < 60
                && Math.abs(p.y - lastPanelTapY) < 60) {
            sleep(1.0);
            return false;
        }
        lastPanelTapMs = now;
        lastPanelTapX = p.x;
        lastPanelTapY = p.y;
        status("【京豆】打开「做任务解锁京豆刮卡」任务面板…");
        tapV(p.x, p.y);
        sleep(2.4);
        return true;
    }

    /** 面板内右侧动作按钮原始行数（不过滤排除词）：面板里全是排除项时也要能判定「面板已打开」。 */
    private int rawActionRows(List<Item> screen) {
        int n = 0;
        for (Item it : screen) {
            if (!it.valid()) continue;
            String t = it.label;
            if (t.length() > 12) continue;
            double cx = it.cx(), cy = it.cy();
            // 只数面板列表区（y>=1450）的右侧按钮，主页「待刮卡+1」(y≈735) 不算
            if (cx < VW * 0.72 || cx > VW || cy < 1450 || cy > VH) continue;
            if (t.contains("去浏览") || t.contains("去刮卡") || t.contains("去完成")
                    || t.contains("已刮卡") || t.contains("立即领取") || t.contains("去领取")
                    || t.contains("待刮卡") || P_LEAD_BEAN.matcher(t).find()) n++;
        }
        return n;
    }

    /** 面板横幅「做任务解锁京豆刮卡」+ 至少 1 行动作，或面板区 ≥2 行动作才算真面板；主页「全部任务/浏览6s」不算。 */
    private boolean panelShown(List<Item> screen) {
        if (screen == null || screen.isEmpty()) return false;
        int raw = rawActionRows(screen);
        return (joinAll(screen).contains("做任务解锁京豆刮卡") && raw >= 1) || raw >= 2;
    }

    /** 真正点开「做任务解锁京豆刮卡」弹窗；绝不能把主页红按钮上的文字当成弹窗已打开。 */
    private boolean openPanel() {
        int navTries = 0;
        for (int i = 0; i < 6; i++) {
            checkStop();
            if (!pkg().contains(JD_PKG)) {
                if (!ensureJd()) break;
                sleep(2.0);
            }
            closePopups();
            // 关引导弹窗时可能退回「我的」页，需要重新进京豆页再找入口
            if (!isBeanPage()) {
                for (int w = 0; w < 3 && !isBeanPage(); w++) sleep(1.2); // OCR 偶发空帧/页面加载中
                if (!isBeanPage()) {
                    String sc = joinAll(ocr());
                    android.util.Log.i("JdAutoBot", "[京豆] openPanel 不在京豆页 pkg=" + pkg()
                            + " screen=" + sc.substring(0, Math.min(180, sc.length())));
                    status("【京豆】不在京豆页，重新进入…");
                    if (navTries++ < 2 && navigateToBean()) continue;
                }
            }
            List<Item> screen = ocr(); // 只认屏幕像素，避免背景隐藏节点误判
            // 已经打开任务弹窗（右侧出现「去浏览 / 去刮卡」按钮）
            if (panelShown(screen)) return true;
            // 主页「立即刮卡」由每轮开头的 scratchAll() 处理，不能当成面板已打开
            // 入口也只用屏幕 OCR：面板打开后隐藏节点里仍有主页「全部任务」，会误点把面板关掉
            boolean beanPage = isBeanPage();
            Pos pos = findItem(screen, "全部任务", false);
            if (pos == null) pos = findItem(sense(), "全部任务", false);
            if (pos == null) pos = findItem(screen, "做任务解锁刮卡", false);
            if (pos == null) pos = findItem(screen, "做任务解锁京豆刮卡", false);
            // ML Kit 偶发漏读「全部任务」小字：确认在京豆页时用实测坐标兜底
            if (pos == null && beanPage) pos = new Pos(1118, 976);
            if (pos != null) {
                tapPanelEntry(pos);
                List<Item> after = ocr();
                if (panelShown(after)) return true;
                StringBuilder right = new StringBuilder();
                for (Item a : after) {
                    if (a.cx() > VW * 0.7 && a.cy() > 1200) {
                        right.append(a.label).append('@').append((int) a.cx()).append(',').append((int) a.cy()).append(' ');
                    }
                }
                android.util.Log.i("JdAutoBot", "[京豆] 点入口后未见面板行 at (" + (int) pos.x + "," + (int) pos.y
                        + ") raw=" + rawActionRows(after) + " right=" + right);
            } else {
                closePopups();
                // 页面可能滚进「京豆抵现金」商品流把「全部任务」顶出屏幕，下拉回顶再找入口
                swipeV(VW * 0.5, VH * 0.25, VW * 0.5, VH * 0.80, 400);
                sleep(1.0);
            }
        }
        return panelShown(ocr());
    }

    private void doPointGoods() {
        sleep(3);
        List<Item> nodes = sense();
        for (String kw : new String[]{"美妆", "服饰"}) {
            Pos pos = findItem(nodes, kw, false);
            if (pos != null && pos.y < VH * 0.25) { tapV(pos.x, pos.y); sleep(2.0); break; }
        }
        for (int i = 0; i < 2; i++) {
            tapV(VW * (0.23 + i * 0.52), VH * 0.29);
            sleep(4.0);
            back();
            sleep(1.5);
        }
    }

    private void doVisitGame() {
        sleep(2.5);
        List<Item> nodes = sense();
        String s = joinText(nodes, " ");
        if (s.contains("路径") && s.contains("互动游戏")) {
            Pos pos = null;
            for (Item it : nodes) {
                if (it.label.trim().equals("去完成") && it.cy() > VH * 0.55 && it.valid()) {
                    pos = new Pos(it.cx(), it.cy());
                    break;
                }
            }
            if (pos != null) tapV(pos.x, pos.y); else tapV(VW * 0.5, VH * 0.642);
            sleep(3.0);
            nodes = sense();
            pos = null;
            for (Item it : nodes) {
                if (it.label.trim().equals("互动游戏") && it.valid()) {
                    double cx = it.cx(), cy = it.cy();
                    if (cx > VW * 0.6 && cy > VH * 0.40 && cy < VH * 0.58) { pos = new Pos(cx, cy); break; }
                }
            }
            if (pos != null) tapV(pos.x, pos.y); else tapV(VW * 0.78, VH * 0.467);
            sleep(10.0);
        } else {
            sleep(7.0);
        }
    }

    /** 新版「天天刮京豆」点「立即刮卡」即出「获得京豆」结果卡，不需旧版固定滑动手势。 */
    private int scratchAll() {
        int count = 0, noChange = 0;
        for (int i = 0; i < 15; i++) {
            checkStop();
            Pos pos = findItem(ocr(), "立即刮卡", false);
            if (pos == null) pos = findItem(sense(), "立即刮卡", false);
            if (pos == null) break;
            tapV(pos.x, pos.y);
            sleep(2.5);
            backToBean(6);
            Pos after = findItem(ocr(), "立即刮卡", false);
            if (after != null) {
                // 结果弹窗或跳转页未结束，再按一次返回重新核对
                back();
                sleep(1.2);
                if (findItem(ocr(), "立即刮卡", false) != null) {
                    noChange++;
                    if (noChange >= 2) break;
                } else noChange = 0;
            } else noChange = 0;
            count++;
            stats.put("scratched", stats.get("scratched") + 1);
        }
        return count;
    }

    @Override
    protected int runCode() {
        statusKey = Prefs.KEY_JD_STATUS;
        try {
            if (!ensureJd()) { status("【京豆任务】无法启动京东"); return 1; }
            if (!backToBean(9)) { status("【京豆任务】无法进入京豆页"); return 1; }
            status("【京豆任务】已进入京豆页，开始循环（跳过小游戏/桌面小组件）");

            Map<String, Integer> attempts = new HashMap<>();
            for (int rnd = 0; rnd < maxRounds; rnd++) {
                checkStop();
                checkSecurity();

                int n = scratchAll();
                if (n > 0) status("【京豆】" + rnd + " 轮：刮开 " + n + " 张刮卡");

                if (!backToBean(9)) { status("【京豆】无法回到京豆页，结束本轮模块"); break; }
                if (!openPanel()) {
                    status("【京豆】首次未打开任务面板，返回重试…");
                    if (!backToBean(9) || !openPanel()) {
                        status("【京豆】无法打开全部任务面板，结束本模块");
                        break;
                    }
                }

                List<Pending> pending = collectPending();
                if (pending.isEmpty()) {
                    if (backToBean(9) && scratchAll() > 0) continue;
                    status("【京豆】无待办按钮，全部完成（" + statSummary() + "）");
                    break;
                }

                Pending p = pending.get(0);
                // 用任务名做重复判定：面板每次滚到同一任务时 y 会变，按 y 做 key 永远累计不到 repeat
                String key = p.act + "@" + p.name.substring(0, Math.min(14, p.name.length())).trim();
                // 全局计数：两个任务交替出现时相邻比较会一直重置，同一任务第 3 次出现仍没做完就拉黑
                int repeat = attempts.merge(key, 1, Integer::sum) - 1;
                if (repeat >= 2) {
                    String kw = p.name.substring(0, Math.min(24, p.name.length())).trim();
                    if (!kw.isEmpty() && !skipKeywords.contains(kw)) skipKeywords.add(kw);
                    bump("skipped");
                    status("【京豆】跳过连续无进展任务：" + p.name.substring(0, Math.min(20, p.name.length())));
                    continue;
                }
                status("【京豆】第 " + (rnd + 1) + " 轮 [" + p.act + "] "
                        + p.name.substring(0, Math.min(20, p.name.length())) + "，剩余候选 " + pending.size());
                tapV(p.x, p.y);

                if ("去刮卡".equals(p.act)) {
                    bump("scratch_card");
                    sleep(1.5);
                    backToBean(9);
                    scratchAll();
                } else if ("去浏览".equals(p.act) || "点2个商品".equals(p.act) || "逛一逛".equals(p.act)) {
                    bump("browse");
                    if ("点2个商品".equals(p.act)) doPointGoods();
                    else sleep(9); // 任务要求「浏览6s」，留足加载与计时余量
                    backToBean(9);
                } else if ("立即领取".equals(p.act) || "去领取".equals(p.act) || "领取".equals(p.act)) {
                    bump("complete");
                    sleep(2.5);
                    backToBean(9);
                } else if ("去完成".equals(p.act) && p.name.contains("访问互动游戏")) {
                    bump("complete");
                    doVisitGame();
                    backToBean(9);
                    scratchAll();
                } else {
                    bump("complete");
                    sleep(8);
                    backToBean(9);
                }
            }
            status("【京豆任务】模块结束（" + statSummary() + "）");
            return 0;
        } catch (SecurityCheckException se) {
            status("【京豆任务】遇到京东安全验证（需手动完成轨迹/滑块验证后重跑），已按规则跳过秒杀和种豆");
            return 2;
        }
    }
}
