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

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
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
        Prefs.clearNav(this);
    }
}
