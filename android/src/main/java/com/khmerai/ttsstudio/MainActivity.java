package com.khmerai.ttsstudio;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Base64;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public class MainActivity extends Activity {
    private static final String VIRTUAL_HOST = "appassets.androidplatform.net";
    private static final String START_URL = "https://" + VIRTUAL_HOST + "/index.html";
    private static final String PREFS = "km_tts_ota_prefs";
    private static final String KEY_UPDATE_URL = "update_url";
    private static final String KEY_AUTO_UPDATE = "auto_update";
    private static final String KEY_WEB_HASH = "web_hash";
    private static final String KEY_WEB_SOURCE = "web_source"; // "bundled" or "ota"

    private static final int REQ_FILE_CHOOSER = 1001;

    private WebView webView;
    private SharedPreferences prefs;
    private ValueCallback<Uri[]> filePathCallback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private long lastBackPress = 0;

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);

        applySystemBarTheme();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(isNightMode() ? Color.parseColor("#0b1120") : Color.parseColor("#f8fafc"));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.TRANSPARENT);
        root.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Handle edge-to-edge / cutout / keyboard insets cleanly on Android 11+ (incl. Android 15)
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });

        setContentView(root);

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ws.setAlgorithmicDarkeningAllowed(true);
        }

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                return true;
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                try {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    // Use */* so Android always allows selecting .srt files regardless of MIME mapping
                    intent.setType("*/*");
                    intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/plain", "application/x-subrip", "application/octet-stream", "*/*"});
                    startActivityForResult(Intent.createChooser(intent, "ជ្រើសរើសឯកសារ SRT"), REQ_FILE_CHOOSER);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "មិនអាចបើកកម្មវិធីរើសឯកសារបានទេ៖ " + e.getMessage(), Toast.LENGTH_SHORT).show();
                    return false;
                }
            }
        });
        webView.setWebViewClient(new LocalAssetWebViewClient());

        webView.loadUrl(START_URL);

        // Silent OTA check on startup if configured & enabled
        if (prefs.getBoolean(KEY_AUTO_UPDATE, true)) {
            String url = getEffectiveUpdateUrl();
            if (!url.isEmpty()) {
                mainHandler.postDelayed(() -> checkForUpdatesAsync(url, false), 1500);
            }
        }
    }

    private String getEffectiveUpdateUrl() {
        String saved = prefs.getString(KEY_UPDATE_URL, "").trim();
        if (!saved.isEmpty()) return saved;
        try {
            String def = getString(R.string.default_update_url);
            return def != null ? def.trim() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private boolean isNightMode() {
        int mask = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mask == Configuration.UI_MODE_NIGHT_YES;
    }

    private void applySystemBarTheme() {
        Window w = getWindow();
        boolean night = isNightMode();
        int bg = Color.parseColor(night ? "#0b1120" : "#f8fafc");
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(bg);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            View decor = w.getDecorView();
            int flags = decor.getSystemUiVisibility();
            if (night) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (night) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                else flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applySystemBarTheme();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE_CHOOSER) {
            if (filePathCallback != null) {
                Uri[] results = null;
                if (resultCode == Activity.RESULT_OK && data != null) {
                    if (data.getData() != null) {
                        results = new Uri[]{data.getData()};
                    } else if (data.getClipData() != null && data.getClipData().getItemCount() > 0) {
                        int count = data.getClipData().getItemCount();
                        results = new Uri[count];
                        for (int i = 0; i < count; i++) {
                            results[i] = data.getClipData().getItemAt(i).getUri();
                        }
                    }
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackPress < 2000) {
            super.onBackPressed();
        } else {
            lastBackPress = now;
            Toast.makeText(this, "ចុចថយក្រោយម្តងទៀតដើម្បីចាកចេញ", Toast.LENGTH_SHORT).show();
        }
    }

    private File getOtaIndexFile() {
        File dir = new File(getFilesDir(), "web");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "index.html");
    }

    private int getAppVersionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) pi.getLongVersionCode();
            }
            return pi.versionCode;
        } catch (Exception e) {
            return 1;
        }
    }

    private String getAppVersionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "1.0.0";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    private class LocalAssetWebViewClient extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (uri == null || !VIRTUAL_HOST.equalsIgnoreCase(uri.getHost())) {
                return null;
            }
            String path = uri.getPath();
            if (path == null || path.isEmpty() || "/".equals(path)) {
                path = "/index.html";
            }
            String rel = path.startsWith("/") ? path.substring(1) : path;
            if (rel.contains("..")) return null;

            String mime = guessMime(rel);
            try {
                // Serve OTA-updated index.html when available
                if ("index.html".equals(rel) && "ota".equals(prefs.getString(KEY_WEB_SOURCE, "bundled"))) {
                    File otaFile = getOtaIndexFile();
                    if (otaFile.exists() && otaFile.length() > 100) {
                        return new WebResourceResponse(mime, "UTF-8", new FileInputStream(otaFile));
                    }
                }
                // Check filesDir/web/ for any optional extra OTA files
                File custom = new File(new File(getFilesDir(), "web"), rel);
                if (custom.exists() && custom.isFile()) {
                    return new WebResourceResponse(mime, "UTF-8", new FileInputStream(custom));
                }
                // Fallback to bundled assets/web/
                InputStream is = getAssets().open("web/" + rel);
                return new WebResourceResponse(mime, "UTF-8", is);
            } catch (IOException e) {
                return null;
            }
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (uri == null) return false;
            if (VIRTUAL_HOST.equalsIgnoreCase(uri.getHost())) return false;
            // Open external links outside WebView
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (Exception ignored) {}
            return true;
        }

        private String guessMime(String name) {
            String lower = name.toLowerCase();
            if (lower.endsWith(".html")) return "text/html";
            if (lower.endsWith(".js")) return "application/javascript";
            if (lower.endsWith(".css")) return "text/css";
            if (lower.endsWith(".json")) return "application/json";
            if (lower.endsWith(".svg")) return "image/svg+xml";
            if (lower.endsWith(".png")) return "image/png";
            if (lower.endsWith(".wav")) return "audio/wav";
            return "application/octet-stream";
        }
    }

    private void notifyWebOta(String msg, String level) {
        mainHandler.post(() -> {
            if (webView == null) return;
            String js = "if (window.onOtaStatus) window.onOtaStatus("
                    + JSONObject.quote(msg) + "," + JSONObject.quote(level) + ");";
            webView.evaluateJavascript(js, null);
        });
    }

    private void notifyUpdateProgress(int percent, String phase, String message, String detail) {
        mainHandler.post(() -> {
            if (webView == null) return;
            int clamped = Math.max(0, Math.min(100, percent));
            String js = "if (window.onUpdateProgress) window.onUpdateProgress("
                    + clamped + ","
                    + JSONObject.quote(phase) + ","
                    + JSONObject.quote(message) + ","
                    + JSONObject.quote(detail == null ? "" : detail) + ");";
            webView.evaluateJavascript(js, null);
        });
    }

    private static String formatSizeShort(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : dig) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(data.length);
        }
    }

    private byte[] httpGetBytes(String urlStr, boolean reportProgress, String progressMsg) throws IOException {
        HttpURLConnection conn = null;
        try {
            String sep = urlStr.contains("?") ? "&" : "?";
            conn = openWithRedirects(urlStr + sep + "_t=" + System.currentTimeMillis(), 30000);
            long totalLen = conn.getContentLengthLong();
            try (InputStream is = conn.getInputStream();
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                long got = 0;
                int lastPct = -1;
                while ((n = is.read(buf)) != -1) {
                    bos.write(buf, 0, n);
                    got += n;
                    if (reportProgress) {
                        int pct;
                        String detail;
                        if (totalLen > 0) {
                            pct = 10 + (int) ((got * 85L) / totalLen);
                            detail = formatSizeShort(got) + " / " + formatSizeShort(totalLen);
                        } else {
                            pct = Math.min(92, 15 + (int) (got / 3000));
                            detail = formatSizeShort(got);
                        }
                        if (pct != lastPct) {
                            lastPct = pct;
                            notifyUpdateProgress(pct, "downloading", progressMsg, detail);
                        }
                    }
                }
                return bos.toByteArray();
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void saveOtaHtmlAndReload(byte[] htmlBytes, String hashLabel, boolean manual) throws IOException {
        String text = new String(htmlBytes, StandardCharsets.UTF_8);
        if (!text.toLowerCase().contains("<html") || !text.toLowerCase().contains("</html>")) {
            throw new IOException("ឯកសារ HTML មិនពេញលេញ ឬខូច");
        }
        if (manual) notifyUpdateProgress(98, "installing", "កំពុងដំឡើងមុខងារថ្មី...", formatSizeShort(htmlBytes.length));
        File target = getOtaIndexFile();
        File tmp = new File(target.getParentFile(), "index.html.tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(htmlBytes);
            fos.flush();
        }
        if (target.exists()) target.delete();
        if (!tmp.renameTo(target)) {
            throw new IOException("មិនអាចរក្សាទុកឯកសារ Update បានទេ");
        }
        prefs.edit()
                .putString(KEY_WEB_HASH, hashLabel)
                .putString(KEY_WEB_SOURCE, "ota")
                .apply();

        if (manual) {
            notifyUpdateProgress(100, "done", "Update រួចរាល់! កំពុងបើក...", "100%");
            mainHandler.postDelayed(() -> {
                Toast.makeText(this, "Update រួចរាល់! ប្រើបានភ្លាម!", Toast.LENGTH_SHORT).show();
                webView.loadUrl(START_URL);
            }, 650);
        } else {
            mainHandler.post(() -> {
                Toast.makeText(this, "បាន Update មុខងារថ្មីរួចរាល់!", Toast.LENGTH_SHORT).show();
                webView.loadUrl(START_URL);
            });
        }
    }

    private void checkForUpdatesAsync(String updateUrl, boolean manual) {
        if (!updateUrl.startsWith("https://")) {
            if (manual) {
                notifyUpdateProgress(0, "error", "មិនអាច Update បានទេ", "");
                notifyWebOta("Update URL ត្រូវតែផ្តើមដោយ https://", "warning");
            }
            return;
        }
        new Thread(() -> {
            try {
                if (manual) notifyUpdateProgress(8, "checking", "កំពុងពិនិត្យកំណែថ្មី...", "");
                byte[] body = httpGetBytes(updateUrl, false, "");
                String text = new String(body, StandardCharsets.UTF_8).trim();

                // Case 1: JSON manifest (version.json)
                if (text.startsWith("{")) {
                    JSONObject json = new JSONObject(text);
                    int remoteCode = json.optInt("versionCode", 0);
                    String remoteName = json.optString("versionName", String.valueOf(remoteCode));
                    String apkUrl = json.optString("apkUrl", "").trim();
                    String webUrl = json.optString("webUrl", "").trim();
                    String remoteWebHash = json.optString("webHash", "").trim();
                    String notes = json.optString("notes", "");

                    // Check APK update first if higher versionCode
                    if (!apkUrl.isEmpty() && apkUrl.startsWith("https://") && remoteCode > getAppVersionCode()) {
                        if (manual) {
                            // Play Store-style: start downloading APK straight away with live progress bar!
                            mainHandler.post(() -> downloadAndInstallApk(apkUrl, true, remoteName));
                        } else {
                            mainHandler.post(() -> promptApkUpdate(remoteName, remoteCode, apkUrl, notes));
                        }
                        return;
                    }

                    // Check Web OTA update
                    if (!webUrl.isEmpty() && webUrl.startsWith("https://")) {
                        String curHash = prefs.getString(KEY_WEB_HASH, "");
                        String source = prefs.getString(KEY_WEB_SOURCE, "bundled");
                        String effectiveHash = "ota".equals(source) ? curHash : getBundledIndexHash();
                        if (!remoteWebHash.isEmpty() && remoteWebHash.equals(effectiveHash)) {
                            if (manual) {
                                notifyUpdateProgress(100, "uptodate", "កម្មវិធីរបស់អ្នកថ្មីបំផុតរួចហើយ", "v" + getAppVersionName());
                                notifyWebOta("កម្មវិធីរបស់អ្នកថ្មីបំផុតរួចហើយ (v" + getAppVersionName() + ")", "success");
                            }
                            return;
                        }
                        if (manual) notifyUpdateProgress(12, "downloading", "កំពុងទាញយកមុខងារថ្មី...", "");
                        byte[] htmlBytes = httpGetBytes(webUrl, manual, "កំពុងទាញយកមុខងារថ្មី...");
                        String computed = sha256Hex(htmlBytes);
                        String tag = remoteWebHash.isEmpty() ? computed : remoteWebHash;
                        if (computed.equals(effectiveHash) || (tag.equals(curHash) && "ota".equals(source))) {
                            if (manual) {
                                notifyUpdateProgress(100, "uptodate", "កម្មវិធីរបស់អ្នកថ្មីបំផុតរួចហើយ", "v" + getAppVersionName());
                                notifyWebOta("កម្មវិធីរបស់អ្នកថ្មីបំផុតរួចហើយ (v" + getAppVersionName() + ")", "success");
                            }
                            return;
                        }
                        saveOtaHtmlAndReload(htmlBytes, tag, manual);
                        return;
                    }

                    if (manual) {
                        notifyUpdateProgress(100, "uptodate", "កម្មវិធីរបស់អ្នកថ្មីបំផុតរួចហើយ", "v" + getAppVersionName());
                        notifyWebOta("កម្មវិធីរបស់អ្នកថ្មីបំផុតរួចហើយ (v" + getAppVersionName() + ")", "success");
                    }
                    return;
                }

                // Case 2: Direct HTML file URL (raw index.html)
                String hash = sha256Hex(body);
                String source = prefs.getString(KEY_WEB_SOURCE, "bundled");
                String effectiveHash = "ota".equals(source) ? prefs.getString(KEY_WEB_HASH, "") : getBundledIndexHash();
                if (hash.equals(effectiveHash)) {
                    if (manual) {
                        notifyUpdateProgress(100, "uptodate", "កម្មវិធីរបស់អ្នកថ្មីបំផុតរួចហើយ", "v" + getAppVersionName());
                        notifyWebOta("កម្មវិធីរបស់អ្នកថ្មីបំផុតរួចហើយ (v" + getAppVersionName() + ")", "success");
                    }
                    return;
                }
                saveOtaHtmlAndReload(body, hash, manual);
            } catch (Exception e) {
                if (manual) {
                    notifyUpdateProgress(0, "error", "ពិនិត្យ Update មិនបានទេ", e.getMessage());
                    notifyWebOta("ពិនិត្យ Update មិនបានទេ៖ " + e.getMessage(), "error");
                }
            }
        }).start();
    }

    private String getBundledIndexHash() {
        try (InputStream is = getAssets().open("web/index.html");
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            return sha256Hex(bos.toByteArray());
        } catch (Exception e) {
            return "";
        }
    }

    private void promptApkUpdate(String versionName, int versionCode, String apkUrl, String notes) {
        notifyWebOta("មាន APK ថ្មី v" + versionName + " (#" + versionCode + ")", "info");
        if (isFinishing()) return;
        String msg = "មានកំណែថ្មី v" + versionName + "\n"
                + "កំណែបច្ចុប្បន្ន៖ v" + getAppVersionName();
        if (!notes.isEmpty()) msg += "\n\n" + notes;
        new AlertDialog.Builder(this)
                .setTitle("មាន Update ថ្មី!")
                .setMessage(msg)
                .setPositiveButton("Update Now", (d, w) -> downloadAndInstallApk(apkUrl, true, versionName))
                .setNegativeButton("ពេលក្រោយ", null)
                .show();
    }

    private HttpURLConnection openWithRedirects(String urlStr, int timeoutRead) throws IOException {
        String current = urlStr;
        for (int i = 0; i < 6; i++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(timeoutRead);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("User-Agent", "KhmerAITTSStudio/" + getAppVersionName());
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) throw new IOException("Empty redirect");
                current = new URL(new URL(current), loc).toString();
                if (!current.startsWith("https://")) throw new IOException("Blocked non-HTTPS redirect");
                continue;
            }
            if (code < 200 || code >= 300) {
                conn.disconnect();
                throw new IOException("HTTP " + code);
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    private void downloadAndInstallApk(String apkUrl, boolean showSheet, String versionName) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
            notifyUpdateProgress(0, "error", "ត្រូវការសិទ្ធិដំឡើងកម្មវិធី", "សូមបើក Allow from this source រួចចុច Update Now ម្តងទៀត");
            Toast.makeText(this, "សូមអនុញ្ញាត Install Unknown Apps ជាមុនសិន", Toast.LENGTH_LONG).show();
            Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(perm);
            return;
        }
        if (showSheet) notifyUpdateProgress(10, "downloading", "កំពុងទាញយក v" + versionName + "...", "");
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                File dir = new File(getCacheDir(), "updates");
                if (!dir.exists()) dir.mkdirs();
                File apk = new File(dir, "khmer-tts-update.apk");
                if (apk.exists()) apk.delete();

                String sep = apkUrl.contains("?") ? "&" : "?";
                conn = openWithRedirects(apkUrl + sep + "_t=" + System.currentTimeMillis(), 60000);
                long totalLen = conn.getContentLengthLong();

                try (InputStream is = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(apk)) {
                    byte[] buf = new byte[8192];
                    int n;
                    long got = 0;
                    int lastPct = -1;
                    while ((n = is.read(buf)) != -1) {
                        fos.write(buf, 0, n);
                        got += n;
                        if (showSheet) {
                            int pct;
                            String detail;
                            if (totalLen > 0) {
                                pct = 10 + (int) ((got * 88L) / totalLen);
                                detail = formatSizeShort(got) + " / " + formatSizeShort(totalLen);
                            } else {
                                pct = Math.min(95, 15 + (int) (got / 4000));
                                detail = formatSizeShort(got);
                            }
                            if (pct != lastPct) {
                                lastPct = pct;
                                notifyUpdateProgress(pct, "downloading", "កំពុងទាញយក v" + versionName + "...", detail);
                            }
                        }
                    }
                    fos.flush();
                }

                if (apk.length() < 50000) {
                    throw new IOException("ឯកសារ APK តូចខុសប្រក្រតី (" + apk.length() + " bytes)");
                }

                if (showSheet) notifyUpdateProgress(100, "installing", "កំពុងបើកផ្ទាំងដំឡើង...", "100%");
                mainHandler.post(() -> {
                    try {
                        Uri contentUri = ApkFileProvider.getUriForFile(this, apk);
                        Intent install = new Intent(Intent.ACTION_VIEW);
                        install.setDataAndType(contentUri, "application/vnd.android.package-archive");
                        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(install);
                        notifyWebOta("កំពុងបើកផ្ទាំងដំឡើង v" + versionName + "...", "success");
                    } catch (Exception e) {
                        notifyUpdateProgress(0, "error", "បើកផ្ទាំងដំឡើងមិនបានទេ", e.getMessage());
                        notifyWebOta("បើកផ្ទាំងដំឡើងមិនបានទេ៖ " + e.getMessage(), "error");
                    }
                });
            } catch (Exception e) {
                if (showSheet) notifyUpdateProgress(0, "error", "ទាញយកមិនបានទេ", e.getMessage());
                notifyWebOta("ទាញយក APK មិនបានទេ៖ " + e.getMessage(), "error");
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private class AndroidBridge {
        @JavascriptInterface
        public String getAppInfo() {
            try {
                JSONObject o = new JSONObject();
                o.put("versionCode", getAppVersionCode());
                o.put("versionName", getAppVersionName());
                o.put("updateUrl", getEffectiveUpdateUrl());
                o.put("autoUpdate", prefs.getBoolean(KEY_AUTO_UPDATE, true));
                o.put("webSource", prefs.getString(KEY_WEB_SOURCE, "bundled"));
                o.put("webHash", prefs.getString(KEY_WEB_HASH, ""));
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void saveUpdateConfig(String url, boolean autoUpdate) {
            prefs.edit()
                    .putString(KEY_UPDATE_URL, url == null ? "" : url.trim())
                    .putBoolean(KEY_AUTO_UPDATE, autoUpdate)
                    .apply();
        }

        @JavascriptInterface
        public void checkForUpdates(boolean manual) {
            String url = getEffectiveUpdateUrl();
            if (url.isEmpty()) {
                notifyWebOta("សូមបញ្ចូល Update URL ជាមុនសិន។", "warning");
                return;
            }
            checkForUpdatesAsync(url, manual);
        }

        @JavascriptInterface
        public void restoreBundledWeb() {
            File f = getOtaIndexFile();
            if (f.exists()) f.delete();
            prefs.edit()
                    .putString(KEY_WEB_SOURCE, "bundled")
                    .putString(KEY_WEB_HASH, "")
                    .apply();
            mainHandler.post(() -> {
                Toast.makeText(MainActivity.this, "បានត្រឡប់ទៅកូដដើមក្នុង APK!", Toast.LENGTH_SHORT).show();
                webView.loadUrl(START_URL);
            });
        }

        @JavascriptInterface
        public void copyToClipboard(String text) {
            mainHandler.post(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("Khmer AI TTS", text));
                }
            });
        }

        @JavascriptInterface
        public void saveBase64File(String base64, String filename, String mimeType) {
            new Thread(() -> {
                try {
                    String safeName = (filename == null || filename.trim().isEmpty())
                            ? "khmer-ai-" + System.currentTimeMillis() + ".wav"
                            : filename.replaceAll("[^a-zA-Z0-9._-]", "_");
                    byte[] bytes = Base64.decode(base64, Base64.DEFAULT);

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ContentValues cv = new ContentValues();
                        cv.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                        cv.put(MediaStore.Downloads.MIME_TYPE, mimeType != null ? mimeType : "application/octet-stream");
                        cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                        ContentResolver cr = getContentResolver();
                        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                        if (uri == null) throw new IOException("Cannot create download entry");
                        try (OutputStream os = cr.openOutputStream(uri)) {
                            if (os == null) throw new IOException("Cannot open output stream");
                            os.write(bytes);
                        }
                    } else {
                        File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                        if (!downloads.exists()) downloads.mkdirs();
                        File out = new File(downloads, safeName);
                        try (FileOutputStream fos = new FileOutputStream(out)) {
                            fos.write(bytes);
                        }
                    }
                    mainHandler.post(() ->
                            Toast.makeText(MainActivity.this, "បានរក្សាទុក៖ Downloads/" + safeName, Toast.LENGTH_LONG).show());
                } catch (Exception e) {
                    mainHandler.post(() ->
                            Toast.makeText(MainActivity.this, "រក្សាទុកមិនបានទេ៖ " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        }

        private final java.util.concurrent.ConcurrentHashMap<String, File> pendingSaveFiles = new java.util.concurrent.ConcurrentHashMap<>();
        private final java.util.concurrent.ConcurrentHashMap<String, String[]> pendingSaveMeta = new java.util.concurrent.ConcurrentHashMap<>();

        @JavascriptInterface
        public String beginSaveFile(String filename, String mimeType) {
            try {
                String safeName = (filename == null || filename.trim().isEmpty())
                        ? "khmer-ai-" + System.currentTimeMillis() + ".wav"
                        : filename.replaceAll("[^a-zA-Z0-9._-]", "_");
                String safeMime = (mimeType != null && !mimeType.trim().isEmpty()) ? mimeType : "application/octet-stream";
                File dir = new File(getCacheDir(), "pending_saves");
                if (!dir.exists()) dir.mkdirs();
                String token = java.util.UUID.randomUUID().toString();
                File tmp = new File(dir, token + ".tmp");
                if (tmp.exists()) tmp.delete();
                pendingSaveFiles.put(token, tmp);
                pendingSaveMeta.put(token, new String[]{safeName, safeMime});
                return token;
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public boolean appendSaveFileChunk(String token, String base64Chunk) {
            File tmp = pendingSaveFiles.get(token);
            if (tmp == null || base64Chunk == null) return false;
            try {
                byte[] chunk = Base64.decode(base64Chunk, Base64.DEFAULT);
                try (FileOutputStream fos = new FileOutputStream(tmp, true)) {
                    fos.write(chunk);
                }
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public void finishSaveFile(String token) {
            File tmp = pendingSaveFiles.remove(token);
            String[] meta = pendingSaveMeta.remove(token);
            if (tmp == null || meta == null) return;
            String safeName = meta[0];
            String safeMime = meta[1];
            new Thread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ContentValues cv = new ContentValues();
                        cv.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                        cv.put(MediaStore.Downloads.MIME_TYPE, safeMime);
                        cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                        ContentResolver cr = getContentResolver();
                        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                        if (uri == null) throw new IOException("Cannot create download entry");
                        try (OutputStream os = cr.openOutputStream(uri);
                             FileInputStream fis = new FileInputStream(tmp)) {
                            if (os == null) throw new IOException("Cannot open output stream");
                            byte[] buf = new byte[16384];
                            int len;
                            while ((len = fis.read(buf)) != -1) {
                                os.write(buf, 0, len);
                            }
                        }
                    } else {
                        File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                        if (!downloads.exists()) downloads.mkdirs();
                        File out = new File(downloads, safeName);
                        try (FileOutputStream fos = new FileOutputStream(out);
                             FileInputStream fis = new FileInputStream(tmp)) {
                            byte[] buf = new byte[16384];
                            int len;
                            while ((len = fis.read(buf)) != -1) {
                                fos.write(buf, 0, len);
                            }
                        }
                    }
                    mainHandler.post(() ->
                            Toast.makeText(MainActivity.this, "បានរក្សាទុក៖ Downloads/" + safeName, Toast.LENGTH_LONG).show());
                } catch (Exception e) {
                    mainHandler.post(() ->
                            Toast.makeText(MainActivity.this, "រក្សាទុកមិនបានទេ៖ " + e.getMessage(), Toast.LENGTH_LONG).show());
                } finally {
                    tmp.delete();
                }
            }).start();
        }
    }
}
