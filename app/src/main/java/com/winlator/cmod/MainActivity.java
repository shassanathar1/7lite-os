package com.winlator.cmod;

import android.content.Context;
import android.util.Log;

import com.winlator.cmod.container.Container;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

public final class SmartXShell {
    private static final String TAG = "SmartXShell";
    private static final String ASSET_NAME = "smartx-shell.exe";

    private SmartXShell() {}

    public static boolean install(Context context, Container container) {
        if (context == null || container == null) {
            return false;
        }

        File targetDir = resolveDriveCDir(context, container);
        if (targetDir == null) {
            return false;
        }

        if (!targetDir.exists() && !targetDir.mkdirs()) {
            Log.w(TAG, "Unable to create target directory: " + targetDir.getAbsolutePath());
            return false;
        }

        File outFile = new File(targetDir, ASSET_NAME);
        try (InputStream in = context.getAssets().open(ASSET_NAME);
             FileOutputStream out = new FileOutputStream(outFile)) {
            byte[] buffer = new byte[8192];
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
            out.flush();
            return outFile.exists() && outFile.length() > 0;
        } catch (IOException e) {
            Log.w(TAG, "Failed to copy " + ASSET_NAME + " to " + outFile.getAbsolutePath(), e);
            return false;
        }
    }

    private static File resolveDriveCDir(Context context, Container container) {
        File rootDir = container.getRootDir();
        if (rootDir != null) {
            File driveC = new File(rootDir, "drive_c");
            if (driveC.exists() || driveC.mkdirs()) {
                return driveC;
            }
            return rootDir;
        }
        return new File(context.getFilesDir(), "smartx-shell");
    }
}
