package com.winlator.cmod;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.Html;
import android.text.SpannableString;
import android.text.method.LinkMovementMethod;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.IntRange;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.PreferenceManager;

import com.google.android.material.navigation.NavigationView;
import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.ContainerManager;
import com.winlator.cmod.contentdialog.ContentDialog;
import com.winlator.cmod.contentdialog.ControllerAssignmentDialog;
import com.winlator.cmod.contentdialog.SaveEditDialog;
import com.winlator.cmod.contentdialog.SaveSettingsDialog;
import com.winlator.cmod.contents.ContentProfile;
import com.winlator.cmod.contents.ContentsManager;
import com.winlator.cmod.core.Callback;
import com.winlator.cmod.core.PreloaderDialog;
import com.winlator.cmod.core.WineInfo;
import com.winlator.cmod.inputcontrols.ControllerManager;
import com.winlator.cmod.saves.Save;
import com.winlator.cmod.saves.SaveManager;
import com.winlator.cmod.xenvironment.ImageFsInstaller;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends AppCompatActivity implements NavigationView.OnNavigationItemSelectedListener {
    public static final @IntRange(from = 1, to = 19) byte CONTAINER_PATTERN_COMPRESSION_LEVEL = 9;
    public static final byte PERMISSION_WRITE_EXTERNAL_STORAGE_REQUEST_CODE = 1;
    public static final byte OPEN_FILE_REQUEST_CODE = 2;
    public static final byte EDIT_INPUT_CONTROLS_REQUEST_CODE = 3;
    public static final byte OPEN_DIRECTORY_REQUEST_CODE = 4;

    private static final String TAG = "MainActivity";
    private static final String DEFAULT_CONTAINER_NAME = "7lite OS";
    private static final String SHELL_ASSET_URL = "file:///android_asset/win7_desktop.html";
    private static final String REPO_SLUG = "shassanathar1/7lite-os";
    private static final String RELEASE_TAG = "latest";
    private static final String ASSET_ZIP_URL =
            "https://github.com/" + REPO_SLUG + "/releases/download/" + RELEASE_TAG + "/7lite-assets.zip";
    private static final String ASSET_ZIP_SHA_URL =
            "https://github.com/" + REPO_SLUG + "/releases/download/" + RELEASE_TAG + "/7lite-assets.zip.sha256";

    private DrawerLayout drawerLayout;
    public final PreloaderDialog preloaderDialog = new PreloaderDialog(this);
    private boolean editInputControls = false;
    private int selectedProfileId;
    private Callback<Uri> openFileCallback;

    private SaveSettingsDialog saveSettingsDialog;
    private SaveEditDialog saveEditDialog;
    private SaveManager saveManager;
    private ContainerManager containerManager;
    private ContentsManager contentsManager;

    private FrameLayout shellHost;
    private WebView win7WebView;
    private final AtomicBoolean shellLoaded = new AtomicBoolean(false);
    private final AtomicBoolean shellLoadFailed = new AtomicBoolean(false);
    private final AtomicBoolean bootstrapStarted = new AtomicBoolean(false);
    private final List<String> pendingJsQueue = new ArrayList<>();
    private volatile boolean isBootstrappingContainer = false;
    private boolean shellShown = false;

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private boolean isDarkMode;
    private boolean allAccessFilesDialogDismissed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ControllerManager.getInstance().init(getApplicationContext());

        SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);

        boolean isBigPictureModeEnabled = sharedPreferences.getBoolean("enable_big_picture_mode", false);
        if (isBigPictureModeEnabled) {
            Intent intent = new Intent(MainActivity.this, BigPictureActivity.class);
            startActivity(intent);
            finish();
            return;
        }

        isDarkMode = sharedPreferences.getBoolean("dark_mode", false);
        setTheme(isDarkMode ? R.style.AppTheme_Dark : R.style.AppTheme);

        saveManager = new SaveManager(this);
        containerManager = new ContainerManager(this);
        contentsManager = new ContentsManager(this);

        Intent intent = getIntent();
        editInputControls = intent.getBooleanExtra("edit_input_controls", false);
        if (editInputControls) {
            selectedProfileId = intent.getIntExtra("selected_profile_id", 0);
            mountStockDrawerUi(R.id.main_menu_input_controls, true);
            return;
        }

        int selectedMenuItemId = intent.getIntExtra("selected_menu_item_id", 0);
        if (selectedMenuItemId > 0) {
            mountStockDrawerUi(selectedMenuItemId, false);
            return;
        }

        mountShellFirstUi();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void mountShellFirstUi() {
        shellLoaded.set(false);
        shellLoadFailed.set(false);
        shellShown = false;
        synchronized (pendingJsQueue) {
            pendingJsQueue.clear();
        }

        shellHost = new FrameLayout(this);
        shellHost.setBackgroundColor(Color.parseColor("#041124"));

        win7WebView = new WebView(this);
        win7WebView.setBackgroundColor(Color.parseColor("#041124"));

        WebSettings ws = win7WebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        ws.setDatabaseEnabled(true);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        File fallbackRoot = new File(new File(getFilesDir(), "containers"), "default_7lite");
        //noinspection ResultOfMethodCallIgnored
        fallbackRoot.mkdirs();
        win7WebView.addJavascriptInterface(new Lite7Bridge(this, 1, fallbackRoot), "Lite7Bridge");

        win7WebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                Log.d(TAG, "WebView: " + consoleMessage.message());
                return super.onConsoleMessage(consoleMessage);
            }
        });

        win7WebView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                shellLoaded.set(false);
                shellLoadFailed.set(false);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (shellLoadFailed.get() || url == null || !url.contains("win7_desktop.html")) {
                    return;
                }
                shellLoaded.set(true);
                shellShown = true;
                flushPendingJs();
                if (bootstrapStarted.compareAndSet(false, true)) {
                    if (!requestAppPermissions()) {
                        startSingleZipBootstrap();
                    }
                }
            }

            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                super.onReceivedError(view, errorCode, description, failingUrl);
                shellLoaded.set(false);
                shellLoadFailed.set(true);
                shellShown = false;
                showShellLoadFailure("WebView error " + errorCode + ": " + description);
            }
        });

        shellHost.addView(win7WebView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        setContentView(shellHost);
        win7WebView.loadUrl(SHELL_ASSET_URL);
    }

    private void showShellLoadFailure(String reason) {
        runOnUiThread(() -> {
            if (shellHost == null) return;
            shellHost.removeAllViews();

            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            box.setPadding(48, 48, 48, 48);

            TextView title = new TextView(this);
            title.setText("Windows 7 Shell Failed to Load");
            title.setTextColor(Color.WHITE);
            title.setTextSize(18f);

            TextView msg = new TextView(this);
            msg.setText(reason);
            msg.setTextColor(Color.parseColor("#FFD1A6"));
            msg.setPadding(0, 16, 0, 24);

            Button retry = new Button(this);
            retry.setText("Reload Windows 7 Shell");
            retry.setOnClickListener(v -> {
                bootstrapStarted.set(false);
                isBootstrappingContainer = false;
                mountShellFirstUi();
            });

            box.addView(title);
            box.addView(msg);
            box.addView(retry);
            shellHost.addView(box, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));
        });
    }

    private void mountStockDrawerUi(int menuItemId, boolean isBackArrow) {
        setContentView(R.layout.main_activity);

        drawerLayout = findViewById(R.id.DrawerLayout);
        NavigationView navigationView = findViewById(R.id.NavigationView);
        navigationView.setNavigationItemSelectedListener(this);

        setSupportActionBar(findViewById(R.id.Toolbar));
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setHomeAsUpIndicator(
                    isBackArrow ? R.drawable.icon_action_bar_back : R.drawable.icon_action_bar_menu
            );
        }

        int textColor = isDarkMode ? Color.WHITE : Color.BLACK;
        setNavigationViewItemTextColor(navigationView, textColor);

        MenuItem item = navigationView.getMenu().findItem(menuItemId);
        if (item != null) {
            onNavigationItemSelected(item);
            navigationView.setCheckedItem(menuItemId);
        }
    }

    private void startSingleZipBootstrap() {
        File containerDir = new File(getFilesDir(), "containers/default_7lite");
        File marker = new File(containerDir, ".provisioned_v1");
        if (marker.exists() && hasAnyContainerContent(containerDir)) {
            startDefaultContainerFlow();
            return;
        }

        ioExecutor.execute(() -> {
            File cacheDir = new File(getCacheDir(), "release_assets");
            //noinspection ResultOfMethodCallIgnored
            cacheDir.mkdirs();
            File zipFile = new File(cacheDir, "7lite-assets.zip");

            try {
                notifyShellProgress(10, "Downloading 7lite-assets.zip...", "Single archive bootstrap", "Download");
                downloadFileWithProgress(ASSET_ZIP_URL, zipFile, 10, 65, "7lite-assets.zip");

                String expectedSha = fetchOptionalSha256(ASSET_ZIP_SHA_URL);
                if (!expectedSha.isEmpty()) {
                    notifyShellProgress(68, "Verifying checksum...", "7lite-assets.zip", "Verify");
                    String actualSha = sha256Hex(zipFile);
                    if (!expectedSha.equalsIgnoreCase(actualSha)) {
                        throw new IllegalStateException("SHA-256 mismatch for 7lite-assets.zip");
                    }
                }

                notifyShellProgress(72, "Extracting 7lite-assets.zip...", "Unpacking system files", "Extract");
                File extractTarget = new File(getFilesDir(), "imagefs");
                extractZipSafely(zipFile, extractTarget, 72, 90);

                //noinspection ResultOfMethodCallIgnored
                containerDir.mkdirs();
                //noinspection ResultOfMethodCallIgnored
                marker.createNewFile();

                runOnUiThread(this::startDefaultContainerFlow);
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : "Extraction failed";
                Log.e(TAG, "Single-ZIP bootstrap failed", e);
                notifyShellError("Unable to install system files: " + msg);
            }
        });
    }

    private boolean hasAnyContainerContent(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return false;
        for (File f : files) {
            if (!".provisioned_v1".equals(f.getName())) return true;
        }
        return false;
    }

    private void downloadFileWithProgress(String urlStr, File outFile, int startPct, int endPct, String label) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "7lite-OS");

            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return;
            }
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code + " downloading " + label);
            }

            long total = conn.getContentLengthLong();
            long readSoFar = 0;
            byte[] buf = new byte[65536];

            try (InputStream in = conn.getInputStream();
                 OutputStream out = new FileOutputStream(outFile)) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    readSoFar += n;
                    int pct = total > 0
                            ? startPct + (int) (((readSoFar * 100L) / total) * (endPct - startPct) / 100L)
                            : startPct;
                    String detail = String.format(Locale.US, "%.1f MB downloaded", readSoFar / (1024.0 * 1024.0));
                    notifyShellProgress(pct, "Downloading " + label, detail, "Download");
                }
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String fetchOptionalSha256(String shaUrl) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(shaUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setInstanceFollowRedirects(true);
            if (conn.getResponseCode() != 200) return "";
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line = br.readLine();
                if (line == null) return "";
                return line.trim().split("\\s+")[0];
            }
        } catch (Exception ignored) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String sha256Hex(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[65536];
        try (InputStream in = new FileInputStream(file)) {
            int n;
            while ((n = in.read(buf)) != -1) {
                digest.update(buf, 0, n);
            }
        }
        byte[] hash = digest.digest();
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }

    private void extractZipSafely(File zipFile, File destDir, int startPct, int endPct) throws Exception {
        if (!zipFile.exists() || zipFile.length() == 0) return;
        //noinspection ResultOfMethodCallIgnored
        destDir.mkdirs();
        String canonicalRoot = destDir.getCanonicalPath() + File.separator;
        long totalBytes = Math.max(1L, zipFile.length());
        long processed = 0;
        byte[] buf = new byte[65536];

        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zipFile)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                File out = new File(destDir, entry.getName());
                String canonicalOut = out.getCanonicalPath();
                if (!canonicalOut.startsWith(canonicalRoot) && !canonicalOut.equals(destDir.getCanonicalPath())) {
                    throw new SecurityException("Blocked zip slip entry: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null) {
                        //noinspection ResultOfMethodCallIgnored
                        parent.mkdirs();
                    }
                    try (OutputStream fos = new FileOutputStream(out)) {
                        int n;
                        while ((n = zis.read(buf)) != -1) {
                            fos.write(buf, 0, n);
                        }
                    }
                }
                processed += Math.max(1L, entry.getCompressedSize() > 0 ? entry.getCompressedSize() : 4096L);
                int pct = startPct + (int) (Math.min(100L, (processed * 100L) / totalBytes) * (endPct - startPct) / 100L);
                notifyShellProgress(pct, "Extracting system files...", entry.getName(), "Extract");
                zis.closeEntry();
            }
        }
    }

    private void startDefaultContainerFlow() {
        if (isBootstrappingContainer) return;
        isBootstrappingContainer = true;

        notifyShellProgress(
                92,
                "Preparing Wine & ImageFs...",
                "Checking container prefix & Turnip + DXVK",
                "Runtime"
        );
        ImageFsInstaller.installIfNeeded(this, () ->
            checkForAndInstallAssetContents(() -> {
                List<Container> containers = containerManager.getContainers();
                if (containers != null && !containers.isEmpty()) {
                    launchFirstContainer();
                    return;
                }

                try {
                    JSONObject spec = new JSONObject();
                    spec.put("name", DEFAULT_CONTAINER_NAME);
                    spec.put("wineVersion", WineInfo.MAIN_WINE_VERSION.identifier());

                    containerManager.createContainerAsync(spec, contentsManager, container -> runOnUiThread(() -> {
                        if (container != null) {
                            launchFirstContainer();
                        } else {
                            isBootstrappingContainer = false;
                            notifyContainerReady(1, null);
                            Log.e(TAG, "Failed to auto-create default 7lite OS container");
                        }
                    }));
                } catch (JSONException e) {
                    isBootstrappingContainer = false;
                    notifyContainerReady(1, null);
                    Log.e(TAG, "Invalid default container JSON", e);
                }
            })
        );
    }

    private void launchFirstContainer() {
        List<Container> containers = containerManager.getContainers();
        if (containers == null || containers.isEmpty()) {
            isBootstrappingContainer = false;
            notifyContainerReady(1, null);
            return;
        }

        Container active = containers.get(0);
        File containerRoot = resolveContainerRootDir(active);
        runOnUiThread(() -> {
            rebindBridge(active.id, containerRoot);
            notifyContainerReady(active.id, containerRoot);
            maybePromptAllFilesAccess();
        });
    }

    @Nullable
    private File resolveContainerRootDir(@NonNull Container container) {
        String[] methodNames = {"getRootDir", "getRootDirectory", "getContainerDir", "getDir"};
        for (String name : methodNames) {
            try {
                Object value = container.getClass().getMethod(name).invoke(container);
                if (value instanceof File) {
                    return (File) value;
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return new File(new File(getFilesDir(), "containers"), "container_" + container.id);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void rebindBridge(int containerId, @Nullable File containerRoot) {
        if (win7WebView == null) return;
        File root = containerRoot != null ? containerRoot : new File(getFilesDir(), "containers/default_7lite");
        win7WebView.removeJavascriptInterface("Lite7Bridge");
        win7WebView.addJavascriptInterface(new Lite7Bridge(this, containerId, root), "Lite7Bridge");
    }

    private void notifyShellProgress(int pct, String label, String detail, String stage) {
        String js = "window.onAssetDownloadProgress && window.onAssetDownloadProgress("
                + pct + ","
                + JSONObject.quote(label) + ","
                + JSONObject.quote(detail) + ","
                + JSONObject.quote(stage) + ");";
        evalJs(js);
    }

    private void notifyShellError(String message) {
        String js = "window.onAssetDownloadError && window.onAssetDownloadError("
                + JSONObject.quote(message) + ");";
        evalJs(js);
    }

    private void notifyContainerReady(int containerId, @Nullable File containerRoot) {
        if (!shellLoaded.get() || shellLoadFailed.get()) {
            Log.w(TAG, "Skipping onContainerReady: Windows 7 shell is not loaded");
            return;
        }
        JSONObject info = new JSONObject();
        try {
            info.put("containerId", DEFAULT_CONTAINER_NAME);
            info.put("numericId", containerId);
            info.put("driver", "Turnip + DXVK");
            if (containerRoot != null) info.put("rootDir", containerRoot.getAbsolutePath());
        } catch (Exception ignored) {
        }
        String js = "window.onContainerReady && window.onContainerReady("
                + JSONObject.quote(info.toString()) + ");";
        evalJs(js);
    }

    private void flushPendingJs() {
        if (win7WebView == null || !shellLoaded.get() || shellLoadFailed.get()) return;
        List<String> copy;
        synchronized (pendingJsQueue) {
            copy = new ArrayList<>(pendingJsQueue);
            pendingJsQueue.clear();
        }
        for (String script : copy) {
            win7WebView.evaluateJavascript(script, null);
        }
    }

    private void evalJs(String js) {
        runOnUiThread(() -> {
            if (win7WebView == null || shellLoadFailed.get()) return;
            if (!shellLoaded.get()) {
                synchronized (pendingJsQueue) {
                    pendingJsQueue.add(js);
                }
                return;
            }
            win7WebView.evaluateJavascript(js, null);
        });
    }

    private void maybePromptAllFilesAccess() {
        if (!allAccessFilesDialogDismissed
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && !Environment.isExternalStorageManager()) {
            showAllFilesAccessDialog();
        }
    }

    private void checkForAndInstallAssetContents(@Nullable Runnable onCompletion) {
        Executors.newSingleThreadExecutor().execute(() -> {
            PreloaderDialog spinner = new PreloaderDialog(this);
            boolean spinnerShown = false;

            try {
                Map<String, Set<String>> installed = new HashMap<>();
                File root = ContentsManager.getContentDir(this);

                File[] typeDirs = root.listFiles();
                if (typeDirs != null) {
                    for (File typeDir : typeDirs) {
                        if (!typeDir.isDirectory()) continue;

                        String typeKey = typeDir.getName().toLowerCase(Locale.ROOT);
                        Set<String> vers = new HashSet<>();

                        File[] verDirs = typeDir.listFiles();
                        if (verDirs != null) {
                            for (File verDir : verDirs) {
                                if (!verDir.isDirectory()) continue;
                                String dirName = verDir.getName();

                                String cleaned = dirName.toLowerCase(Locale.ROOT).replace('_', '-');
                                String dupPrefix = typeKey + "-";
                                if (cleaned.startsWith(dupPrefix)) {
                                    cleaned = cleaned.substring(dupPrefix.length());
                                }

                                vers.add(cleaned);
                            }
                        }
                        installed.put(typeKey, vers);
                    }
                }

                String[] assetNames = getAssets().list("contents");
                if (assetNames == null) assetNames = new String[0];

                List<String> toInstall = new ArrayList<>();

                for (String asset : assetNames) {
                    if (!asset.endsWith(".wcp")) continue;

                    String base = asset.substring(0, asset.length() - 4);
                    int sep = Math.min(
                            base.indexOf('-') == -1 ? Integer.MAX_VALUE : base.indexOf('-'),
                            base.indexOf('_') == -1 ? Integer.MAX_VALUE : base.indexOf('_'));
                    if (sep == Integer.MAX_VALUE) continue;

                    String typeKey = base.substring(0, sep).toLowerCase(Locale.ROOT);
                    String verRaw = base.substring(sep + 1);

                    String verNorm = verRaw.toLowerCase(Locale.ROOT).replace('_', '-');
                    String verNoV = verNorm.startsWith("v") ? verNorm.substring(1) : verNorm;

                    Set<String> vers = installed.get(typeKey);
                    boolean exists = false;
                    if (vers != null) {
                        for (String dir : vers) {
                            if (dir.equals(verNorm)
                                    || dir.equals(verNoV)
                                    || dir.startsWith(verNorm + "-")
                                    || dir.startsWith(verNoV + "-")) {
                                exists = true;
                                break;
                            }
                        }
                    }

                    if (!exists) toInstall.add(asset);
                }

                if (toInstall.isEmpty()) {
                    if (onCompletion != null) runOnUiThread(onCompletion);
                    return;
                }

                ContentsManager cm = new ContentsManager(this);
                File tmpDir = new File(getCacheDir(), "wcp_asset_tmp");
                if (!tmpDir.exists()) //noinspection ResultOfMethodCallIgnored
                    tmpDir.mkdirs();

                for (String asset : toInstall) {
                    if (!spinnerShown) {
                        spinnerShown = true;
                        runOnUiThread(() -> spinner.show(R.string.installing_contents));
                    }

                    File tmp = new File(tmpDir, asset);

                    try (InputStream in = getAssets().open("contents/" + asset);
                         OutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                    }

                    ContentsManager.OnInstallFinishedCallback cb =
                            new ContentsManager.OnInstallFinishedCallback() {
                                private boolean first = true;

                                @Override
                                public void onSucceed(ContentProfile p) {
                                    if (first) {
                                        first = false;
                                        cm.finishInstallContent(p, this);
                                    }
                                }

                                @Override
                                public void onFailed(ContentsManager.InstallFailedReason r, Exception e) {
                                    Log.e(TAG, "Install failed for " + asset + " : " + r, e);
                                }
                            };
                    cm.extraContentFile(Uri.fromFile(tmp), cb);
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            } catch (Exception e) {
                Log.e(TAG, "Asset-content install error", e);
            } finally {
                final boolean shown = spinnerShown;
                runOnUiThread(() -> {
                    if (shown) spinner.close();
                    if (onCompletion != null) onCompletion.run();
                });
            }
        });
    }

    private void showAllFilesAccessDialog() {
        new AlertDialog.Builder(this)
                .setTitle("USB Storage Access")
                .setMessage("In order to grant access to additional storage devices such as USB storage device, the All Files Access permission must be granted. You can leave this disabled, or you can enable it for USB storage support.")
                .setPositiveButton("Okay", (dialog, which) -> {
                    Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                    intent.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(intent);
                    allAccessFilesDialogDismissed = true;
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_WRITE_EXTERNAL_STORAGE_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startSingleZipBootstrap();
            } else {
                startDefaultContainerFlow();
            }
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        Log.d("WinActivity", "onActivityResult called with requestCode: " + requestCode + " and resultCode: " + resultCode);

        if (saveSettingsDialog != null && saveSettingsDialog.isShowing()) {
            saveSettingsDialog.onActivityResult(requestCode, resultCode, data);
        } else if (saveEditDialog != null && saveEditDialog.isShowing()) {
            saveEditDialog.onActivityResult(requestCode, resultCode, data);
        }
    }

    private void showSavesFragment() {
        SavesFragment fragment = new SavesFragment();
        getSupportFragmentManager().beginTransaction()
                .replace(R.id.FLFragmentContainer, fragment)
                .commit();
    }

    public void showSaveEditDialog(Save saveToEdit) {
        saveEditDialog = new SaveEditDialog(this, saveManager, containerManager, saveToEdit);
        saveEditDialog.getWindow().setBackgroundDrawableResource(
                isDarkMode ? R.drawable.content_dialog_background_dark : R.drawable.content_dialog_background
        );
        saveEditDialog.show();
    }

    public void onSaveAdded() {
        Fragment currentFragment = getSupportFragmentManager().findFragmentById(R.id.FLFragmentContainer);
        if (currentFragment instanceof SavesFragment) {
            ((SavesFragment) currentFragment).refreshSavesList();
        }
    }

    @Override
    public void onBackPressed() {
        if (win7WebView != null && shellShown && shellLoaded.get()) {
            if (win7WebView.canGoBack()) {
                win7WebView.goBack();
            } else {
                finish();
            }
            return;
        }

        if (drawerLayout != null) {
            FragmentManager fragmentManager = getSupportFragmentManager();
            List<Fragment> fragments = fragmentManager.getFragments();
            for (Fragment fragment : fragments) {
                if (fragment instanceof ContainersFragment && fragment.isVisible()) {
                    finish();
                    return;
                }
            }
            show(new ContainersFragment(), true);
            return;
        }

        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (win7WebView != null) {
            win7WebView.removeJavascriptInterface("Lite7Bridge");
            ViewGroup parent = (ViewGroup) win7WebView.getParent();
            if (parent != null) {
                parent.removeView(win7WebView);
            }
            win7WebView.stopLoading();
            win7WebView.destroy();
            win7WebView = null;
        }
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    public void setOpenFileCallback(Callback<Uri> openFileCallback) {
        this.openFileCallback = openFileCallback;
    }

    private boolean requestAppPermissions() {
        boolean hasWritePermission = ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        boolean hasReadPermission = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        boolean hasManageStoragePermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager();

        if (hasWritePermission && hasReadPermission && hasManageStoragePermission) {
            return false;
        }

        if (!hasWritePermission || !hasReadPermission) {
            String[] permissions = new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE};
            ActivityCompat.requestPermissions(this, permissions, PERMISSION_WRITE_EXTERNAL_STORAGE_REQUEST_CODE);
        }

        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem menuItem) {
        if (menuItem.getItemId() == android.R.id.home && drawerLayout != null) {
            if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                drawerLayout.closeDrawer(GravityCompat.START);
            } else {
                drawerLayout.openDrawer(GravityCompat.START);
            }
            return true;
        } else if (menuItem.getItemId() == R.id.saves_menu_add) {
            Intent intent = getIntent();
            int editSaveId = intent.getIntExtra("edit_save_id", -1);
            Save saveToEdit = editSaveId >= 0 ? saveManager.getSaveById(editSaveId) : null;

            if (saveToEdit != null) {
                if (saveEditDialog != null && saveEditDialog.isShowing()) {
                    saveEditDialog.dismiss();
                }
                showSaveEditDialog(saveToEdit);
            } else {
                saveSettingsDialog = new SaveSettingsDialog(this, saveManager, containerManager);
                saveSettingsDialog.getWindow().setBackgroundDrawableResource(
                        isDarkMode ? R.drawable.content_dialog_background_dark : R.drawable.content_dialog_background
                );
                saveSettingsDialog.show();
            }
            return true;
        } else {
            return super.onOptionsItemSelected(menuItem);
        }
    }

    public void toggleDrawer() {
        if (drawerLayout == null) return;
        if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
            drawerLayout.closeDrawer(GravityCompat.START);
        } else {
            drawerLayout.openDrawer(GravityCompat.START);
        }
    }

    @Override
    public boolean onNavigationItemSelected(@NonNull MenuItem item) {
        FragmentManager fragmentManager = getSupportFragmentManager();
        if (fragmentManager.getBackStackEntryCount() > 0) {
            fragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        }

        switch (item.getItemId()) {
            case R.id.main_menu_shortcuts:
                show(new ShortcutsFragment(), false);
                break;
            case R.id.main_menu_containers:
                show(new ContainersFragment(), false);
                break;
            case R.id.main_menu_input_controls:
                show(new InputControlsFragment(selectedProfileId), false);
                break;
            case R.id.main_menu_controller_assignment:
                ControllerAssignmentDialog.show(this);
                if (drawerLayout != null) drawerLayout.closeDrawers();
                break;
            case R.id.main_menu_box_rc:
                show(new Box86_64RCFragment(), false);
                break;
            case R.id.main_menu_contents:
                show(new ContentsFragment(), false);
                break;
            case R.id.main_menu_adrenotools_gpu_drivers:
                show(new AdrenotoolsFragment(), false);
                break;
            case R.id.main_menu_saves:
                show(new SavesFragment(), false);
                break;
            case R.id.main_menu_settings:
                show(new SettingsFragment(), false);
                break;
            case R.id.main_menu_about:
                showAboutDialog();
                break;
        }
        return true;
    }

    private void show(Fragment fragment, boolean reverse) {
        if (drawerLayout == null) return;
        FragmentManager fragmentManager = getSupportFragmentManager();
        if (reverse) {
            fragmentManager.beginTransaction()
                    .setCustomAnimations(R.anim.slide_in_down, R.anim.slide_out_up)
                    .replace(R.id.FLFragmentContainer, fragment)
                    .commit();
        } else {
            fragmentManager.beginTransaction()
                    .setCustomAnimations(R.anim.slide_in_up, R.anim.slide_out_down)
                    .replace(R.id.FLFragmentContainer, fragment)
                    .commit();
        }

        drawerLayout.closeDrawer(GravityCompat.START);
    }

    private void showAboutDialog() {
        ContentDialog dialog = new ContentDialog(this, R.layout.about_dialog);
        dialog.findViewById(R.id.LLBottomBar).setVisibility(View.GONE);
        dialog.getWindow().setBackgroundDrawableResource(
                isDarkMode ? R.drawable.content_dialog_background_dark : R.drawable.content_dialog_background
        );

        try {
            final PackageInfo pInfo = getPackageManager().getPackageInfo(getPackageName(), 0);

            TextView tvWebpage = dialog.findViewById(R.id.TVWebpage);
            tvWebpage.setText(Html.fromHtml("<a href=\"https://www.winlator.org\">winlator.org</a>", Html.FROM_HTML_MODE_LEGACY));
            tvWebpage.setMovementMethod(LinkMovementMethod.getInstance());

            ((TextView) dialog.findViewById(R.id.TVAppVersion)).setText(getString(R.string.version) + " " + pInfo.versionName);

            String creditsAndThirdPartyAppsHTML = String.join("<br />",
                    "Winlator was created by Brunodev85 (<a href=\"https://github.com/brunodev85\">Git</a>)",
                    "Winlator Cmod by <a href=\"https://github.com/coffincolors/winlator\">coffincolors</a>, <a href=\"https://github.com/Pipetto-crypto/winlator\">Pipetto-crypto</a>",
                    "Winlator Glibc by longjunyu2 (<a href=\"https://github.com/longjunyu2/winlator/\">Fork</a>)",
                    "Winlator OpenXR by lvonasek (<a href=\"https://github.com/lvonasek\">Git</a>)",
                    "Big Picture Mode Music by Fumer",
                    "---",
                    "Ubuntu RootFs (<a href=\"https://releases.ubuntu.com/focal\">Focal Fossa</a>)",
                    "Wine (<a href=\"https://www.winehq.org\">winehq.org</a>)",
                    "Box86/Box64 by <a href=\"https://github.com/ptitSeb\">ptitseb</a>",
                    "PRoot (<a href=\"https://proot-me.github.io\">proot-me.github.io</a>)",
                    "Mesa (Turnip/Zink/VirGL) (<a href=\"https://www.mesa3d.org\">mesa3d.org</a>)",
                    "DXVK (<a href=\"https://github.com/doitsujin/dxvk\">github.com/doitsujin/dxvk</a>)",
                    "VKD3D (<a href=\"https://gitlab.winehq.org/wine/vkd3d\">gitlab.winehq.org/wine/vkd3d</a>)",
                    "D8VK (<a href=\"https://github.com/AlpyneDreams/d8vk\">github.com/AlpyneDreams/d8vk</a>)",
                    "CNC DDraw (<a href=\"https://github.com/FunkyFr3sh/cnc-ddraw\">github.com/FunkyFr3sh/cnc-ddraw</a>)"
            );

            TextView tvCreditsAndThirdPartyApps = dialog.findViewById(R.id.TVCreditsAndThirdPartyApps);
            tvCreditsAndThirdPartyApps.setText(Html.fromHtml(creditsAndThirdPartyAppsHTML, Html.FROM_HTML_MODE_LEGACY));
            tvCreditsAndThirdPartyApps.setMovementMethod(LinkMovementMethod.getInstance());
        } catch (PackageManager.NameNotFoundException e) {
            Log.e(TAG, "Failed to read package info", e);
        }

        dialog.show();
    }

    private void setNavigationViewItemTextColor(NavigationView navigationView, int color) {
        for (int i = 0; i < navigationView.getMenu().size(); i++) {
            MenuItem menuItem = navigationView.getMenu().getItem(i);
            setMenuItemTextColor(menuItem, color);

            if (menuItem.hasSubMenu()) {
                for (int j = 0; j < menuItem.getSubMenu().size(); j++) {
                    MenuItem subMenuItem = menuItem.getSubMenu().getItem(j);
                    setMenuItemTextColor(subMenuItem, color);
                }
            }
        }
    }

    private void setMenuItemTextColor(MenuItem menuItem, int color) {
        SpannableString spanString = new SpannableString(menuItem.getTitle());
        spanString.setSpan(new ForegroundColorSpan(color), 0, spanString.length(), 0);
        menuItem.setTitle(spanString);
    }
}
