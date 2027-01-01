package com.jdauto.opener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 移植 jd_miaosha_bean.py：秒杀页「赚更多京豆」任务卡，严格限制在安全浏览范围内。 */
public class JdMiaoshaBot extends BaseTaskBot {
    private static final String JD_PKG = "com.jingdong.app.mall";
    private static final String[] SKIP_KW = {
            "桌面小组件", "下单", "百度", "借款", "贷款", "基金", "金条", "理财", "开卡", "开通",
            // 只排除白条的开通/提额/借款类操作；「逛白条频道页 浏览页面」是纯浏览任务，允许做
            "开白条", "白条提额", "白条借款", "白条取现", "白条开通", "白条申请",
            "玩一玩", "通过1关", "通过一关", "访问互动游戏", "小游戏", "一步两步",
            "盲盒", "游戏", "邀好友", "邀请好友", "挪车", "消消", "掼蛋", "斗地主",
            // 加购/桌面小组件类红线始终生效，即便副标题带「浏览15秒」也不做
            "加购5款商品", "加购5个商品", "加购", "浏览会场并加购", "挑选商品",
            // 用户确认排除：下载京东健康 app 类任务；看病买药频道会跳商品流反复卡住
            "京东健康", "下载京东", "看病买药"
    };
    // 仅在「非浏览15秒」任务上生效：用户已明确放行浏览15秒那几条（点击/选择5个商品 + 浏览15秒）
    private static final String[] SKIP_UNLESS_BROWSE15 = {
            "领券享全场优惠", "浏览优选好物专场", "逛页面浏览商品", "浏览活动页商品",
            "选择5个商品", "选擇5个商品", "5个商品", "5款商品", "选择5", "选擇5", "浏览15秒"
    };
    private static final String[] ALLOW_BROWSE_KW = {
            "浏览页面", "浏览优选", "逛", "看看", "精选", "浏览15秒",
            "逛精选活动", "逛好物京豆", "逛活动领大额京豆", "逛逛PLUS会员中心", "浏览6s"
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
            if (!b.valid()) continue;
            double cx = b.cx(), cy = b.cy();
            if (cx < 0 || cy < 0 || cx > VW || cy > VH) continue;
            String t = b.label.trim();
            if (exact ? t.equals(text) : t.contains(text)) return new Pos(cx, cy);
        }
        return null;
    }

    /** 屏幕 OCR + 可见原生节点合并：浅粉色任务按钮 OCR 偶尔漏读，节点可补齐。 */
    private List<Item> screenItems() {
        List<Item> out = new ArrayList<>(ocr());
        for (Item n : uiNodes()) {
            if (!n.valid()) continue;
            double cx = n.cx(), cy = n.cy();
            if (cx < 0 || cy < 0 || cx > VW || cy > VH) continue;
            out.add(n);
        }
        return out;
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
        List<Item> bs = ocr();
        // 顶部频道栏「秒送 / 特价」；「我的」页里也有「22张秒送」角标，所以限 y<320
        // 只用屏幕 OCR：隐藏节点里残留的首页「秒送」会让秒杀页被误判成首页
        if (findInRect(bs, 300, 650, 150, 320, "秒送") != null
                || findInRect(bs, 0, 300, 150, 320, "特价") != null) return true;
        // 底部「购物车 + 我的」兜底只对首页有效：「我的」页顶部有「客服服务/设置」，必须排除
        if (findInRect(bs, 0, VW, 150, 340, "客服") != null
                || findInRect(bs, 600, VW, 150, 340, "设置") != null) return false;
        Pos cart = findInRect(bs, 780, 1020, 2500, VH, "购物车");
        Pos me = findInRect(bs, 1000, 1200, 2500, VH, "我的");
        return cart != null && me != null && findInRect(bs, 0, 200, 180, 340, "<") == null;
    }

    /** 清栈重开后京东可能停在「我的」等上次 tab：点底部「首页」tab 切回首页。 */
    private boolean ensureHomeTab() {
        for (int k = 0; k < 5; k++) {
            checkStop();
            if (miaoshaIcon() != null) return true;
            Pos tab = findHomeTab();
            if (tab == null) {
                // 页面还在加载，底部 tab 节点还没渲染出来，等一会儿再找
                sleep(1.5);
                continue;
            }
            android.util.Log.i("JdAutoBot", "[秒杀] 切回底部「首页」tab (" + (int) tab.x + "," + (int) tab.y + ")");
            tapV(tab.x, tab.y);
            sleep(2.5);
            if (miaoshaIcon() != null) return true;
        }
        return miaoshaIcon() != null;
    }

    private Pos findHomeTab() {
        for (Item it : uiNodes()) {
            String lb = it.label == null ? "" : it.label.trim();
            String ds = it.desc == null ? "" : it.desc.trim();
            if ((lb.contains("首页") || ds.contains("首页"))
                    && it.cy() > VH * 0.86 && it.cx() < VW * 0.35) {
                return new Pos(it.cx(), it.cy());
            }
        }
        List<Item> bs = ocr();
        return findInRect(bs, 0, 300, VH - 260, VH, "首页");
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

    /** 首页最上方金刚区「秒杀」图标（实测中心约 118,652）；搜索框/商品角标里的「秒杀」不算。 */
    private Pos miaoshaIcon() {
        for (Item it : uiNodes()) {
            if (it.valid() && "秒杀".equals(it.label.trim())
                    && it.cx() >= 40 && it.cx() <= 260
                    && it.cy() >= 540 && it.cy() <= 820) {
                return new Pos(it.cx(), it.cy());
            }
        }
        return null;
    }

    /** 在当前京东首页下拉回顶找金刚区「秒杀」；找不到返回 null，由调用方决定清栈。 */
    private Pos pullToFindMiaosha(int tries) {
        Pos pos = miaoshaIcon();
        for (int w = 0; w < tries && pos == null; w++) {
            // 用户：秒杀图标在首页最上方，看不到就往上翻（下拉把顶部金刚区刷出来）
            swipeV(VW * 0.5, VH * 0.25, VW * 0.5, VH * 0.80, 400);
            sleep(1.2);
            pos = miaoshaIcon();
        }
        return pos;
    }

    private boolean onMiaoshaPage(List<Item> bs) {
        // 只认屏幕 OCR 顶部标题「京东秒杀」：首页促销词/领京豆入口都不能当成已进秒杀页
        return findInRect(bs, 0, 500, 100, 350, "京东秒杀") != null;
    }

    private boolean tapMiaoshaAndVerify(Pos pos) {
        if (pos == null) return false;
        status("【秒杀京豆】点击首页金刚区「秒杀」(" + (int) pos.x + "," + (int) pos.y + ")…");
        tapV(pos.x, pos.y);
        sleep(5.0);
        // 秒杀页 H5 加载偶发慢，轮询 4 次再判定，绝不刚点完就 back 掉
        for (int k = 0; k < 4; k++) {
            checkStop();
            List<Item> bs = ocr();
            if (onMiaoshaPage(bs)) return true;
            sleep(1.5);
        }
        return false;
    }

    private boolean enterMiaosha() {
        // 每次清栈重开京东首页：旧任务栈不显示金刚区「秒杀」，且当前页面靠 OCR 判断不可靠
        for (int i = 0; i < 4; i++) {
            checkStop();
            home();
            sleep(0.8);
            launchPkgClean(JD_PKG);
            sleep(2.0);
            if (!ensurePkgForeground(JD_PKG, 3, 4.0)) {
                android.util.Log.i("JdAutoBot", "[秒杀] 第 " + (i + 1) + " 次清栈后京东未到前台");
                continue;
            }
            // 京东会记住上次的底部 tab：清栈重开后可能落在「我的」，先切回首页
            ensureHomeTab();
            // 清栈重开首页渲染慢（冷启动+开屏/弹窗）：最多等 15 秒，每秒看一次金刚区「秒杀」，
            // 绝不在首页还没渲染完时就判定「没有秒杀图标」并放弃
            Pos pos = null;
            for (int w = 0; w < 15 && pos == null; w++) {
                checkStop();
                sleep(1.0);
                if (w == 5 || w == 10) dismissCouponRetention();
                pos = miaoshaIcon();
            }
            // 还没看到就下拉回顶刷新（用户：秒杀图标在首页最上方，看不到就往上翻）
            if (pos == null) pos = pullToFindMiaosha(4);
            if (pos == null) {
                android.util.Log.i("JdAutoBot", "[秒杀] 第 " + (i + 1) + " 次等待并回顶后首页仍无金刚区「秒杀」");
                continue;
            }
            if (tapMiaoshaAndVerify(pos)) return true;
            android.util.Log.i("JdAutoBot", "[秒杀] 第 " + (i + 1) + " 次点秒杀后未进秒杀页");
        }
        return false;
    }

    private boolean enterBeanCard() {
        for (int i = 0; i < 4; i++) {
            checkStop();
            if (!isJd() && !ensurePkgForeground(JD_PKG, 2, 5.0)) continue;
            dismissCouponRetention();
            List<Item> bs = ocr();
            // 秒杀页 H5 顶部签到卡加载慢：等「赚更多京豆/签到领京豆」出现再点，最多等 8 秒
            for (int w = 0; w < 8; w++) {
                if (findText(bs, "赚更多京豆", false) != null || findText(bs, "签到领京豆", false) != null) break;
                sleep(1.0);
                bs = ocr();
            }
            // 用户明确不做连续打卡/签到：不点「签到领京豆」，直接进「赚更多京豆」任务卡
            Pos p = findText(bs, "赚更多京豆", false);
            // 「赚更多京豆」是图片文字，OCR 偶发漏读；只有确认在秒杀页/签到卡区域才用实测坐标兜底，
            // 否则在商品流里点固定坐标会点进商品页
            boolean cardArea = onMiaoshaPage(bs) || has(bs, "天天领豆") || has(bs, "连签");
            if (p == null && isJd() && !onJdHome() && cardArea) p = new Pos(289, 834);
            if (p != null) {
                status("【秒杀京豆】点击「赚更多京豆」进入天天领豆 (" + (int) p.x + "," + (int) p.y + ")…");
                tapV(p.x, p.y);
                sleep(5);
                if (openTaskPanel()) return true;
                // 点空了或页面还在加载：退回秒杀页再重试，绝不在商品流里继续点固定坐标
                android.util.Log.i("JdAutoBot", "[秒杀] 点「赚更多京豆」后未进面板，第 " + (i + 1) + " 次重试");
                back();
                sleep(1.5);
                continue;
            }
            if (onJdHome()) return false; // 真的退回首页了才停，别再 back 把京东退到桌面
            back();
            sleep(1.5);
        }
        return false;
    }

    private boolean onTaskCard(List<Item> bs) {
        return has(bs, "做任务解锁京豆刮卡") || has(bs, "做任务解锁刮卡") || has(bs, "刮卡次数");
    }

    private long lastPanelTapMs = 0;
    private double lastPanelTapX = -1, lastPanelTapY = -1;

    /** 同一帧 OCR 同时判断标题和动作行，绝不跨帧混用。
     *  主页右侧没有「去浏览 / 去刮卡 / 去完成」，所以同屏 ≥2 个动作行即可确认面板已展开；
     *  横幅被黄色气泡遮挡或 OCR 漏读时用动作行兜底。 */
    private boolean panelVisibleIn(List<Item> bs) {
        List<Row> rows = panelRows(bs);
        return (has(bs, "做任务解锁京豆刮卡") && rows.size() >= 1) || rows.size() >= 2;
    }

    /** 屏幕确实显示任务面板且有动作按钮（背景隐藏节点与首页浮标都不算）。 */
    private boolean panelVisibleOnScreen() {
        List<Item> bs = ocr();
        if (panelVisibleIn(bs)) return true;
        // OCR 偶发返回空时用可见节点兜底，仍在同一帧内判断
        if (bs.isEmpty()) return panelVisibleIn(screenItems());
        StringBuilder dbg = new StringBuilder();
        for (Item b : bs) {
            if (b.cx() > 720 && b.cy() > 900 && b.label.length() <= 10) dbg.append(b.label.trim())
                    .append('@').append((int) b.cx()).append(',').append((int) b.cy()).append(' ');
        }
        android.util.Log.i("JdAutoBot", "[秒杀] 未见面板动作行，右侧=" + dbg
                + " 标题=" + has(bs, "做任务解锁京豆刮卡"));
        return false;
    }

    /** 点击入口后防抖：同一位置 0.8 秒内不重复点，避免面板在开/关之间来回震荡。 */
    private boolean tapPanelEntry(Pos p) {
        long now = System.currentTimeMillis();
        if (now - lastPanelTapMs < 800 && Math.abs(p.x - lastPanelTapX) < 60
                && Math.abs(p.y - lastPanelTapY) < 60) {
            android.util.Log.i("JdAutoBot", "[秒杀] 入口防抖跳过 " + (int) p.x + "," + (int) p.y);
            sleep(0.9);
            return false;
        }
        lastPanelTapMs = now;
        lastPanelTapX = p.x;
        lastPanelTapY = p.y;
        status("【秒杀京豆】打开「做任务解锁京豆刮卡」任务面板…");
        tapV(p.x, p.y);
        sleep(1.2);
        return true;
    }

    /** H5 弹窗从点击到列表渲染完成可能要几秒，轮询最多约 9 秒，直到同帧看到动作按钮。 */
    private boolean waitPanelSettled() {
        for (int k = 0; k < 10; k++) {
            checkStop();
            if (panelVisibleOnScreen()) return true;
            sleep(0.7);
        }
        return false;
    }

    private boolean waitPanelShort() {
        for (int k = 0; k < 2; k++) {
            checkStop();
            if (panelVisibleOnScreen()) return true;
            sleep(0.4);
        }
        return false;
    }

    /** 真正点开「做任务解锁京豆刮卡」弹窗；主页「立即刮卡」由京豆段处理，不能当成面板已就绪。 */
    private boolean openTaskPanel() {
        dismissCouponRetention();
        if (waitPanelSettled()) return true;
        boolean tapped = false;
        for (int i = 0; i < 3; i++) {
            checkStop();
            List<Item> bs = ocr();
            // 「全部任务」是主页右侧确定入口；面板上没有该文字，不会误点
            // 只用屏幕 OCR：隐藏节点里残留的主页入口会把已打开的面板点关
            Pos p = findText(bs, "全部任务", false);
            if (p == null) p = findText(bs, "做任务解锁刮卡", false);
            if (p == null) p = findText(bs, "做任务解锁京豆刮卡", false);
            // 天天领豆页 OCR 漏读入口文字时用实测坐标兜底（y≈1014）
            if (p == null && onTianTianLingDou()) p = new Pos(1118, 1014);
            if (p != null) {
                if (tapPanelEntry(p)) {
                    tapped = true;
                    if (waitPanelSettled()) return true;
                }
            } else if (tapped) {
                // 入口点了以后主页文字被面板遮住，继续等 H5 任务列表渲染，绝不能提前 break
                if (waitPanelSettled()) return true;
            } else {
                break;
            }
        }
        boolean ok = panelVisibleOnScreen();
        android.util.Log.i("JdAutoBot", "[秒杀] openTaskPanel 结束 tapped=" + tapped + " ok=" + ok
                + " rows=" + panelRows(ocr()).size());
        return ok;
    }

    /** 京东首页已无「秒杀」频道入口时的兜底：从底部「我的」→「京豆」进入同一张赚京豆任务卡。 */
    private boolean gotoBeanPage() {
        for (int i = 0; i < 8; i++) {
            checkStop();
            if (!isJd()) {
                if (!ensurePkgForeground(JD_PKG, 1, 4.5)) continue;
                sleep(1.0);
            }
            if (openTaskPanel()) return true;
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
                        if (openTaskPanel()) return true;
                        break;
                    }
                }
                if (!tapped) {
                    status("【秒杀京豆】按我的页固定坐标进入京豆…");
                    tapV(334, 642);
                    sleep(2.5);
                    if (openTaskPanel()) return true;
                }
            }
            back();
            sleep(1.0);
        }
        return false;
    }

    /** 只有「天天领豆」页（秒杀→赚更多京豆落地页）的任务列表才是目标；
     *  京豆主页也有一套「全部任务」，且大多是已刮卡，绝不能混用。 */
    private boolean onTianTianLingDou() {
        List<Item> bs = ocr();
        if (has(bs, "天天领豆") || has(bs, "秒杀-天天刮京豆")) return true;
        Pos p = findText(bs, "全部任务", false);
        if (p != null && p.y >= 1000) return true; // 天天领豆 y≈1014，京豆主页 y≈973
        // 面板展开后遮罩会让 OCR 漏读背景标题，此时已确认在正确链路里
        return panelVisibleIn(bs);
    }

    private boolean restoreCard() {
        for (int i = 0; i < 5; i++) {
            checkStop();
            if (!isJd()) {
                // 外部浏览跳转后不在京东时优先拉回京东，避免在第三方应用里连按返回乱走
                android.util.Log.i("JdAutoBot", "[秒杀] 恢复：不在京东，拉回京东");
                launchPkgClean(JD_PKG);
                sleep(5.5);
                if (!isJd() && !ensurePkgForeground(JD_PKG, 2, 5.0)) continue;
                if (enterMiaosha() && enterBeanCard() && openTaskPanel()) return true;
                continue;
            }
            if (dismissCouponRetention()) continue;
            // 1) 面板已开直接继续
            if (waitPanelShort()) return true;
            // 2) 浏览完成后的「已完成 点击立即返回」浮标：点它直接回任务面板
            List<Item> cur = ocr();
            Pos ret = findText(cur, "点击立即返回", false);
            if (ret != null) {
                tapV(ret.x, ret.y);
                sleep(1.5);
                if (waitPanelShort()) return true;
            }
            // 2.5) 天天领豆主页的「立即刮卡」先刮掉，否则刮卡次数越积越多一直不结算
            for (int s = 0; s < 3; s++) {
                Pos sc = findText(ocr(), "立即刮卡", false);
                if (sc == null) break;
                android.util.Log.i("JdAutoBot", "[秒杀] 恢复：先点立即刮卡 " + (int) sc.x + "," + (int) sc.y);
                tapV(sc.x, sc.y);
                sleep(3.2);
            }
            if (waitPanelShort()) return true;
            cur = ocr();
            // 3) 天天领豆主页：看到「全部任务」直接点它重开面板，绝不按返回键退出去
            Pos entry = findText(cur, "全部任务", false);
            if (entry != null) {
                android.util.Log.i("JdAutoBot", "[秒杀] 恢复：点全部任务 " + (int) entry.x + "," + (int) entry.y);
                if (tapPanelEntry(entry) && waitPanelSettled()) return true;
                sleep(0.8);
                continue;
            }
            // 4) 标题可见但入口漏读：页面可能被滚到商品流，先下拉回顶再找「全部任务」
            if (onTianTianLingDou()) {
                for (int w = 0; w < 2; w++) {
                    swipeV(VW * 0.5, VH * 0.25, VW * 0.5, VH * 0.80, 400);
                    sleep(1.0);
                    Pos e2 = findText(ocr(), "全部任务", false);
                    if (e2 != null && tapPanelEntry(e2) && waitPanelSettled()) return true;
                }
                android.util.Log.i("JdAutoBot", "[秒杀] 恢复：天天领豆回顶后坐标兜底点全部任务");
                if (tapPanelEntry(new Pos(1118, 1014)) && waitPanelSettled()) return true;
                sleep(0.8);
                continue;
            }
            // 5) 已经退到京东首页：再按返回会把京东退回桌面，直接重走金刚区入口
            if (onJdHome()) {
                android.util.Log.i("JdAutoBot", "[秒杀] 恢复：已在京东首页");
                break;
            }
            // 6) 其他落地页：按一次返回逐层退回任务卡
            android.util.Log.i("JdAutoBot", "[秒杀] 恢复：back 第 " + (i + 1) + " 次");
            back();
            sleep(1.2);
        }
        // 只允许回「京东首页→秒杀→赚更多京豆」这条链，绝不回退到京豆页那套不同任务列表
        return enterMiaosha() && enterBeanCard() && openTaskPanel();
    }

    private List<Row> panelRows(List<Item> bs) {
        // 只认任务面板里的动作按钮；主页悬浮「点击领取」不能算任务面板已打开
        String[] acts = {"去刮卡", "去浏览", "去完成", "已刮卡"};
        List<Row> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Item b : bs) {
            if (!b.valid()) continue;
            String t = b.label.trim();
            double cx = b.cx(), cy = b.cy();
            // 只认面板列表区（y>=1450）的右侧按钮；主页任务卡「待刮卡+1」(y≈735) 不是动作行
            if (cx < VW * 0.60 || cx > VW || cy < 1450 || cy > VH || t.length() > 14) continue;
            // 收集本行左侧所有文字（标题+副标题），行距约 210，±120 不会串到相邻行；
            // 任务名 OCR 会读花，排除词（加购5款商品/浏览15秒/选择5个商品）在副标题里必须一起带上
            List<Item> near = new ArrayList<>();
            for (Item x : bs) {
                if (x.x2 < b.x1 - 30 && Math.abs(x.cy() - cy) <= 120) near.add(x);
            }
            Collections.sort(near, (p, q) -> Double.compare(p.cy(), q.cy()));
            StringBuilder names = new StringBuilder();
            for (Item x : near) {
                if (names.length() > 0) names.append(" ");
                names.append(x.label);
            }
            String act = null;
            for (String a : acts) if (t.contains(a)) { act = a; break; }
            // OCR 偶发把「去浏览」读成「去测览/去流览」，只容错「去X」短文案，绝不把「待刮卡+1」当动作
            if (act == null && t.length() <= 6 && t.startsWith("去")) {
                if (t.contains("浏览")) act = "去浏览";
                else if (t.contains("刮卡")) act = "去刮卡";
            }
            // OCR 偶发把「去浏览」读成「云闪见」等完全不相干的短词（如首行「双签领豆」）：
            // 若左侧确实是任务副标题（浏览页面/浏览6s/刮卡+1次），右侧又不是商品流词，按「去浏览?」兼容处理
            if (act == null && t.length() >= 2 && t.length() <= 5
                    && !t.contains("已") && !t.contains("抢") && !t.contains("拍")
                    && !t.contains("¥") && !t.contains("折") && !t.contains("付") && !t.contains("元")) {
                String nt = names.toString();
                if (nt.contains("刮卡+1次") || nt.contains("浏览页面") || nt.contains("浏览6s")) {
                    act = "去浏览?";
                }
            }
            if (act == null) continue;
            String posKey = act + "@" + ((int) cx / 45) + "," + ((int) cy / 45);
            if (!seen.add(posKey)) continue;
            rows.add(new Row(names.toString(), act, cx, cy));
        }
        Collections.sort(rows, (a, b) -> Double.compare(a.y, b.y));
        return rows;
    }

    /** 任务名归一化：去掉空格和「(0/4)」进度，避免 OCR 轻微波动导致同一项重复做。 */
    private String taskKey(String name) {
        String s = name.replace(" ", "").replaceAll("[（(]\\d+/\\d+[）)]", "");
        return s.length() > 14 ? s.substring(0, 14) : s;
    }

    /** 去重键带上动作：同一任务从「去浏览」变成「去刮卡」后要继续做，不能按名字一刀切挡掉。 */
    private String doneKey(Row r) {
        return r.act + "|" + taskKey(r.name);
    }

    /** 绝对红线：支付/下单/金融/游戏，即便按钮是「去浏览/去刮卡」也绝不碰。 */
    private static final String[] SKIP_HARD = {
            "下单", "付款", "支付", "充值", "借款", "贷款", "基金", "金条", "理财", "开卡", "开通",
            "开白条", "白条提额", "白条借款", "白条取现", "白条开通", "白条申请",
            "玩一玩", "通过1关", "通过一关", "访问互动游戏", "小游戏", "一步两步",
            "盲盒", "游戏", "邀好友", "邀请好友", "挪车", "消消", "掼蛋", "斗地主"
    };

    /** 用户要求：当前面板所有「去浏览」「去刮卡」按钮任务都必须完成；只有绝对红线才拦。 */
    private static boolean isBrowseOrScratchAct(String act) {
        return "去浏览".equals(act) || "去浏览?".equals(act) || "去刮卡".equals(act);
    }

    /** 需要点开多个商品的任务（含浏览15秒 / 点击5个商品 / 选择5个商品 / 加购5个商品）。 */
    private static boolean isProductClickTask(String name) {
        return name != null && (name.contains("浏览15秒") || name.contains("5个商品")
                || name.contains("5款商品") || name.contains("5个品"));
    }

    private static boolean shouldSkipRow(Row r) {
        if (r == null || r.name == null) return true;
        if (containsAny(r.name, SKIP_HARD) || containsAny(r.act, SKIP_HARD)) return true;
        if (isBrowseOrScratchAct(r.act)) return false;
        return containsAny(r.name, SKIP_KW) || containsAny(r.name, SKIP_UNLESS_BROWSE15);
    }

    /** 安全边界：只做明确的「去浏览 / 去刮卡」，「去完成」几乎都是小游戏/邀请/下单，一律不碰。 */
    private List<Row> todoFrom(List<Row> rows, Set<String> doneNames) {
        List<Row> todo = new ArrayList<>();
        for (Row r : rows) {
            if (shouldSkipRow(r)) continue;
            if (("去浏览".equals(r.act) || "去刮卡".equals(r.act) || "去浏览?".equals(r.act))
                    && !doneNames.contains(doneKey(r))) todo.add(r);
        }
        return todo;
    }

    private String statStr() {
        return "浏览 " + statBrowse + "，刮卡 " + statScratch + "，跳过 " + statSkip;
    }

    /** 「继续浏览N秒」倒计时页：只停留并温和滑动商品流，绝不点进商品详情打断计时。 */
    private void browseTimerLanding() {
        status("【秒杀京豆】检测到「继续浏览N秒」倒计时页，改为停留浏览…");
        long deadline = System.currentTimeMillis() + 23_000L;
        int swipes = 0;
        while (System.currentTimeMillis() < deadline) {
            checkStop();
            String ct = joinAll(ocr());
            if (ct.contains("已完成") || ct.contains("点击立即返回") || ct.contains("任务完成")) {
                sleep(1.0);
                break;
            }
            swipeV(VW * 0.5, VH * 0.72, VW * 0.5, VH * 0.48, 420);
            swipes++;
            sleep(2.2);
        }
        status("【秒杀京豆】倒计时浏览结束，滑动 " + swipes + " 次");
    }

    /** 「点击/选择5个商品且浏览15秒」落地页：先区分倒计时浏览与多商品点击两类。 */
    private void browse15Landing(String taskName) {
        String first = joinAll(ocr());
        // 「浏览页面挑选商品」落地页是「继续浏览N秒」倒计时，提示可能一闪而过，按任务名直接判定
        if ((taskName != null && taskName.contains("浏览页面挑选商品"))
                || first.contains("继续浏览") || first.contains("浏览倒计时")) {
            browseTimerLanding();
            return;
        }
        status("【秒杀京豆】浏览15秒任务，开始商品浏览…");
        long deadline = System.currentTimeMillis() + 20_000L;
        int tapped = 0, swipes = 0;
        Set<String> clickedTitles = new HashSet<>();
        while (System.currentTimeMillis() < deadline) {
            checkStop();
            List<Item> cur = ocr();
            String ct = joinAll(cur);
            if (ct.contains("任务完成") || ct.contains("浏览完成") || ct.contains("已完成")) {
                sleep(1.0);
                break;
            }
            if (tapped < 5) {
                Item card = findProductCard(cur, clickedTitles);
                if (card != null) {
                    clickedTitles.add(card.label.trim());
                    tapped++;
                    status("【秒杀京豆】浏览15秒：点开第 " + tapped + " 个商品");
                    tapV(card.cx(), card.cy());
                    sleep(2.6);
                    back();
                    sleep(0.7);
                    // 若还停在商品详情页，再按一次返回，确保后续点到的是列表里的不同商品
                    String backText = joinAll(ocr());
                    if (containsAny(backText, "立即购买", "加入购物车", "到手价", "查看详情")) {
                        back();
                        sleep(0.7);
                    }
                    swipeV(VW * 0.5, VH * 0.72, VW * 0.5, VH * 0.52, 380);
                    sleep(0.5);
                    continue;
                }
            }
            swipeV(VW * 0.5, VH * 0.80, VW * 0.5, VH * 0.48, 420);
            swipes++;
            sleep(1.2);
        }
        status("【秒杀京豆】浏览15秒结束：点开 " + tapped + " 个不同商品，滑动 " + swipes + " 次");
    }

    private Item findProductCard(List<Item> bs, Set<String> clicked) {
        String[] ban = {"加购", "购物车", "购买", "立即", "抢购", "抢", "¥", "￥", "元", "折",
                "券", "支付", "下单", "领", "刮卡", "浏览", "秒杀", "签到", "登录", "搜索",
                "首页", "返回", "我的", "关注", "分享", "排序", "评价", "详情", "客服",
                "已选", "规格", "配送", "满", "减", "包邮", "限时", "兑", "赚"};
        for (Item b : bs) {
            if (!b.valid()) continue;
            String t = b.label.trim();
            if (t.length() < 5 || t.length() > 60) continue;
            if (clicked.contains(t)) continue;
            if (b.cx() < 120 || b.cx() > VW - 120 || b.cy() < 900 || b.cy() > VH - 400) continue;
            if (containsAny(t, ban)) continue;
            return b;
        }
        return null;
    }

    @Override
    protected int runCode() {
        if (isSecurityCheck()) { status("【秒杀京豆】遇到京东安全验证，请先手动完成验证"); return 2; }
        status("【秒杀京豆】进入秒杀 - 赚更多京豆任务卡…");
        boolean cardReady = enterMiaosha() && enterBeanCard();
        if (!cardReady) {
            status("【秒杀京豆】秒杀链路入口不可用，跳过本段（不回退到京豆页列表）");
            return 1;
        }
        if (!onTianTianLingDou() && !panelVisibleOnScreen()) {
            status("【秒杀京豆】不在天天领豆页，跳过本段");
            return 1;
        }
        if (!openTaskPanel()) {
            status("【秒杀京豆】秒杀任务面板未打开，跳过本段");
            return 1;
        }
        // 面板是 H5 弹窗，刚点开有加载动画，等稳定后复核一次再进入循环
        sleep(1.8);
        if (!openTaskPanel()) {
            status("【秒杀京豆】任务面板加载后消失，跳过本段");
            return 1;
        }
        status("【秒杀京豆】已进入任务卡，开始处理");

        Set<String> doneNames = new HashSet<>();
        Map<String, Integer> retryCount = new HashMap<>();
        for (int rnd = 0; rnd < maxRounds; rnd++) {
            checkStop();
            if (!isJd() && !restoreCard()) { status("【秒杀京豆】不在京东且恢复任务卡失败，结束本段"); return 1; }
            if (isSecurityCheck()) { status("【秒杀京豆】遇到京东安全验证，停止本段"); return 2; }
            // 浏览解锁的刮卡次数会在主页变成「立即刮卡」，先刮掉再继续面板里的任务
            int scratched = 0;
            for (int s = 0; s < 3; s++) {
                Pos sc = findText(ocr(), "立即刮卡", false);
                if (sc == null) break;
                status("【秒杀京豆】点击主页「立即刮卡」…");
                tapV(sc.x, sc.y);
                sleep(3.2);
                statScratch++;
                scratched++;
            }
            if (scratched > 0) status("【秒杀京豆】刮开 " + scratched + " 张卡");
            // 每轮只取一次 OCR 帧，标题和动作行必须在同一帧里出现
            List<Item> frame = ocr();
            if (!panelVisibleIn(frame)) {
                sleep(1.2);
                frame = ocr();
            }
            if (!panelVisibleIn(frame)) {
                if (!restoreCard()) {
                    status("【秒杀京豆】离开任务面板且恢复失败，结束本段（" + statStr() + "）");
                    return 1;
                }
                frame = ocr();
            }
            List<Row> todo = todoFrom(panelRows(frame), doneNames);
            if (todo.isEmpty()) {
                // 面板是 H5 弹窗，会记住上次滚动位置，打开时不一定在顶部：
                // 先滑回顶部再从上往下翻，否则只往下翻会漏掉上方没做的任务（如「双签领豆」）
                String upSig = "";
                for (int t = 0; t < 6; t++) {
                    checkStop();
                    swipeV(VW * 0.5, VH * 0.58, VW * 0.5, VH * 0.86, 450);
                    sleep(0.9);
                    frame = ocr();
                    if (!panelVisibleIn(frame)) break;
                    List<Row> upTodo = todoFrom(panelRows(frame), doneNames);
                    if (!upTodo.isEmpty()) { todo = upTodo; break; }
                    String us = joinAll(frame);
                    if (us.equals(upSig)) break; // 画面不变说明已到顶
                    upSig = us;
                }
            }
            if (todo.isEmpty()) {
                // 面板内一路往下翻，绝不点「全部任务」把列表滚回顶部；连续 3 次画面不变才算到底
                String prevSig = "";
                int sameBottom = 0;
                int recoveries = 0;
                for (int k = 0; k < 18 && todo.isEmpty(); k++) {
                    // 每翻一屏先确认面板还在，避免在天天领豆主页商品流上盲目空翻
                    if (!panelVisibleIn(frame)) {
                        if (recoveries++ >= 2 || !restoreCard()) break;
                        frame = ocr();
                        todo = todoFrom(panelRows(frame), doneNames);
                        if (!todo.isEmpty()) break;
                        if (!panelVisibleIn(frame)) break;
                        k = -1; // 面板重开回到顶部，从第一屏重新翻
                        continue;
                    }
                    // 手势只在面板内部滑动，不跨出弹窗顶部，避免把 H5 弹窗拉关
                    swipeV(VW * 0.5, VH * 0.85, VW * 0.5, VH * 0.56, 450);
                    sleep(1.2);
                    frame = ocr();
                    List<Row> rows = panelRows(frame);
                    todo = todoFrom(rows, doneNames);
                    StringBuilder dbg = new StringBuilder();
                    for (Item b : frame) {
                        if (b.cx() > 850 && b.cy() > 900 && b.label.length() <= 8)
                            dbg.append(b.label.trim()).append('@').append((int) b.cx())
                                    .append(',').append((int) b.cy()).append(' ');
                    }
                    android.util.Log.i("JdAutoBot", "[秒杀] 翻页 k=" + k + " 行=" + rows.size()
                            + " 待办=" + todo.size() + " 右侧=" + dbg);
                    String sig = joinAll(frame);
                    if (sig.equals(prevSig)) sameBottom++;
                    else sameBottom = 0;
                    prevSig = sig;
                    if (sameBottom >= 2 && todo.isEmpty()) break;
                }
                if (todo.isEmpty()) {
                    status("【秒杀京豆】已翻到面板底部，无待办任务，完成（" + statStr() + "）");
                    return 0;
                }
            }

            Row r = todo.get(0);
            String shortName = r.name.substring(0, Math.min(20, r.name.length()));
            if (shouldSkipRow(r)) {
                status("【秒杀京豆】安全边界跳过：" + shortName);
                if (!r.name.isEmpty()) doneNames.add(doneKey(r));
                statSkip++;
                continue;
            }

            status("【秒杀京豆】第 " + (rnd + 1) + " 轮 [" + r.act + "] " + shortName);
            tapV(r.x, r.y);
            if ("去浏览".equals(r.act) || "去浏览?".equals(r.act)) {
                statBrowse++;
                sleep(2.5);
                // 读花按钮也可能是「去刮卡」：若落地直接出现「立即刮卡」就先刮掉
                if ("去浏览?".equals(r.act)) {
                    Pos sc = findText(ocr(), "立即刮卡", false);
                    if (sc != null) {
                        status("【秒杀京豆】读花按钮进入刮卡…");
                        tapV(sc.x, sc.y);
                        sleep(2.5);
                        statScratch++;
                    }
                }
                // 「双签领豆」等落地页会弹「恭喜您获得…礼包 / 立即领取」，必须点掉才解锁刮卡次数
                for (int k = 0; k < 3; k++) {
                    List<Item> cur = ocr();
                    String ct = joinAll(cur);
                    if (ct.contains("恭喜您获得") || ct.contains("双签礼包") || ct.contains("您已领取")) {
                        Pos claim = findText(cur, "立即领取", false);
                        if (claim != null) {
                            status("【秒杀京豆】领取落地页礼包…");
                            tapV(claim.x, claim.y);
                            sleep(1.8);
                            continue;
                        }
                        // 结果弹窗只点底部关闭叉或按返回，不点里面的引流红按钮
                        Pos close = findText(cur, "×", true);
                        if (close == null) close = findText(uiNodes(), "×", true);
                        if (close != null) { tapV(close.x, close.y); sleep(1.0); }
                        else { back(); sleep(1.0); }
                    }
                    break;
                }
                if (isProductClickTask(r.name)) browse15Landing(r.name);
                else sleep(6.5);
            } else if ("去刮卡".equals(r.act)) {
                statScratch++;
                sleep(2.0);
                // 新版「天天刮京豆」点「立即刮卡」即出结果卡，不需旧版固定滑动
                Pos p = findText(ocr(), "立即刮卡", false);
                if (p == null) p = findText(uiNodes(), "立即刮卡", false);
                if (p != null) {
                    tapV(p.x, p.y);
                    sleep(2.5);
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
            if (has(bs, "全部任务") && panelRows(bs).isEmpty()) {
                Pos p = findText(bs, "全部任务", true);
                if (p != null && tapPanelEntry(p)) { /* 已等待面板展开 */ }
            }
            if (!r.name.isEmpty()) {
                // 带 (x/y) 进度的「去浏览」任务没推进就不能当成已完成，允许重试，最多 5 次防死循环
                boolean counted = r.name.matches(".*[（(]\\d+\\s*/\\s*\\d+[）)].*");
                if (!counted) {
                    doneNames.add(doneKey(r));
                } else {
                    int tries = retryCount.getOrDefault(doneKey(r), 0) + 1;
                    retryCount.put(doneKey(r), tries);
                    if (tries >= 5) doneNames.add(doneKey(r));
                }
            }
        }
        status("【秒杀京豆】达到最大轮数，结束（" + statStr() + "）");
        return 0;
    }
}
