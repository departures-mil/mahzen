package com.mahzen.app;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mahzen Android shell (native version 2).
 *
 * The whole application is one HTML page. The shell serves it from
 *   https://appassets.androidplatform.net/index.html
 * and picks the newest of two copies:
 *   - assets/index.html                     (built into this APK)
 *   - filesDir/guncelleme/index.html        (downloaded by the in-app updater; version in surum.txt)
 *
 * The page talks to the shell through window.Android (see Bridge below).  The contract is the one
 * the page expects: nativeVersion, saveUpdate, restartApp, openUrl, copyText, saveFile, notify.
 */
public class MainActivity extends Activity {
    static final String HOST = "appassets.androidplatform.net";
    static final String APP_URL = "https://" + HOST + "/index.html";
    static final String NATIVE_VERSION = "3";
    static final String CHANNEL = "mahzen_updates";
    static final int REQ_FILES = 11, REQ_PERM_GEO = 12, REQ_PERM_NOTIFY = 13, REQ_PERM_STORAGE = 14, REQ_PERM_CAM = 15;
    android.webkit.PermissionRequest camReq = null;

    void lanCb(String cb, String json) {
        String js = "window.__lanCb && window.__lanCb(" + org.json.JSONObject.quote(cb) + "," + org.json.JSONObject.quote(json) + ")";
        ui.post(() -> web.evaluateJavascript(js, null));
    }

    WebView web;
    final Handler ui = new Handler(Looper.getMainLooper());
    ValueCallback<Uri[]> fileCb;
    GeolocationPermissions.Callback geoCb;
    String geoOrigin;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        web.setBackgroundColor(0xff0d121d);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setSupportMultipleWindows(false);
        s.setTextZoom(100);

