package com.winlator.cmod;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.webkit.JavascriptInterface;

import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

public class Lite7Bridge {
    private static final String PREF_KEY_CONFIG = "lite7_shell_config_v1";

    private final Context context;
    private final int containerId;
    private final File containerRoot;

    public Lite7Bridge(Context context, int containerId, File containerRoot) {
        this.context = context.getApplicationContext();
        this.containerId = containerId;
        this.containerRoot = containerRoot;
    }

    @JavascriptInterface
    public String loadConfig() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getString(PREF_KEY_CONFIG, "");
    }

    @JavascriptInterface
    public void saveConfig(String json) {
        if (json == null) return;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putString(PREF_KEY_CONFIG, json).apply();
    }

    @JavascriptInterface
    public void applyDisplayConfig(String json) {
        saveConfig(json);
    }

    @JavascriptInterface
    public String listDir(String virtualPath) {
        try {
            File dir = resolveVirtualPath(virtualPath);
            if (dir == null || !dir.exists() || !dir.isDirectory()) {
                return "[]";
            }

            File[] files = dir.listFiles();
            if (files == null || files.length == 0) {
                return "[]";
            }

            Arrays.sort(files, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    if (a.isDirectory() != b.isDirectory()) {
                        return a.isDirectory() ? -1 : 1;
                    }
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });

            String base = (virtualPath == null || virtualPath.trim().isEmpty()) ? "C:" : virtualPath.trim();
            JSONArray arr = new JSONArray();

            for (File f : files) {
                JSONObject item = new JSONObject();
                item.put("name", f.getName());
                String lower = f.getName().toLowerCase(Locale.ROOT);
                String type = f.isDirectory() ? "dir" : (lower.endsWith(".exe") ? "exe" : "file");
                item.put("type", type);
                item.put("path", base.endsWith("/") ? base + f.getName() : base + "/" + f.getName());
                arr.put(item);
            }
            return arr.toString();
        } catch (Exception e) {
            return "[]";
        }
    }

    @JavascriptInterface
    public String launchExe(String virtualPath) {
        try {
            File target = resolveVirtualPath(virtualPath);
            if (target == null || !target.exists()) {
                return "{\"ok\":false,\"error\":\"Executable not found\"}";
            }
            JSONObject res = new JSONObject();
            res.put("ok", true);
            res.put("containerId", containerId);
            res.put("path", target.getAbsolutePath());
            return res.toString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"Launch failed\"}";
        }
    }

    private File resolveVirtualPath(String virtualPath) {
        String p = (virtualPath == null) ? "C:" : virtualPath.trim();
        File driveC = resolveDriveCRoot();
        File driveD = resolveDriveDRoot();

        if (p.equalsIgnoreCase("C:") || p.equalsIgnoreCase("C:/")) {
            return driveC;
        }
        if (p.toUpperCase(Locale.ROOT).startsWith("C:/")) {
            return new File(driveC, p.substring(3));
        }
        if (p.equalsIgnoreCase("D:") || p.equalsIgnoreCase("D:/")) {
            return driveD;
        }
        if (p.toUpperCase(Locale.ROOT).startsWith("D:/")) {
            return new File(driveD, p.substring(3));
        }
        if (p.equalsIgnoreCase("Desktop")) {
            return new File(driveC, "users/Public/Desktop");
        }
        if (p.equalsIgnoreCase("Documents")) {
            return new File(driveC, "users/Public/Documents");
        }
        if (p.equalsIgnoreCase("Pictures")) {
            return new File(driveC, "users/Public/Pictures");
        }
        if (p.equalsIgnoreCase("Downloads")) {
            File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            return (dl != null && dl.exists()) ? dl : new File(driveC, "users/Public/Downloads");
        }
        return new File(driveC, p);
    }

    private File resolveDriveCRoot() {
        if (containerRoot != null) {
            File directDriveC = new File(containerRoot, "drive_c");
            if (directDriveC.exists()) return directDriveC;

            File dosDevicesC = new File(containerRoot, ".wine/dosdevices/c:");
            if (dosDevicesC.exists()) return dosDevicesC;

            File altDosC = new File(containerRoot, "dosdevices/c:");
            if (altDosC.exists()) return altDosC;

            File rootfsDriveC = new File(containerRoot, "rootfs/drive_c");
            if (rootfsDriveC.exists()) return rootfsDriveC;

            return containerRoot;
        }
        return new File(context.getFilesDir(), "containers/default_7lite/drive_c");
    }

    private File resolveDriveDRoot() {
        File extStorage = Environment.getExternalStorageDirectory();
        if (extStorage != null && extStorage.exists()) {
            return extStorage;
        }
        File extFiles = context.getExternalFilesDir(null);
        return extFiles != null ? extFiles : context.getFilesDir();
    }
}
