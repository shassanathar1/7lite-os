package com.winlator.cmod;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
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
import android.widget.FrameLayout;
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

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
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

public class MainActivity extends AppCompatActivity implements NavigationView.OnNavigationItemSelectedListener {
    public static final @IntRange(from = 1, to = 19) byte CONTAINER_PATTERN_COMPRESSION_LEVEL = 9;
    public static final byte PERMISSION_WRITE_EXTERNAL_STORAGE_REQUEST_CODE = 1;
    public static final byte OPEN_FILE_REQUEST_CODE = 2;
    public static final byte EDIT_INPUT_CONTROLS_REQUEST_CODE = 3;
    public static final byte OPEN_DIRECTORY_REQUEST_CODE = 4;

    private static final String TAG = "MainActivity";
    private static final String DEFAULT_CONTAINER_NAME = "SmartX";

    // The GitHub repo whose "latest" release holds manifest.json and the system files.
    private static final String REPO_SLUG = "shassanathar1/SmartX-Emulator-";
    private static final String RELEASE_TAG = "latest";
    private static final String MANIFEST_URL =
            "https://github.com/" + REPO_SLUG + "/releases/download/" + RELEASE_TAG + "/manifest.json";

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

    private final AtomicBoolean bootstrapStarted = new AtomicBoolean(false);
    private final AtomicBoolean desktopLaunched = new AtomicBoolean(false);
    private volatile boolean isBootstrappingContainer = false;
    private TextView splashStatus;

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private boolean isDarkMode;
    private boolean allAccessFilesDialogDismissed = false;

    private static final class AssetEntry {
        final String fileName;
        final String downloadUrl;
        final String sha256;

        AssetEntry(String fileName, String downloadUrl, String sha256) {
            this.fileName = fileName;
            this.downloadUrl = downloadUrl;
            this.sha256 = sha256;
        }
    }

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

        // Advanced / settings screens (opened from inside the app) keep the stock drawer UI.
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

