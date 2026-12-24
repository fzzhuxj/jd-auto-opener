package com.jdauto.opener;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

/**
 * 只在「刚打开京东」的 90 秒时间窗内工作，做完两步立刻停工，不干扰日常使用。
 * 阶段 0：跳过开屏广告（若有）→ 点击底部「我的」
 * 阶段 1：在「我的」页面点击「我的京豆 / 京豆」→ 完工退出
 */
public class JdAccessibilityService extends AccessibilityService {

    public static volatile JdAccessibilityService instance;
    public volatile String foregroundPackage = "";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile ForestBot runningBot;
    private volatile TaobaoFarmBot runningTbBot;
    private volatile Thread botThread;

    public boolean isAnyBotRunning() {
        return (runningBot != null && runningBot.isRunning())
                || (runningTbBot != null && runningTbBot.isRunning());
    }

    public void stopAnyBot() {
        synchronized (this) {
            if (runningBot != null) runningBot.requestStop();
            if (runningTbBot != null) runningTbBot.requestStop();
        }
        Prefs.setForestStatus(this, "已收到停止指令，正在收尾退出…");
        Prefs.setTbStatus(this, "已收到停止指令，正在收尾退出…");
    }

    public synchronized void startTaobaoBot() {
        if (isAnyBotRunning()) {
            AppOpener.toast(this, "已有自动任务在运行，请先停止或稍候");
            return;
        }
        if (Build.VERSION.SDK_INT < 30) {
            Prefs.setTbStatus(this, "当前系统低于安卓 11，不支持无障碍后台截图识图");
            AppOpener.toast(this, "芭芭农场识图功能需要安卓 11 及以上系统");
            return;
        }
        TaobaoFarmBot bot = new TaobaoFarmBot(this);
        runningTbBot = bot;
        botThread = new Thread(() -> {
            try {
                bot.run();
            } catch (Throwable t) {
                Prefs.setTbStatus(JdAccessibilityService.this, "淘宝农场任务异常结束：" + t.getMessage());
            } finally {
                runningTbBot = null;
            }
        }, "taobao-farm-thread");
        botThread.start();
    }

    public synchronized void startForestBot() {
        if (isAnyBotRunning()) {
            AppOpener.toast(this, "已有自动任务在运行，请稍候");
            return;
        }
        if (Build.VERSION.SDK_INT < 30) {
            Prefs.setForestStatus(this, "当前系统低于安卓 11，不支持无障碍后台截图识图");
            AppOpener.toast(this, "蚂蚁森林识图功能需要安卓 11 及以上系统");
            return;
        }
        ForestBot bot = new ForestBot(this);
        runningBot = bot;
        botThread = new Thread(() -> {
            try {
                bot.run();
            } catch (Throwable t) {
                Prefs.setForestStatus(JdAccessibilityService.this, "任务异常结束：" + t.getMessage());
            } finally {
                runningBot = null;
            }
        }, "forest-bot-thread");
        botThread.start();
    }

    public synchronized void stopForestBot() {
        if (runningBot != null) {
            runningBot.requestStop();
            Prefs.setForestStatus(this, "已收到停止指令，正在收尾退出…");
        } else {
            AppOpener.toast(this, "当前没有正在运行的森林任务");
        }
    }

