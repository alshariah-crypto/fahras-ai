package com.fahras.ai;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.pdf.PdfRenderer;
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
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {
    private static final int APK_BUILD_CODE = 50;
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_VOICE = 1002;
    private static final int REQ_PERMS = 1003;
    private static final int REQ_KEYGUARD = 1004;

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private boolean deviceUnlockedSession = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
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

    private WebResourceResponse servePhoneFile(String filePath) {
        if (!isSafeStoragePath(filePath)) {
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
        if (!isSafeStoragePath(filePath)) return serveBundledAsset("icon.svg");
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

    private WebResourceResponse serveNativeThumb(String filePath) {
        if (!isSafeStoragePath(filePath)) return serveBundledAsset("icon.svg");
        try {
            File f = new File(filePath);
            if (!f.exists()) return serveBundledAsset("icon.svg");

            File cacheDir = new File(getCacheDir(), "thumbs_v5");
            if (!cacheDir.exists()) cacheDir.mkdirs();
            String cacheKey = Integer.toHexString(filePath.hashCode()) + "_" + f.lastModified() + ".jpg";
            File cachedFile = new File(cacheDir, cacheKey);
            if (cachedFile.exists() && cachedFile.length() > 100) {
                return new WebResourceResponse("image/jpeg", null, 200, "OK", corsHeaders(),
                        new FileInputStream(cachedFile));
            }

            String lower = f.getName().toLowerCase();
            byte[] jpegBytes = null;

            if (lower.endsWith(".pdf")) {
                jpegBytes = renderPdfPageBytes(f, 0, 560);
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
                    while (maxDim / sample > 520) sample *= 2;
                    opts.inJustDecodeBounds = false;
                    opts.inSampleSize = sample;
                    bmp = BitmapFactory.decodeFile(filePath, opts);
                }
                if (bmp != null) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.JPEG, 78, bos);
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
                return new WebResourceResponse("image/jpeg", null, 200, "OK", corsHeaders(),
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

        @JavascriptInterface
        public String scanPhoneFiles() {
            try {
                File root = Environment.getExternalStorageDirectory();
                List<File> found = new ArrayList<>();
                walkDir(root, found, 0);
                Collections.sort(found, new Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return Long.compare(b.lastModified(), a.lastModified());
                    }
                });
                int limit = Math.min(found.size(), 4000);
                String rootPath = root.getAbsolutePath();
                JSONArray arr = new JSONArray();
                for (int i = 0; i < limit; i++) {
                    File f = found.get(i);
                    String parent = f.getParent() != null ? f.getParent() : "";
                    String relFolder = parent.startsWith(rootPath) ? parent.substring(rootPath.length()) : parent;
                    if (relFolder.startsWith("/")) relFolder = relFolder.substring(1);
                    if (relFolder.isEmpty()) relFolder = "Internal Storage";
                    JSONObject obj = new JSONObject();
                    obj.put("name", f.getName());
                    obj.put("path", f.getAbsolutePath());
                    obj.put("folder", relFolder);
                    obj.put("size", f.length());
                    obj.put("mtime", f.lastModified());
                    arr.put(obj);
                }
                return arr.toString();
            } catch (Exception e) {
                return "[]";
            }
        }

        private void walkDir(File dir, List<File> out, int depth) {
            if (dir == null || depth > 7 || out.size() >= 6000) return;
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

        @JavascriptInterface
        public int getPdfPageCount(String path) {
            if (!isSafeStoragePath(path)) return 0;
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
            if (!isSafeStoragePath(path)) return "";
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
        public boolean deletePhoneFile(String path) {
            if (!isSafeStoragePath(path)) return false;
            try {
                return new File(path).delete();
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
        } else if (requestCode == REQ_KEYGUARD && resultCode == Activity.RESULT_OK) {
            deviceUnlockedSession = true;
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
