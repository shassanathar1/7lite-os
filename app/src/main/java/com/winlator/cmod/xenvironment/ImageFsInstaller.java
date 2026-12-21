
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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public abstract class ImageFsInstaller {

    private static final String TAG = "ImageFsInstaller";

    public static final byte LATEST_VERSION = 24;

    private static final ExecutorService INSTALL_EXECUTOR =
            Executors.newSingleThreadExecutor();

    /*
     * All runtime archives must be inside:
     * app/src/main/assets/
     */
    private static boolean archiveExists(
            Context context,
            String fileName) {

        try (InputStream input =
                     context.getAssets().open(fileName)) {

            return input.read() >= 0;

        } catch (IOException e) {
            Log.e(TAG, "Bundled archive missing: " + fileName, e);
            return false;
        }
    }

    /*
     * Extract directly from APK assets.
     * No cache or external download locations are used.
     */
    private static boolean extractArchive(
            Context context,
            String fileName,
            File destination) {

        Log.i(TAG, "Extracting APK asset: " + fileName);

        return TarCompressorUtils.extract(
                TarCompressorUtils.Type.XZ,
                context,
                fileName,
                destination
        );
    }

    private static void resetContainerImgVersions(
            Context context) {

        ContainerManager manager = new ContainerManager(context);

        for (Container container : manager.getContainers()) {

            String imgVersion = container.getExtra("imgVersion");
            String wineVersion = container.getWineVersion();

            if (imgVersion != null
                    && !imgVersion.isEmpty()
                    && WineInfo.isMainWineVersion(wineVersion)) {

                try {
                    if (Short.parseShort(imgVersion) <= 5) {
                        container.putExtra(
                                "wineprefixNeedsUpdate", "t"
                        );
                    }
                } catch (NumberFormatException e) {
                    Log.w(TAG, "Invalid container image version", e);
                }
            }

            container.putExtra("imgVersion", null);
            container.saveData();
        }
    }

    private static void removeProvisionMarker(Context context) {

        File marker = new File(
                new File(context.getFilesDir(),
                        "containers/default_7lite"),
                ".provisioned_v1"
        );

        if (marker.exists() && !marker.delete()) {
            Log.w(TAG, "Could not remove provision marker");
        }
    }

    private static void clearRootDir(File rootDir)
            throws IOException {

        if (!rootDir.exists()) {
            if (!rootDir.mkdirs()) {
                throw new IOException(
                        "Cannot create imagefs directory"
                );
            }
            return;
        }

        if (!rootDir.isDirectory()) {
            FileUtils.delete(rootDir);

            if (!rootDir.mkdirs()) {
                throw new IOException(
                        "Cannot recreate imagefs directory"
                );
            }
            return;
        }

        File[] files = rootDir.listFiles();

        if (files == null) {
            throw new IOException(
                    "Cannot read imagefs directory"
            );
        }

        for (File file : files) {

            if (file.isDirectory()
                    && file.getName().equals("home")) {
                continue;
            }

            FileUtils.delete(file);
        }
    }

    private static boolean installWineFromAssets(
            MainActivity activity) {

        String[] versions = activity.getResources()
                .getStringArray(R.array.wine_entries);

        File rootDir = ImageFs.find(activity).getRootDir();

        for (String version : versions) {

            String archiveName = version + ".txz";

            if (!archiveExists(activity, archiveName)) {
                Log.e(TAG, "Missing bundled Wine archive: "
                        + archiveName);
                return false;
            }

            File optDir = new File(rootDir, "opt");

            if (!optDir.exists() && !optDir.mkdirs()) {
                Log.e(TAG, "Cannot create opt directory");
                return false;
            }

            File destination = new File(optDir, version);

            if (!destination.exists() && !destination.mkdirs()) {
                Log.e(TAG, "Cannot create Wine directory: "
                        + destination);
                return false;
            }

            Log.i(TAG, "Installing bundled Wine: " + version);

            boolean extracted = extractArchive(
                    activity,
                    archiveName,
                    destination
            );

            if (!extracted) {
                Log.e(TAG, "Wine extraction failed: "
                        + archiveName);
                return false;
            }

            File[] installedFiles = destination.listFiles();

            if (installedFiles == null
                    || installedFiles.length == 0) {

                Log.e(TAG, "Wine directory is empty: " + version);
                return false;
            }
        }

        return true;
    }

    private static void installRuntime(
            MainActivity activity,
            Runnable onCompletion) {

        AppUtils.keepScreenOn(activity);

        ImageFs imageFs = ImageFs.find(activity);
        File rootDir = imageFs.getRootDir();

        DownloadProgressDialog dialog =
                new DownloadProgressDialog(activity);

        dialog.show(R.string.installing_system_files);

        INSTALL_EXECUTOR.execute(() -> {

            boolean success = false;

            try {

                // Validate all APK archives before modifying existing files.
                if (!archiveExists(activity, "imagefs.txz")) {
                    throw new IOException(
                            "Bundled imagefs.txz is missing"
                    );
                }

                String[] wineVersions = activity.getResources()
                        .getStringArray(R.array.wine_entries);

                for (String version : wineVersions) {

                    String archiveName = version + ".txz";

                    if (!archiveExists(activity, archiveName)) {
                        throw new IOException(
                                "Bundled Wine archive missing: "
                                        + archiveName
                        );
                    }
                }

                Log.i(TAG, "All bundled runtime archives verified");

                clearRootDir(rootDir);

                if (!rootDir.exists() && !rootDir.mkdirs()) {
                    throw new IOException(
                            "Unable to create imagefs directory"
                    );
                }

                // Extract main Linux filesystem directly from APK.
                Log.i(TAG, "Extracting bundled imagefs.txz");

                boolean mainExtracted = extractArchive(
                        activity,
                        "imagefs.txz",
                        rootDir
                );

                if (!mainExtracted) {
                    throw new IOException(
                            "Main filesystem extraction failed"
                    );
                }

                Log.i(TAG, "Linux filesystem extracted");

                // Install both bundled Wine versions.
                if (!installWineFromAssets(activity)) {
                    throw new IOException(
                            "Wine runtime installation failed"
                    );
                }

                Log.i(TAG, "Wine runtime installed");

                imageFs.createImgVersionFile(LATEST_VERSION);

                if (!imageFs.isValid()
                        || imageFs.getVersion() != LATEST_VERSION) {

                    throw new IOException(
                            "Installed filesystem validation failed"
                    );
                }

                SettingsFragment.resetEmulatorsVersion(activity);

                resetContainerImgVersions(activity);

                success = true;

                Log.i(TAG,
                        "SmartX APK-bundled runtime installation completed");

            } catch (Exception e) {

                Log.e(TAG, "Runtime installation failed", e);

                removeProvisionMarker(activity);
            }

            final boolean installationSucceeded = success;

            dialog.closeOnUiThread();

            if (installationSucceeded) {

                if (onCompletion != null) {
                    activity.runOnUiThread(onCompletion);
                }

            } else {

                activity.runOnUiThread(() -> {

                    AppUtils.showToast(
                            activity,
                            R.string.unable_to_install_system_files
                    );

                });
            }
        });
    }

    private static boolean wineInstallationValid(
            Context context) {

        File rootDir = ImageFs.find(context).getRootDir();

        String[] versions = context.getResources()
                .getStringArray(R.array.wine_entries);

        for (String version : versions) {

            File wineDir = new File(
                    new File(rootDir, "opt"),
                    version
            );

            File[] files = wineDir.listFiles();

            if (!wineDir.isDirectory()
                    || files == null
                    || files.length == 0) {

                return false;
            }
        }

        return true;
    }

    public static void installFromAssets(
            final MainActivity activity) {

        installRuntime(activity, null);
    }

    public static void installFromAssets(
            final MainActivity activity,
            final Runnable onCompletion) {

        installRuntime(activity, onCompletion);
    }

    public static void installIfNeeded(
            final MainActivity activity) {

        ImageFs imageFs = ImageFs.find(activity);

        if (!imageFs.isValid()
                || imageFs.getVersion() < LATEST_VERSION
                || !wineInstallationValid(activity)) {

            installFromAssets(activity);
        }
    }

    public static void installIfNeeded(
            final MainActivity activity,
            final Runnable onCompletion) {

        ImageFs imageFs = ImageFs.find(activity);

        boolean valid =
                imageFs.isValid()
                && imageFs.getVersion() >= LATEST_VERSION
                && wineInstallationValid(activity);

        if (valid) {

            if (onCompletion != null) {
                onCompletion.run();
            }

            return;
        }

        if (imageFs.isValid()
                && imageFs.getVersion() < LATEST_VERSION) {

            String message = activity.getString(
                    R.string.system_update_warning
            );

            CharSequence formattedMessage;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                formattedMessage = Html.fromHtml(
                        message,
                        Html.FROM_HTML_MODE_LEGACY
                );
            } else {
                //noinspection deprecation
                formattedMessage = Html.fromHtml(message);
            }

            new AlertDialog.Builder(activity)
                    .setTitle("System Files Update Required")
                    .setMessage(formattedMessage)
                    .setCancelable(false)
                    .setPositiveButton(
                            "Continue",
                            (dialog, which) ->
                                    installFromAssets(
                                            activity,
                                            onCompletion
                                    )
                    )
                    .show();

        } else {

            installFromAssets(activity, onCompletion);
        }
    }
}
