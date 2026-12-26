package com.jdauto.opener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 移植 jd_miaosha_bean.py：秒杀页「赚更多京豆」任务卡，严格限制在安全浏览范围内。 */
public class JdMiaoshaBot extends BaseTaskBot {
    private static final String JD_PKG = "com.jingdong.app.mall";
    private static final String[] SKIP_KW = {
            "桌面小组件", "加购", "购买", "下单", "视频赚现金", "领券",
            "借款", "贷款", "基金", "白条", "金条", "理财", "开卡", "开通"
    };
    private static final String[] ALLOW_BROWSE_KW = {
            "双签领豆", "浏览页面", "浏览优选", "逛", "看看", "精选"
    };

    private final int maxRounds;
    private int statBrowse = 0, statSkip = 0, statScratch = 0;

    private static class Row {
        String name, act;
        double x, y;
        Row(String n, String a, double x, double y) { name = n; act = a; this.x = x; this.y = y; }
    }

    public JdMiaoshaBot(JdAccessibilityService svc, int maxRounds) {
        super(svc, Prefs.KEY_JD_STATUS);
        this.maxRounds = maxRounds;
    }

    private boolean isSecurityCheck() {
        String s = joinAll(ocr());
        return containsAny(s, "京东验证", "快速验证", "请按照图中轨迹", "请点击下方按钮完成安全验证")
                || pkg().contains("JDRiskHandle") || pkg().contains("RiskVerify");
    }

    private Pos findText(List<Item> bs, String text, boolean exact) {
        for (Item b : bs) {
            String t = b.label.trim();
            if (exact ? t.equals(text) : t.contains(text)) return new Pos(b.cx(), b.cy());
        }
        return null;
    }

    private boolean has(List<Item> bs, String text) {
        for (Item b : bs) if (b.label.contains(text)) return true;
        return false;
    }

    private boolean isJd() { return JD_PKG.equals(pkg()); }

    private Pos findInRect(List<Item> bs, int xMin, int xMax, int yMin, int yMax, String kw) {
        for (Item b : bs) {
            if (!b.valid()) continue;
            double cx = b.cx(), cy = b.cy();
            if (cx >= xMin && cx <= xMax && cy >= yMin && cy <= yMax && b.label.contains(kw)) {
                return new Pos(cx, cy);
            }
        }
        return null;
    }

    private boolean onJdHome() {
        if (!isJd()) return false;
        // 只认顶部频道栏的「秒送」（y<320）；「我的」页里也有「22张秒送」角标，不能误判成首页
        return findInRect(ocr(), 300, 650, 150, 320, "秒送") != null
                || findInRect(uiNodes(), 300, 650, 150, 320, "秒送") != null;
    }

    private boolean openHome() {
        if (!isJd()) ensurePkgForeground(JD_PKG, 2, 5.0);
        for (int i = 0; i < 8; i++) {
            checkStop();
            if (dismissCouponRetention()) continue;
            if (onJdHome()) return true;
            if (!isJd()) {
                ensurePkgForeground(JD_PKG, 1, 4.5);
            } else {
                back();
                sleep(1.0);
            }
        }
        if (onJdHome()) return true;
        // 清任务栈回干净首页（杀后台对前台京东无效，旧红包活动栈会被原样拉回）
        home();
        sleep(1.0);
        launchPkgClean(JD_PKG);
        sleep(5.5);
        for (int i = 0; i < 6; i++) {
            checkStop();
            if (dismissCouponRetention()) continue;
            if (onJdHome()) return true;
            if (!isJd()) ensurePkgForeground(JD_PKG, 1, 4.5);
            else { back(); sleep(1.0); }
        }
        return onJdHome();
    }

    private boolean enterMiaosha() {
        for (int i = 0; i < 3; i++) {
            checkStop();
            if (!isJd() && !ensurePkgForeground(JD_PKG, 2, 5.0)) continue;
            dismissCouponRetention();
            Pos pos = null;
            for (Item it : uiNodes()) {
                // 只取展开态正常位置的「秒杀」图标文字，避开搜索框高度的假坐标
                if (it.valid() && it.label.contains("秒杀") && !it.label.contains("秒送")
                        && it.cy() >= 580 && it.cy() <= 820) {
                    pos = new Pos(it.cx(), it.cy()); break;
                }
            }
            if (pos == null) {
                StringBuilder dbg = new StringBuilder();
                for (Item it : uiNodes()) {
                    if (it.label.contains("秒杀") || it.label.contains("秒送") || it.label.contains("特价")) {
                        if (dbg.length() > 0) dbg.append(" | ");
                        dbg.append(it.label).append("@").append((int) it.cx()).append(",").append((int) it.cy());
                    }
                }
                if (i == 0) android.util.Log.i("JdAutoBot", "【秒杀京豆】首页入口候选: " + dbg);
                for (Item it : ocr()) {
                    if (it.label.contains("秒杀") && !it.label.contains("秒送")
                            && it.cy() >= 580 && it.cy() <= 820) {
                        pos = new Pos(it.cx(), it.cy()); break;
                    }
                }
            }
            if (pos != null) {
                tapV(pos.x, pos.y);
                sleep(5);
                if (has(ocr(), "京东秒杀") || findText(ocr(), "赚更多京豆", false) != null) return true;
            }
            // 首页下滑寻找「京东秒杀」楼层
            swipeVertical(2100, 900, 450, 1.0);
            Pos p2 = findText(ocr(), "京东秒杀", false);
            if (p2 == null) p2 = findText(uiNodes(), "京东秒杀", false);
            if (p2 != null) {
                tapV(p2.x, p2.y);
                sleep(5);
                if (has(ocr(), "京东秒杀")) return true;
            }
        }
        return false;
    }

