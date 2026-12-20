package com.winlator.cmod;

import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ReleaseAssetDownloader {
    public interface Listener {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
        void onCompleted(File verifiedFile);
        void onError(String reason);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final int MAX_REDIRECTS = 5;

    public static void downloadAndVerify(
            String urlStr,
            File targetFile,
            String expectedSha256,
            Listener listener
    ) {
        IO_EXECUTOR.execute(() -> {
            if (targetFile == null) {
                postError(listener, "Target file is null");
                return;
            }

            File parentDir = targetFile.getParentFile();
            if (parentDir != null && !parentDir.exists() && !parentDir.mkdirs()) {
                postError(listener, "Failed to create destination directory");
                return;
            }

            File partFile = new File(parentDir, targetFile.getName() + ".part");
            HttpURLConnection conn = null;
            try {
                String currentUrl = urlStr;
                int code = -1;

                for (int hops = 0; hops <= MAX_REDIRECTS; hops++) {
                    if (conn != null) conn.disconnect();
                    URL url = new URL(currentUrl);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    conn.setInstanceFollowRedirects(true);
                    conn.setRequestProperty("User-Agent", "7lite-OS");

                    code = conn.getResponseCode();
                    if (code == HttpURLConnection.HTTP_MOVED_PERM
                            || code == HttpURLConnection.HTTP_MOVED_TEMP
                            || code == HttpURLConnection.HTTP_SEE_OTHER
                            || code == 307
                            || code == 308) {
                        String location = conn.getHeaderField("Location");
                        if (location == null || location.isEmpty()) {
                            break;
                        }
                        currentUrl = new URL(url, location).toString();
                        continue;
                    }
                    break;
                }

                if (code < 200 || code >= 300) {
                    postError(listener, "HTTP " + code + " downloading asset");
                    return;
                }

                long total = conn.getContentLengthLong();
                long downloaded = 0;
                int lastPercent = -1;

                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(partFile)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        downloaded += n;
                        int pct = total > 0 ? (int) ((downloaded * 100L) / total) : -1;
                        if (pct != lastPercent) {
                            lastPercent = pct;
                            final long d = downloaded;
                            postProgress(listener, pct, d, total);
                        }
                    }
                    out.flush();
                }

                if (expectedSha256 != null && !expectedSha256.trim().isEmpty()) {
                    String actual = sha256Hex(partFile);
                    if (!actual.equalsIgnoreCase(expectedSha256.trim())) {
                        deleteQuietly(partFile);
                        postError(listener, "SHA-256 mismatch");
                        return;
                    }
                }

                if (targetFile.exists()) {
                    deleteQuietly(targetFile);
                }
                if (!partFile.renameTo(targetFile)) {
                    deleteQuietly(partFile);
                    postError(listener, "Failed to finalize downloaded asset");
                    return;
                }

                MAIN.post(() -> {
                    if (listener != null) listener.onCompleted(targetFile);
                });
            } catch (Exception e) {
                deleteQuietly(partFile);
                postError(listener, e.getMessage() != null ? e.getMessage() : "Download failed");
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private static void postProgress(Listener listener, int pct, long downloaded, long total) {
        if (listener == null) return;
        MAIN.post(() -> listener.onProgress(pct, downloaded, total));
    }

    private static void postError(Listener listener, String reason) {
        if (listener == null) return;
        MAIN.post(() -> listener.onError(reason));
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static String sha256Hex(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }
}
