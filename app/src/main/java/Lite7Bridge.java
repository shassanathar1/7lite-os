package com.winlator.cmod;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

public class Lite7Bridge {
    private static final String PREFS = "lite7_prefs";
    private static final String KEY_STATE = "desktop_state_json";
    private static final String KEY_GFX = "display_config_json";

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
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return sp.getString(KEY_STATE, "");
    }

    @JavascriptInterface
    public void saveConfig(String json) {
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_STATE, json).apply();
    }

    @JavascriptInterface
    public String listDir(String virtualPath) {
        JSONArray arr = new JSONArray();
        File target = resolveVirtualPath(virtualPath);
        if (target == null || !target.exists() || !target.isDirectory()) {
            return "[]";
        }
        File[] files = target.listFiles();
        if (files == null) return "[]";

        for (File f : files) {
            try {
                JSONObject o = new JSONObject();
                String name = f.getName();
                o.put("name", name);
                o.put("path", new File(virtualPath, name).getPath().replace('\\', '/'));
                if (f.isDirectory()) {
                    o.put("type", "dir");
                } else if (name.toLowerCase().endsWith(".exe") || name.toLowerCase().endsWith(".msi")) {
                    o.put("type", "exe");
                } else {
                    o.put("type", "file");
                }
                arr.put(o);
            } catch (Exception ignored) {}
        }
        return arr.toString();
    }

    @JavascriptInterface
    public void launchExe(String windowsOrVirtualPath) {
        Intent intent = new Intent(context, XServerDisplayActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("container_id", containerId);
        // Match your fork's XServerDisplayActivity extra key if different (e.g., "shortcut_path" / "exe_path")
        intent.putExtra("exe_path", windowsOrVirtualPath);
        context.startActivity(intent);
    }

    @JavascriptInterface
    public void applyDisplayConfig(String json) {
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_GFX, json).apply();
    }

    private File resolveVirtualPath(String virtualPath) {
        if (containerRoot == null) return null;
        if (virtualPath == null || virtualPath.isEmpty() || "C:".equalsIgnoreCase(virtualPath)) {
            File driveC = new File(containerRoot, "drive_c");
            return driveC.exists() ? driveC : containerRoot;
        }
        if ("D:".equalsIgnoreCase(virtualPath)) {
            File dDrive = new File(containerRoot, "dosdevices/d:");
            return dDrive.exists() ? dDrive : containerRoot;
        }
        String norm = virtualPath.replace('\\', '/');
        if (norm.startsWith("C:/")) {
            return new File(containerRoot, "drive_c/" + norm.substring(3));
        }
        return new File(containerRoot, "drive_c/users/Public/" + norm);
    }
}