    /** 在任意线程调用：截取当前屏幕并转换为普通软件位图（调用方负责 recycle）。 */
    public android.graphics.Bitmap takeScreenshotSync() {
        if (Build.VERSION.SDK_INT < 30) return null;
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final android.graphics.Bitmap[] holder = new android.graphics.Bitmap[1];
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(),
                    new AccessibilityService.TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(ScreenshotResult screenshot) {
                            android.hardware.HardwareBuffer hw = screenshot.getHardwareBuffer();
                            try {
                                android.graphics.Bitmap hwBmp = android.graphics.Bitmap.wrapHardwareBuffer(
                                        hw, screenshot.getColorSpace());
                                if (hwBmp != null) {
                                    holder[0] = hwBmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                                    hwBmp.recycle();
                                }
                            } catch (Exception ignored) {
                            } finally {
                                hw.close();
                                latch.countDown();
                            }
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            latch.countDown();
                        }
                    });
        } catch (Exception e) {
            return null;
        }
        try {
            latch.await(4, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return holder[0];
    }

    public int[] getRealScreenSize() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                android.view.WindowManager wm = (android.view.WindowManager) getSystemService(android.content.Context.WINDOW_SERVICE);
                android.graphics.Rect r = wm.getCurrentWindowMetrics().getBounds();
                return new int[]{r.width(), r.height()};
            } catch (Exception ignored) {
            }
        }
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    public boolean tapReal(float x, float y) {
        Path path = new Path();
        path.moveTo(x, y);
        return dispatchSync(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 80)).build(), 1800);
    }

    public boolean swipeReal(float x1, float y1, float x2, float y2, long durationMs) {
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        return dispatchSync(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, durationMs)).build(),
                durationMs + 1800);
    }

    private boolean dispatchSync(GestureDescription g, long timeoutMs) {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        try {
            boolean ok = dispatchGesture(g, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    latch.countDown();
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    latch.countDown();
                }
            }, null);
            if (!ok) return false;
            latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public boolean pressBack() {
        return performGlobalAction(GLOBAL_ACTION_BACK);
    }

    public AccessibilityNodeInfo rootNode() {
        return getRootInActiveWindow();
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getPackageName() != null && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            foregroundPackage = event.getPackageName().toString();
        }
        String targetPkg = Prefs.getPackageName(this);
        CharSequence pkgCs = event.getPackageName();
        String eventPkg = pkgCs != null ? pkgCs.toString() : "";
        if (!targetPkg.equals(eventPkg)) return;

        long now = System.currentTimeMillis();
        long deadline = Prefs.getNavDeadline(this);
        if (deadline <= 0 || now > deadline) {
            if (deadline != 0) Prefs.clearNav(this);
            return;
        }

        // 两次动作之间至少间隔 1.6 秒，等页面跳转动画完成
        if (now - Prefs.getNavClickAt(this) < 1600L) return;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;

        int phase = Prefs.getNavPhase(this);
        int screenH = getResources().getDisplayMetrics().heightPixels;

        if (phase == 0) {
            // 先尝试跳过开屏广告
            AccessibilityNodeInfo skip = findBestSkipNode(root);
            if (skip != null && clickNode(this, skip)) {
                Prefs.setNavClickAt(this, System.currentTimeMillis());
                return;
            }

            AccessibilityNodeInfo mine = findMineNode(root, screenH);
            if (mine != null && clickNode(this, mine)) {
                Prefs.setNavClickAt(this, System.currentTimeMillis());
                Prefs.setNavPhase(this, 1);
                return;
            }

            // 兜底：连续找不到底部「我的」按钮时，按屏幕右下角比例坐标点（最多 3 次）
            long elapsed = (90_000L - (deadline - now));
            if (elapsed > 5000L && Prefs.getNavFallbacks(this) < 3) {
                Prefs.incNavFallbacks(this);
                tapAtRatio(0.90f, 0.94f);
                Prefs.setNavClickAt(this, System.currentTimeMillis());
                // 点完「我的」后不管有没有成功进入，下一次轮询都会尝试找京豆
                Prefs.setNavPhase(this, 1);
            }
        } else if (phase == 1) {
            AccessibilityNodeInfo bean = findBeanNode(root);
            if (bean != null && clickNode(this, bean)) {
                finishNav("已自动进入我的京豆");
            } else {
                // 可能是刚才「我的」没点成功，退回阶段 0 再找一次底部「我的」（最多回退逻辑由 90 秒截止保护）
                if (deadline - now > 15_000L && Prefs.getNavFallbacks(this) < 4) {
                    AccessibilityNodeInfo mine = findMineNode(root, screenH);
                    if (mine != null) {
                        Prefs.incNavFallbacks(this);
                        if (clickNode(this, mine)) {
                            Prefs.setNavClickAt(this, System.currentTimeMillis());
                            return;
                        }
                    }
                }
            }
        }
    }

    private void finishNav(String msg) {
        Prefs.clearNav(this);
        mainHandler.post(() -> Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
    }

    private static String nodeText(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        String s = t != null ? t.toString().trim() : "";
        if (!s.isEmpty()) return s;
        CharSequence d = n.getContentDescription();
        return d != null ? d.toString().trim() : "";
    }

    /** 在屏幕底部区域找「我的」标签。 */
    private AccessibilityNodeInfo findMineNode(AccessibilityNodeInfo root, int screenH) {
        AccessibilityNodeInfo exact = null;
        AccessibilityNodeInfo fuzzy = null;
        Rect r = new Rect();
        java.util.List<AccessibilityNodeInfo> all = flatten(root);
        for (AccessibilityNodeInfo n : all) {
            String s = nodeText(n);
            n.getBoundsInScreen(r);
            if (r.top < screenH * 0.6f || r.width() <= 0) continue;
            if ("我的".equals(s)) {
                if (exact == null) exact = n;
            } else if (s.startsWith("我的") && s.length() <= 5 && fuzzy == null) {
                fuzzy = n;
            }
        }
        return exact != null ? exact : fuzzy;
    }

    /** 找「我的京豆」/「京豆」入口：优先最短最精确的文字，避免误点长标题。 */
    private AccessibilityNodeInfo findBeanNode(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo best = null;
        int bestLen = Integer.MAX_VALUE;
        for (AccessibilityNodeInfo n : flatten(root)) {
            String s = nodeText(n);
            if (!s.contains("京豆") || s.length() > 12) continue;
            // 排除明显只是数字说明的节点
            if ("京豆".equals(s) || "我的京豆".equals(s)) {
                return n;
            }
            if (s.length() < bestLen) {
                bestLen = s.length();
                best = n;
            }
        }
        return best;
    }

    private AccessibilityNodeInfo findBestSkipNode(AccessibilityNodeInfo root) {
        for (AccessibilityNodeInfo n : flatten(root)) {
            String s = nodeText(n);
            if (s.contains("跳过") && s.length() <= 8) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (r.top < getResources().getDisplayMetrics().heightPixels * 0.3f) {
                    return n;
                }
            }
        }
        return null;
    }

    private java.util.List<AccessibilityNodeInfo> flatten(AccessibilityNodeInfo root) {
        java.util.List<AccessibilityNodeInfo> list = new java.util.ArrayList<>();
        java.util.List<AccessibilityNodeInfo> stack = new java.util.ArrayList<>();
        stack.add(root);
        int guard = 0;
        while (!stack.isEmpty() && guard++ < 800) {
            AccessibilityNodeInfo cur = stack.remove(stack.size() - 1);
            if (cur == null) continue;
            list.add(cur);
            int childCount;
            try {
                childCount = cur.getChildCount();
            } catch (Exception e) {
                continue;
            }
            for (int i = 0; i < childCount && i < 60; i++) {
                AccessibilityNodeInfo child = cur.getChild(i);
                if (child != null) stack.add(child);
            }
        }
        return list;
    }

    /** 优先找可点击的父节点执行点击；没有可点击父节点就点节点中心坐标。 */
    private static boolean clickNode(JdAccessibilityService service, AccessibilityNodeInfo node) {
        Rect nodeRect = new Rect();
        node.getBoundsInScreen(nodeRect);

        AccessibilityNodeInfo cur = node;
        for (int depth = 0; depth < 5 && cur != null; depth++) {
            try {
                if (cur.isClickable() && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
            } catch (Exception ignored) {
            }
            cur = cur.getParent();
        }

        if (nodeRect.width() > 0 && nodeRect.height() > 0) {
            return service.tapPoint(nodeRect.centerX(), nodeRect.centerY());
        }
        return false;
    }

    private void tapAtRatio(float rx, float ry) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        tapPoint(dm.widthPixels * rx, dm.heightPixels * ry);
    }

    private boolean tapPoint(float x, float y) {
        if (Build.VERSION.SDK_INT >= 26) {
            Path path = new Path();
            path.moveTo(x, y);
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, 100))
                    .build();
            try {
                return dispatchGesture(gesture, null, null);
            } catch (Exception e) {
                return false;
            }
        }
        return false;
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        Prefs.clearNav(this);
    }
}