    private boolean enterBeanCard() {
        for (int i = 0; i < 3; i++) {
            checkStop();
            if (!isJd() && !ensurePkgForeground(JD_PKG, 2, 5.0)) continue;
            dismissCouponRetention();
            List<Item> bs = ocr();
            Pos p = findText(bs, "赚更多京豆", false);
            if (p != null) { tapV(p.x, p.y); sleep(5); break; }
            back();
            sleep(1.5);
        }
        for (int i = 0; i < 5; i++) {
            checkStop();
            List<Item> bs = ocr();
            if (onTaskCard(bs) && !panelRows(bs).isEmpty()) return true;
            Pos p = findText(bs, "全部任务", true);
            if (p != null) {
                tapV(p.x, p.y);
                sleep(2.0);
                if (!panelRows(ocr()).isEmpty()) return true;
            }
            sleep(1.0);
        }
        return false;
    }

    private boolean onTaskCard(List<Item> bs) {
        return has(bs, "做任务解锁京豆刮卡") || has(bs, "做任务解锁刮卡") || has(bs, "刮卡次数");
    }

    /** 京东首页已无「秒杀」频道入口时的兜底：从底部「我的」→「京豆」进入同一张赚京豆任务卡。 */
    private boolean gotoBeanPage() {
        for (int i = 0; i < 8; i++) {
            checkStop();
            if (!isJd()) {
                if (!ensurePkgForeground(JD_PKG, 1, 4.5)) continue;
                sleep(1.0);
            }
            if (onTaskCard(ocr())) return true;
            Pos me = null;
            for (Item it : uiNodes()) {
                if (it.valid() && it.cy() > VH * 0.85
                        && ("我的".equals(it.label.trim()) || it.label.contains("个人中心"))) {
                    me = new Pos(it.cx(), it.cy());
                    break;
                }
            }
            if (me == null) {
                for (Item it : ocr()) {
                    if (it.valid() && it.cy() > VH * 0.85 && it.label.contains("我的")) {
                        me = new Pos(it.cx(), it.cy());
                        break;
                    }
                }
            }
            if (me != null) {
                tapV(me.x, me.y);
                sleep(2.0);
                List<Item> after = ocr();
                after.addAll(uiNodes());
                boolean tapped = false;
                for (Item it : after) {
                    if (it.valid() && it.label.contains("京豆")
                            && it.cy() > VH * 0.1 && it.cy() < VH * 0.45) {
                        tapV(it.cx(), it.cy());
                        sleep(2.0);
                        tapped = true;
                        if (onTaskCard(ocr())) return true;
                        break;
                    }
                }
                if (!tapped) {
                    status("【秒杀京豆】按我的页固定坐标进入京豆…");
                    tapV(334, 642);
                    sleep(2.5);
                    if (onTaskCard(ocr())) return true;
                }
            }
            back();
            sleep(1.0);
        }
        return false;
    }

    private boolean restoreCard() {
        for (int i = 0; i < 7; i++) {
            checkStop();
            if (!isJd()) {
                // 外部浏览跳转后不在京东时优先拉回京东，避免在第三方应用里连按返回乱走
                if (ensurePkgForeground(JD_PKG, 1, 4.5)) {
                    sleep(1.5);
                    if (onTaskCard(ocr())) return true;
                }
                continue;
            }
            if (dismissCouponRetention()) continue;
            if (onTaskCard(ocr())) return true;
            back();
            sleep(1.0);
        }
        if (isJd() && onTaskCard(ocr())) return true;
        if (!openHome()) return false;
        if (enterMiaosha() && enterBeanCard()) return true;
        return gotoBeanPage();
    }

