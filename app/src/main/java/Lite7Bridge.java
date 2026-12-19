package com.winlator.cmod; // Replace with your actual applicationId / package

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

    private final Context context;
    private final File containerRoot; // e.g., default_7lite rootfs or drive_c parent

    public Lite7Bridge(Context context, File containerRoot) {
        this.context = context.getApplicationContext();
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
        // Wire this Intent to your fork's XServer / Wine launch Activity
        Intent intent = new Intent("com.winlator.cmod.ACTION_RUN_EXE");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("container_id", "default_7lite");
        intent.putExtra("exe_path", windowsOrVirtualPath);
        try {
            context.startActivity(intent);
        } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void applyDisplayConfig(String json) {
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sp.edit().putString("display_config_json", json).apply();
        // TODO: Apply resolution, box64Preset, and driver to ContainerManager's "default_7lite"
    }

    private File resolveVirtualPath(String virtualPath) {
        if (containerRoot == null) return null;
        if (virtualPath == null || virtualPath.isEmpty() || "C:".equalsIgnoreCase(virtualPath)) {
            return new File(containerRoot, "drive_c");
        }
        if ("D:".equalsIgnoreCase(virtualPath)) {
            return new File(containerRoot, "dosdevices/d:");
        }
        String normalized = virtualPath.replace('\\', '/');
        if (normalized.startsWith("C:/")) {
            return new File(containerRoot, "drive_c/" + normalized.substring(3));
        }
        return new File(containerRoot, "drive_c/users/Public/" + normalized);
    }
}
