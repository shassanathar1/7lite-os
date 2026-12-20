package com.winlator.cmod;

import android.content.Context;
import android.util.Log;

import com.winlator.cmod.container.Container;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Copies smartx-shell.exe (built from shell/smartx-shell.c) from the app assets
 * into the container's C: drive so Wine can run it.
 */
public final class SmartXShell {
    private static final String TAG = "SmartXShell";

    public static final String ASSET_NAME = "smartx-shell.exe";
    /** Path of the exe as Windows/Wine sees it. */
    public static final String WINDOWS_PATH = "C:\\SmartX\\smartx-shell.exe";

    private SmartXShell() {}

    /** Returns the exe location inside the container's drive_c. */
    public static File getExeFile(Container container) {
        return new File(container.getRootDir(), ".wine/drive_c/SmartX/" + ASSET_NAME);
    }

    /** Always overwrites with the bundled version (it is tiny), so updates apply automatically. */
    public static boolean install(Context context, Container container) {
        if (container == null) return false;
        File dest = getExeFile(container);
        File dir = dest.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) {
            Log.e(TAG, "Cannot create " + dir);
            return false;
        }

        File tmp = new File(dest.getPath() + ".tmp");
        try (InputStream in = context.getAssets().open(ASSET_NAME);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        } catch (Exception e) {
            Log.e(TAG, "Failed to copy " + ASSET_NAME + " (is it in app/src/main/assets?)", e);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return false;
        }

        if (dest.exists() && !dest.delete()) {
            Log.w(TAG, "Could not replace existing shell (in use?), keeping old copy");
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return dest.exists();
        }
        return tmp.renameTo(dest);
    }
}
