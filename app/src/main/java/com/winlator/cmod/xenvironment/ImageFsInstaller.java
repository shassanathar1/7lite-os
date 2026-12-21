package com.winlator.cmod.xenvironment;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Build;
import android.text.Html;
import android.util.Log;

import com.winlator.cmod.MainActivity;
import com.winlator.cmod.R;
import com.winlator.cmod.SettingsFragment;
import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.ContainerManager;
import com.winlator.cmod.core.AppUtils;
import com.winlator.cmod.core.DownloadProgressDialog;
import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.core.TarCompressorUtils;
import com.winlator.cmod.core.WineInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public abstract class ImageFsInstaller {
    private static final String TAG = "ImageFsInstaller";

    public static final byte LATEST_VERSION = 24;

    private static final String MANIFEST_URL =
            "https://github.com/shassanathar1/SmartX-Emulator-/releases/download/latest/latest-manifest.json";

    private static final ExecutorService INSTALL_EXECUTOR =
            Executors.newSingleThreadExecutor();

    private static final String[] REQUIRED_ARCHIVES = {
            "imagefs.txz",
            "proton-9.0-x86_64.txz",
            "proton-9.0-arm64ec.txz"
    };

    private static final class RuntimeAsset {
        final String url;
        final String sha256;

        RuntimeAsset(String url, String sha256) {
            this.url = url;
            this.sha256 = sha256;
        }
    }

    private static Map<String, RuntimeAsset> readManifest()
            throws Exception {

        HttpURLConnection connection =
                (HttpURLConnection) new URL(MANIFEST_URL)
                        .openConnection();

        connection.setConnectTimeout(30000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty(
                "User-Agent",
                "SmartX-Emulator"
        );

        try {
            int status = connection.getResponseCode();

            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException(
                        "Manifest download failed. HTTP " + status
                );
            }

            StringBuilder json = new StringBuilder();

            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[8192];
                int count;

                while ((count = input.read(buffer)) != -1) {
                    json.append(
                            new String(
                                    buffer,
                                    0,
                                    count,
                                    "UTF-8"
                            )
                    );
                }
            }

            JSONObject root = new JSONObject(json.toString());
            JSONArray assets = root.getJSONArray("assets");

            Map<String, RuntimeAsset> result = new HashMap<>();

            for (int i = 0; i < assets.length(); i++) {
                JSONObject item = assets.getJSONObject(i);

                String name = item.getString("name");
                String url = item.getString("url");

                String hash = item.getString("sha256")
                        .toLowerCase(Locale.ROOT);

                if (!url.startsWith("https://")) {
                    throw new IOException(
                            "Invalid download URL: " + name
                    );
                }

                if (!hash.matches("[0-9a-f]{64}")) {
                    throw new IOException(
                            "Invalid SHA-256: " + name
                    );
                }

                result.put(
                        name,
                        new RuntimeAsset(url, hash)
                );
            }

            for (String name : REQUIRED_ARCHIVES) {
                if (!result.containsKey(name)) {
                    throw new IOException(
                            "Required archive missing from manifest: "
                                    + name
                    );
                }
            }

            return result;

        } finally {
            connection.disconnect();
        }
    }

    private static String calculateSha256(File file)
            throws Exception {

        MessageDigest digest =
                MessageDigest.getInstance("SHA-256");

        try (InputStream input =
                     new BufferedInputStream(
                             new FileInputStream(file)
                     )) {

            byte[] buffer = new byte[1024 * 1024];
            int count;

            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
        }

        StringBuilder result = new StringBuilder();

        for (byte value : digest.digest()) {
            result.append(
                    String.format(
                            Locale.ROOT,
                            "%02x",
                            value & 0xff
                    )
            );
        }

        return result.toString();
    }

    private static int calculateDownloadProgress(
            int archiveIndex,
            long downloaded,
            long total
    ) {
        int start = archiveIndex * 15;

        if (total <= 0) {
            return start;
        }

        int insideArchive =
                (int) Math.min(
                        15,
                        (downloaded * 15L) / total
                );

        return Math.min(45, start + insideArchive);
    }

    private static Map<String, File> downloadArchives(
            Context context,
            DownloadProgressDialog dialog
    ) throws Exception {

        dialog.setStatus("Reading runtime manifest...");
        dialog.setFileName("latest-manifest.json");
        dialog.setProgress(0);

        Map<String, RuntimeAsset> manifest = readManifest();

        File directory = new File(
                context.getFilesDir(),
                "smartx-runtime-downloads"
        );

        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException(
                    "Cannot create runtime download directory"
            );
        }

        Map<String, File> downloaded = new HashMap<>();

        for (int index = 0;
             index < REQUIRED_ARCHIVES.length;
             index++) {

            String name = REQUIRED_ARCHIVES[index];
            RuntimeAsset asset = manifest.get(name);

            File destination = new File(directory, name);
            File partial = new File(
                    directory,
                    name + ".part"
            );

            dialog.setStatus("Checking " + name);
            dialog.setFileName(name);

            if (destination.isFile()
                    && destination.length() > 0) {

                dialog.setStatus(
                        "Verifying existing download..."
                );

                if (calculateSha256(destination)
                        .equals(asset.sha256)) {

                    downloaded.put(name, destination);

                    dialog.setProgress((index + 1) * 15);
                    continue;
                }
            }

            if (destination.exists()) {
                //noinspection ResultOfMethodCallIgnored
                destination.delete();
            }

            if (partial.exists()) {
                //noinspection ResultOfMethodCallIgnored
                partial.delete();
            }

            Log.i(TAG, "Downloading runtime archive: " + name);

            dialog.setStatus("Downloading runtime file...");

            HttpURLConnection connection =
                    (HttpURLConnection) new URL(asset.url)
                            .openConnection();

            connection.setConnectTimeout(30000);
            connection.setReadTimeout(120000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty(
                    "User-Agent",
                    "SmartX-Emulator"
            );

            try {
                int status = connection.getResponseCode();

                if (status != HttpURLConnection.HTTP_OK) {
                    throw new IOException(
                            "Download failed for " + name
                                    + ". HTTP " + status
                    );
                }

                long total = connection.getContentLength();

                long received = 0;

                try (
                        InputStream input =
                                new BufferedInputStream(
                                        connection.getInputStream()
                                );
                        FileOutputStream output =
                                new FileOutputStream(partial)
                ) {
                    byte[] buffer = new byte[1024 * 1024];
                    int count;

                    while ((count = input.read(buffer)) != -1) {
                        output.write(buffer, 0, count);
                        received += count;

                        if (total > 0) {
                            dialog.setProgress(
                                    calculateDownloadProgress(
                                            index,
                                            received,
                                            total
                                    )
                            );

                            dialog.setDetails(
                                    formatBytes(received)
                                            + " / "
                                            + formatBytes(total)
                            );
                        } else {
                            dialog.setDetails(
                                    formatBytes(received)
                                            + " downloaded"
                            );
                        }
                    }

                    output.flush();
                    output.getFD().sync();
                }

            } finally {
                connection.disconnect();
            }

            dialog.setStatus("Verifying SHA-256...");
            dialog.setDetails("Checking downloaded file integrity");

            if (!partial.isFile()
                    || partial.length() == 0
                    || !calculateSha256(partial)
                            .equals(asset.sha256)) {

                //noinspection ResultOfMethodCallIgnored
                partial.delete();

                throw new IOException(
                        "SHA-256 verification failed for " + name
                );
            }

            if (!partial.renameTo(destination)) {
                //noinspection ResultOfMethodCallIgnored
                partial.delete();

                throw new IOException(
                        "Could not save downloaded archive: " + name
                );
            }

            downloaded.put(name, destination);

            dialog.setProgress((index + 1) * 15);
            dialog.setStatus("Download verified");
            dialog.setDetails(name + " passed SHA-256 verification");

            Log.i(TAG, "Verified runtime archive: " + name);
        }

        return downloaded;
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }

        double kb = bytes / 1024.0;

        if (kb < 1024) {
            return String.format(
                    Locale.ROOT,
                    "%.1f KB",
                    kb
            );
        }

        double mb = kb / 1024.0;

        if (mb < 1024) {
            return String.format(
                    Locale.ROOT,
                    "%.1f MB",
                    mb
            );
        }

        double gb = mb / 1024.0;

        return String.format(
                Locale.ROOT,
                "%.2f GB",
                gb
        );
    }

    private static boolean extractArchive(
            File archive,
            File destination,
            DownloadProgressDialog dialog,
            int progressStart,
            int progressEnd
    ) {

        try {
            if (!destination.exists() && !destination.mkdirs()) {
                return false;
            }

            dialog.setFileName(archive.getName());
            dialog.setStatus("Calculating extraction size...");
            dialog.setDetails(
                    "Preparing " + archive.getName()
            );

            Log.i(
                    TAG,
                    "Extracting: " + archive.getName()
            );

            return TarCompressorUtils.extractWithProgress(
                    TarCompressorUtils.Type.XZ,
                    archive,
                    destination,
                    (entryName, bytesExtracted, totalBytes) -> {

                        int progress;

                        if (totalBytes > 0) {
                            long completed =
                                    Math.min(
                                            bytesExtracted,
                                            totalBytes
                                    );

                            progress =
                                    progressStart
                                            + (int) (
                                            completed
                                                    * (progressEnd
                                                    - progressStart)
                                                    / totalBytes
                                    );
                        } else {
                            progress = progressStart;
                        }

                        dialog.setProgress(progress);
                        dialog.setStatus("Extracting files...");
                        dialog.setDetails(entryName);
                    }
            );

        } catch (Exception e) {
            Log.e(
                    TAG,
                    "Archive extraction failed: "
                            + archive.getName(),
                    e
            );

            return false;
        }
    }

    private static boolean installWine(
            MainActivity activity,
            Map<String, File> archives,
            DownloadProgressDialog dialog
    ) {

        File root = ImageFs.find(activity).getRootDir();
        File opt = new File(root, "opt");

        if (!opt.exists() && !opt.mkdirs()) {
            return false;
        }

        String[] versions = activity.getResources()
                .getStringArray(R.array.wine_entries);

        if (versions.length != 2) {
            Log.e(
                    TAG,
                    "Expected two Wine entries, found "
                            + versions.length
            );
            return false;
        }

        for (int i = 0; i < versions.length; i++) {
            String version = versions[i];

            File archive = archives.get(version + ".txz");

            if (archive == null || !archive.isFile()) {
                Log.e(
                        TAG,
                        "Missing Wine archive: " + version
                );
                return false;
            }

            File destination = new File(opt, version);

            if (destination.exists()) {
                FileUtils.delete(destination);
            }

            if (!destination.mkdirs()) {
                return false;
            }

            int start = i == 0 ? 80 : 89;
            int end = i == 0 ? 89 : 98;

            dialog.setStatus("Installing Wine runtime...");
            dialog.setFileName(version);

            if (!extractArchive(
                    archive,
                    destination,
                    dialog,
                    start,
                    end
            )) {
                return false;
            }

            File[] files = destination.listFiles();

            if (files == null || files.length == 0) {
                Log.e(
                        TAG,
                        "Wine extraction produced an empty directory: "
                                + version
                );
                return false;
            }
        }

        return true;
    }

    private static void clearRoot(File root)
            throws IOException {

        if (!root.exists()) {
            if (!root.mkdirs()) {
                throw new IOException(
                        "Cannot create imagefs directory"
                );
            }
            return;
        }

        if (!root.isDirectory()) {
            FileUtils.delete(root);

            if (!root.mkdirs()) {
                throw new IOException(
                        "Cannot recreate imagefs directory"
                );
            }

            return;
        }

        File[] files = root.listFiles();

        if (files == null) {
            throw new IOException(
                    "Cannot read imagefs directory"
            );
        }

        for (File file : files) {
            if (!file.getName().equals("home")) {
                FileUtils.delete(file);
            }
        }
    }

    private static void resetContainerVersions(Context context) {
        ContainerManager manager =
                new ContainerManager(context);

        for (Container container : manager.getContainers()) {
            String imgVersion =
                    container.getExtra("imgVersion");

            String wineVersion =
                    container.getWineVersion();

            if (imgVersion != null
                    && !imgVersion.isEmpty()
                    && WineInfo.isMainWineVersion(wineVersion)) {

                try {
                    if (Short.parseShort(imgVersion) <= 5) {
                        container.putExtra(
                                "wineprefixNeedsUpdate",
                                "t"
                        );
                    }
                } catch (NumberFormatException e) {
                    Log.w(
                            TAG,
                            "Invalid image version",
                            e
                    );
                }
            }

            container.putExtra("imgVersion", null);
            container.saveData();
        }
    }

    private static boolean validateInstallation(
            MainActivity activity
    ) {
        ImageFs imageFs = ImageFs.find(activity);

        if (!imageFs.isValid()
                || imageFs.getVersion() != LATEST_VERSION) {
            return false;
        }

        File opt = new File(
                imageFs.getRootDir(),
                "opt"
        );

        String[] versions = activity.getResources()
                .getStringArray(R.array.wine_entries);

        for (String version : versions) {
            File directory = new File(opt, version);
            File[] files = directory.listFiles();

            if (!directory.isDirectory()
                    || files == null
                    || files.length == 0) {
                return false;
            }
        }

        return true;
    }

    private static void installRuntime(
            MainActivity activity,
            Runnable completion
    ) {
        AppUtils.keepScreenOn(activity);

        DownloadProgressDialog dialog =
                new DownloadProgressDialog(activity);

        dialog.show(R.string.installing_system_files);

        INSTALL_EXECUTOR.execute(() -> {
            boolean success = false;

            String errorMessage =
                    "Unknown installation error";

            Map<String, File> archives = null;

            try {
                Log.i(
                        TAG,
                        "Starting SmartX runtime installation"
                );

                dialog.setStatus("Preparing download...");
                dialog.setFileName("SmartX runtime");

                archives = downloadArchives(
                        activity,
                        dialog
                );

                File root =
                        ImageFs.find(activity).getRootDir();

                dialog.setStatus(
                        "Preparing Linux filesystem..."
                );

                dialog.setFileName("imagefs.txz");

                clearRoot(root);

                if (!extractArchive(
                        archives.get("imagefs.txz"),
                        root,
                        dialog,
                        45,
                        80
                )) {
                    throw new IOException(
                            "Linux filesystem extraction failed"
                    );
                }

                if (!installWine(
                        activity,
                        archives,
                        dialog
                )) {
                    throw new IOException(
                            "Wine runtime extraction failed"
                    );
                }

                dialog.setStatus(
                        "Writing runtime version..."
                );

                dialog.setFileName("Final validation");

                ImageFs imageFs = ImageFs.find(activity);

                imageFs.createImgVersionFile(
                        LATEST_VERSION
                );

                if (!validateInstallation(activity)) {
                    throw new IOException(
                            "Installed runtime validation failed"
                    );
                }

                dialog.setProgress(99);
                dialog.setStatus(
                        "Updating container settings..."
                );

                SettingsFragment.resetEmulatorsVersion(
                        activity
                );

                resetContainerVersions(activity);

                dialog.setProgress(100);
                dialog.setStatus(
                        "SmartX runtime installation complete"
                );

                dialog.setDetails(
                        "All runtime files installed successfully"
                );

                success = true;

                Log.i(
                        TAG,
                        "SmartX runtime installed successfully"
                );

            } catch (Exception e) {
                errorMessage =
                        e.getMessage() != null
                                ? e.getMessage()
                                : e.getClass().getSimpleName();

                Log.e(
                        TAG,
                        "SmartX runtime installation failed",
                        e
                );

            } finally {
                /*
                 * Keep downloaded archives when installation fails.
                 * They can be reused on the next attempt after
                 * their SHA-256 checks pass.
                 */
                if (success && archives != null) {
                    for (File archive : archives.values()) {
                        if (archive != null && archive.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            archive.delete();
                        }
                    }
                }
            }

            final boolean result = success;
            final String finalError = errorMessage;

            dialog.closeOnUiThread();

            activity.runOnUiThread(() -> {
                if (result) {
                    if (completion != null) {
                        completion.run();
                    }

                } else {
                    new AlertDialog.Builder(activity)
                            .setTitle("SmartX setup failed")
                            .setMessage(
                                    "SmartX could not install its " +
                                    "system files.\n\n" +
                                    "Reason: " + finalError +
                                    "\n\nCheck your internet " +
                                    "connection and available " +
                                    "storage, then try again."
                            )
                            .setPositiveButton(
                                    android.R.string.ok,
                                    null
                            )
                            .show();
                }
            });
        });
    }

    public static void installFromAssets(
            MainActivity activity
    ) {
        installRuntime(activity, null);
    }

    public static void installFromAssets(
            MainActivity activity,
            Runnable completion
    ) {
        installRuntime(activity, completion);
    }

    public static void installIfNeeded(
            MainActivity activity
    ) {
        if (!validateInstallation(activity)) {
            installFromAssets(activity);
        }
    }

    public static void installIfNeeded(
            MainActivity activity,
            Runnable completion
    ) {
        if (validateInstallation(activity)) {
            if (completion != null) {
                completion.run();
            }
            return;
        }

        ImageFs imageFs = ImageFs.find(activity);

        if (imageFs.isValid()
                && imageFs.getVersion() < LATEST_VERSION) {

            String message = activity.getString(
                    R.string.system_update_warning
            );

            CharSequence formatted;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                formatted = Html.fromHtml(
                        message,
                        Html.FROM_HTML_MODE_LEGACY
                );
            } else {
                //noinspection deprecation
                formatted = Html.fromHtml(message);
            }

            new AlertDialog.Builder(activity)
                    .setTitle(
                            "System Files Update Required"
                    )
                    .setMessage(formatted)
                    .setCancelable(false)
                    .setPositiveButton(
                            "Continue",
                            (dialog, which) ->
                                    installFromAssets(
                                            activity,
                                            completion
                                    )
                    )
                    .show();

        } else {
            installFromAssets(
                    activity,
                    completion
            );
        }
    }
}
