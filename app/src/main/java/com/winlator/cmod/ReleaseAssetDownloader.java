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
import java.util.concurrent.Executors;

public class ReleaseAssetDownloader {
    public interface Listener {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
        void onCompleted(File verifiedFile);
        void onError(String reason);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static void downloadAndVerify(
            String urlStr,
            File targetFile,
            String expectedSha256,
            Listener listener
    ) {
        Executors.newSingleThreadExecutor().execute(() -> {
            File partFile = new File(targetFile.getParentFile(), targetFile.getName() + ".part");
            HttpURLConnection conn = null;
            try {
                URL url = new URL(urlStr);
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "7lite-OS");

                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    postError(listener, "HTTP " + code + " downloading asset");
                    return;
                }

                long total = conn.getContentLengthLong();
                long downloaded = 0;
                int lastPercent = -1;

                if (targetFile.getParentFile() != null && !targetFile.getParentFile().exists()) {
                    targetFile.getParentFile().mkdirs();
                }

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
                            MAIN.post(() -> listener.onProgress(pct, d, total));
                        }
                    }
                    out.flush();
                }

                if (expectedSha256 != null && !expectedSha256.isEmpty()) {
                    String actual = sha256Hex(partFile);
                    if (!actual.equalsIgnoreCase(expectedSha256.trim())) {
                        partFile.delete();
                        postError(listener, "SHA-256 mismatch");
                        return;
                    }
                }

                if (targetFile.exists()) targetFile.delete();
                if (!partFile.renameTo(targetFile)) {
                    postError(listener, "Failed to finalize downloaded asset");
                    return;
                }

                MAIN.post(() -> listener.onCompleted(targetFile));
            } catch (Exception e) {
                partFile.delete();
                postError(listener, e.getMessage() != null ? e.getMessage() : "Download failed");
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private static void postError(Listener listener, String reason) {
        MAIN.post(() -> listener.onError(reason));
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
