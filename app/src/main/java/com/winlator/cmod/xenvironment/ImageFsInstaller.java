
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

    private static final String[] REQUIRED_ARCHIVES = {
            "imagefs.txz",
            "proton-9.0-x86_64.txz",
            "proton-9.0-arm64ec.txz"
    };

    private static boolean archiveExists(
            Context context, String name) {

        try (InputStream in = context.getAssets().open(name)) {
            return in.read() >= 0;
        } catch (Exception e) {
            Log.e(TAG, "Missing APK runtime asset: " + name, e);
            return false;
        }
    }

    private static boolean validateAssets(Context context) {
        for (String name : REQUIRED_ARCHIVES) {
            if (!archiveExists(context, name)) {
                Log.e(TAG, "Required runtime unavailable: " + name);
                return false;
            }
        }
        return true;
    }

    private static boolean extractArchive(
            Context context, String name, File destination) {

        try {
            if (!destination.exists() && !destination.mkdirs()) {
                throw new IOException(
                        "Cannot create: " + destination);
            }

            Log.i(TAG, "Extracting bundled archive: " + name);

            boolean result = TarCompressorUtils.extract(
                    TarCompressorUtils.Type.XZ,
                    context,
                    name,
                    destination
            );

            if (!result) {
                Log.e(TAG, "Extraction returned false: " + name);
            }

            return result;

        } catch (Exception e) {
            Log.e(TAG, "Extraction error: " + name, e);
            return false;
        }
    }

    private static boolean installWine(MainActivity activity) {

        File root = ImageFs.find(activity).getRootDir();
        File opt = new File(root, "opt");

        if (!opt.exists() && !opt.mkdirs()) return false;

        String[] versions = activity.getResources()
                .getStringArray(R.array.wine_entries);

        for (String version : versions) {

            String archive = version + ".txz";

            if (!archiveExists(activity, archive)) return false;

            File destination = new File(opt, version);

            if (destination.exists()) {
                FileUtils.delete(destination);
            }

            if (!destination.mkdirs()) {
                Log.e(TAG, "Cannot create Wine directory: " + version);
                return false;
            }

            if (!extractArchive(activity, archive, destination)) {
                return false;
            }

            File[] files = destination.listFiles();

            if (files == null || files.length == 0) {
                Log.e(TAG, "Wine extraction produced empty directory");
                return false;
            }
        }

        return true;
    }

    private static void clearRoot(File root) throws IOException {

        if (!root.exists()) {
            if (!root.mkdirs()) {
                throw new IOException("Cannot create imagefs");
            }
            return;
        }

        if (!root.isDirectory()) {
            FileUtils.delete(root);

            if (!root.mkdirs()) {
                throw new IOException("Cannot recreate imagefs");
            }
            return;
        }

        File[] files = root.listFiles();

        if (files == null) {
            throw new IOException("Cannot read imagefs directory");
        }

        for (File file : files) {
            if (file.getName().equals("home")) continue;
            FileUtils.delete(file);
        }
    }

  
private static void resetContainerVersions(Context context) {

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
                            "wineprefixNeedsUpdate", "t");
                }
            } catch (NumberFormatException e) {
                Log.w(TAG, "Invalid image version", e);
            }
        }

        container.putExtra("imgVersion", null);
        container.saveData();
    }
}
  

    private static boolean validateInstallation(MainActivity activity) {

        ImageFs imageFs = ImageFs.find(activity);

        if (!imageFs.isValid()
                || imageFs.getVersion() != LATEST_VERSION) {
            return false;
        }

        File opt = new File(
                imageFs.getRootDir(), "opt");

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
            MainActivity activity, Runnable completion) {

        AppUtils.keepScreenOn(activity);

        DownloadProgressDialog dialog =
                new DownloadProgressDialog(activity);

        dialog.show(R.string.installing_system_files);

        INSTALL_EXECUTOR.execute(() -> {

            boolean success = false;

            try {
                // Validate APK contents before touching installed files.
                if (!validateAssets(activity)) {
                    throw new IOException(
                            "One or more bundled runtime archives are missing");
                }

                File root = ImageFs.find(activity).getRootDir();

                clearRoot(root);

                if (!extractArchive(
                        activity, "imagefs.txz", root)) {
                    throw new IOException(
                            "Linux filesystem extraction failed");
                }

                if (!installWine(activity)) {
                    throw new IOException(
                            "Wine runtime extraction failed");
                }

                ImageFs imageFs = ImageFs.find(activity);

                imageFs.createImgVersionFile(LATEST_VERSION);

                if (!validateInstallation(activity)) {
                    throw new IOException(
                            "Installed runtime validation failed");
                }

                SettingsFragment.resetEmulatorsVersion(activity);

                resetContainerVersions(activity);

                success = true;

                Log.i(TAG, "SmartX runtime installed successfully");

            } catch (Exception e) {
                Log.e(TAG, "SmartX runtime installation failed", e);
            }

            final boolean result = success;

            dialog.closeOnUiThread();

            activity.runOnUiThread(() -> {

                if (result) {
                    if (completion != null) {
                        completion.run();
                    }
                } else {
                    AppUtils.showToast(
                            activity,
                            R.string.unable_to_install_system_files
                    );
                }
            });
        });
    }

    public static void installFromAssets(MainActivity activity) {
        installRuntime(activity, null);
    }

    public static void installFromAssets(
            MainActivity activity, Runnable completion) {
        installRuntime(activity, completion);
    }

    public static void installIfNeeded(MainActivity activity) {

        if (!validateInstallation(activity)) {
            installFromAssets(activity);
        }
    }

    public static void installIfNeeded(
            MainActivity activity, Runnable completion) {

        if (validateInstallation(activity)) {
            if (completion != null) completion.run();
            return;
        }

        ImageFs imageFs = ImageFs.find(activity);

        if (imageFs.isValid()
                && imageFs.getVersion() < LATEST_VERSION) {

            String message = activity.getString(
                    R.string.system_update_warning);

            CharSequence formatted;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                formatted = Html.fromHtml(
                        message, Html.FROM_HTML_MODE_LEGACY);
            } else {
                //noinspection deprecation
                formatted = Html.fromHtml(message);
            }

            new AlertDialog.Builder(activity)
                    .setTitle("System Files Update Required")
                    .setMessage(formatted)
                    .setCancelable(false)
                    .setPositiveButton("Continue",
                            (dialog, which) ->
                                    installFromAssets(
                                            activity, completion))
                    .show();

        } else {
            installFromAssets(activity, completion);
        }
    }
}