        web.addJavascriptInterface(new Bridge(), "Android");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (!HOST.equals(u.getHost())) return null;
                String path = u.getPath() == null ? "/" : u.getPath();
                if (path.equals("/") || path.equals("/index.html")) {
                    byte[] page = currentPage();
                    Map<String, String> h = new HashMap<>();
                    h.put("Cache-Control", "no-store");
                    return new WebResourceResponse("text/html", "utf-8", 200, "OK", h, new ByteArrayInputStream(page));
                }
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<String, String>(), new ByteArrayInputStream(new byte[0]));
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (HOST.equals(u.getHost())) return false;
                openExternal(u.toString());
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            // Wi‑Fi eşitleme: QR kodu canlı kamerayla okumak için
            @Override
            public void onPermissionRequest(final android.webkit.PermissionRequest req) {
                ui.post(() -> {
                    boolean video = false;
                    for (String r : req.getResources()) if (android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) video = true;
                    if (!video) { req.deny(); return; }
                    if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) req.grant(new String[]{android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                    else { camReq = req; requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_PERM_CAM); }
                });
            }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                String[] types = p.getAcceptTypes();
                String mime = (types != null && types.length == 1 && types[0] != null && types[0].contains("/")) ? types[0] : "*/*";
                i.setType(mime);
                if (types != null && types.length > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, types);
                if (p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(Intent.createChooser(i, null), REQ_FILES); }
                catch (Exception e) { fileCb = null; cb.onReceiveValue(null); return false; }
                return true;
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    cb.invoke(origin, true, false);
                } else {
                    geoCb = cb; geoOrigin = origin;
                    requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PERM_GEO);
                }
            }
        });

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_PERM_NOTIFY);
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_PERM_STORAGE);

        web.loadUrl(APP_URL);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    void handleIntent(Intent i) {
        if (i != null && i.getBooleanExtra("openUpdate", false)) {
            i.removeExtra("openUpdate");
            ui.postDelayed(() -> web.evaluateJavascript("window.mahzenOpenUpdate&&window.mahzenOpenUpdate()", null), 1500);
        }
    }

    /* ---------- page selection ---------- */
    File updDir() { return new File(getFilesDir(), "guncelleme"); }

    static String readAll(InputStream in) throws Exception {
        try { byte[] b = new byte[8192]; java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); return o.toString("UTF-8"); }
        finally { in.close(); }
    }

    static String versionOf(String html) {
        Matcher m = Pattern.compile("APP_VERSION=\"([0-9.]+)\"").matcher(html);
        return m.find() ? m.group(1) : "0";
    }

    static int compareVersions(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? parseInt(x[i]) : 0, q = i < y.length ? parseInt(y[i]) : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }
    static int parseInt(String s) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; } }

    /** the newer of the bundled page and the downloaded page; a damaged download falls back to the bundled one */
    byte[] currentPage() {
        String bundled;
        try { bundled = readAll(getAssets().open("index.html")); } catch (Exception e) { bundled = "<h1>Mahzen</h1>"; }
        try {
            File f = new File(updDir(), "index.html"), v = new File(updDir(), "surum.txt");
            if (f.isFile() && v.isFile()) {
                String ver = readAll(new java.io.FileInputStream(v)).trim();
                if (compareVersions(ver, versionOf(bundled)) > 0) {
                    String dl = readAll(new java.io.FileInputStream(f));
                    if (dl.contains("APP_VERSION=\"" + ver + "\"")) return dl.getBytes(StandardCharsets.UTF_8);
                }
            }
        } catch (Exception ignored) {}
        return bundled.getBytes(StandardCharsets.UTF_8);
    }

    /* ---------- helpers ---------- */
    void openExternal(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { ui.post(() -> Toast.makeText(this, url, Toast.LENGTH_SHORT).show()); }
    }

    void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm.getNotificationChannel(CHANNEL) == null)
                nm.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.channel_updates), NotificationManager.IMPORTANCE_DEFAULT));
        }
    }

    /* ---------- bridge (window.Android) ---------- */
    class Bridge {
        @JavascriptInterface public String nativeVersion() { return NATIVE_VERSION; }
        /* Wi‑Fi ile internetsiz eşitleme */
        @JavascriptInterface public void lanHttp(String cb, String method, String url, String body, int timeoutMs, String key) { new Thread(() -> lanCb(cb, LanSync.http(method, url, body, timeoutMs, key))).start(); }
        @JavascriptInterface public void lanFind(String cb, int port, String key, String appId) { new Thread(() -> lanCb(cb, LanSync.find(port, key, appId))).start(); }
        @JavascriptInterface public String lanIps() { return LanSync.ipsJson(); }

        /** writes the downloaded page atomically; the page is verified (sha, version) by the JS side before this call */
        @JavascriptInterface public boolean saveUpdate(String version, String html) {
            try {
                if (version == null || html == null || !html.contains("APP_VERSION=\"" + version + "\"")) return false;
                File d = updDir(); if (!d.isDirectory() && !d.mkdirs()) return false;
                File tmp = new File(d, "index.html.tmp"), f = new File(d, "index.html"), v = new File(d, "surum.txt");
                try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(html.getBytes(StandardCharsets.UTF_8)); o.getFD().sync(); }
                if (f.exists() && !f.delete()) return false;
                if (!tmp.renameTo(f)) return false;
                try (FileOutputStream o = new FileOutputStream(v)) { o.write(version.getBytes(StandardCharsets.UTF_8)); o.getFD().sync(); }
                return true;
            } catch (Exception e) { return false; }
        }

        @JavascriptInterface public void restartApp() {
            ui.post(() -> { web.clearCache(true); web.loadUrl(APP_URL); });
        }

        @JavascriptInterface public void openUrl(String url) { openExternal(url); }

        @JavascriptInterface public void copyText(String s) {
            ui.post(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("Mahzen", s == null ? "" : s));
            });
        }

        @JavascriptInterface public void copyPassword(String password) {
            if (password == null || password.isEmpty()) return;
            ui.post(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                String label = "Mahzen " + java.util.UUID.randomUUID();
                ClipData clip = ClipData.newPlainText(label, password);
                if (Build.VERSION.SDK_INT >= 24) {
                    PersistableBundle extras = new PersistableBundle();
                    extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                    clip.getDescription().setExtras(extras);
                }
                cm.setPrimaryClip(clip);
                ui.postDelayed(() -> {
                    android.content.ClipDescription current = cm.getPrimaryClipDescription();
                    if (current == null || current.getLabel() == null || !label.contentEquals(current.getLabel())) return;
                    if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip();
                    else cm.setPrimaryClip(ClipData.newPlainText("", ""));
                }, 30000L);
            });
        }

        /** saves base64 data under Downloads/Mahzen; returns true on success */
        @JavascriptInterface public boolean saveFile(String name, String b64, String mime) {
            try {
                byte[] data = Base64.decode(b64, Base64.DEFAULT);
                if (name == null || name.isEmpty()) name = "mahzen";
                if (mime == null || mime.isEmpty()) mime = "application/octet-stream";
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Mahzen");
                    cv.put(MediaStore.Downloads.IS_PENDING, 1);
                    Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (u == null) return false;
                    try (OutputStream o = getContentResolver().openOutputStream(u)) { o.write(data); }
                    cv.clear(); cv.put(MediaStore.Downloads.IS_PENDING, 0);
                    getContentResolver().update(u, cv, null, null);
                } else {
                    File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Mahzen");
                    if (!d.isDirectory() && !d.mkdirs()) return false;
                    try (FileOutputStream o = new FileOutputStream(new File(d, name))) { o.write(data); }
                }
                return true;
            } catch (Exception e) { return false; }
        }

        /** system notification; tapping it opens Mahzen and the update dialog */
        @JavascriptInterface public void notify(String title, String body) {
            ui.post(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) return;
                    ensureChannel();
                    Intent i = new Intent(MainActivity.this, MainActivity.class).putExtra("openUpdate", true)
                            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    PendingIntent pi = PendingIntent.getActivity(MainActivity.this, 1, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(MainActivity.this, CHANNEL) : new Notification.Builder(MainActivity.this);
                    b.setSmallIcon(R.drawable.ic_notify).setContentTitle(title == null ? "Mahzen" : title).setContentText(body == null ? "" : body)
                     .setStyle(new Notification.BigTextStyle().bigText(body == null ? "" : body))
                     .setContentIntent(pi).setAutoCancel(true);
                    getSystemService(NotificationManager.class).notify(1, b.build());
                } catch (Exception ignored) {}
            });
        }
    }

    /* ---------- results ---------- */
    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_FILES || fileCb == null) return;
        Uri[] out = null;
        if (res == RESULT_OK && data != null) {
            ClipData cd = data.getClipData();
            if (cd != null && cd.getItemCount() > 0) { out = new Uri[cd.getItemCount()]; for (int i = 0; i < out.length; i++) out[i] = cd.getItemAt(i).getUri(); }
            else if (data.getData() != null) out = new Uri[]{data.getData()};
        }
        fileCb.onReceiveValue(out); fileCb = null;
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_PERM_CAM && camReq != null) {
            if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) camReq.grant(new String[]{android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE});
            else camReq.deny();
            camReq = null;
        }
        if (req == REQ_PERM_GEO && geoCb != null) {
            boolean ok = grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED;
            geoCb.invoke(geoOrigin, ok, false); geoCb = null;
        }
    }

    /* back: overlays and inner pages close first; on the home page the app closes (and locks) */
    @Override
    public void onBackPressed() {
        web.evaluateJavascript("(window.onBackPressed&&window.onBackPressed())?'1':'0'", v -> {
            if (!"\"1\"".equals(v)) finish();
        });
    }

    @Override
    protected void onDestroy() { if (web != null) web.destroy(); super.onDestroy(); }
}
