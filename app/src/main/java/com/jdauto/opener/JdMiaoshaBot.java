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

    private boolean openHome() {
        killPkg(JD_PKG);
        home();
        sleep(1.2);
        launchPkg(JD_PKG);
        sleep(6);
        for (int i = 0; i < 3; i++) {
            checkStop();
            if (has(ocr(), "秒送")) return true;
            sleep(2);
        }
        return has(ocr(), "秒送");
    }

    private boolean enterMiaosha() {
        for (int i = 0; i < 3; i++) {
            checkStop();
            Pos pos = null;
            for (Item it : uiNodes()) {
                if ("秒杀".equals(it.desc.trim()) || "秒杀".equals(it.text.trim())) {
                    pos = new Pos(it.cx(), it.cy());
                    break;
                }
            }
            if (pos != null) {
                tapV(pos.x, pos.y);
                sleep(5);
                if (has(ocr(), "京东秒杀")) return true;
            }
            tapV(115, 650);
            sleep(5);
            if (has(ocr(), "京东秒杀")) return true;
        }
        return false;
    }

    private boolean enterBeanCard() {
        for (int i = 0; i < 3; i++) {
            checkStop();
            List<Item> bs = ocr();
            Pos p = findText(bs, "赚更多京豆", false);
            if (p != null) { tapV(p.x, p.y); sleep(5); break; }
            back();
            sleep(1.5);
        }
        for (int i = 0; i < 5; i++) {
            checkStop();
            List<Item> bs = ocr();
            if (has(bs, "做任务解锁京豆刮卡") && !panelRows(bs).isEmpty()) return true;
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
        return has(bs, "做任务解锁京豆刮卡");
    }

    private boolean restoreCard() {
        for (int i = 0; i < 7; i++) {
            checkStop();
            if (onTaskCard(ocr())) return true;
            back();
            sleep(1.0);
        }
        if (onTaskCard(ocr())) return true;
        return openHome() && enterMiaosha() && enterBeanCard();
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
        if (!enterMiaosha()) { status("【秒杀京豆】无法进入京东秒杀页，跳过本段"); return 1; }
        if (!enterBeanCard()) { status("【秒杀京豆】无法进入赚京豆任务卡，跳过本段"); return 1; }
        status("【秒杀京豆】已进入任务卡，开始处理");

        Set<String> doneNames = new HashSet<>();
        for (int rnd = 0; rnd < maxRounds; rnd++) {
            checkStop();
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
