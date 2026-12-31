package com.jdauto.opener;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** 从 GitHub Release 检查新版本并下载安装同签名 APK。 */
public class Updater {
    private static final String API = "https://api.github.com/repos/fzzhuxj/jd-auto-opener/releases/latest";

    public static class Info {
        public String version;
        public String downloadUrl;
        public String pageUrl;
    }

    public interface Callback {
        void onCheck(Info info, String err);      // info=null 表示已是最新
        void onProgress(int percent);
        void onReady(Uri uri, String err);
    }

    public static void check(Context ctx, Callback cb) {
        final Handler ui = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Info info = null;
            String err = null;
            try {
                String json = get(API);
                JSONObject o = new JSONObject(json);
                String tag = o.optString("tag_name", "");
                String ver = tag.replaceFirst("^v", "").trim();
                String local = localVersion(ctx);
                if (ver.isEmpty()) throw new Exception("版本号为空");
                if (compare(ver, local) > 0) {
                    info = new Info();
                    info.version = ver;
                    info.pageUrl = o.optString("html_url", "");
                    JSONArray assets = o.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.getJSONObject(i);
                            String name = a.optString("name", "");
                            if (name.toLowerCase().endsWith(".apk")) {
                                info.downloadUrl = a.optString("browser_download_url", "");
                                break;
                            }
                        }
                    }
                    if (info.downloadUrl == null || info.downloadUrl.isEmpty()) {
                        err = "新版本没有 APK 附件";
                        info = null;
                    }
                }
            } catch (Exception e) {
                err = "检查更新失败：" + e.getMessage();
            }
            final Info fInfo = info;
            final String fErr = err;
            ui.post(() -> cb.onCheck(fInfo, fErr));
        }, "jdauto-update-check").start();
    }

    public static void downloadAndInstall(Context ctx, Info info, Callback cb) {
        final Handler ui = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String err = null;
            File out = new File(ctx.getCacheDir(), "update.apk");
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(info.downloadUrl).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("User-Agent", "jd-auto-opener");
                conn.setInstanceFollowRedirects(true);
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
                int total = conn.getContentLength();
                try (InputStream in = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(out)) {
                    byte[] buf = new byte[16384];
                    int n, done = 0, lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            int pct = (int) (done * 100L / total);
                            if (pct != lastPct && pct % 5 == 0) {
                                lastPct = pct;
                                ui.post(() -> cb.onProgress(pct));
                            }
                        }
                    }
                }
                if (out.length() < 1_000_000L) throw new Exception("下载文件过小");
                ui.post(() -> cb.onProgress(100));
            } catch (Exception e) {
                err = "下载失败：" + e.getMessage();
                out.delete();
            }
            final String fErr = err;
            ui.post(() -> {
                if (fErr != null) { cb.onReady(null, fErr); return; }
                try {
                    Uri uri = Uri.parse("content://" + ctx.getPackageName() + ".updateprovider/update.apk");
                    for (String pkg : new String[]{"com.android.packageinstaller", "com.google.android.packageinstaller"}) {
                        try { ctx.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
                    }
                    cb.onReady(uri, null);
                } catch (Exception e) {
                    cb.onReady(null, "安装准备失败：" + e.getMessage());
                }
            });
        }, "jdauto-update-dl").start();
    }

    public static String localVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName == null ? "0" : pi.versionName;
        } catch (Exception e) {
            return "0";
        }
    }

    private static String get(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", "jd-auto-opener");
        conn.setInstanceFollowRedirects(true);
        int code = conn.getResponseCode();
        if (code != 200) throw new Exception("HTTP " + code);
        try (InputStream in = conn.getInputStream()) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        }
    }

    private static int[] parse(String v) {
        String s = v.replaceFirst("^v", "").replaceAll("[^0-9.]", "");
        String[] parts = s.split("\\.");
        int[] out = new int[Math.max(parts.length, 3)];
        for (int i = 0; i < parts.length && i < out.length; i++) {
            try { out[i] = Integer.parseInt(parts[i]); } catch (Exception ignored) {}
        }
        return out;
    }

    private static int compare(String a, String b) {
        int[] x = parse(a), y = parse(b);
        int len = Math.max(x.length, y.length);
        for (int i = 0; i < len; i++) {
            int d = x[i] - y[i];
            if (d != 0) return d > 0 ? 1 : -1;
        }
        return 0;
    }
}