        // Normal start: splash -> download/setup (first time only) -> straight to the desktop.
        mountSplash();
        if (bootstrapStarted.compareAndSet(false, true)) {
            if (!requestAppPermissions()) {
                startManifestAndBootstrap();
            }
        }
    }

    private void mountSplash() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#0B1F3A"));

        TextView title = new TextView(this);
        title.setText("SmartX");
        title.setTextColor(Color.WHITE);
        title.setTextSize(36f);
        title.setGravity(Gravity.CENTER);
        root.addView(title, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        splashStatus = new TextView(this);
        splashStatus.setText("Starting...");
        splashStatus.setTextColor(Color.parseColor("#22D3EE"));
        splashStatus.setTextSize(14f);
        splashStatus.setGravity(Gravity.CENTER);
        splashStatus.setPadding(32, 0, 32, 0);
        FrameLayout.LayoutParams statusLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        statusLp.bottomMargin = 160;
        root.addView(splashStatus, statusLp);

        setContentView(root);
    }

    private void setSplashStatus(String text) {
        runOnUiThread(() -> {
            if (splashStatus != null) splashStatus.setText(text);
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

    // ---------------------------------------------------------------------------------
    // First-run download of the split system files listed in manifest.json
    // ---------------------------------------------------------------------------------

    private void startManifestAndBootstrap() {
        File marker = new File(new File(getFilesDir(), "containers/default_7lite"), ".provisioned_v1");
        if (marker.exists()) {
            startDefaultContainerFlow();
            return;
        }

        setSplashStatus("Checking for system files...");
        ioExecutor.execute(() -> {
            try {
                List<AssetEntry> assets = fetchManifestAssets(MANIFEST_URL);
                if (assets.isEmpty()) {
                    // No manifest published: continue with whatever is bundled in the APK.
                    runOnUiThread(this::startDefaultContainerFlow);
                    return;
                }
                downloadAssetsSequentially(assets, 0, marker);
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : "unknown error";
                Log.e(TAG, "Manifest check failed", e);
                setSplashStatus("Could not download system files: " + msg
                        + "\nCheck your internet connection and restart the app.");
            }
        });
    }

    private List<AssetEntry> fetchManifestAssets(String manifestUrl) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(manifestUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "SmartX-Emulator");

            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return new ArrayList<>();
            }
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code + " fetching manifest.json");
            }

            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line);
                }
            }

            JSONObject json = new JSONObject(sb.toString());
            JSONArray arr = json.optJSONArray("assets");
            List<AssetEntry> list = new ArrayList<>();
            if (arr == null) return list;

            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String fileName = item.optString("fileName", "");
                String urlStr = item.optString("downloadUrl", "");
                String sha256 = item.optString("sha256", "");
                if (!fileName.isEmpty() && !urlStr.isEmpty()) {
                    list.add(new AssetEntry(fileName, urlStr, sha256));
                }
            }
            return list;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void downloadAssetsSequentially(List<AssetEntry> assets, int index, File marker) {
        if (index >= assets.size()) {
            try {
                File dir = marker.getParentFile();
                if (dir != null && !dir.exists()) //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                //noinspection ResultOfMethodCallIgnored
                marker.createNewFile();
            } catch (Exception ignored) {
            }
            runOnUiThread(this::startDefaultContainerFlow);
            return;
        }

        AssetEntry entry = assets.get(index);
        File target = new File(new File(getCacheDir(), "release_assets"), entry.fileName);
        final int basePct = (index * 100) / assets.size();
        final int spanPct = Math.max(1, 100 / assets.size());

        ReleaseAssetDownloader.downloadAndVerify(
                entry.downloadUrl,
                target,
                entry.sha256,
                new ReleaseAssetDownloader.Listener() {
                    @Override
                    public void onProgress(int percent, long downloadedBytes, long totalBytes) {
                        int scaled = percent >= 0 ? basePct + ((percent * spanPct) / 100) : basePct;
                        setSplashStatus(String.format(
                                Locale.US,
                                "Downloading system files %d%%\n%s (%.1f MB)",
                                scaled,
                                entry.fileName,
                                downloadedBytes / (1024.0 * 1024.0)
                        ));
                    }

                    @Override
                    public void onCompleted(File verifiedFile) {
                        downloadAssetsSequentially(assets, index + 1, marker);
                    }

                    @Override
                    public void onError(String reason) {
                        Log.e(TAG, "Download failed for " + entry.fileName + ": " + reason);
                        setSplashStatus("Download failed: " + entry.fileName + "\n" + reason
                                + "\nCheck your internet connection and restart the app.");
                    }
                }
        );
    }

    // ---------------------------------------------------------------------------------
    // Runtime install, default container, and launching the desktop
    // ---------------------------------------------------------------------------------

    private void startDefaultContainerFlow() {
        if (isBootstrappingContainer) return;
        isBootstrappingContainer = true;

        setSplashStatus("Preparing SmartX runtime...");
        ImageFsInstaller.installIfNeeded(this, () -> {
            setSplashStatus("Installing components...");
            checkForAndInstallAssetContents(() -> {
                List<Container> containers = containerManager.getContainers();
                if (containers != null && !containers.isEmpty()) {
                    launchDesktop(containers.get(0));
                    return;
                }

                setSplashStatus("Creating desktop...");
                try {
                    JSONObject spec = new JSONObject();
                    spec.put("name", DEFAULT_CONTAINER_NAME);
                    spec.put("wineVersion", WineInfo.MAIN_WINE_VERSION.identifier());

                    containerManager.createContainerAsync(spec, contentsManager, container -> runOnUiThread(() -> {
                        if (container != null) {
                            launchDesktop(container);
                        } else {
                            isBootstrappingContainer = false;
                            Log.e(TAG, "Failed to auto-create default SmartX container");
                            setSplashStatus("Setup failed. Please restart the app.");
                        }
                    }));
                } catch (JSONException e) {
                    isBootstrappingContainer = false;
                    Log.e(TAG, "Invalid default container JSON", e);
                    setSplashStatus("Setup failed. Please restart the app.");
                }
            });
        });
    }

    private void launchDesktop(Container container) {
        if (!desktopLaunched.compareAndSet(false, true)) return;

        // Put the latest smartx-shell.exe into the container's C: drive.
        setSplashStatus("Starting desktop...");
        boolean shellReady = SmartXShell.install(this, container);
        if (!shellReady) Log.w(TAG, "smartx-shell.exe not installed; desktop will start without taskbar");

        Intent intent = new Intent(this, XServerDisplayActivity.class);
        intent.putExtra("container_id", container.id);
        startActivity(intent);
        finish();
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
            startManifestAndBootstrap();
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
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    public void setOpenFileCallback(Callback<Uri> openFileCallback) {
        this.openFileCallback = openFileCallback;
    }

    private boolean requestAppPermissions() {
        boolean hasWritePermission = ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        boolean hasReadPermission = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;

        if (!hasWritePermission || !hasReadPermission) {
            String[] permissions = new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE};
            ActivityCompat.requestPermissions(this, permissions, PERMISSION_WRITE_EXTERNAL_STORAGE_REQUEST_CODE);
            return true;
        }

        return false;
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
                    "<b>SmartX Emulator</b> is built on open-source Winlator",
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
