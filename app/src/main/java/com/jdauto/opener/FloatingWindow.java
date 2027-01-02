package com.jdauto.opener;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 运行时悬浮窗：默认缩成右边缘小胶囊，点一下展开状态与「暂停/继续」「停止」按钮。
 * 「暂停」临时停住不退出、「继续」接着跑；「停止」彻底终止任务并收尾，
 * 避免用户上滑强杀 App 导致系统把无障碍服务一并关掉。
 */
public class FloatingWindow {
    private static FloatingWindow instance;
    private final Context appCtx;
    private WindowManager wm;
    private View view;
    private WindowManager.LayoutParams lp;
    private TextView statusTv;
    private TextView pillTv;
    private Button pauseBtn;
    private Button stopBtn;
    private LinearLayout detailRow;
    private volatile boolean paused = false;
    private volatile boolean expanded = false;
    private long lastStatusAt = 0L;
    private String lastStatusText = "运行中…";
    private static long lastWarnAt = 0L;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable autoFold = () -> setExpanded(false);

    public static boolean canDraw(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return Settings.canDrawOverlays(ctx);
        } catch (Exception e) {
            return false;
        }
    }

    public static void requestPermission(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + ctx.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception ignored) {
            try {
                ctx.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Exception e) {
                Toast.makeText(ctx, "请到 设置 → 应用 → " + ctx.getPackageName() + " → 悬浮窗 手动开启", Toast.LENGTH_LONG).show();
            }
        }
    }

    private FloatingWindow(Context ctx) {
        appCtx = ctx.getApplicationContext();
    }

    public static synchronized FloatingWindow get(Context ctx) {
        if (instance == null) instance = new FloatingWindow(ctx);
        return instance;
    }

    public synchronized void show(String initial) {
        if (!canDraw(appCtx)) {
            long now = System.currentTimeMillis();
            if (now - lastWarnAt > 20_000L) {
                lastWarnAt = now;
                Toast.makeText(appCtx, "悬浮窗权限未开启，点主界面「权限设置 → 悬浮窗权限」开启后重启任务", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (view != null) { update(initial); return; }
        paused = false;
        expanded = false;
        lastStatusText = initial == null ? "运行中…" : initial;
        wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);

        LinearLayout root = new LinearLayout(appCtx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(7), dp(5), dp(7), dp(5));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#D91F2937"));
        bg.setCornerRadius(dp(12));
        root.setBackground(bg);

        // 折叠小胶囊：只显示简短状态，点一下展开
        pillTv = new TextView(appCtx);
        pillTv.setText("▶ 点开");
        pillTv.setTextColor(Color.WHITE);
        pillTv.setTextSize(11);
        pillTv.setPadding(dp(4), dp(2), dp(4), dp(2));
        pillTv.setMaxLines(1);
        root.addView(pillTv);

        detailRow = new LinearLayout(appCtx);
        detailRow.setMinimumWidth(dp(150));
        detailRow.setOrientation(LinearLayout.VERTICAL);
        detailRow.setVisibility(View.GONE);
        detailRow.setPadding(0, dp(4), 0, 0);

        statusTv = new TextView(appCtx);
        statusTv.setText(lastStatusText);
        statusTv.setTextColor(Color.WHITE);
        statusTv.setTextSize(11);
        statusTv.setMaxLines(2);
        detailRow.addView(statusTv);

        LinearLayout btnRow = new LinearLayout(appCtx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(5), 0, 0);

        pauseBtn = makeBtn("暂停", "#F59E0B");
        pauseBtn.setOnClickListener(v -> togglePause());
        btnRow.addView(pauseBtn);

        stopBtn = makeBtn("停止", "#DC2626");
        stopBtn.setOnClickListener(v -> stopAll());
        btnRow.addView(stopBtn);

        Button foldBtn = makeBtn("收起", "#374151");
        foldBtn.setOnClickListener(v -> setExpanded(false));
        btnRow.addView(foldBtn);

        detailRow.addView(btnRow);
        root.addView(detailRow);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        // 紧贴右上角状态栏下方，远离各应用顶部按钮(y>=330)与任务按钮(y>=1400)
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = -dp(2);
        lp.y = dp(44);

        root.setOnTouchListener(new View.OnTouchListener() {
            int ix, iy; float tx, ty; boolean moved;
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        ix = lp.x; iy = lp.y; tx = e.getRawX(); ty = e.getRawY(); moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(e.getRawX() - tx) > 8 || Math.abs(e.getRawY() - ty) > 8) moved = true;
                        if (moved) {
                            lp.x = ix + (int) (e.getRawX() - tx);
                            lp.y = iy + (int) (e.getRawY() - ty);
                            try { wm.updateViewLayout(view, lp); } catch (Exception ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved && !expanded) setExpanded(true);
                        return true;
                }
                return false;
            }
        });

        view = root;
        try { wm.addView(view, lp); }
        catch (Exception ignored) { view = null; statusTv = null; pillTv = null; pauseBtn = null; stopBtn = null; detailRow = null; }
    }

    private synchronized void setExpanded(boolean on) {
        if (detailRow == null) return;
        expanded = on;
        uiHandler.removeCallbacks(autoFold);
        if (on) uiHandler.postDelayed(autoFold, 12_000L);
        detailRow.setVisibility(on ? View.VISIBLE : View.GONE);
        if (pillTv != null) pillTv.setText(on ? "▼ 收起" : (paused ? "⏸ 已暂停·点开继续" : "▶ 点开"));
        if (on && statusTv != null) statusTv.setText(lastStatusText);
        if (view != null && wm != null) {
            try { wm.updateViewLayout(view, lp); } catch (Exception ignored) {}
        }
    }

    /** 延迟到主线程执行 UI 更新前先确认浮窗还在，避免 hide() 后回调触发空指针崩溃。 */
    private void postText(final TextView target, final String text) {
        if (target == null || view == null) return;
        try {
            target.post(() -> {
                if (view == null || (target != statusTv && target != pillTv && target != pauseBtn)) return;
                try { target.setText(text); } catch (Exception ignored) {}
            });
        } catch (Exception ignored) {}
    }

    public synchronized void update(String text) {
        lastStatusText = text == null ? "" : text;
        lastStatusAt = System.currentTimeMillis();
        final TextView tv = statusTv;
        if (tv != null && expanded) {
            postText(tv, lastStatusText);
        }
    }

    /** 心跳调用：超过 90 秒状态没变化就提示「可能卡住」，方便用户判断。 */
    public synchronized void heartbeat(String fallback) {
        if (view == null) return;
        if (System.currentTimeMillis() - lastStatusAt > 90_000L) {
            String tip = "⚠ 可能卡住 · " + (fallback == null ? "点开看状态" : fallback);
            postText(statusTv, tip);
            if (!expanded) postText(pillTv, "⚠ 可能卡住 · 点开");
        }
    }

    public synchronized boolean isVisible() { return view != null; }

    public synchronized void hide() {
        uiHandler.removeCallbacksAndMessages(null);
        if (view != null && wm != null) {
            try { wm.removeView(view); } catch (Exception ignored) {}
        }
        view = null; statusTv = null; pillTv = null; pauseBtn = null; stopBtn = null; detailRow = null;
        paused = false; expanded = false;
    }

    /** 点一下立即暂停，再点「继续」立即恢复（按用户要求去掉二次确认）。 */
    private void togglePause() {
        JdAccessibilityService svc = JdAccessibilityService.instance;
        boolean nowPaused = svc != null ? svc.isJobPaused() : !paused;
        if (nowPaused) {
            if (svc != null) svc.resumeJob();
            paused = false;
            if (pauseBtn != null) pauseBtn.setText("暂停");
        } else {
            if (svc != null) svc.pauseJob();
            paused = true;
            if (pauseBtn != null) pauseBtn.setText("继续");
        }
        setExpanded(false);
    }

    /** 「停止」：彻底终止全部任务，不用上滑强杀 App，从而保住无障碍服务不被系统重置。 */
    private void stopAll() {
        JdAccessibilityService svc = JdAccessibilityService.instance;
        if (svc != null) svc.stopAnyBot();
        paused = false;
        if (pauseBtn != null) pauseBtn.setText("暂停");
        update("⏹ 已完全停止任务");
        postText(pillTv, "⏹ 已停止");
        uiHandler.postDelayed(this::hide, 1500L);
    }

    /** 来电自动暂停/恢复时同步浮窗按钮与胶囊文案，保证显示和实际状态一致。 */
    public synchronized void syncPause(boolean on, String pillHint) {
        paused = on;
        postText(pauseBtn, on ? "继续" : "暂停");
        postText(pillTv, expanded ? "▼ 收起" : (on ? (pillHint == null ? "⏸ 已暂停·点开继续" : pillHint) : "▶ 点开"));
        if (expanded) postText(statusTv, lastStatusText);
    }

    private Button makeBtn(String label, String hex) {
        Button b = new Button(appCtx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(11);
        b.setPadding(dp(8), dp(2), dp(8), dp(2));
        b.setMinHeight(0); b.setMinimumHeight(0);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor(hex));
        g.setCornerRadius(dp(6));
        b.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * appCtx.getResources().getDisplayMetrics().density);
    }
}