    private List<Row> panelRows(List<Item> bs) {
        String[] acts = {"去浏览", "去完成", "去刮卡", "已刮卡", "领取"};
        List<Row> rows = new ArrayList<>();
        for (Item b : bs) {
            String t = b.label.trim();
            double cx = b.cx(), cy = b.cy();
            if (cx < VW * 0.78 || t.length() > 6) continue;
            String act = null;
            for (String a : acts) if (t.contains(a)) { act = a; break; }
            if (act == null) continue;
            StringBuilder names = new StringBuilder();
            for (Item x : bs) {
                if (x.x2 < b.x1 - 30 && Math.abs(x.cy() - cy) <= 45) {
                    if (names.length() > 0) names.append(" ");
                    names.append(x.label);
                }
            }
            rows.add(new Row(names.toString(), act, cx, cy));
        }
        Collections.sort(rows, (a, b) -> Double.compare(a.y, b.y));
        return rows;
    }

    private List<Row> todoFrom(List<Row> rows, Set<String> doneNames) {
        List<Row> todo = new ArrayList<>();
        for (Row r : rows) {
            if (("去浏览".equals(r.act) || "去完成".equals(r.act) || "去刮卡".equals(r.act))
                    && !doneNames.contains(r.name)) todo.add(r);
        }
        return todo;
    }

    private String statStr() {
        return "浏览 " + statBrowse + "，刮卡 " + statScratch + "，跳过 " + statSkip;
    }

    @Override
    protected int runCode() {
        if (isSecurityCheck()) { status("【秒杀京豆】遇到京东安全验证，请先手动完成验证"); return 2; }
        status("【秒杀京豆】进入秒杀 - 赚更多京豆任务卡…");
        if (!openHome()) { status("【秒杀京豆】无法回到京东首页，跳过本段"); return 1; }
        boolean cardReady = enterMiaosha() && enterBeanCard();
        if (!cardReady) {
            status("【秒杀京豆】秒杀入口不可用，改从京豆页进入任务卡（安全边界不变）…");
            cardReady = gotoBeanPage();
        }
        if (!cardReady) { status("【秒杀京豆】无法进入赚京豆任务卡，跳过本段"); return 1; }
        status("【秒杀京豆】已进入任务卡，开始处理");

        Set<String> doneNames = new HashSet<>();
        for (int rnd = 0; rnd < maxRounds; rnd++) {
            checkStop();
            if (!isJd() && !restoreCard()) { status("【秒杀京豆】不在京东且恢复任务卡失败，结束本段"); return 1; }
            if (isSecurityCheck()) { status("【秒杀京豆】遇到京东安全验证，停止本段"); return 2; }
            List<Row> todo = todoFrom(panelRows(ocr()), doneNames);
            if (todo.isEmpty()) {
                swipeV(VW * 0.5, VH * 0.85, VW * 0.5, VH * 0.48, 450);
                sleep(0.8);
                todo = todoFrom(panelRows(ocr()), doneNames);
                if (todo.isEmpty()) {
                    Pos p = findText(ocr(), "全部任务", true);
                    if (p != null) {
                        tapV(p.x, p.y);
                        sleep(2.0);
                        todo = todoFrom(panelRows(ocr()), doneNames);
                    }
                }
                if (todo.isEmpty()) {
                    status("【秒杀京豆】无待办任务，完成（" + statStr() + "）");
                    return 0;
                }
            }

            Row r = todo.get(0);
            String shortName = r.name.substring(0, Math.min(20, r.name.length()));
            if (containsAny(r.name, SKIP_KW)) {
                status("【秒杀京豆】安全边界跳过：" + shortName);
                doneNames.add(r.name);
                statSkip++;
                continue;
            }
            if ("去浏览".equals(r.act) && !containsAny(r.name, ALLOW_BROWSE_KW)) {
                status("【秒杀京豆】未在白名单跳过：" + shortName);
                doneNames.add(r.name);
                statSkip++;
                continue;
            }

            status("【秒杀京豆】第 " + (rnd + 1) + " 轮 [" + r.act + "] " + shortName);
            tapV(r.x, r.y);
            if ("去浏览".equals(r.act)) {
                statBrowse++;
                sleep(9.0);
            } else if ("去刮卡".equals(r.act)) {
                statScratch++;
                sleep(2.0);
                Pos p = findText(ocr(), "立即刮卡", false);
                if (p != null) {
                    tapV(VW * 0.5, VH * 0.339);
                    sleep(1.5);
                    swipeV(VW * 0.17, VH * 0.487, VW * 0.82, VH * 0.487, 400);
                    sleep(1.2);
                    tapV(VW * 0.5, VH * 0.83);
                    sleep(0.8);
                }
            } else {
                statBrowse++;
                sleep(9.0);
            }
            if (!restoreCard()) {
                status("【秒杀京豆】无法返回任务卡，提前结束本段（" + statStr() + "）");
                return 2;
            }
            List<Item> bs = ocr();
            if (has(bs, "全部任务") && !has(bs, "去浏览") && !has(bs, "去完成")) {
                Pos p = findText(bs, "全部任务", true);
                if (p != null) { tapV(p.x, p.y); sleep(2.0); }
            }
            doneNames.add(r.name);
        }
        status("【秒杀京豆】达到最大轮数，结束（" + statStr() + "）");
        return 0;
    }
}
