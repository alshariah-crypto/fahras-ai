package com.fahras.ai;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.PointF;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.media.FaceDetector;
import android.media.MediaMetadataRetriever;
import android.media.MediaScannerConnection;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.os.StrictMode;
import android.provider.MediaStore;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {
    private static final int APK_BUILD_CODE = 101;
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_VOICE = 1002;
    private static final int REQ_PERMS = 1003;
    private static final int REQ_KEYGUARD = 1004;

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private boolean deviceUnlockedSession = false;
    private FahrasDbHelper nativeDb;
    private final ExecutorService bgExecutor = Executors.newFixedThreadPool(2);
    private final AtomicBoolean scanInProgress = new AtomicBoolean(false);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        nativeDb = new FahrasDbHelper(this);
        StrictMode.VmPolicy.Builder builder = new StrictMode.VmPolicy.Builder();
        StrictMode.setVmPolicy(builder.build());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            getWindow().setStatusBarColor(0xFFF3F6FB);
            int flags = 0x00002000; // SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                getWindow().setNavigationBarColor(0xFFF3F6FB);
                flags |= 0x00000010; // SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }

        webView = new WebView(this);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(false);
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri == null || !"fahras.local".equals(uri.getHost())) {
                    return super.shouldInterceptRequest(view, request);
                }
                String path = uri.getPath();
                if (path == null || path.equals("/") || path.isEmpty()) {
                    path = "/index.html";
                }
                if ("/__phone__".equals(path)) {
                    return servePhoneFile(uri.getQueryParameter("path"));
                }
                if ("/__thumb__".equals(path)) {
                    return serveNativeThumb(uri.getQueryParameter("path"));
                }
                if ("/__face__".equals(path)) {
                    return serveFaceCrop(
                            uri.getQueryParameter("path"),
                            parseFloatSafe(uri.getQueryParameter("cx"), 0.5f),
                            parseFloatSafe(uri.getQueryParameter("cy"), 0.4f),
                            parseFloatSafe(uri.getQueryParameter("r"), 0.25f)
                    );
                }
                if ("/__pdfpage__".equals(path)) {
                    int pg = 0;
                    try {
                        String pStr = uri.getQueryParameter("page");
                        if (pStr != null) pg = Integer.parseInt(pStr);
                    } catch (Exception ignored) {}
                    return servePdfPageImage(uri.getQueryParameter("path"), pg, 1360);
                }
                String assetPath = path.startsWith("/") ? path.substring(1) : path;
                return serveBundledAsset(assetPath);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                try {
                    view.post(new Runnable() {
                        @Override
                        public void run() {
                            view.reload();
                        }
                    });
                    return true;
                } catch (Exception e) {
                    return false;
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = callback;
                try {
                    Intent intent = params.createIntent();
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    startActivityForResult(intent, REQ_FILE_CHOOSER);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                request.grant(request.getResources());
            }
        });

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFFF3F6FB);
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top = 0, bottom = 0, left = 0, right = 0;
                if (Build.VERSION.SDK_INT >= 30) {
                    Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars()
                            | WindowInsets.Type.displayCutout()
                            | WindowInsets.Type.ime());
                    top = bars.top;
                    bottom = bars.bottom;
                    left = bars.left;
                    right = bars.right;
                } else {
                    top = insets.getSystemWindowInsetTop();
                    bottom = insets.getSystemWindowInsetBottom();
                    left = insets.getSystemWindowInsetLeft();
                    right = insets.getSystemWindowInsetRight();
                }
                v.setPadding(left, top, right, bottom);
                return insets;
            }
        });

        setContentView(root);
        webView.loadUrl("https://fahras.local/index.html");
    }

    private float parseFloatSafe(String s, float def) {
        if (s == null) return def;
        try { return Float.parseFloat(s); } catch (Exception e) { return def; }
    }

    private Map<String, String> corsHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Cache-Control", "no-cache");
        return h;
    }

    private String guessMime(String name) {
        if (name == null) return "application/octet-stream";
        String lower = name.toLowerCase();
        if (lower.endsWith(".wasm")) return "application/wasm";
        if (lower.endsWith(".gz")) return "application/octet-stream";
        if (lower.endsWith(".js")) return "application/javascript";
        return PhoneFileProvider.resolveMimeType(name);
    }

    private WebResourceResponse serveBundledAsset(String assetPath) {
        try {
            if ("index.html".equals(assetPath)) {
                int otaBase = getSharedPreferences("fahras_ota", MODE_PRIVATE).getInt("ota_base_apk", 0);
                File otaFile = new File(getFilesDir(), "ota_index.html");
                if (otaBase == APK_BUILD_CODE && otaFile.exists() && otaFile.length() > 5000) {
                    return new WebResourceResponse("text/html", "UTF-8", 200, "OK", corsHeaders(),
                            new FileInputStream(otaFile));
                }
            }
            InputStream is = getAssets().open(assetPath);
            String mime = guessMime(assetPath);
            String enc = mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json") ? "UTF-8" : null;
            return new WebResourceResponse(mime, enc, 200, "OK", corsHeaders(), is);
        } catch (Exception e) {
            return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", corsHeaders(),
                    new ByteArrayInputStream("Not found".getBytes()));
        }
    }

    private boolean isSafeStoragePath(String p) {
        return PhoneFileProvider.isSafePath(p);
    }

    private boolean isSafeOrVaultPath(String p) {
        if (PhoneFileProvider.isSafePath(p)) return true;
        if (p == null) return false;
        try {
            String canon = new File(p).getCanonicalPath();
            String vaultRoot = new File(getFilesDir(), "private_vault").getCanonicalPath();
            return canon.startsWith(vaultRoot);
        } catch (Exception e) {
            return false;
        }
    }

    private WebResourceResponse servePhoneFile(String filePath) {
        if (!isSafeOrVaultPath(filePath)) {
            return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", corsHeaders(),
                    new ByteArrayInputStream("Forbidden".getBytes()));
        }
        try {
            File f = new File(filePath);
            InputStream is = new FileInputStream(f);
            return new WebResourceResponse(guessMime(f.getName()), null, 200, "OK", corsHeaders(), is);
        } catch (Exception e) {
            return new WebResourceResponse("text/plain", "UTF-8", 404, "Missing", corsHeaders(),
                    new ByteArrayInputStream("Missing".getBytes()));
        }
    }

    private WebResourceResponse serveFaceCrop(String filePath, float cx, float cy, float r) {
        if (!isSafeOrVaultPath(filePath)) return serveBundledAsset("icon.svg");
        try {
            File f = new File(filePath);
            if (!f.exists()) return serveBundledAsset("icon.svg");
            File cacheDir = new File(getCacheDir(), "faces_v6");
            if (!cacheDir.exists()) cacheDir.mkdirs();
            String key = Integer.toHexString((filePath + "_" + Math.round(cx * 1000) + "_" + Math.round(cy * 1000)).hashCode())
                    + "_" + f.lastModified() + ".jpg";
            File cached = new File(cacheDir, key);
            if (cached.exists() && cached.length() > 100) {
                return new WebResourceResponse("image/jpeg", null, 200, "OK", corsHeaders(),
                        new FileInputStream(cached));
            }

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(filePath, opts);
            int sample = 1;
            int maxDim = Math.max(opts.outWidth, opts.outHeight);
            while (maxDim / sample > 960) sample *= 2;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            Bitmap src = BitmapFactory.decodeFile(filePath, opts);
            if (src != null) {
                int w = src.getWidth();
                int h = src.getHeight();
                int half = Math.max(24, Math.round(Math.min(w, h) * Math.max(0.12f, Math.min(0.48f, r))));
                int px = Math.round(cx * w);
                int py = Math.round(cy * h);
                int x0 = Math.max(0, Math.min(w - 2, px - half));
                int y0 = Math.max(0, Math.min(h - 2, py - half));
                int cw = Math.max(1, Math.min(w - x0, half * 2));
                int ch = Math.max(1, Math.min(h - y0, half * 2));
                Bitmap crop = Bitmap.createBitmap(src, x0, y0, cw, ch);
                Bitmap scaled = Bitmap.createScaledBitmap(crop, 220, 220, true);
                if (crop != src) crop.recycle();
                if (scaled != crop && scaled != src) { /* keep scaled */ }
                src.recycle();

                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                scaled.compress(Bitmap.CompressFormat.JPEG, 84, bos);
                scaled.recycle();
                byte[] bytes = bos.toByteArray();
                try {
                    FileOutputStream fos = new FileOutputStream(cached);
                    fos.write(bytes);
                    fos.close();
                } catch (Exception ignored) {}
                return new WebResourceResponse("image/jpeg", null, 200, "OK", corsHeaders(),
                        new ByteArrayInputStream(bytes));
            }
        } catch (Exception ignored) {}
        return serveBundledAsset("icon.svg");
    }

    private byte[] renderPdfPageBytes(File f, int pageIndex, int targetWidth) {
        ParcelFileDescriptor pfd = null;
        PdfRenderer renderer = null;
        PdfRenderer.Page page = null;
        try {
            pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(pfd);
            if (renderer.getPageCount() <= 0) return null;
            int idx = Math.max(0, Math.min(pageIndex, renderer.getPageCount() - 1));
            page = renderer.openPage(idx);
            int pw = Math.max(1, page.getWidth());
            int ph = Math.max(1, page.getHeight());
            float scale = (float) targetWidth / (float) pw;
            int bw = Math.max(1, Math.round(pw * scale));
            int bh = Math.max(1, Math.round(ph * scale));
            if (bh > 2400) {
                float s2 = 2400f / (float) bh;
                bw = Math.max(1, Math.round(bw * s2));
                bh = 2400;
            }
            Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            bmp.eraseColor(Color.WHITE);
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, targetWidth > 700 ? 86 : 80, bos);
            bmp.recycle();
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            try { if (page != null) page.close(); } catch (Exception ignored) {}
            try { if (renderer != null) renderer.close(); } catch (Exception ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
        }
    }

    private WebResourceResponse servePdfPageImage(String filePath, int pageIndex, int targetWidth) {
        if (!isSafeOrVaultPath(filePath)) return serveBundledAsset("icon.svg");
        try {
            File f = new File(filePath);
            byte[] jpeg = renderPdfPageBytes(f, pageIndex, targetWidth);
            if (jpeg != null && jpeg.length > 0) {
                return new WebResourceResponse("image/jpeg", null, 200, "OK", corsHeaders(),
                        new ByteArrayInputStream(jpeg));
            }
        } catch (Exception ignored) {}
        return serveBundledAsset("icon.svg");
    }

    private Map<String, String> immutableHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Cache-Control", "public, max-age=31536000, immutable");
        return h;
    }

    private WebResourceResponse serveNativeThumb(String filePath) {
        if (!isSafeOrVaultPath(filePath)) return serveBundledAsset("icon.svg");
        try {
            File f = new File(filePath);
            if (!f.exists()) return serveBundledAsset("icon.svg");

            File cacheDir = new File(getCacheDir(), "thumbs_v5");
            if (!cacheDir.exists()) cacheDir.mkdirs();
            String cacheKey = Integer.toHexString(filePath.hashCode()) + "_" + f.lastModified() + ".jpg";
            File cachedFile = new File(cacheDir, cacheKey);
            if (cachedFile.exists() && cachedFile.length() > 100) {
                return new WebResourceResponse("image/jpeg", null, 200, "OK", immutableHeaders(),
                        new FileInputStream(cachedFile));
            }

            String lower = f.getName().toLowerCase();
            byte[] jpegBytes = null;

            if (lower.endsWith(".pdf")) {
                jpegBytes = renderPdfPageBytes(f, 0, 420);
            } else {
                Bitmap bmp = null;
                if (lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".mkv")
                        || lower.endsWith(".3gp") || lower.endsWith(".webm") || lower.endsWith(".avi")) {
                    bmp = ThumbnailUtils.createVideoThumbnail(filePath, MediaStore.Images.Thumbnails.MINI_KIND);
                } else {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(filePath, opts);
                    int sample = 1;
                    int maxDim = Math.max(opts.outWidth, opts.outHeight);
                    while (maxDim / sample > 340) sample *= 2;
                    opts.inJustDecodeBounds = false;
                    opts.inSampleSize = sample;
                    opts.inPreferredConfig = Bitmap.Config.RGB_565;
                    bmp = BitmapFactory.decodeFile(filePath, opts);
                }
                if (bmp != null) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.JPEG, 76, bos);
                    bmp.recycle();
                    jpegBytes = bos.toByteArray();
                }
            }

            if (jpegBytes != null && jpegBytes.length > 0) {
                try {
                    FileOutputStream fos = new FileOutputStream(cachedFile);
                    fos.write(jpegBytes);
                    fos.close();
                } catch (Exception ignored) {}
                return new WebResourceResponse("image/jpeg", null, 200, "OK", immutableHeaders(),
                        new ByteArrayInputStream(jpegBytes));
            }
        } catch (Exception ignored) {}
        return serveBundledAsset("icon.svg");
    }

    private String decodeXmlEntities(String s) {
        return s.replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&#39;", "'");
    }

    private String extractOfficeZipText(File f, String lower) {
        StringBuilder out = new StringBuilder();
        ZipInputStream zis = null;
        try {
            zis = new ZipInputStream(new FileInputStream(f));
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String ename = entry.getName();
                boolean want = (lower.endsWith(".docx") && "word/document.xml".equals(ename))
                        || (lower.endsWith(".xlsx") && "xl/sharedStrings.xml".equals(ename))
                        || (lower.endsWith(".pptx") && ename.startsWith("ppt/slides/slide") && ename.endsWith(".xml"));
                if (want) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = zis.read(buf)) != -1 && bos.size() < 450000) {
                        bos.write(buf, 0, n);
                    }
                    String xml = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                    xml = xml.replaceAll("</w:p>|</w:tr>|<w:br[^>]*/>|</si>|</a:p>", "\n")
                             .replaceAll("</w:tc>|<w:tab[^>]*/>", "   ")
                             .replaceAll("<[^>]+>", "");
                    xml = decodeXmlEntities(xml);
                    out.append(xml).append("\n");
                    if (out.length() > 35000) break;
                }
                zis.closeEntry();
            }
        } catch (Exception ignored) {
        } finally {
            try { if (zis != null) zis.close(); } catch (Exception ignored) {}
        }
        return out.toString().replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").trim();
    }

    private void copyFileBytes(File src, File dst) throws Exception {
        InputStream in = null;
        FileOutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new FileOutputStream(dst);
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            out.flush();
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (out != null) out.close(); } catch (Exception ignored) {}
        }
    }

    public class AndroidBridge {
        @JavascriptInterface
        public boolean hasStoragePermission() {
            if (Build.VERSION.SDK_INT >= 30) {
                if (Environment.isExternalStorageManager()) return true;
            }
            if (Build.VERSION.SDK_INT >= 33) {
                return checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED;
            }
            return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        }

        @JavascriptInterface
        public void requestStoragePermission() {
            if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                try {
                    Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                    i.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                    return;
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                        return;
                    } catch (Exception ignored) {}
                }
            }
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(new String[]{
                        Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_VIDEO,
                        Manifest.permission.READ_MEDIA_AUDIO
                }, REQ_PERMS);
            } else {
                requestPermissions(new String[]{
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                }, REQ_PERMS);
            }
        }

        private String inferSimpleType(String name) {
            String ext = "";
            int dot = name.lastIndexOf('.');
            if (dot > 0 && dot < name.length() - 1) ext = name.substring(dot + 1).toLowerCase(Locale.US);
            if ("jpg".equals(ext) || "jpeg".equals(ext) || "png".equals(ext) || "webp".equals(ext) || "gif".equals(ext) || "bmp".equals(ext) || "heic".equals(ext)) return "photo";
            if ("mp4".equals(ext) || "mov".equals(ext) || "mkv".equals(ext) || "avi".equals(ext) || "webm".equals(ext) || "3gp".equals(ext)) return "video";
            if ("mp3".equals(ext) || "m4a".equals(ext) || "wav".equals(ext) || "ogg".equals(ext) || "aac".equals(ext) || "flac".equals(ext) || "opus".equals(ext)) return "audio";
            if ("apk".equals(ext) || "xapk".equals(ext) || "zip".equals(ext) || "rar".equals(ext) || "7z".equals(ext)) return "apk";
            return "doc";
        }

        @JavascriptInterface
        public String scanPhoneFilesAsync(final String callbackName) {
            if (!scanInProgress.compareAndSet(false, true)) {
                return "busy";
            }
            bgExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    String json = "[]";
                    try {
                        json = scanPhoneFilesInternal(1500);
                    } catch (Exception ignored) {
                    } finally {
                        scanInProgress.set(false);
                    }
                    final String outJson = json;
                    final String cb = (callbackName == null || callbackName.isEmpty()) ? "__onNativeScanDone" : callbackName;
                    if (webView != null) {
                        webView.post(new Runnable() {
                            @Override
                            public void run() {
                                webView.evaluateJavascript(
                                        "window[" + JSONObject.quote(cb) + "] && window[" + JSONObject.quote(cb) + "](" + JSONObject.quote(outJson) + ");",
                                        null);
                            }
                        });
                    }
                }
            });
            return "started";
        }

        @JavascriptInterface
        public String scanPhoneFiles() {
            return scanPhoneFilesInternal(1500);
        }

        private String scanPhoneFilesInternal(int jsLimitCap) {
            try {
                File root = Environment.getExternalStorageDirectory();
                String rootPath = root.getAbsolutePath();
                int totalCap = 50000;
                List<FahrasDbHelper.FileItem> sqliteItems = scanMediaStoreFast(rootPath, totalCap);

                if (sqliteItems.size() < 20) {
                    sqliteItems.clear();
                    List<File> found = new ArrayList<>();
                    walkDir(root, found, 0);
                    final int n = found.size();
                    final long[] mtimes = new long[n];
                    Integer[] order = new Integer[n];
                    for (int i = 0; i < n; i++) {
                        mtimes[i] = found.get(i).lastModified();
                        order[i] = i;
                    }
                    java.util.Arrays.sort(order, new Comparator<Integer>() {
                        @Override
                        public int compare(Integer a, Integer b) {
                            return Long.compare(mtimes[b], mtimes[a]);
                        }
                    });
                    int cap = Math.min(n, totalCap);
                    for (int k = 0; k < cap; k++) {
                        int idx = order[k];
                        File f = found.get(idx);
                        String fname = f.getName();
                        String parent = f.getParent() != null ? f.getParent() : "";
                        String relFolder = parent.startsWith(rootPath) ? parent.substring(rootPath.length()) : parent;
                        if (relFolder.startsWith("/")) relFolder = relFolder.substring(1);
                        if (relFolder.isEmpty()) relFolder = "Internal Storage";
                        int dot = fname.lastIndexOf('.');
                        String ext = (dot > 0 && dot < fname.length() - 1) ? fname.substring(dot + 1).toUpperCase(Locale.US) : "FILE";
                        String fType = inferSimpleType(fname);
                        long sz = f.length();
                        long mt = mtimes[idx];
                        sqliteItems.add(new FahrasDbHelper.FileItem(f.getAbsolutePath(), fname, relFolder, fType, ext, sz, mt));
                    }
                }

                if (nativeDb != null && !sqliteItems.isEmpty()) {
                    nativeDb.syncScannedFiles(sqliteItems);
                }

                JSONArray arr = new JSONArray();
                int jsLimit = Math.min(sqliteItems.size(), jsLimitCap);
                for (int i = 0; i < jsLimit; i++) {
                    FahrasDbHelper.FileItem it = sqliteItems.get(i);
                    JSONObject obj = new JSONObject();
                    obj.put("name", it.name);
                    obj.put("path", it.path);
                    obj.put("folder", it.folder);
                    obj.put("size", it.size);
                    obj.put("mtime", it.mtime);
                    arr.put(obj);
                }
                return arr.toString();
            } catch (Exception e) {
                return "[]";
            }
        }

        private List<FahrasDbHelper.FileItem> scanMediaStoreFast(String rootPath, int maxCap) {
            List<FahrasDbHelper.FileItem> out = new ArrayList<>();
            Cursor cursor = null;
            try {
                Uri uri = MediaStore.Files.getContentUri("external");
                String[] proj = new String[]{
                        MediaStore.Files.FileColumns.DATA,
                        MediaStore.Files.FileColumns.DISPLAY_NAME,
                        MediaStore.Files.FileColumns.SIZE,
                        MediaStore.Files.FileColumns.DATE_MODIFIED
                };
                String sel = MediaStore.Files.FileColumns.SIZE + " > 0";
                String sort = MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC";
                cursor = getContentResolver().query(uri, proj, sel, null, sort);
                if (cursor == null) return out;
                int cData = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA);
                int cName = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME);
                int cSize = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE);
                int cMtime = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED);
                while (cursor.moveToNext() && out.size() < maxCap) {
                    String path = cData >= 0 ? cursor.getString(cData) : null;
                    if (path == null || path.isEmpty()) continue;
                    if (path.contains("/.") || path.contains("/Android/data/") || path.contains("/Android/obb/")) continue;
                    String fname = cName >= 0 ? cursor.getString(cName) : null;
                    if (fname == null || fname.isEmpty()) {
                        int slash = path.lastIndexOf('/');
                        fname = slash >= 0 ? path.substring(slash + 1) : path;
                    }
                    if (fname.startsWith(".")) continue;
                    long sz = cSize >= 0 ? cursor.getLong(cSize) : 0L;
                    if (sz <= 0) continue;
                    long mtSec = cMtime >= 0 ? cursor.getLong(cMtime) : 0L;
                    long mt = mtSec > 100000000000L ? mtSec : (mtSec * 1000L);
                    int slash = path.lastIndexOf('/');
                    String parent = slash > 0 ? path.substring(0, slash) : "";
                    String relFolder = parent.startsWith(rootPath) ? parent.substring(rootPath.length()) : parent;
                    if (relFolder.startsWith("/")) relFolder = relFolder.substring(1);
                    if (relFolder.isEmpty()) relFolder = "Internal Storage";
                    int dot = fname.lastIndexOf('.');
                    String ext = (dot > 0 && dot < fname.length() - 1) ? fname.substring(dot + 1).toUpperCase(Locale.US) : "FILE";
                    String fType = inferSimpleType(fname);
                    out.add(new FahrasDbHelper.FileItem(path, fname, relFolder, fType, ext, sz, mt));
                }
            } catch (Exception ignored) {
            } finally {
                if (cursor != null) {
                    try { cursor.close(); } catch (Exception ignored) {}
                }
            }
            return out;
        }

        @JavascriptInterface
        public String querySqliteFiles(String queryText, int limit) {
            if (nativeDb == null) return "[]";
            return nativeDb.queryFiles(queryText, limit);
        }

        @JavascriptInterface
        public int getSqliteTotalCount() {
            if (nativeDb == null) return 0;
            return nativeDb.getTotalCount();
        }

        @JavascriptInterface
        public String getUninspectedSqliteMedia(int limit) {
            if (nativeDb == null) return "[]";
            return nativeDb.getUninspectedMedia(limit);
        }

        @JavascriptInterface
        public void updateSqliteFileMeta(final String path, final String ocrText, final String aiTags, final String city, final String category, final int visualChecked) {
            if (nativeDb != null) {
                bgExecutor.execute(new Runnable() {
                    @Override
                    public void run() {
                        nativeDb.updateFileMetadata(path, ocrText, aiTags, city, category, visualChecked);
                    }
                });
            }
        }

        @JavascriptInterface
        public void inspectPhotoNativeAsync(final String path, final String reqId) {
            bgExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final String lower = path == null ? "" : path.toLowerCase(Locale.US);
                    final boolean isVid = lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".mkv")
                            || lower.endsWith(".webm") || lower.endsWith(".3gp") || lower.endsWith(".avi") || lower.endsWith(".m4v");
                    final String res = isVid ? inspectVideoNative(path) : inspectPhotoNative(path);
                    if (webView != null) {
                        webView.post(new Runnable() {
                            @Override
                            public void run() {
                                webView.evaluateJavascript(
                                        "window.__onNativeAsyncResult && window.__onNativeAsyncResult(" + JSONObject.quote(reqId) + "," + JSONObject.quote(res) + ");",
                                        null);
                            }
                        });
                    }
                }
            });
        }

        @JavascriptInterface
        public void extractDocTextAsync(final String path, final String reqId) {
            bgExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final String res = extractDocText(path);
                    if (webView != null) {
                        webView.post(new Runnable() {
                            @Override
                            public void run() {
                                webView.evaluateJavascript(
                                        "window.__onNativeAsyncResult && window.__onNativeAsyncResult(" + JSONObject.quote(reqId) + "," + JSONObject.quote(res) + ");",
                                        null);
                            }
                        });
                    }
                }
            });
        }

        @JavascriptInterface
        public void classifyPickedImageBase64Async(final String dataUrl, final String reqId) {
            bgExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    JSONObject res = new JSONObject();
                    try {
                        String b64 = dataUrl == null ? "" : dataUrl;
                        int comma = b64.indexOf(',');
                        if (comma >= 0) b64 = b64.substring(comma + 1);
                        byte[] raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                        BitmapFactory.Options opts = new BitmapFactory.Options();
                        opts.inPreferredConfig = Bitmap.Config.RGB_565;
                        Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
                        if (bmp != null) {
                            analyzeBitmapAi(bmp, res, true);
                            bmp.recycle();
                        }
                    } catch (Exception ignored) {}
                    final String out = res.toString();
                    if (webView != null) {
                        webView.post(new Runnable() {
                            @Override
                            public void run() {
                                webView.evaluateJavascript(
                                        "window.__onNativeAsyncResult && window.__onNativeAsyncResult(" + JSONObject.quote(reqId) + "," + JSONObject.quote(out) + ");",
                                        null);
                            }
                        });
                    }
                }
            });
        }

        private void walkDir(File dir, List<File> out, int depth) {
            if (dir == null || depth > 8 || out.size() >= 50000) return;
            String dName = dir.getName();
            if (dName.startsWith(".") || "obb".equalsIgnoreCase(dName) || "cache".equalsIgnoreCase(dName)) return;
            if (depth == 1 && "Android".equals(dName)) return;
            File[] list = dir.listFiles();
            if (list == null) return;
            for (File f : list) {
                if (f.getName().startsWith(".")) continue;
                if (f.isDirectory()) {
                    walkDir(f, out, depth + 1);
                } else if (f.length() > 0) {
                    out.add(f);
                }
            }
        }

        /**
         * Fast 4-in-1 Native Photo AI Inspector (100% Offline):
         * 1. Extracts real EXIF GPS (lat, lng) + EXIF DateTime
         * 2. Detects printed paper documents / ID cards / bank receipts / notes in camera photos (< 4ms)
         * 3. Offline AI Vision scene & object classifier (car/vehicle, sea/beach, nature, sunset/desert, night, food)
         * 4. Detects human faces on-device via Android FaceDetector and returns normalized crop coordinates + signature
         */
        @JavascriptInterface
        public String inspectPhotoNative(String path) {
            JSONObject res = new JSONObject();
            if (!isSafeOrVaultPath(path)) return res.toString();
            try {
                File f = new File(path);
                if (!f.exists()) return res.toString();
                String lower = f.getName().toLowerCase(Locale.US);

                // 1. EXIF GPS & Date
                if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".heic") || lower.endsWith(".webp")) {
                    try {
                        ExifInterface exif = new ExifInterface(path);
                        float[] latLong = new float[2];
                        if (exif.getLatLong(latLong)) {
                            res.put("lat", (double) latLong[0]);
                            res.put("lng", (double) latLong[1]);
                        }
                        String dt = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
                        if (dt == null) dt = exif.getAttribute(ExifInterface.TAG_DATETIME);
                        if (dt != null && dt.length() >= 19) {
                            String iso = dt.substring(0, 4) + "-" + dt.substring(5, 7) + "-" + dt.substring(8, 10)
                                    + "T" + dt.substring(11, 19);
                            res.put("exifDate", iso);
                        }
                    } catch (Exception ignored) {}
                }

                // 2. Fast Visual Paper / ID Card / Receipt / Scene & Object AI Vision Analysis
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(path, bounds);
                int ow = bounds.outWidth;
                int oh = bounds.outHeight;
                if (ow <= 0 || oh <= 0) return res.toString();

                int sample = 1;
                int maxDim = Math.max(ow, oh);
                while (maxDim / sample > 440) sample *= 2;

                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = sample;
                opts.inPreferredConfig = Bitmap.Config.RGB_565;
                Bitmap bmp = BitmapFactory.decodeFile(path, opts);
                if (bmp == null) return res.toString();

                analyzeBitmapAi(bmp, res, true);
                bmp.recycle();
            } catch (Exception ignored) {}
            return res.toString();
        }

        @JavascriptInterface
        public String inspectVideoNative(String path) {
            JSONObject res = new JSONObject();
            if (!isSafeOrVaultPath(path)) return res.toString();
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            try {
                File f = new File(path);
                if (!f.exists()) return res.toString();
                mmr.setDataSource(path);
                String loc = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION);
                if (loc != null && loc.length() >= 6) {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("([+-]\\d+\\.\\d+)([+-]\\d+\\.\\d+)").matcher(loc);
                    if (m.find()) {
                        res.put("lat", Double.parseDouble(m.group(1)));
                        res.put("lng", Double.parseDouble(m.group(2)));
                    }
                }
                long durMs = 0L;
                try {
                    String dStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (dStr != null) durMs = Long.parseLong(dStr);
                } catch (Exception ignored) {}

                long[] frameTimesUs = (durMs > 6000L)
                        ? new long[]{1000000L, (durMs * 1000L) / 2L, (durMs * 1000L * 4L) / 5L}
                        : new long[]{500000L};

                java.util.LinkedHashSet<String> mergedTags = new java.util.LinkedHashSet<>();
                JSONArray mergedFaces = new JSONArray();
                for (long tUs : frameTimesUs) {
                    Bitmap raw = mmr.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (raw == null && tUs == frameTimesUs[0]) raw = mmr.getFrameAtTime(0L);
                    if (raw == null) continue;
                    int w = raw.getWidth();
                    int h = raw.getHeight();
                    Bitmap scaled = raw;
                    int maxD = Math.max(w, h);
                    if (maxD > 360) {
                        float sc = 360f / maxD;
                        scaled = Bitmap.createScaledBitmap(raw, Math.max(2, Math.round(w * sc)), Math.max(2, Math.round(h * sc)), true);
                    }
                    Bitmap rgb565 = scaled.getConfig() == Bitmap.Config.RGB_565 ? scaled : scaled.copy(Bitmap.Config.RGB_565, false);
                    if (rgb565 != null) {
                        JSONObject fRes = new JSONObject();
                        analyzeBitmapAi(rgb565, fRes, false);
                        JSONArray ft = fRes.optJSONArray("aiTags");
                        if (ft != null) {
                            for (int i = 0; i < ft.length(); i++) mergedTags.add(ft.optString(i));
                        }
                        JSONArray ff = fRes.optJSONArray("faces");
                        if (ff != null && mergedFaces.length() < 5) {
                            for (int i = 0; i < ff.length() && mergedFaces.length() < 5; i++) mergedFaces.put(ff.optJSONObject(i));
                        }
                        if (rgb565 != scaled) rgb565.recycle();
                    }
                    if (scaled != raw) scaled.recycle();
                    raw.recycle();
                }
                JSONArray finalTags = new JSONArray();
                for (String tg : mergedTags) if (tg != null && !tg.isEmpty()) finalTags.put(tg);
                res.put("aiTags", finalTags);
                res.put("faces", mergedFaces);
            } catch (Exception ignored) {
            } finally {
                try { mmr.release(); } catch (Exception ignored) {}
            }
            return res.toString();
        }

        private void analyzeBitmapAi(Bitmap bmp, JSONObject res, boolean allowDocFlag) {
            try {
                int bw = bmp.getWidth();
                int bh = bmp.getHeight();
                if (bw <= 2 || bh <= 2) return;

                int paperLight = 0, coloredPaper = 0, inkEdges = 0, samples = 0;
                int bluePx = 0, topBlue = 0, greenPx = 0, warmPx = 0, darkPx = 0, metalAsphaltLower = 0, centerWarmFood = 0, strongBottomEdges = 0;
                long lumGradSum = 0;
                int lumGradCount = 0;
                int stepY = Math.max(1, bh / 48);
                int stepX = Math.max(1, bw / 48);
                int prevLum = -1;

                for (int y = stepY; y < bh - stepY; y += stepY) {
                    prevLum = -1;
                    boolean isTop = y < (bh * 0.42);
                    boolean isBottom = y > (bh * 0.55);
                    boolean isCenterY = y > (bh * 0.25) && y < (bh * 0.78);
                    for (int x = stepX; x < bw - stepX; x += stepX) {
                        int c = bmp.getPixel(x, y);
                        int r = Color.red(c);
                        int g = Color.green(c);
                        int b = Color.blue(c);
                        int mx = Math.max(r, Math.max(g, b));
                        int mn = Math.min(r, Math.min(g, b));
                        int lum = (r * 299 + g * 587 + b * 114) / 1000;
                        samples++;
                        if (prevLum >= 0) {
                            lumGradSum += Math.abs(lum - prevLum);
                            lumGradCount++;
                        }
                        if (lum > 172 && (mx - mn) < 34) paperLight++;
                        else if (lum > 140 && (mx - mn) >= 38 && (mx - mn) < 135) coloredPaper++;
                        if (prevLum >= 0 && Math.abs(lum - prevLum) > 48 && Math.max(lum, prevLum) > 160) inkEdges++;

                        if (b > r + 24 && b > g + 8) { bluePx++; if (isTop) topBlue++; }
                        if (g > r + 15 && g > b + 12) greenPx++;
                        if (r > b + 40 && g > b + 16 && lum > 80) warmPx++;
                        if (lum < 52) darkPx++;
                        if (isBottom && (mx - mn) < 22 && lum >= 38 && lum <= 145) metalAsphaltLower++;
                        if (isBottom && prevLum >= 0 && Math.abs(lum - prevLum) > 55) strongBottomEdges++;
                        if (isCenterY && x > (bw * 0.22) && x < (bw * 0.78) && r > b + 35 && lum > 75) centerWarmFood++;

                        prevLum = lum;
                    }
                }

                float paperRatio = samples > 0 ? (float) paperLight / samples : 0f;
                float edgeRatio = samples > 0 ? (float) inkEdges / samples : 0f;
                float colorSheetRatio = samples > 0 ? (float) coloredPaper / samples : 0f;

                boolean isDocPhoto = allowDocFlag && ((paperRatio >= 0.33f && edgeRatio >= 0.042f)
                        || (paperRatio >= 0.52f && edgeRatio >= 0.025f));
                boolean isNoteOrCard = allowDocFlag && !isDocPhoto && (colorSheetRatio >= 0.36f && edgeRatio >= 0.035f);
                boolean isBlurry = allowDocFlag && !isDocPhoto && lumGradCount > 100 && (((float) lumGradSum / lumGradCount) < 5.2f);
                res.put("isDocPhoto", isDocPhoto);
                res.put("isNoteOrCard", isNoteOrCard);
                res.put("isBlurry", isBlurry);

                java.util.LinkedHashSet<String> tagSet = new java.util.LinkedHashSet<>();
                if (isDocPhoto) {
                    tagSet.add("مستند"); tagSet.add("وثيقة"); tagSet.add("وثيقه"); tagSet.add("ورقة"); tagSet.add("ورقه"); tagSet.add("document"); tagSet.add("paper");
                } else if (samples > 0) {
                    if ((float) bluePx / samples > 0.22f || (float) topBlue / samples > 0.14f) {
                        tagSet.add("بحر"); tagSet.add("سماء"); tagSet.add("شاطئ"); tagSet.add("sea"); tagSet.add("sky"); tagSet.add("beach"); tagSet.add("blue");
                    }
                    if ((float) greenPx / samples > 0.20f) {
                        tagSet.add("طبيعة"); tagSet.add("طبيعه"); tagSet.add("اشجار"); tagSet.add("حديقة"); tagSet.add("nature"); tagSet.add("trees"); tagSet.add("green");
                    }
                    if ((float) warmPx / samples > 0.24f) {
                        tagSet.add("غروب"); tagSet.add("صحراء"); tagSet.add("رمل"); tagSet.add("sunset"); tagSet.add("desert");
                    }
                    if ((float) darkPx / samples > 0.55f) {
                        tagSet.add("ليل"); tagSet.add("ظلام"); tagSet.add("night"); tagSet.add("dark");
                    }
                    if ((float) metalAsphaltLower / samples > 0.24f && (float) strongBottomEdges / samples > 0.045f && (float) greenPx / samples < 0.15f) {
                        tagSet.add("سيارة"); tagSet.add("سياره"); tagSet.add("مركبة"); tagSet.add("مركبه"); tagSet.add("موتر"); tagSet.add("car"); tagSet.add("vehicle"); tagSet.add("auto");
                    }
                    if ((float) centerWarmFood / samples > 0.16f && (float) warmPx / samples < 0.30f) {
                        tagSet.add("طعام"); tagSet.add("وجبة"); tagSet.add("وجبه"); tagSet.add("اكل"); tagSet.add("food"); tagSet.add("meal");
                    }
                }

                // Neural TensorFlow Lite MobileNet Classification (1,001 Real-World Objects Offline)
                if (!isDocPhoto) {
                    try {
                        List<String> nnTags = FahrasVisionAI.getInstance(MainActivity.this).classifyBitmap(bmp);
                        tagSet.addAll(nnTags);
                    } catch (Throwable ignored) {}
                }

                // 3. Offline On-Device Face Detection
                Bitmap faceBmp = bmp;
                if (bw % 2 != 0 && bw > 2) {
                    faceBmp = Bitmap.createBitmap(bmp, 0, 0, bw - 1, bh);
                }
                int fw = faceBmp.getWidth();
                int fh = faceBmp.getHeight();
                FaceDetector.Face[] detected = new FaceDetector.Face[5];
                int faceCount = 0;
                try {
                    FaceDetector detector = new FaceDetector(fw, fh, 5);
                    faceCount = detector.findFaces(faceBmp, detected);
                } catch (Exception ignored) {}

                JSONArray facesArr = new JSONArray();
                for (int i = 0; i < faceCount; i++) {
                    FaceDetector.Face fc = detected[i];
                    if (fc == null || fc.confidence() < 0.32f) continue;
                    float eyeDist = fc.eyesDistance();
                    if (eyeDist < 12f) continue;
                    PointF mid = new PointF();
                    fc.getMidPoint(mid);
                    float cx = Math.max(0.05f, Math.min(0.95f, mid.x / fw));
                    float cy = Math.max(0.05f, Math.min(0.95f, mid.y / fh));
                    float rad = Math.max(0.12f, Math.min(0.46f, (eyeDist * 2.15f) / Math.min(fw, fh)));

                    int sx = Math.max(0, Math.min(fw - 1, Math.round(mid.x)));
                    int sy = Math.max(0, Math.min(fh - 1, Math.round(mid.y)));
                    int hy = Math.max(0, Math.min(fh - 1, Math.round(mid.y - eyeDist * 1.1f)));
                    int skinPx = faceBmp.getPixel(sx, sy);
                    int hairPx = faceBmp.getPixel(sx, hy);
                    String sig = String.format(Locale.US, "%01x%01x%01x_%01x%01x",
                            Color.red(skinPx) / 32, Color.green(skinPx) / 32, Color.blue(skinPx) / 32,
                            Color.red(hairPx) / 64, Color.blue(hairPx) / 64);

                    JSONObject fObj = new JSONObject();
                    fObj.put("cx", Math.round(cx * 1000.0) / 1000.0);
                    fObj.put("cy", Math.round(cy * 1000.0) / 1000.0);
                    fObj.put("r", Math.round(rad * 1000.0) / 1000.0);
                    fObj.put("sig", sig);
                    facesArr.put(fObj);
                }
                if (facesArr.length() > 0 && !isDocPhoto) {
                    tagSet.add("شخص"); tagSet.add("وجه"); tagSet.add("انسان");
                    tagSet.add("طفل"); tagSet.add("ولد"); tagSet.add("بنت");
                    tagSet.add("عائلة"); tagSet.add("عائله");
                    tagSet.add("person"); tagSet.add("face"); tagSet.add("child"); tagSet.add("boy"); tagSet.add("girl"); tagSet.add("family");
                }
                JSONArray aiTags = new JSONArray();
                for (String t : tagSet) if (t != null && !t.isEmpty()) aiTags.put(t);
                res.put("faces", facesArr);
                res.put("aiTags", aiTags);

                if (faceBmp != bmp) faceBmp.recycle();
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public int getPdfPageCount(String path) {
            if (!isSafeOrVaultPath(path)) return 0;
            ParcelFileDescriptor pfd = null;
            PdfRenderer renderer = null;
            try {
                File f = new File(path);
                if (!f.exists()) return 0;
                pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
                renderer = new PdfRenderer(pfd);
                return renderer.getPageCount();
            } catch (Exception e) {
                return 0;
            } finally {
                try { if (renderer != null) renderer.close(); } catch (Exception ignored) {}
                try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
            }
        }

        @JavascriptInterface
        public String extractDocText(String path) {
            if (!isSafeOrVaultPath(path)) return "";
            try {
                File f = new File(path);
                if (!f.exists() || f.length() > 35 * 1024 * 1024) return "";
                String lower = f.getName().toLowerCase();
                if (lower.endsWith(".docx") || lower.endsWith(".xlsx") || lower.endsWith(".pptx")) {
                    return extractOfficeZipText(f, lower);
                }
                if (lower.endsWith(".txt") || lower.endsWith(".csv") || lower.endsWith(".md")
                        || lower.endsWith(".json") || lower.endsWith(".log") || lower.endsWith(".vcf")
                        || lower.endsWith(".xml") || lower.endsWith(".html") || lower.endsWith(".htm")) {
                    InputStream is = new FileInputStream(f);
                    byte[] buf = new byte[(int) Math.min(f.length(), 40000)];
                    int read = is.read(buf);
                    is.close();
                    if (read > 0) {
                        String txt = new String(buf, 0, read, StandardCharsets.UTF_8);
                        if (lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".xml")) {
                            txt = decodeXmlEntities(txt.replaceAll("<[^>]+>", " "));
                        }
                        return txt.trim();
                    }
                }
            } catch (Exception ignored) {}
            return "";
        }

        @JavascriptInterface
        public String moveToPrivateVault(String safeId, String srcPath) {
            if (!isSafeStoragePath(srcPath) || safeId == null) return "";
            try {
                File src = new File(srcPath);
                if (!src.exists() || !src.isFile()) return "";
                File vaultDir = new File(getFilesDir(), "private_vault");
                if (!vaultDir.exists()) vaultDir.mkdirs();
                String cleanId = safeId.replaceAll("[^a-zA-Z0-9_-]", "");
                File dst = new File(vaultDir, cleanId + "_" + src.getName());
                copyFileBytes(src, dst);
                if (dst.exists() && dst.length() == src.length()) {
                    if (src.delete()) {
                        MediaScannerConnection.scanFile(MainActivity.this, new String[]{srcPath}, null, null);
                    }
                    return dst.getAbsolutePath();
                }
            } catch (Exception ignored) {}
            return "";
        }

        @JavascriptInterface
        public String restoreFromPrivateVault(String vaultPath, String origPath) {
            if (!isSafeOrVaultPath(vaultPath) || !isSafeStoragePath(origPath)) return "";
            try {
                File vFile = new File(vaultPath);
                if (!vFile.exists()) return "";
                File dst = new File(origPath);
                File parent = dst.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                copyFileBytes(vFile, dst);
                if (dst.exists() && dst.length() == vFile.length()) {
                    vFile.delete();
                    MediaScannerConnection.scanFile(MainActivity.this, new String[]{dst.getAbsolutePath()}, null, null);
                    return dst.getAbsolutePath();
                }
            } catch (Exception ignored) {}
            return "";
        }

        @JavascriptInterface
        public boolean deletePhoneFile(String path) {
            if (!isSafeOrVaultPath(path)) return false;
            try {
                boolean ok = new File(path).delete();
                if (ok && isSafeStoragePath(path)) {
                    MediaScannerConnection.scanFile(MainActivity.this, new String[]{path}, null, null);
                }
                return ok;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public boolean openExternal(String path) {
            if (!isSafeStoragePath(path)) return false;
            try {
                final File f = new File(path);
                if (!f.exists()) return false;
                final Uri contentUri = PhoneFileProvider.buildUriForFile(f);
                final String mime = PhoneFileProvider.resolveMimeType(f.getName());
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Intent viewIntent = new Intent(Intent.ACTION_VIEW);
                            viewIntent.setDataAndType(contentUri, mime);
                            viewIntent.setClipData(ClipData.newRawUri(f.getName(), contentUri));
                            viewIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                            Intent chooser = Intent.createChooser(viewIntent, f.getName());
                            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(chooser);
                        } catch (Exception err) {
                            Toast.makeText(MainActivity.this, "لا يوجد تطبيق خارجي مثبت لفتح هذا النوع من الملفات", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public boolean sharePhoneFile(String path) {
            if (!isSafeStoragePath(path)) return false;
            try {
                final File f = new File(path);
                if (!f.exists()) return false;
                final Uri contentUri = PhoneFileProvider.buildUriForFile(f);
                final String mime = PhoneFileProvider.resolveMimeType(f.getName());
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Intent shareIntent = new Intent(Intent.ACTION_SEND);
                            shareIntent.setType(mime);
                            shareIntent.putExtra(Intent.EXTRA_STREAM, contentUri);
                            shareIntent.setClipData(ClipData.newRawUri(f.getName(), contentUri));
                            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                            Intent chooser = Intent.createChooser(shareIntent, f.getName());
                            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(chooser);
                        } catch (Exception ignored) {}
                    }
                });
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public boolean shareMultiplePhoneFiles(String jsonPaths) {
            try {
                JSONArray arr = new JSONArray(jsonPaths);
                final ArrayList<Uri> uris = new ArrayList<>();
                ClipData clip = null;
                for (int i = 0; i < arr.length(); i++) {
                    String p = arr.optString(i, "");
                    if (!isSafeStoragePath(p)) continue;
                    File f = new File(p);
                    if (!f.exists()) continue;
                    Uri u = PhoneFileProvider.buildUriForFile(f);
                    uris.add(u);
                    if (clip == null) clip = ClipData.newRawUri(f.getName(), u);
                    else clip.addItem(new ClipData.Item(u));
                }
                if (uris.isEmpty()) return false;
                final ClipData finalClip = clip;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Intent shareIntent = new Intent(Intent.ACTION_SEND_MULTIPLE);
                            shareIntent.setType("*/*");
                            shareIntent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                            if (finalClip != null) shareIntent.setClipData(finalClip);
                            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                            Intent chooser = Intent.createChooser(shareIntent, "مشاركة الملفات");
                            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(chooser);
                        } catch (Exception ignored) {}
                    }
                });
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public void startNativeVoice(String lang) {
            try {
                Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
                startActivityForResult(intent, REQ_VOICE);
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public boolean authenticateBiometric() {
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (km == null || !km.isDeviceSecure()) return true;
            if (deviceUnlockedSession) return true;
            Intent i = km.createConfirmDeviceCredentialIntent("فَهْرَس AI", "تحقق بالبصمة أو قفل الشاشة");
            if (i != null) {
                startActivityForResult(i, REQ_KEYGUARD);
            }
            return deviceUnlockedSession;
        }

        @JavascriptInterface
        public int getApkBuild() {
            return APK_BUILD_CODE;
        }

        @JavascriptInterface
        public String fetchRemoteText(String urlStr) {
            if (urlStr == null || !urlStr.startsWith("https://raw.githubusercontent.com/alshariah-crypto/fahras-ai/")) {
                return "";
            }
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(10000);
                conn.setUseCaches(false);
                if (conn.getResponseCode() == 200) {
                    InputStream is = conn.getInputStream();
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
                    is.close();
                    return new String(bos.toByteArray(), StandardCharsets.UTF_8);
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            return "";
        }

        @JavascriptInterface
        public boolean applyOtaUpdate(String urlStr) {
            String html = fetchRemoteText(urlStr);
            if (html == null || html.length() < 5000 || !html.contains("<!DOCTYPE html>") || !html.contains("FahrasAI_DB_v4")) {
                return false;
            }
            try {
                File tmp = new File(getFilesDir(), "ota_index.tmp");
                File out = new File(getFilesDir(), "ota_index.html");
                FileOutputStream fos = new FileOutputStream(tmp);
                fos.write(html.getBytes(StandardCharsets.UTF_8));
                fos.flush();
                fos.close();
                if (out.exists()) out.delete();
                if (tmp.renameTo(out)) {
                    getSharedPreferences("fahras_ota", MODE_PRIVATE).edit().putInt("ota_base_apk", APK_BUILD_CODE).apply();
                    return true;
                }
            } catch (Exception ignored) {}
            return false;
        }

        @JavascriptInterface
        public void downloadNewApk(String apkUrl) {
            if (apkUrl == null || !apkUrl.startsWith("https://")) return;
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception ignored) {}
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE_CHOOSER) {
            if (filePathCallback == null) return;
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    results = new Uri[count];
                    for (int i = 0; i < count; i++) results[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        } else if (requestCode == REQ_VOICE && resultCode == Activity.RESULT_OK && data != null) {
            ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (matches != null && !matches.isEmpty()) {
                final String spoken = JSONObject.quote(matches.get(0));
                webView.post(new Runnable() {
                    @Override
                    public void run() {
                        webView.evaluateJavascript("window.onNativeVoiceResult && window.onNativeVoiceResult(" + spoken + ");", null);
                    }
                });
            }
        } else if (requestCode == REQ_KEYGUARD) {
            final boolean ok = (resultCode == Activity.RESULT_OK);
            if (ok) deviceUnlockedSession = true;
            if (webView != null) {
                webView.post(new Runnable() {
                    @Override
                    public void run() {
                        webView.evaluateJavascript("window.onNativeBiometricResult && window.onNativeBiometricResult(" + ok + ");", null);
                    }
                });
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript(
                    "(function(){return (typeof window.onNativeBackPressed==='function')?window.onNativeBackPressed():'exit';})();",
                    new android.webkit.ValueCallback<String>() {
                        @Override
                        public void onReceiveValue(String value) {
                            if (value != null && value.contains("handled")) return;
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (webView.canGoBack()) webView.goBack();
                                    else finish();
                                }
                            });
                        }
                    });
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        try { bgExecutor.shutdownNow(); } catch (Exception ignored) {}
        super.onDestroy();
    }
}
