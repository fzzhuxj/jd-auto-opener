package com.jdauto.opener;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.PowerManager;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 淘宝芭芭农场手机端完整执行器（对应芭芭农场一键任务.bat -> taobao_farm_bot.main）。
 * 逐段移植 bot.py / logic.py / drivers.py + config.yaml 真机校准参数。
 * OCR 在缩放到 1280x2772 的截图上进行，保持与原脚本一致的像素判定阈值。
 */
public class TaobaoFarmBot {
    public static final String TB_PKG = "com.taobao.taobao";
    private static final int VW = 1280, VH = 2772;

    private static final String[] BROWSE_KW = {"浏览", "先浏览赚", "先浏览拿", "逛逛得", "逛15秒得", "浏览5s", "浏览15秒", "可赚", "得肥料", "领肥料", "百科问答"};
    // 用户红线：不做游戏闯关/试玩、不碰红包提现、不下单/充值；「火爆新游玩一玩｜玩30秒得肥料」落地页是小游戏，继续排除
    private static final String[] SKIP_KW = {"头条", "微博", "大众点评", "闲鱼", "美团", "特价版", "飞猪", "快手", "中国移动", "邀请", "助力", "买限时", "消消乐", "连连消", "连達消", "连消", "趣头条", "点淘",
            "火爆新游玩一玩", "玩一玩", "玩30秒", "试玩", "小游戏", "闯关", "看直播", "提现红包", "领红包", "红包",
            "微傅", "头祭", "看看热搜", "刷热点", "极速版", "抖音", "知乎", "小红书", "百度",
            "姜团", "玩逍", "进入任意消", "消3下", "火爆连连消", "领现金", "短视频"};
    private static final String[] INSTANT_KW = {"先浏览赚", "先浏览拿"};
    private static final String[] INSTANT_MARKERS = {"肥料已到账", "奖励已到账", "奖励消失", "肥料已发放", "已领取", "已获得"};
    private static final String[] DWELL_KW = {"淘工厂", "淘金币"};
    private static final String[] DWELL_EXCLUDE = {"支付宝", "美团", "特价版", "闲鱼", "快手", "头条", "微博", "大众点评", "飞猪"};
    private static final String[] DONE_TEXTS = {"已完成", "已领取", "已获得"};
    private static final String[] BUTTON_TEXTS = {"去完成"};
    private static final String[] POPUP_MARKERS = {"做任务赚肥料", "肥料明细"};
    private static final String[] SIGNIN_MARKERS = {"去签到"};
    private static final String[] CLAIM_LABEL = {"领肥料礼包"};
    private static final String[] CLAIM_BTN = {"去领取"};
    private static final String[] EXT_RED_LABELS = {"支付宝芭芭农场"};
    private static final String[] EXT_BROWSE_LABELS = {"芝麻粒"};
    private static final String[] EXT_CLICK_LABELS = {"蚂蚁新村", "木兰币"};
    private static final String[] EXT_CLICK_MARKERS = {"停业中", "收币继续营业", "收币"};
    private static final String[] EXT_CLAIM_MARKERS = {"领肥料"};
    private static final String[] LOST_MARKERS = {"宝贝讲解", "单品购买", "组合套装", "加入购物车", "立即购买"};
    private static final String[] SEARCH_MARKERS = {"历史搜索", "搜索有福利", "搜索后浏览立得奖励"};
    private static final String[] END_SIGNALS = {"任务完成", "浏览完成", "奖励已领取"};
    // 商品详情页顶栏也有「购物车」「视频」，不能当淘宝首页判据，否则会误跳过逐级返回
    private static final String[] HOME_MARKERS = {"我的淘宝"};
    private static final String[] INTERSTITIAL_MARKERS = {"明日7点后记得来领", "明日7点后领肥料", "继续施肥"};
    private static final String[] LEAVE_MARKERS = {"正在离开手机淘宝", "离开手机淘宝", "打开菜鸟", "打开支付宝"};
    private static final String[] LEAVE_BTNS = {"确认", "确定"};
    private static final String[] IGNORE_CARD_TEXTS = {"返回", "关闭", "取消", "购物车", "我的淘宝", "首页", "视频", "消息"};

    private static final int MAX_TASKS = 500, MAX_SCROLLS = 30, MAX_BACK_TIMES = 8;
    private static final int MAX_ATTEMPTS_ONCE = 3, MAX_STALLED = 3, MAX_REPEATS = 30;

    private final JdAccessibilityService svc;
    private final Context ctx;
    private final Random rng = new Random();
    private volatile boolean running = false, stopRequested = false;

    private int realW = 1080, realH = 2400;
    private List<OcrEngine.Line> ocrCache = null;
    private Bitmap ocrShotCache = null;
    private long ocrCacheAt = 0L;
    private static final long OCR_TTL = 3000L;

    private final List<TaskResult> results = new ArrayList<>();

    private static class StopException extends RuntimeException {}
    private static class TaskResult {
        String title, mode, reason = "";
        boolean success;
        TaskResult(String t, String m, boolean s, String r) { title = t; mode = m; success = s; reason = r; }
    }

    private static class TState {
        Integer lastProgress = null;
        int stalled = 0;
        boolean done = false;
        int repeats = 0;
    }

    private static class TItem {
        String title, hint;
        double rx, ry;
        TItem(String t, String h, double rx, double ry) { title = t; hint = h; this.rx = rx; this.ry = ry; }

        String identity() {
            Matcher m = Pattern.compile("[（(]\\s*\\d+\\s*/\\s*(\\d+)\\s*[）)]").matcher(title);
            if (m.find() && Integer.parseInt(m.group(1)) >= 2) {
                return "count|" + hint.replaceAll("\\s+", "") + "|/" + m.group(1);
            }
            String noProg = title.replaceAll("[（(]\\s*\\d+\\s*/\\s*\\d+\\s*[）)]", "");
            return "once|" + noProg.replaceAll("\\s+", "");
        }
    }

    private static class RawNode {
        int index, parent;
        String text;
        Rect rect;
        boolean clickable;
        List<Integer> children = new ArrayList<>();
    }

    public TaobaoFarmBot(JdAccessibilityService svc) {
        this.svc = svc;
        this.ctx = svc.getApplicationContext();
        int[] sz = svc.getRealScreenSize();
        realW = sz[0];
        realH = sz[1];
    }

    public boolean isRunning() { return running; }
    public void requestStop() { stopRequested = true; }

    private void checkStop() {
        if (stopRequested || JdAccessibilityService.globalStopFlag || JdAccessibilityService.dangerStop) throw new StopException();
    }

    private void sleep(double sec) {
        sleepMs((long) (sec * 1000));
    }

