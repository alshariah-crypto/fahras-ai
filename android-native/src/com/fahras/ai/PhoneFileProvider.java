package com.fahras.ai;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.net.URLConnection;

public class PhoneFileProvider extends ContentProvider {
    public static final String AUTHORITY = "com.fahras.ai.provider";

    public static Uri buildUriForFile(File f) {
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("phone")
                .appendPath(f.getName())
                .appendQueryParameter("path", f.getAbsolutePath())
                .build();
    }

    public static boolean isSafePath(String p) {
        if (p == null || p.isEmpty()) return false;
        try {
            String canon = new File(p).getCanonicalPath();
            String extRoot = Environment.getExternalStorageDirectory().getCanonicalPath();
            return canon.startsWith(extRoot) || canon.startsWith("/storage/") || canon.startsWith("/sdcard/");
        } catch (Exception e) {
            return false;
        }
    }

    public static String resolveMimeType(String name) {
        if (name == null) return "application/octet-stream";
        String lower = name.toLowerCase();
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (lower.endsWith(".doc")) return "application/msword";
        if (lower.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (lower.endsWith(".xls")) return "application/vnd.ms-excel";
        if (lower.endsWith(".pptx")) return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        if (lower.endsWith(".ppt")) return "application/vnd.ms-powerpoint";
        if (lower.endsWith(".txt") || lower.endsWith(".log") || lower.endsWith(".md")) return "text/plain";
        if (lower.endsWith(".csv")) return "text/csv";
        if (lower.endsWith(".rtf")) return "application/rtf";
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".xml")) return "text/xml";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".bmp")) return "image/bmp";
        if (lower.endsWith(".heic") || lower.endsWith(".heif")) return "image/heic";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".mp4") || lower.endsWith(".m4v")) return "video/mp4";
        if (lower.endsWith(".mov")) return "video/quicktime";
        if (lower.endsWith(".mkv")) return "video/x-matroska";
        if (lower.endsWith(".webm")) return "video/webm";
        if (lower.endsWith(".avi")) return "video/x-msvideo";
        if (lower.endsWith(".3gp")) return "video/3gpp";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".m4a")) return "audio/mp4";
        if (lower.endsWith(".wav")) return "audio/wav";
        if (lower.endsWith(".ogg") || lower.endsWith(".opus")) return "audio/ogg";
        if (lower.endsWith(".aac")) return "audio/aac";
        if (lower.endsWith(".flac")) return "audio/flac";
        if (lower.endsWith(".zip")) return "application/zip";
        if (lower.endsWith(".rar")) return "application/vnd.rar";
        if (lower.endsWith(".7z")) return "application/x-7z-compressed";
        if (lower.endsWith(".apk")) return "application/vnd.android.package-archive";
        String g = URLConnection.guessContentTypeFromName(name);
        return g != null ? g : "application/octet-stream";
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolveFile(Uri uri) throws FileNotFoundException {
        if (uri == null) throw new FileNotFoundException("Null URI");
        String path = uri.getQueryParameter("path");
        if (!isSafePath(path)) throw new FileNotFoundException("Forbidden path");
        File f = new File(path);
        if (!f.exists() || !f.isFile()) throw new FileNotFoundException("File missing");
        return f;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File f = resolveFile(uri);
            if (projection == null) {
                projection = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            }
            String[] cols = new String[projection.length];
            Object[] vals = new Object[projection.length];
            int idx = 0;
            for (String col : projection) {
                if (OpenableColumns.DISPLAY_NAME.equals(col)) {
                    cols[idx] = OpenableColumns.DISPLAY_NAME;
                    vals[idx++] = f.getName();
                } else if (OpenableColumns.SIZE.equals(col)) {
                    cols[idx] = OpenableColumns.SIZE;
                    vals[idx++] = f.length();
                } else if ("_data".equals(col)) {
                    cols[idx] = "_data";
                    vals[idx++] = f.getAbsolutePath();
                }
            }
            String[] finalCols = new String[idx];
            Object[] finalVals = new Object[idx];
            System.arraycopy(cols, 0, finalCols, 0, idx);
            System.arraycopy(vals, 0, finalVals, 0, idx);
            MatrixCursor cursor = new MatrixCursor(finalCols, 1);
            cursor.addRow(finalVals);
            return cursor;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public String getType(Uri uri) {
        try {
            File f = resolveFile(uri);
            return resolveMimeType(f.getName());
        } catch (Exception e) {
            String last = uri != null ? uri.getLastPathSegment() : null;
            return resolveMimeType(last);
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolveFile(uri);
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }
}