    private void sleepMs(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            checkStop();
            long r = end - System.currentTimeMillis();
            try { Thread.sleep(Math.min(150, Math.max(20, r))); }
            catch (InterruptedException e) { throw new StopException(); }
        }
    }

    private void status(String s) {
        android.util.Log.i("JdAutoBot", "[淘宝农场] " + s);
        Prefs.setTbStatus(ctx, s);
    }

    // ==================== 基础动作 ====================

    private String pkg() {
        // 优先实时读取当前窗口根节点包名，避免 foregroundPackage 缓存过期误判
        String p = null;
        try {
            AccessibilityNodeInfo r = svc.rootNode();
            if (r != null && r.getPackageName() != null) p = r.getPackageName().toString();
        } catch (Exception ignored) {}
        if (p != null && p.toLowerCase().contains("systemui")) {
            String fg = svc.foregroundPackage;
            if (fg != null && !fg.isEmpty() && !fg.toLowerCase().contains("systemui")) return fg;
        }
        if (p == null || p.isEmpty()) p = svc.foregroundPackage;
        return p == null ? "" : p;
    }

    private void startApp() {
        AppOpener.launchPkgViaProxy(ctx, TB_PKG);
    }

    private void restartApp() {
        // 前台淘宝 killBackgroundProcesses 杀不掉旧栈（视频权限页等会原样拉回）；改用 CLEAR_TASK 清栈回首页
        try {
            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
        } catch (Exception ignored) {}
        sleep(0.8);
        AppOpener.launchPkgViaProxy(ctx, TB_PKG, true);
        sleep(4.5);
    }

    /** 短剧视频页的「开启视频悬浮窗」弹窗会拦截返回并停留 PermissionActivity。只看屏幕 OCR 文字（防背景隐藏节点误判），只点「暂不」。 */
    private boolean dismissVideoFloatPopup() {
        StringBuilder sb = new StringBuilder();
        for (OcrEngine.Line l : ocrBlocks()) sb.append(l.text).append(' ');
        String os = sb.toString();
        if (!os.contains("视频悬浮窗") && !os.contains("边看视频") && !os.contains("悬浮窗权限")) return false;
        status("关闭淘宝视频悬浮窗权限弹窗（暂不）…");
        if (!clickOcrText(new String[]{"暂不"})) {
            tapRatio(0.3, 0.575);
        }
        sleep(1.5);
        invalidateOcr();
        return true;
    }

    private void tapRatio(double rx, double ry) {
        checkStop();
        svc.tapReal((float) (rx * realW), (float) (ry * realH));
    }

    private void swipeRatio(double rx1, double ry1, double rx2, double ry2, long durMs) {
        checkStop();
        svc.swipeReal((float) (rx1 * realW), (float) (ry1 * realH),
                (float) (rx2 * realW), (float) (ry2 * realH), durMs);
    }

    private void goBack() {
        checkStop();
        boolean clicked = false;
        try {
            List<RawNode> nodes = readTree();
            for (RawNode n : nodes) {
                if (n.text.contains("返回") && n.rect.top < realH * (300.0 / 2772.0)) {
                    svc.tapReal(n.rect.centerX(), n.rect.centerY());
                    clicked = true;
                    break;
                }
            }
        } catch (Exception ignored) {}
        if (!clicked) svc.pressBack();
    }

    // ==================== 节点与 OCR 读取 ====================

    private List<RawNode> readTree() {
        List<RawNode> out = new ArrayList<>();
        try {
            AccessibilityNodeInfo root = svc.rootNode();
            if (root != null) walk(root, -1, out, new int[1], 0);
        } catch (Exception ignored) {}
        return out;
    }

    private void walk(AccessibilityNodeInfo n, int parent, List<RawNode> out, int[] cnt, int depth) {
        if (n == null || cnt[0] > 1500 || depth > 35) return;
        int idx = cnt[0]++;
        RawNode rn = new RawNode();
        rn.index = idx;
        rn.parent = parent;
        CharSequence tc = n.getText();
        String t = tc != null ? tc.toString().trim() : "";
        if (t.isEmpty()) {
            CharSequence dc = n.getContentDescription();
            t = dc != null ? dc.toString().trim() : "";
        }
        rn.text = t;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        rn.rect = r;
        rn.clickable = n.isClickable();
        out.add(rn);
        int cc;
        try { cc = n.getChildCount(); } catch (Exception e) { cc = 0; }
        for (int i = 0; i < cc && i < 50; i++) {
            AccessibilityNodeInfo child = null;
            try { child = n.getChild(i); } catch (Exception ignored) {}
            int before = out.size();
            walk(child, idx, out, cnt, depth + 1);
            if (out.size() > before) rn.children.add(out.get(before).index);
        }
    }

    private List<String> texts() {
        List<String> list = new ArrayList<>();
        for (RawNode n : readTree()) if (!n.text.isEmpty()) list.add(n.text);
        return list;
    }

    private Bitmap takeScaledBitmap() {
        Bitmap raw = svc.takeScreenshotSync();
        if (raw == null) return null;
        realW = raw.getWidth();
        realH = raw.getHeight();
        Bitmap scaled = (raw.getWidth() == VW && raw.getHeight() == VH)
                ? raw.copy(Bitmap.Config.ARGB_8888, false)
                : Bitmap.createScaledBitmap(raw, VW, VH, true);
        raw.recycle();
        return scaled;
    }

    private void invalidateOcr() { ocrCacheAt = 0L; ocrCache = null; }

    private List<OcrEngine.Line> ocrBlocks() {
        long now = System.currentTimeMillis();
        if (ocrCache != null && now - ocrCacheAt < OCR_TTL) return ocrCache;
        checkStop();
        Bitmap b = takeScaledBitmap();
        if (b == null) return new ArrayList<>();
        if (ocrShotCache != null) ocrShotCache.recycle();
        ocrShotCache = b;
        ocrCache = OcrEngine.ocr(b);
        ocrCacheAt = System.currentTimeMillis();
        return ocrCache;
    }

    private boolean screenHasText(String[] words) {
        String joined = String.join(" ", texts());
        for (String w : words) if (joined.contains(w)) return true;
        StringBuilder sb = new StringBuilder();
        for (OcrEngine.Line l : ocrBlocks()) sb.append(l.text).append(' ');
        String os = sb.toString();
        for (String w : words) if (os.contains(w)) return true;
        return false;
    }

    private boolean anyNativeText(String[] words) {
        String joined = String.join(" ", texts());
        for (String w : words) if (joined.contains(w)) return true;
        return false;
    }

    private boolean clickTextWait(String text, boolean contains, double timeoutSec) {
        long end = System.currentTimeMillis() + (long) (timeoutSec * 1000);
        while (System.currentTimeMillis() < end) {
            checkStop();
            List<RawNode> nodes = readTree();
            for (RawNode n : nodes) {
                if (n.text.isEmpty()) continue;
                boolean m = contains ? n.text.contains(text) : n.text.equals(text);
                if (m && n.rect.width() > 0) {
                    svc.tapReal(n.rect.centerX(), n.rect.centerY());
                    return true;
                }
            }
            sleepMs(400);
        }
        return false;
    }

    private boolean clickOcrText(String[] words) {
        for (OcrEngine.Line l : ocrBlocks()) {
            for (String w : words) {
                if (l.text.contains(w)) {
                    tapRatio(l.cx() / VW, l.cy() / VH);
                    return true;
                }
            }
        }
        return false;
    }

    private double redRatio(Rect boxV) {
        Bitmap b = ocrShotCache;
        if (b == null) { ocrBlocks(); b = ocrShotCache; }
        if (b == null) return 0;
        int x1 = Math.max(0, Math.min(VW - 1, boxV.left));
        int y1 = Math.max(0, Math.min(VH - 1, boxV.top));
        int x2 = Math.max(x1 + 1, Math.min(VW, boxV.right));
        int y2 = Math.max(y1 + 1, Math.min(VH, boxV.bottom));
        int w = x2 - x1, h = y2 - y1;
        int[] px = new int[w * h];
        try { b.getPixels(px, 0, w, x1, y1, w, h); } catch (Exception e) { return 0; }
        int red = 0;
        for (int c : px) {
            int r = Color.red(c), g = Color.green(c), bl = Color.blue(c);
            if (r > 180 && g < 160 && bl < 130 && r - g > 80 && r - bl > 120) red++;
        }
        return px.length == 0 ? 0 : red / (double) px.length;
    }

    private OcrEngine.Line findOcrAction(String[] labels, String[] actions, boolean red) {
        List<OcrEngine.Line> blocks = ocrBlocks();
        for (OcrEngine.Line label : blocks) {
            boolean lm = false;
            for (String l : labels) if (label.text.contains(l)) { lm = true; break; }
            if (!lm) continue;
            for (OcrEngine.Line b : blocks) {
                boolean am = false;
                for (String a : actions) if (b.text.contains(a)) { am = true; break; }
                if (!am) continue;
                double dx = b.cx() - label.cx(), dy = b.cy() - label.cy();
                if (dx > 0 && dy >= 0 && dy <= 400) {
                    if (red) {
                        Rect r = new Rect((int) b.x1, (int) b.y1, (int) b.x2, (int) b.y2);
                        if (redRatio(r) < 0.15) continue;
                    }
                    return b;
                }
            }
        }
        return null;
    }

    private OcrEngine.Line findActionScrolling(String[] labels, String[] actions, boolean red, int maxScrolls) {
        invalidateOcr();
        OcrEngine.Line cur = findOcrAction(labels, actions, red);
        if (cur != null) return cur;
        for (int i = 0; i < maxScrolls; i++) {
            swipeRatio(0.5, 0.26, 0.5, 0.74, 350);
            sleep(0.2);
        }
        invalidateOcr();
        for (int s = 0; s < maxScrolls; s++) {
            checkStop();
            OcrEngine.Line found = findOcrAction(labels, actions, red);
            if (found != null) return found;
            swipeRatio(0.5, 0.74, 0.5, 0.26, 400);
            sleep(0.3);
            invalidateOcr();
        }
        return null;
    }

    // ==================== 任务卡片提取（XML + OCR 合并） ====================

    private static boolean looksLikeActionBtn(String text) {
        String v = text == null ? "" : text.replaceAll("\\s+", "");
        if (!v.matches("去[\\u4e00-\\u9fa5]{1,4}")) return false;
        if (Arrays.asList("去签到", "去答题", "去领取", "去查看", "去逛逛", "去看看").contains(v)) return false;
        for (String d : DONE_TEXTS) if (v.contains(d)) return false;
        return true;
    }

    private static boolean containsAny(String s, String[] arr) {
        for (String a : arr) if (s.contains(a)) return true;
        return false;
    }

    /** OCR 常见形近字归一，仅用于红线排除判定，避免「微傅/头祭/姜团/玩逍」这类误读绕过黑名单。 */
    private static String normalizeSkip(String s) {
        if (s == null) return "";
        return s.replace("傅", "博").replace("祭", "条").replace("頭", "头")
                .replace("逹", "达").replace("巳", "已").replace("贊", "赞")
                .replace("姜", "美").replace("逍", "消").replace("洧", "消");
    }

    /** OCR 严重乱码的标题直接跳过，防止看不懂的任务误点游戏/外部应用。 */
    private static boolean looksGarbled(String s) {
        if (s == null) return true;
        int cn = 0, latin = 0, digit = 0;
        for (char c : s.toCharArray()) {
            if (c >= 0x4e00 && c <= 0x9fff) cn++;
            else if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) latin++;
            else if (c >= '0' && c <= '9') digit++;
        }
        return latin >= 4 || (latin >= 2 && digit >= 3) || (cn < 3 && latin + digit > 2);
    }

    private List<TItem> findTaskItems() {
        List<TItem> items = itemsFromXml();
        List<TItem> ocrItems = itemsFromOcr();
        Set<String> seen = new HashSet<>();
        for (TItem t : items) seen.add(t.identity());
        for (TItem t : ocrItems) if (seen.add(t.identity())) items.add(t);
        return items;
    }

    private List<TItem> itemsFromXml() {
        List<TItem> out = new ArrayList<>();
        List<RawNode> nodes = readTree();
        if (nodes.isEmpty()) return out;
        Map<Integer, RawNode> map = new HashMap<>();
        for (RawNode n : nodes) map.put(n.index, n);

        for (RawNode btn : nodes) {
            if (!Arrays.asList(BUTTON_TEXTS).contains(btn.text) || containsAny(btn.text, DONE_TEXTS)) continue;
            RawNode card = null;
            int p = btn.parent;
            int guard = 0;
            double maxH = Math.max(realH * 220.0 / VH, realH * 0.16);
            while (p >= 0 && guard++ < 20) {
                RawNode cur = map.get(p);
                if (cur == null) break;
                if (cur.rect.width() >= realW * 0.45 && cur.rect.height() <= maxH) { card = cur; break; }
                p = cur.parent;
            }
            if (card == null) continue;
            List<String> ctexts = new ArrayList<>();
            for (RawNode n : nodes) {
                int anc = n.index;
                boolean inCard = false;
                for (int k = 0; k < 30 && anc >= 0; k++) {
                    if (anc == card.index) { inCard = true; break; }
                    RawNode tmp = map.get(anc);
                    anc = tmp != null ? tmp.parent : -1;
                }
                if (inCard && !n.text.isEmpty()) ctexts.add(n.text);
            }
            List<String> hints = new ArrayList<>();
            for (String t : ctexts) if (containsAny(t, BROWSE_KW)) hints.add(t);
            if (hints.isEmpty()) continue;
            String hint = longest(hints);
            List<String> mains = new ArrayList<>();
            for (String t : ctexts) {
                if (Arrays.asList(BUTTON_TEXTS).contains(t) || t.equals(hint)) continue;
                if (t.matches("\\+[\\d,]+")) continue;
                if (containsAny(t, DONE_TEXTS)) continue;
                mains.add(t);
            }
            String mainTitle = mains.isEmpty() ? hint : longest(mains);
            String title = mainTitle.equals(hint) ? hint : mainTitle + " | " + hint;
            double rx = btn.rect.centerX() / (double) realW;
            double ry = btn.rect.centerY() / (double) realH;
            out.add(new TItem(title, hint, rx, ry));
        }
        return out;
    }

    private static String longest(List<String> list) {
        String best = list.get(0);
        for (String s : list) if (s.length() > best.length()) best = s;
        return best;
    }

    private List<TItem> itemsFromOcr() {
        List<TItem> out = new ArrayList<>();
        List<OcrEngine.Line> blocks = ocrBlocks();
        for (OcrEngine.Line button : blocks) {
            boolean isBtn = false;
            for (String bt : BUTTON_TEXTS) if (button.text.contains(bt)) isBtn = true;
            if (!isBtn && !looksLikeActionBtn(button.text)) continue;

            double bx = button.cx(), by = button.cy();
            List<OcrEngine.Line> row = new ArrayList<>();
            for (OcrEngine.Line b : blocks) {
                if (b == button) continue;
                if (b.cx() < bx - 20 && Math.abs(b.cy() - by) <= 130 && !containsAny(b.text, DONE_TEXTS)) row.add(b);
            }
            List<OcrEngine.Line> hints = new ArrayList<>();
            for (OcrEngine.Line b : row) if (containsAny(b.text, BROWSE_KW)) hints.add(b);
            if (hints.isEmpty()) continue;
            OcrEngine.Line hint = hints.get(0);
            for (OcrEngine.Line h : hints) if (h.text.length() > hint.text.length()) hint = h;

            List<OcrEngine.Line> mains = new ArrayList<>();
            for (OcrEngine.Line b : row) {
                if (b == hint) continue;
                if (b.text.matches("\\+[\\d,~]+")) continue;
                if (containsAny(b.text, BUTTON_TEXTS)) continue;
                mains.add(b);
            }
            OcrEngine.Line main = hint;
            for (OcrEngine.Line b : mains) {
                if (b.text.length() > main.text.length()
                        || (b.text.length() == main.text.length() && b.cy() < main.cy())) main = b;
            }
            String title = main == hint ? hint.text : main.text + " | " + hint.text;
            out.add(new TItem(title, hint.text, bx / VW, by / VH));
        }
        // 「农场百科问答」整行可点、右侧没有「去完成」按钮，按标题行补入口
        for (OcrEngine.Line b : blocks) {
            String t = b.text == null ? "" : b.text.replace(" ", "");
            if (!t.contains("农场百科问答")) continue;
            if (t.contains("1/1") || containsAny(t, DONE_TEXTS)) continue;
            out.add(new TItem(t, t, b.cx() / VW, b.cy() / VH));
        }
        return out;
    }

    // ==================== 逻辑工具函数 ====================

    private static Integer parseTitleSeconds(String title) {
        Matcher m = Pattern.compile("(?:浏览|玩|逛)\\s*(\\d+)\\s*(?:秒|s)").matcher(title);
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }

    private static int[] parseProgress(String title) {
        Matcher m = Pattern.compile("[（(]\\s*(\\d+)\\s*/\\s*(\\d+)\\s*[）)]").matcher(title);
        if (!m.find()) return null;
        int c = Integer.parseInt(m.group(1)), t = Integer.parseInt(m.group(2));
        if (t <= 0 || c < 0) return null;
        return new int[]{c, t};
    }

    private static Integer extractCountdown(List<String> texts) {
        String content = String.join(" ", texts);
        String[] pats = {"(?:还剩|剩余|倒计时)\\s*(\\d+)\\s*(?:秒|s)", "(\\d+)\\s*(?:秒|s)\\s*后", "\\b(\\d{1,3})s\\b"};
        Integer minV = null;
        for (String p : pats) {
            Matcher m = Pattern.compile(p, Pattern.CASE_INSENSITIVE).matcher(content);
            while (m.find()) {
                int v = Integer.parseInt(m.group(1));
                if (v >= 0 && v <= 600 && (minV == null || v < minV)) minV = v;
            }
        }
        return minV;
    }

    private String chooseMode(String title) {
        if (containsAny(title, new String[]{"搜一搜", "看看#", "逛逛#"})) return "select";
        if (containsAny(title, INSTANT_KW)) return "instant";
        if (title.contains("浏览")) return "direct";
        return "direct";
    }

    // ==================== 主流程 ====================

    public void run() {
        running = true;
        stopRequested = false;
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            PowerManager.WakeLock lock = null;
            if (pm != null) {
                try { lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jdauto:tbCpu"); lock.acquire(30 * 60 * 1000L); }
                catch (Exception ignored) {}
            }
            PowerManager.WakeLock slock = null;
            if (pm != null) {
                try { slock = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE, "jdauto:tbScr"); slock.acquire(28 * 60 * 1000L); }
                catch (Exception ignored) {}
            }

            try {
                status("准备淘宝应用…");
                if (!ensureTaobaoEntryPage()) {
                    status("未能回到手机淘宝的「芭芭农场」入口页，已安全中止（避免误触其他应用）");
                    return;
                }

                if (screenHasText(POPUP_MARKERS)) {
                    status("已在任务弹窗，跳过入口步骤");
                } else {
                    try {
                        executeEntrySteps();
                    } catch (Exception e) {
                        status("入口步骤未完全成功，尝试恢复弹窗…");
                    }
                }

                if (!ensurePopup()) {
                    status("未找到「做任务赚肥料」弹窗，请检查淘宝是否已登录及入口位置");
                    return;
                }

                Map<String, TState> taskState = new HashMap<>();
                handleSignin();
                handleClaimGift();

                // 第一阶段：进度驱动处理普通浏览任务（限时最多 10 分钟，避免无效小游戏/直播任务拖住后续外部阶段）
                long phase1Start = System.currentTimeMillis();
                scrollPopupToTop();
                int scrolls = 0, emptyScrolls = 0;
                boolean rescannedTop = false;
                while (results.size() < MAX_TASKS && scrolls <= MAX_SCROLLS
                        && System.currentTimeMillis() - phase1Start < 10 * 60_000L) {
                    checkStop();
                    List<TItem> items = findTaskItems();
                    List<TItem> actionable = new ArrayList<>();
                    for (TItem it : items) {
                        TState st = taskState.get(it.identity());
                        if (!looksGarbled(it.title) && !containsAny(normalizeSkip(it.title), SKIP_KW)
                                && !(st != null && st.done)) actionable.add(it);
                    }

                    if (actionable.isEmpty()) {
                        if (scrolls >= MAX_SCROLLS || emptyScrolls >= 4) {
                            // 下滑到底后回顶复查一遍，避免弹窗滚动位置偏下时漏掉上方未做完的进度型任务
                            if (!rescannedTop) {
                                rescannedTop = true;
                                scrolls = 0;
                                emptyScrolls = 0;
                                scrollPopupToTop();
                                status("回顶复查是否还有遗漏任务…");
                                continue;
                            }
                            break;
                        }
                        status("本屏无可做任务，下滑继续找（空屏 " + emptyScrolls + "）…");
                        scrollPopup();
                        scrolls++; emptyScrolls++;
                        continue;
                    }
                    emptyScrolls = 0;

                    TItem item = actionable.get(0);
                    String id = item.identity();
                    TState st = taskState.get(id);
                    if (st == null) { st = new TState(); taskState.put(id, st); }
                    if (results.size() >= MAX_TASKS) break;

                    int[] progress = parseProgress(item.title);
                    boolean isCounter = progress != null && progress[1] >= 2;
                    TaskResult result = process(item);
                    results.add(result);
                    st.repeats++;
                    status("任务「" + shortTitle(item.title) + "」已尝试 " + st.repeats + " 次（累计结果 " + results.size()
                            + "，本次" + (result.success ? "成功" : "未成功") + "：" + result.reason + "）");

                    if (!ensurePopup()) {
                        status("返回任务弹窗失败，已停止以避免误操作。" + reportSummary());
                        return;
                    }

                    sleep(3.0);
                    List<TItem> refreshed = findTaskItems();
                    TItem current = null;
                    for (TItem it : refreshed) if (it.identity().equals(id)) { current = it; break; }
                    int[] curProg = current != null ? parseProgress(current.title) : null;

                    if (!isCounter) {
                        if (current == null) {
                            st.done = true;
                            result.success = true;
                            result.reason += "；已从弹窗消失，确认完成";
                        } else if (st.repeats >= MAX_ATTEMPTS_ONCE) {
                            st.done = true;
                            result.success = false;
                            result.reason += "；执行后仍留在弹窗，未生效";
                        } else {
                            results.remove(results.size() - 1);
                            scrolls = 0;
                        }
                    } else if (curProg == null) {
                        st.done = true;
                    } else if (curProg[0] >= curProg[1]) {
                        st.done = true;
                    } else if (st.lastProgress != null && curProg[0] <= st.lastProgress) {
                        st.stalled++;
                        result.success = false;
                        result.reason = "进度未增长";
                        if (st.stalled >= MAX_STALLED) st.done = true;
                    } else {
                        st.stalled = 0;
                        result.success = true;
                        result.reason = "进度推进至 " + curProg[0] + "/" + curProg[1];
                        scrolls = 0;
                    }
                    if (curProg != null) st.lastProgress = curProg[0];
                    if (st.repeats >= MAX_REPEATS) st.done = true;
                }

                // 第二、三、四阶段：外部点击、绿色外部浏览、红色外部任务
                status("第一阶段完成，开始外部任务阶段…");
                if (handleExternalClickTasks() && handleExternalBrowseTasks() && handleExternalRedTasks()) {
                    status("全部阶段执行完毕：" + reportSummary());
                } else {
                    status("外部任务返回异常中止：" + reportSummary());
                }
            } finally {
                if (lock != null && lock.isHeld()) lock.release();
                if (slock != null && slock.isHeld()) slock.release();
                invalidateOcr();
                if (ocrShotCache != null) { ocrShotCache.recycle(); ocrShotCache = null; }
            }
        } catch (StopException se) {
            status("已手动停止。" + reportSummary());
        } catch (Throwable t) {
            android.util.Log.e("JdAutoBot", "TaobaoFarmBot 异常堆栈", t);
            status("任务异常：" + t.getClass().getSimpleName() + " " + t.getMessage() + "。" + reportSummary());
        } finally {
            running = false;
        }
    }

    private static String shortTitle(String s) {
        return s.length() > 18 ? s.substring(0, 18) : s;
    }

    private String reportSummary() {
        int ok = 0;
        for (TaskResult r : results) if (r.success) ok++;
        return "处理 " + results.size() + " 次，成功 " + ok + " 次";
    }

    // ==================== 入口 ====================

    /**
     * 确保当前前台是手机淘宝 App 且屏幕上能找到「芭芭农场」入口。
     * 防止拉起淘宝超时/失败时仍在支付宝等其他 App 里点同名「芭芭农场」。
     */
    private boolean ensureTaobaoEntryPage() {
        for (int i = 0; i < 12; i++) {
            checkStop();
            // 淘宝冷启动常叠「好友给你分享了淘口令」和「明日7点后领肥料」两层弹窗，先关再判断入口
            dismissSharePopup();
            dismissInterstitial();
            dismissVideoFloatPopup();
            if (screenHasText(POPUP_MARKERS) && TB_PKG.equals(pkg())) return true;
            if (!TB_PKG.equals(pkg())) {
                status("当前不在手机淘宝(" + pkg() + ")，拉起淘宝…");
                startApp();
                sleep(5.5);
                continue;
            }
            // 已在手机淘宝：若找到「芭芭农场」入口文字则就绪
            if (anyNativeText(new String[]{"芭芭农场"})) return true;
            invalidateOcr();
            if (screenHasText(new String[]{"芭芭农场"})) return true;
            // 在淘宝内深层页，先按返回退回首页
            status("已在淘宝但未见入口，按返回退回淘宝首页…");
            svc.pressBack();
            sleep(1.6);
            if (i == 3 || i == 7) {
                status("返回多次无效，清任务栈回淘宝首页（不杀进程）…");
                restartApp();
            }
        }
        return false;
    }

    private void executeEntrySteps() {
        dismissSharePopup();
        dismissInterstitial();
        invalidateOcr();
        boolean alreadyInFarm = screenHasText(new String[]{"集肥料"}) && screenHasText(new String[]{"施肥", "合种"});
        if (alreadyInFarm) {
            status("已在芭芭农场主页，直接打开集肥料弹窗…");
        } else {
            status("点击首页「芭芭农场」…");
            boolean ok = clickTextWait("芭芭农场", true, 10);
            if (!ok) {
                invalidateOcr();
                ok = clickOcrText(new String[]{"芭芭农场"});
            }
            if (!ok) throw new RuntimeException("入口点击芭芭农场失败");
            sleep(4.0);
        }

        clickTextWait("做任务赚肥料", true, 4);
        if (!anyNativeText(new String[]{"做任务赚肥料"})) {
            invalidateOcr();
            if (clickOcrText(new String[]{"集肥料"})) {
                sleep(1.0);
            } else {
                tapRatio(0.75, 0.772);
                sleep(0.6);
            }
            sleep(1.2);
        }
    }

    private boolean clickPopupEntry() {
        invalidateOcr();
        if (clickOcrText(new String[]{"集肥料"})) {
            sleep(1.0);
            invalidateOcr();
            return true;
        }
        tapRatio(0.75, 0.772);
        sleep(0.8);
        return true;
    }

    /** 小游戏退出挽留弹窗（「现在退出的话，体力就浪费了哦」），点「退出游戏」不继续玩。 */
    private boolean dismissGameExitDialog() {
        if (!screenHasText(new String[]{"现在退出的话", "体力就浪费了", "退出游戏"})) return false;
        status("关闭小游戏退出挽留弹窗…");
        if (!clickOcrText(new String[]{"退出游戏"})) {
            tapRatio(0.826, 0.343);
        }
        sleep(1.5);
        invalidateOcr();
        return true;
    }

    /** 关闭淘宝剪贴板「好友给你分享了…淘口令」网页弹窗（原生树无关闭节点，其 × 固定在 0.5,0.832）。 */
    private boolean dismissSharePopup() {
        if (!screenHasText(new String[]{"给你分享了", "淘口令", "我要举报"})) return false;
        status("关闭淘宝淘口令分享弹窗…");
        tapRatio(0.5, 0.832);
        sleep(1.2);
        invalidateOcr();
        return true;
    }

    private boolean dismissInterstitial() {
        if (!screenHasText(INTERSTITIAL_MARKERS)) return false;
        tapRatio(0.5, 0.717);
        sleep(0.8);
        invalidateOcr();
        clickPopupEntry();
        sleep(1.0);
        invalidateOcr();
        return screenHasText(POPUP_MARKERS);
    }

    private boolean dismissNetworkError() {
        if (!screenHasText(new String[]{"网络繁忙", "请刷新重试"})) return false;
        status("检测到网络繁忙，尝试刷新…");
        for (int i = 0; i < 3; i++) {
            clickOcrText(new String[]{"刷新"});
            sleep(3.0);
            invalidateOcr();
            if (!screenHasText(new String[]{"网络繁忙", "请刷新重试"})) return true;
            sleep(5.0);
            invalidateOcr();
        }
        return false;
    }

    private boolean confirmLeaveDialog() {
        boolean hit = anyNativeText(LEAVE_MARKERS) || screenHasText(LEAVE_MARKERS);
        if (!hit) return false;
        for (String b : LEAVE_BTNS) {
            if (clickTextWait(b, false, 1.5)) { sleep(2.0); return true; }
        }
        for (String b : LEAVE_BTNS) {
            if (clickOcrText(new String[]{b})) { sleep(2.0); return true; }
        }
        return false;
    }

    private void returnToTaobao() {
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            if (pkg().contains(TB_PKG)) break;
            sleep(0.6);
        }
        startApp();
        sleep(1.5);
        invalidateOcr();
        ensurePopup();
    }

    private boolean handleLeaveAndExternal() {
        if (!confirmLeaveDialog()) return false;
        returnToTaobao();
        return true;
    }

    // ==================== 弹窗维护与恢复 ====================

    private boolean ensurePopup() {
        invalidateOcr();
        if (screenHasText(POPUP_MARKERS)) return true;
        dismissSharePopup();
        dismissInterstitial();
        dismissGameExitDialog();
        dismissVideoFloatPopup();
        if (screenHasText(POPUP_MARKERS)) return true;
        dismissNetworkError();
        if (screenHasText(new String[]{"好物上新", "农场好物系列"})) {
            clickPopupEntry();
            sleep(1.0);
            invalidateOcr();
            if (screenHasText(POPUP_MARKERS)) return true;
        }
        if (dismissInterstitial()) return true;
        if (screenHasText(new String[]{"集肥料", "合种", "施肥"})) {
            clickPopupEntry();
            sleep(1.0);
            invalidateOcr();
            if (screenHasText(POPUP_MARKERS)) return true;
        }
        // 商品页常叠「领取补贴」等原生关闭弹窗，先关掉再逐级返回
        dismissHomeOverlay();
        for (int attempt = 1; attempt <= MAX_BACK_TIMES; attempt++) {
            checkStop();
            if (screenHasText(POPUP_MARKERS)) return true;
            String p = pkg();
            if (p != null && !p.isEmpty() && !p.contains(TB_PKG)) {
                startApp();
                sleep(0.8);
                continue;
            }
            if (anyNativeText(HOME_MARKERS) || screenHasText(HOME_MARKERS)) {
                return recoverPopupFromHome();
            }
            status("返回弹窗尝试 " + attempt + "/" + MAX_BACK_TIMES);
            goBack();
            sleep(0.8);
            invalidateOcr();
            dismissHomeOverlay();
            dismissSharePopup();
            dismissInterstitial();
            dismissGameExitDialog();
        }
        return recoverPopupFromHome();
    }

    private boolean recoverPopupFromHome() {
        try {
            if (screenHasText(new String[]{"集肥料"})) {
                clickPopupEntry();
                sleep(1.0);
                invalidateOcr();
                if (screenHasText(POPUP_MARKERS)) return true;
            } else if (screenHasText(new String[]{"芭芭农场"})) {
                dismissHomeOverlay();
                invalidateOcr();
                if (clickTextWait("芭芭农场", true, 5) || clickOcrText(new String[]{"芭芭农场"})) {
                    sleep(1.5);
                    invalidateOcr();
                    dismissNetworkError();
                    clickPopupEntry();
                    sleep(1.0);
                    invalidateOcr();
                    if (screenHasText(POPUP_MARKERS)) return true;
                }
            }

            status("重启淘宝重新进入农场…");
            restartApp();
            sleep(1.0);
            invalidateOcr();
            for (int i = 0; i < 4; i++) {
                if (screenHasText(new String[]{"加入购物车", "领券购买", "立即购买", "宝贝展示"})) {
                    svc.pressBack();
                    sleep(0.8);
                    invalidateOcr();
                    continue;
                }
                if (screenHasText(new String[]{"集肥料"})) {
                    clickPopupEntry();
                    sleep(1.0);
                    invalidateOcr();
                    if (screenHasText(POPUP_MARKERS)) return true;
                }
                break;
            }
            if (!screenHasText(new String[]{"芭芭农场"})) {
                clickTextWait("推荐", true, 4);
                sleep(0.8);
                invalidateOcr();
            }
            dismissSharePopup();
            dismissHomeOverlay();
            try { executeEntrySteps(); } catch (Exception ignored) {}
            invalidateOcr();
            sleep(1.0);
            boolean ok = screenHasText(POPUP_MARKERS);
            if (!ok) ok = dismissInterstitial();
            if (!ok) { dismissNetworkError(); ok = screenHasText(POPUP_MARKERS); }
            if (!ok) {
                dismissHomeOverlay();
                clickTextWait("芭芭农场", true, 5);
                clickOcrText(new String[]{"芭芭农场"});
                sleep(1.5);
                invalidateOcr();
                clickPopupEntry();
                sleep(1.5);
                invalidateOcr();
                ok = screenHasText(POPUP_MARKERS);
                if (!ok) ok = dismissInterstitial();
            }
            return ok;
        } catch (StopException se) {
            throw se;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean dismissHomeOverlay() {
        List<RawNode> nodes = readTree();
        for (RawNode n : nodes) {
            if (n.clickable && n.text.contains("关闭") && n.rect.width() > 0) {
                svc.tapReal(n.rect.centerX(), n.rect.centerY());
                sleep(1.0);
                invalidateOcr();
                return true;
            }
        }
        return false;
    }

    private void scrollPopupToTop() {
        String lastSig = null;
        int stable = 0;
        for (int i = 0; i < 15; i++) {
            checkStop();
            swipeRatio(0.5, 0.30, 0.5 + (rng.nextInt(40) - 20) / (double) realW, 0.80, rng.nextInt(180) + 340);
            sleep(0.35);
            invalidateOcr();
            String sig = String.join("|", texts());
            if (!sig.isEmpty() && sig.equals(lastSig)) {
                stable++;
                if (stable >= 2) break;
            } else stable = 0;
            lastSig = sig;
        }
        sleep(0.4);
        invalidateOcr();
    }

    private void scrollPopup() {
        swipeRatio(0.5, 0.78, 0.5 + (rng.nextInt(40) - 20) / (double) realW, 0.34, rng.nextInt(230) + 420);
        sleep(0.6);
        invalidateOcr();
    }

    // ==================== 签到与礼包 ====================

    private void handleSignin() {
        if (!clickOcrText(SIGNIN_MARKERS)) return;
        status("已点击去签到，等待结算…");
        invalidateOcr();
        sleep(1.2);
        ensurePopup();
    }

    private void handleClaimGift() {
        OcrEngine.Line block = findActionScrolling(CLAIM_LABEL, CLAIM_BTN, false, 3);
        if (block == null) return;
        tapRatio(block.cx() / VW, block.cy() / VH);
        invalidateOcr();
        sleep(1.2);
        ensurePopup();
    }

    // ==================== 单个任务处理 ====================

    private TaskResult process(TItem item) {
        String mode = chooseMode(item.title);
        long started = System.currentTimeMillis();
        try {
            status("处理任务：" + shortTitle(item.title) + "（" + mode + "）");
            if (item.title.contains("农场百科")) return answerQuiz(item);
            tapRatio(item.rx, item.ry);
            sleep(1.4 + 2.0);

            if (handleLeaveAndExternal()) {
                return new TaskResult(item.title, mode, true, "已确认跳转外部页面并直接返回");
            }

            List<String> textsAfter = texts();
            String joined = String.join(" ", textsAfter);
            Integer countdown = extractCountdown(textsAfter);

            boolean onSearchPage = containsAny(joined, SEARCH_MARKERS);
            if (!onSearchPage) {
                long end = System.currentTimeMillis() + 1800;
                while (System.currentTimeMillis() < end) {
                    if (containsAny(String.join(" ", texts()), SEARCH_MARKERS)) { onSearchPage = true; break; }
                    sleep(0.4);
                }
                if (onSearchPage) {
                    textsAfter = texts();
                    joined = String.join(" ", textsAfter);
                    countdown = extractCountdown(textsAfter);
                }
            }

            if (!onSearchPage && containsAny(item.title, DWELL_KW) && !containsAny(item.title, DWELL_EXCLUDE)) {
                boolean awarded = dwellForReward();
                if (!awarded) {
                    browse(12, mode, false);
                    return new TaskResult(item.title, mode, true, "淘工厂/淘金币停留后浏览兜底");
                }
                return new TaskResult(item.title, mode, true, "停留到账成功");
            }

            if (onSearchPage) {
                clickHistorySearch();
                sleep(2.0);
            } else {
                boolean needSelect = shouldSelectAfterEnter(countdown, textsAfter, 2.0, mode);
                if (needSelect) {
                    double[] card = findContentCard();
                    if (card != null) tapRatio(card[0], card[1]); else tapRatio(0.5, 0.45);
                    sleep(3.0);
                }
            }

            boolean instant = "instant".equals(mode) || containsAny(item.title, INSTANT_KW);
            if (instant) {
                boolean rewarded = waitInstantReward();
                if (!rewarded) {
                    browse(12, mode, false);
                    rewarded = waitInstantReward();
                }
                return new TaskResult(item.title, mode, rewarded, rewarded ? "进入即领奖成功" : "未检测到即时奖励提示（已浏览兜底）");
            }

            Integer ts = parseTitleSeconds(item.title);
            int swipes = browse(ts != null ? ts : 15, mode, false);
            return new TaskResult(item.title, mode, swipes > 0, "已完成浏览，滑动 " + swipes + " 次");
        } catch (StopException se) {
            throw se;
        } catch (Exception e) {
            android.util.Log.e("JdAutoBot", "淘宝农场任务执行异常：" + shortTitle(item.title), e);
            return new TaskResult(item.title, mode, false, "异常: " + e.getMessage());
        } finally {
            android.util.Log.i("JdAutoBot", "[淘宝农场] 任务收尾 " + shortTitle(item.title)
                    + " 耗时 " + ((System.currentTimeMillis() - started) / 1000) + "s");
        }
    }

    /** 农场百科问答：整行进入「答题赚肥料」弹窗，选一个答案领 500 肥料，再回任务面板。 */
    private TaskResult answerQuiz(TItem item) {
        if (!screenHasText(new String[]{"答题赚肥料", "解析"})) {
            tapRatio(item.rx, item.ry);
            sleep(2.5);
        }
        boolean rewarded = false;
        for (int round = 0; round < 3; round++) {
            checkStop();
            String joined = String.join(" ", texts());
            if (joined.contains("肥料已发放") || joined.contains("正确！") || joined.contains("回答正确")) {
                rewarded = true;
                break;
            }
            double[] opt = findQuizOption();
            if (opt == null) break;
            tapRatio(opt[0], opt[1]);
            sleep(2.5);
        }
        ensurePopup();
        return new TaskResult(item.title, "quiz", rewarded,
                rewarded ? "答题得肥料成功" : "未确认答题奖励提示");
    }

    /** 找答题弹窗里的 A./B./C./D. 选项行。 */
    private double[] findQuizOption() {
        for (OcrEngine.Line b : ocrBlocks()) {
            String t = b.text == null ? "" : b.text.trim();
            if (t.matches("^[ABCDＡＢＣＤ][.．、:：].{1,40}")) {
                return new double[]{b.cx() / VW, b.cy() / VH};
            }
        }
        return null;
    }

    private boolean shouldSelectAfterEnter(Integer countdown, List<String> textsAfter, double waited, String mode) {
        if ("none".equals(mode) || "direct".equals(mode)) return false;
        if (countdown != null && countdown > 0) return false;
        if (containsAny(String.join(" ", textsAfter), END_SIGNALS)) return false;
        return waited >= 2.0;
    }

    private double[] findContentCard() {
        List<RawNode> nodes = readTree();
        double bestArea = realW * realH * 0.03;
        double[] best = null;
        for (RawNode n : nodes) {
            if (!n.clickable) continue;
            if (containsAny(n.text, IGNORE_CARD_TEXTS)) continue;
            int area = n.rect.width() * n.rect.height();
            if (area < bestArea) continue;
            if (n.rect.bottom > realH * 0.86 || n.rect.top < realH * 0.1) continue;
            bestArea = area;
            best = new double[]{n.rect.centerX() / (double) realW, n.rect.centerY() / (double) realH};
        }
        return best != null ? best : new double[]{0.5, 0.45};
    }

    private boolean clickHistorySearch() {
        List<RawNode> nodes = readTree();
        Integer labelBottom = null;
        for (RawNode n : nodes) {
            if ("历史搜索".equals(n.text)) { labelBottom = n.rect.bottom; break; }
        }
        if (labelBottom != null) {
            RawNode best = null;
            for (RawNode n : nodes) {
                if (!n.clickable || n.text.isEmpty() || "历史搜索".equals(n.text)) continue;
                if (n.rect.top >= labelBottom && n.rect.top <= labelBottom + realH * (400.0 / VH)) {
                    if (best == null || n.rect.top < best.rect.top) best = n;
                }
            }
            if (best != null) {
                svc.tapReal(best.rect.centerX(), best.rect.centerY());
                return true;
            }
        }
        tapRatio(0.16, 0.24);
        return true;
    }

    private boolean waitInstantReward() {
        long deadline = System.currentTimeMillis() + 8_000L;
        while (System.currentTimeMillis() < deadline) {
            if (screenHasText(INSTANT_MARKERS)) { sleep(1.0); return true; }
            sleep(0.7);
        }
        return false;
    }

    private boolean dwellForReward() {
        long deadline = System.currentTimeMillis() + 25_000L;
        while (System.currentTimeMillis() < deadline) {
            if (screenHasText(INSTANT_MARKERS)) { sleep(1.0); return true; }
            sleep(1.5);
        }
        return false;
    }

    private int browse(int titleSec, String mode, boolean allowExternal) {
        long started = System.currentTimeMillis();
        int swipes = 0;
        int maxSec = titleSec + 15;
        int minSwipes = Math.max(5, titleSec / 3);
        while (swipes < 120) {
            checkStop();
            long elapsedMs = System.currentTimeMillis() - started;
            double elapsedSec = elapsedMs / 1000.0;
            if (elapsedSec >= maxSec && swipes >= minSwipes) break;
            // 电脑截图桥每帧约 3~4 秒，降频 OCR 判定，保证真实滑动次数与停留时长
            boolean checkNow = (swipes == 0 || swipes % 3 == 0 || elapsedSec >= maxSec);
            List<String> t = checkNow ? texts() : new ArrayList<>();
            Integer cd = checkNow ? extractCountdown(t) : null;
            String joined = String.join(" ", t);
            if (checkNow) {
                boolean endSignal = elapsedSec >= 3.0 && containsAny(joined, END_SIGNALS);
                if (elapsedSec >= 3.0 && containsAny(joined, INSTANT_MARKERS)) break;
                if (dismissVideoFloatPopup()) { swipes++; continue; }

                if ("direct".equals(mode) && swipes > 0 && containsAny(joined, LOST_MARKERS)) {
                    goBack();
                    sleep(1.0);
                    return swipes;
                }
                if (swipes > 0 && !allowExternal && !pkg().contains(TB_PKG)) {
                    startApp();
                    sleep(1.2);
                    invalidateOcr();
                    return swipes;
                }
                if (endSignal || (cd != null && cd <= 0)) break;
            }

            long dur = 600 + rng.nextInt(601);
            double margin = 0.12;
            double xr = rng.nextDouble() * (0.12 - 0.05) + 0.05;
            double syR = rng.nextDouble() * ((0.78 - margin * 0.1) - (0.68 - margin * 0.1)) + (0.68 - margin * 0.1);
            double eyR = rng.nextDouble() * ((0.32 + margin * 0.1) - (0.22 + margin * 0.1)) + (0.22 + margin * 0.1);
            double dxR = (rng.nextInt(49) - 24) / (double) realW;
            swipeRatio(xr, syR, Math.max(0.001, Math.min(0.999, xr + dxR)), eyR, dur);
            swipes++;
            sleep(0.8 + rng.nextDouble() * 0.8);
        }
        sleep(1.5);
        return swipes;
    }

    // ==================== 外部任务阶段 ====================

    private boolean handleExternalClickTasks() {
        Set<String> seen = new HashSet<>();
        for (String label : EXT_CLICK_LABELS) {
            if (results.size() >= MAX_TASKS) break;
            OcrEngine.Line block = findActionScrolling(new String[]{label}, BUTTON_TEXTS, false, 12);
            if (block == null) continue;
            String key = label;
            if (seen.contains(key)) continue;
            seen.add(key);
            processExternalClick(label, block.cx() / VW, block.cy() / VH);
            if (!ensurePopup()) return false;
        }
        return true;
    }

    private boolean handleExternalBrowseTasks() {
        Set<String> seen = new HashSet<>();
        for (String label : EXT_BROWSE_LABELS) {
            if (results.size() >= MAX_TASKS) break;
            OcrEngine.Line block = findActionScrolling(new String[]{label}, BUTTON_TEXTS, false, 12);
            if (block == null) continue;
            if (seen.contains(label)) continue;
            seen.add(label);
            processExternal(label, block.cx() / VW, block.cy() / VH);
            if (!ensurePopup()) return false;
        }
        return true;
    }

    private boolean handleExternalRedTasks() {
        Set<String> seen = new HashSet<>();
        for (String label : EXT_RED_LABELS) {
            if (results.size() >= MAX_TASKS) break;
            OcrEngine.Line block = findActionScrolling(new String[]{label}, BUTTON_TEXTS, true, 12);
            if (block == null) continue;
            if (seen.contains(label)) continue;
            seen.add(label);
            processExternal(label, block.cx() / VW, block.cy() / VH);
            if (!ensurePopup()) return false;
        }
        return true;
    }

    private void processExternalClick(String label, double rx, double ry) {
        status("处理外部点击任务：" + label);
        tapRatio(rx, ry);
        invalidateOcr();
        sleep(2.5);
        if (confirmLeaveDialog()) invalidateOcr();
        boolean clicked = false;
        long deadline = System.currentTimeMillis() + 10_000L;
        while (System.currentTimeMillis() < deadline) {
            if (clickOcrText(EXT_CLICK_MARKERS)) { clicked = true; break; }
            sleep(0.8);
        }
        if (clicked) sleep(1.2);
        startApp();
        sleep(1.5);
        invalidateOcr();
        results.add(new TaskResult(label + " | 外部点击进入", "external_click", true, clicked ? "已二次点击" : "未找到二次点击目标"));
    }

    private void processExternal(String label, double rx, double ry) {
        status("处理外部浏览任务：" + label);
        tapRatio(rx, ry);
        invalidateOcr();
        sleep(2.0);
        if (confirmLeaveDialog()) invalidateOcr();
        boolean claimed = false;
        long deadline = System.currentTimeMillis() + 8000L;
        while (System.currentTimeMillis() < deadline) {
            if (clickOcrText(EXT_CLAIM_MARKERS)) { claimed = true; break; }
            sleep(0.8);
            invalidateOcr();
        }
        if (claimed) sleep(1.5);
        browse(15, "external", true);
        startApp();
        sleep(1.5);
        invalidateOcr();
        results.add(new TaskResult(label + " | 外部任务", "external", true, claimed ? "已完成外部浏览" : "已浏览外部页面"));
    }
}
