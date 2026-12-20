package org.susnetwork.mangocore;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import android.webkit.MimeTypeMap;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.navigation.NavigationBarView;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.susnetwork.mangocore.hooks.ActivityManagerHooks;
import org.susnetwork.mangocore.hooks.GameRuntime;
import org.susnetwork.mangocore.hooks.InstrumentationHooks;
import org.susnetwork.mangocore.hooks.NotificationManagerHooks;
import org.susnetwork.mangocore.hooks.PackageManagerHooks;
import org.susnetwork.mangocore.tools.CrashDetector;
import org.susnetwork.mangocore.tools.FusionConfig;
import org.susnetwork.mangocore.tools.GlobalMetadata;
import org.susnetwork.mangocore.tools.Il2CppApiMapper;
import org.susnetwork.mangocore.tools.LibUnityDownloader;
import org.susnetwork.mangocore.tools.ModStore;
import org.susnetwork.mangocore.tools.NativeLibraryManager;
import org.susnetwork.mangocore.tools.ShopCatalog;
import org.susnetwork.mangocore.tools.ShopCatalog.RemoteBytes;
import org.susnetwork.mangocore.tools.ShopCatalog.ShopMod;
import org.susnetwork.mangocore.tools.ThemeUtils;
import org.susnetwork.mangocore.tools.UnityBaseLibraries;
import org.susnetwork.mangocore.tools.UnityUtils;
import org.susnetwork.mangocore.tools.Utilities;
import org.susnetwork.mangocore.tools.VerboseLogManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

public class SelectorActivity extends AppCompatActivity {
    private static final String TAG = "FusionCore";
    private static final int REQUEST_MANAGE_EXTERNAL_STORAGE = 1001;
    private static final String TARGET_PACKAGE = ModStore.TARGET_PACKAGE;
    private static final String SUSNETWORK_PACKAGE = "in.isroot.susnetwork.app";
    private static final String BACKUP_UNITY_VERSION = "2017.0.0";
    private static final String IL2CPP_API_MAP = "il2cpp-api.map";

    private String appliedTheme;
    private int currentTab = -1;
    private String pendingLaunchPackage;
    private boolean awaitingPermissionResult;
    private String pendingMetadataPackage;

    private View homeContent;
    private View launchButton;
    private LinearProgressIndicator launchProgress;
    private TextView launchStatus;
    private boolean gameInstalled;
    private boolean launching;
    private final AtomicReference<Uri> selectedFileUri = new AtomicReference<>(null);
    private volatile CountDownLatch filePickerLatch;
    private View modsContent;
    private View profileContent;
    private View modActions;
    private FloatingActionButton addModButton;
    private ListView modsList;
    private TextView modsEmpty;
    private View installUpdatesButton;

    private final Handler shopUiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService shopExecutor = Executors.newFixedThreadPool(2);
    private final List<ShopMod> availableShopUpdates = new ArrayList<>();
    private boolean pendingShopUpdatePrompt;

    private final ActivityResultLauncher<String[]> modPicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), this::addSelectedMod);

    private final ActivityResultLauncher<Intent> selectFileLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                try {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                        selectedFileUri.set(result.getData().getData());
                    } else {
                        selectedFileUri.set(null);
                    }
                } finally {
                    if (filePickerLatch != null) {
                        filePickerLatch.countDown();
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        appliedTheme = ThemeUtils.currentThemeName(this);
        ThemeUtils.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_selector);
        Utilities.applyWindowInsets(findViewById(R.id.selector_root), 0);

        setupUi();

        new Handler(getMainLooper()).postDelayed(() -> {
            if (isFinishing()) return;
            if (!hasExternalStorageManagerAccess()) requestExternalStorageManagerAccess();
            else CrashDetector.init(this);
        }, 100);
    }

    private void setupUi() {
        MaterialToolbar toolbar = findViewById(R.id.home_toolbar);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_settings) {
                startActivity(new Intent(SelectorActivity.this, SettingsActivity.class));
                return true;
            }
            return false;
        });

        homeContent = findViewById(R.id.home_content);
        modsContent = findViewById(R.id.mods_content);
        profileContent = findViewById(R.id.profile_content);
        modActions = findViewById(R.id.mod_actions);
        addModButton = findViewById(R.id.add_mod_button);
        modsList = findViewById(R.id.mods_list);
        modsEmpty = findViewById(R.id.mods_empty);
        installUpdatesButton = findViewById(R.id.mods_install_updates);

        launchButton = findViewById(R.id.launch_button);
        launchProgress = findViewById(R.id.launch_progress);
        launchStatus = findViewById(R.id.launch_status);
        ImageView gameIcon = findViewById(R.id.game_icon);
        try {
            getPackageManager().getApplicationInfo(TARGET_PACKAGE, 0);
            gameInstalled = true;
            gameIcon.setImageDrawable(getPackageManager().getApplicationIcon(TARGET_PACKAGE));
        } catch (PackageManager.NameNotFoundException e) {
            gameInstalled = false;
            gameIcon.setImageResource(R.mipmap.app_icon);
        }
        launchButton.setEnabled(gameInstalled);
        launchButton.setAlpha(gameInstalled ? 1f : 0.45f);
        launchButton.setOnClickListener(v -> {
            if (launching) return;
            maybeLaunchBootstrap(TARGET_PACKAGE);
        });

        NavigationBarView bottomNav = findViewById(R.id.bottom_tabs);
        if (isPackageInstalled(SUSNETWORK_PACKAGE)) {
            bottomNav.getMenu().removeItem(R.id.nav_profile);
        }
        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_home) showTab(R.id.nav_home);
            else if (id == R.id.nav_mods) showTab(R.id.nav_mods);
            else if (id == R.id.nav_profile) showTab(R.id.nav_profile);
            return true;
        });
        showTab(R.id.nav_home);

        findViewById(R.id.profile_download_button).setOnClickListener(v ->
                openExternalLink("https://github.com/SusNetwork/SusNetworkAndroid"));

        installUpdatesButton.setOnClickListener(v -> installAvailableShopUpdates());
        addModButton.setOnClickListener(v -> {
            boolean open = modActions.getVisibility() != View.VISIBLE;
            modActions.setVisibility(open ? View.VISIBLE : View.GONE);
            addModButton.animate().rotation(open ? 45f : 0f).setDuration(180).start();
        });
        findViewById(R.id.action_shop).setOnClickListener(v -> {
            collapseActions();
            startActivity(new Intent(SelectorActivity.this, ShopActivity.class));
        });
        findViewById(R.id.action_upload).setOnClickListener(v -> {
            collapseActions();
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.mods_custom_warning_title)
                    .setMessage(R.string.mods_custom_warning)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.mods_custom_warning_continue, (dialog, which) ->
                            modPicker.launch(new String[]{"application/octet-stream", "application/x-dosexec", "*/*"}))
                    .show();
        });

        refreshModsList();
        checkForModUpdatesOnStartup();
    }

    private boolean isPackageInstalled(String packageName) {
        try {
            getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void openExternalLink(String address) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(address)));
        } catch (Exception e) {
            Log.w(TAG, "Could not open link: " + address, e);
            Toast.makeText(this, R.string.settings_link_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void collapseActions() {
        modActions.setVisibility(View.GONE);
        addModButton.animate().rotation(0f).setDuration(180).start();
    }

    private void showTab(int itemId) {
        if (itemId == currentTab) return;
        currentTab = itemId;
        boolean home = itemId == R.id.nav_home;
        boolean mods = itemId == R.id.nav_mods;
        boolean profile = itemId == R.id.nav_profile;
        homeContent.setVisibility(home ? View.VISIBLE : View.GONE);
        modsContent.setVisibility(mods ? View.VISIBLE : View.GONE);
        profileContent.setVisibility(profile ? View.VISIBLE : View.GONE);
        collapseActions();
        addModButton.setVisibility(mods ? View.VISIBLE : View.GONE);
        if (home) animateScreenEnter(homeContent, false);
        if (mods) {
            refreshModsList();
            animateScreenEnter(modsContent, true);
            stackModRowsEntrance();
        }
        if (profile) animateScreenEnter(profileContent, true);
    }

    @Override
    protected void onDestroy() {
        shopExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) maybeShowShopUpdatePrompt();
    }

    private void animateScreenEnter(View view, boolean fromRight) {
        if (view == null || view.getVisibility() != View.VISIBLE) return;
        view.animate().cancel();
        float shift = 48f * getResources().getDisplayMetrics().density;
        view.setAlpha(0f);
        view.setTranslationX(fromRight ? shift : -shift);
        view.setTranslationY(12f * getResources().getDisplayMetrics().density);
        view.animate().alpha(1f).translationX(0f).translationY(0f)
                .setDuration(220).setInterpolator(new AccelerateDecelerateInterpolator()).start();
    }

    private void stackModRowsEntrance() {
        if (modsList == null || modsList.getVisibility() != View.VISIBLE) return;
        float shift = 32f * getResources().getDisplayMetrics().density;
        for (int i = 0; i < modsList.getChildCount(); i++) {
            View row = modsList.getChildAt(i);
            row.animate().cancel();
            row.setAlpha(0f);
            row.setTranslationX(shift);
            row.animate().alpha(1f).translationX(0f).setDuration(180)
                    .setStartDelay(i * 40L).setInterpolator(new AccelerateDecelerateInterpolator()).start();
        }
    }

    private void animatePress(View view) {
        view.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().scaleX(1f).scaleY(1f).setDuration(160)
                            .setInterpolator(new OvershootInterpolator(2f)).start();
                    break;
            }
            return false;
        });
    }

    private void refreshModsList() {
        if (modsList == null) return;
        List<File> mods = ModStore.listMods(this);
        modsEmpty.setVisibility(mods.isEmpty() ? View.VISIBLE : View.GONE);
        modsList.setVisibility(mods.isEmpty() ? View.GONE : View.VISIBLE);
        modsList.setAdapter(new ArrayAdapter<File>(this, R.layout.item_mod, R.id.mod_row_name, mods) {
            @NonNull @Override public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                View row = convertView != null
                        ? convertView
                        : LayoutInflater.from(SelectorActivity.this).inflate(R.layout.item_mod, parent, false);
                File mod = getItem(position);
                if (mod != null) {
                    ((TextView) row.findViewById(R.id.mod_row_name)).setText(ModStore.modDisplayName(SelectorActivity.this, mod));
                    TextView badge = row.findViewById(R.id.mod_row_disabled_badge);
                    badge.setVisibility(ModStore.isDisabledModFile(mod) ? View.VISIBLE : View.GONE);
                    ImageView icon = row.findViewById(R.id.mod_row_icon);
                    File image = ModStore.displayIconFile(SelectorActivity.this, mod);
                    if (image != null) {
                        icon.setImageURI(Uri.fromFile(image));
                        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    } else {
                        icon.setImageResource(R.drawable.ic_mod_placeholder);
                        icon.setScaleType(ImageView.ScaleType.CENTER);
                    }
                    icon.setAlpha(ModStore.isDisabledModFile(mod) ? 0.45f : 1f);
                    animatePress(row);
                    row.setOnClickListener(v -> {
                        Intent intent = new Intent(SelectorActivity.this, ModDetailActivity.class);
                        intent.putExtra(ModDetailActivity.EXTRA_MOD_FILE, mod.getName());
                        startActivity(intent);
                    });
                }
                return row;
            }
        });
    }

    private void addSelectedMod(Uri uri) {
        if (uri == null) return;
        String name = getFileNameFromUri(uri);
        if (name == null || !name.toLowerCase(java.util.Locale.ROOT).endsWith(".dll")) {
            Toast.makeText(this, R.string.mods_invalid_file, Toast.LENGTH_LONG).show();
            return;
        }
        File pluginsDir = ModStore.pluginsDirectory(this);
        if (!pluginsDir.exists() && !pluginsDir.mkdirs()) {
            Toast.makeText(this, R.string.mods_copy_failed, Toast.LENGTH_LONG).show();
            return;
        }
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(new File(pluginsDir, new File(name).getName()))) {
            if (in == null) throw new java.io.IOException("Could not open selected DLL");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            refreshModsList();
            Toast.makeText(this, R.string.mods_added, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Log.e(TAG, "Failed to copy mod DLL", e);
            Toast.makeText(this, R.string.mods_copy_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void checkForModUpdatesOnStartup() {
        String address = ShopCatalog.readShopAddress(this).trim();
        if (!ShopCatalog.isHttpUrl(address)) return;

        shopExecutor.execute(() -> {
            try {
                List<ShopMod> catalog = ShopCatalog.fetchShopCatalog(address);
                List<ShopMod> updates = new ArrayList<>();
                File directory = ModStore.pluginsDirectory(this);
                for (ShopMod mod : catalog) {
                    File installedMod = new File(directory, ShopCatalog.shopDllFileName(mod));
                    if (!installedMod.isFile()) continue;
                    ShopCatalog.syncShopIconFromCatalog(this, mod, installedMod);
                    String installedVersion = ModStore.readInstalledShopVersion(this, installedMod);
                    if (installedVersion != null && !installedVersion.equals(mod.version())) updates.add(mod);
                }
                shopUiHandler.post(() -> {
                    if (isFinishing()) return;
                    availableShopUpdates.clear();
                    availableShopUpdates.addAll(updates);
                    updateShopUpdatesButton();
                    if (!updates.isEmpty()) {
                        pendingShopUpdatePrompt = true;
                        if (hasExternalStorageManagerAccess()) maybeShowShopUpdatePrompt();
                    }
                });
            } catch (Exception e) {
                Log.w(TAG, "Could not check Shop mod versions", e);
            }
        });
    }

    private void updateShopUpdatesButton() {
        installUpdatesButton.setVisibility(availableShopUpdates.isEmpty() ? View.GONE : View.VISIBLE);
        installUpdatesButton.setEnabled(!availableShopUpdates.isEmpty());
    }

    private void maybeShowShopUpdatePrompt() {
        if (!pendingShopUpdatePrompt || isFinishing() || availableShopUpdates.isEmpty()) return;
        pendingShopUpdatePrompt = false;
        new MaterialAlertDialogBuilder(this)
                .setMessage(R.string.mods_updates_available)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void installAvailableShopUpdates() {
        if (availableShopUpdates.isEmpty()) return;
        List<ShopMod> updates = new ArrayList<>(availableShopUpdates);
        installUpdatesButton.setEnabled(false);
        shopExecutor.execute(() -> {
            List<ShopMod> failed = new ArrayList<>();
            for (ShopMod mod : updates) {
                File target = new File(ModStore.pluginsDirectory(this), ShopCatalog.shopDllFileName(mod));
                try {
                    downloadAndInstallShopMod(mod, target);
                } catch (Exception e) {
                    Log.e(TAG, "Could not update Shop mod " + mod.name(), e);
                    failed.add(mod);
                }
            }
            shopUiHandler.post(() -> {
                if (isFinishing()) return;
                availableShopUpdates.clear();
                availableShopUpdates.addAll(failed);
                updateShopUpdatesButton();
                refreshModsList();
                Toast.makeText(this, failed.isEmpty()
                        ? R.string.mods_updates_complete : R.string.mods_updates_failed, Toast.LENGTH_LONG).show();
            });
        });
    }

    private void downloadAndInstallShopMod(ShopMod mod, File target) throws java.io.IOException {
        File directory = target.getParentFile();
        if (!directory.exists() && !directory.mkdirs()) throw new java.io.IOException("Could not create plugin directory");
        File temporary = new File(directory, target.getName() + ".download-" + System.nanoTime());
        try {
            RemoteBytes response = ShopCatalog.fetchRemoteBytes(mod.dllUrl(), ShopCatalog.MAX_SHOP_DLL_BYTES);
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(response.bytes());
            }
            if (target.exists() && !target.delete()) throw new java.io.IOException("Could not replace existing mod");
            if (!temporary.renameTo(target)) throw new java.io.IOException("Could not move downloaded mod into place");
            ModStore.saveInstalledShopVersion(this, target, mod.version());
            ShopCatalog.syncShopIconFromCatalog(this, mod, target);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temporary.delete();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        VerboseLogManager.finish(this);
        if (!awaitingPermissionResult && pendingLaunchPackage != null && hasExternalStorageManagerAccess()) {
            String packageName = pendingLaunchPackage;
            pendingLaunchPackage = null;
            launchBootstrap(packageName);
            return;
        }
        if (!ThemeUtils.currentThemeName(this).equals(appliedTheme)) {
            recreate();
            return;
        }
        refreshModsList();
        maybeShowShopUpdatePrompt();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_MANAGE_EXTERNAL_STORAGE || pendingLaunchPackage == null) return;

        if (hasExternalStorageManagerAccess()) {
            CrashDetector.init(this);
            String packageName = pendingLaunchPackage;
            pendingLaunchPackage = null;
            launchBootstrap(packageName);
            return;
        }
        Toast.makeText(this, getString(R.string.selector_storage_permission_required), Toast.LENGTH_LONG).show();
    }

    private void launchBootstrap(String packageName) {
        if (isFinishing() || launching) return;
        if (requestMetadataIfNeeded(packageName)) return;

        pendingLaunchPackage = null;
        awaitingPermissionResult = false;
        launching = true;
        VerboseLogManager.start(this, packageName);

        boolean useOriginalLibUnity = !FusionSettings.getUseUnstrippedLibUnityForGame(this, packageName);
        boolean useIl2Cpp2Mono = FusionSettings.getUseIl2Cpp2Mono(this, packageName);

        if (launchButton != null) {
            launchButton.setEnabled(false);
            launchButton.setAlpha(0.45f);
        }
        setPhaseStatus(getString(R.string.bootstrap_status_preparing));
        launchProgress.post(() -> new Thread(() -> {
            try {
                runBootstrapFlow(packageName, useOriginalLibUnity, useIl2Cpp2Mono);
            } catch (Throwable t) {
                failLaunch("Failed while launching game.", t);
            }
        }, "bootstrap-flow").start());
    }

    private void runBootstrapFlow(String targetPackage, boolean useOriginalLibUnity, boolean useIl2Cpp2Mono) {
        Context gameContext;
        try {
            gameContext = createPackageContext(targetPackage, Context.CONTEXT_IGNORE_SECURITY | Context.CONTEXT_INCLUDE_CODE);
        } catch (Exception e) {
            failLaunch("Failed to create package context for target package: " + targetPackage, e);
            return;
        }

        try {
            gameContext = GameRuntime.prepareGameContext(gameContext, getClassLoader());
        } catch (Exception e) {
            failLaunch("Failed to configure classes.", e);
            return;
        }

        Intent launchIntent = getPackageManager().getLaunchIntentForPackage(targetPackage);
        if (launchIntent == null) {
            failLaunch("No launch intent for target package: " + targetPackage, null);
            return;
        }

        ComponentName launcherComponent = launchIntent.getComponent();
        if (launcherComponent == null) {
            launcherComponent = launchIntent.resolveActivity(getPackageManager());
        }

        var overrideActivity = FusionSettings.getActivityOverrideForGame(this, targetPackage);
        try {
            if (!overrideActivity.equals(getString(R.string.settings_automatic))) {
                var overrideClass = gameContext.getClassLoader().loadClass(overrideActivity);
                if (overrideClass != null) {
                    launcherComponent = new ComponentName(targetPackage, overrideActivity);
                    Log.i(TAG, "Using override activity " + overrideActivity);
                    runOnMainThread(() -> Toast.makeText(this, "Using override activity " + overrideActivity, Toast.LENGTH_LONG).show());
                } else {
                    Log.i(TAG, "Failed to find override activity " + overrideActivity);
                    runOnMainThread(() -> Toast.makeText(this, "Failed to find override activity.", Toast.LENGTH_LONG).show());
                }
            }
        } catch (Exception e) {
            runOnMainThread(() -> Toast.makeText(this, "Exception when finding override activity.", Toast.LENGTH_LONG).show());
            Log.e(TAG, "Failed to get override activity " + overrideActivity, e);
        }

        if (launcherComponent == null) {
            failLaunch("Failed to resolve launcher activity for target package: " + targetPackage, null);
            return;
        }

        final int targetOrientation = resolveTargetOrientation(launcherComponent);
        FusionConfig config;

        try {
            config = prepareConfig(
                    getApplicationContext(),
                    gameContext,
                    launcherComponent,
                    targetPackage,
                    useOriginalLibUnity,
                    useIl2Cpp2Mono
            );
        } catch (Throwable t) {
            failLaunch("Failed while preparing Fusion runtime.", t);
            return;
        }

        Class<?> launcherClass;
        try {
            launcherClass = gameContext.getClassLoader().loadClass(launcherComponent.getClassName());
        } catch (ClassNotFoundException e) {
            failLaunch("Failed to get class for launcher activity: " + launcherComponent.getClassName(), e);
            return;
        }

        setPhaseStatus(getString(R.string.bootstrap_status_installing_hooks));
        try {
            PackageManagerHooks.install(getApplicationContext(), gameContext);
            ActivityManagerHooks.install(getApplicationContext(), gameContext);
            NotificationManagerHooks.install(getApplicationContext(), gameContext);
            GameRuntime.install(gameContext);
        } catch (Exception e) {
            failLaunch("Failed to install base hooks", e);
            return;
        }

        var className = launcherComponent.getClassName();
        final Context preparedGameContext = gameContext;

        try {
            setPhaseStatus(getString(R.string.bootstrap_status_launching));
            initializeFusion(config);
            runOnMainThread(() -> {
                try {
                    GameRuntime.resetForNewLaunch();
                    GameRuntime.initializeApplication(preparedGameContext, getApplicationContext());
                    var intent = new Intent(this, launcherClass);
                    var intentWrapped = new Intent(this, StubActivity.class);
                    intentWrapped.putExtra(InstrumentationHooks.EXTRA_IS_DYNAMIC_ACTIVITY, true);
                    intentWrapped.putExtra(InstrumentationHooks.EXTRA_ORIGINAL_INTENT, intent);
                    intentWrapped.putExtra(InstrumentationHooks.EXTRA_FUSION_CONFIG, config);
                    intentWrapped.putExtra(InstrumentationHooks.EXTRA_TARGET_ORIENTATION, targetOrientation);
                    startActivity(intentWrapped);
                    finish();
                } catch (Throwable t) {
                    failLaunch("Failed to launch target app's launcher activity: " + className, t);
                }
            });
        } catch (Exception e) {
            failLaunch("Failed to launch target app's launcher activity: " + className, e);
        }
    }

    private void setPhaseStatus(String status) {
        runOnMainThread(() -> {
            if (launchStatus != null) {
                launchStatus.setVisibility(View.VISIBLE);
                launchStatus.setText(status);
            }
            if (launchProgress != null) {
                launchProgress.setVisibility(View.VISIBLE);
                launchProgress.setIndeterminate(true);
            }
        });
    }

    private void setDownloadStatus(long downloadedBytes, long totalBytes) {
        runOnMainThread(() -> {
            long progress = totalBytes > 0L
                    ? Math.max(0L, Math.min(100L, (downloadedBytes * 100L) / totalBytes))
                    : 0L;
            if (launchProgress != null) {
                launchProgress.setVisibility(View.VISIBLE);
                boolean hasTotal = totalBytes > 0L;
                launchProgress.setIndeterminate(!hasTotal);
                if (hasTotal) {
                    launchProgress.setProgressCompat((int) progress, true);
                }
            }
            if (launchStatus != null) {
                launchStatus.setVisibility(View.VISIBLE);
                int percent = totalBytes > 0L ? (int) progress : 0;
                launchStatus.setText(getString(R.string.bootstrap_status_downloading_libunity) + "\n"
                        + getString(
                        R.string.bootstrap_download_progress,
                        percent,
                        formatBytes(downloadedBytes),
                        totalBytes > 0L ? formatBytes(totalBytes) : "?"
                ));
            }
        });
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double value = bytes;
        String[] units = new String[]{"B", "KB", "MB", "GB"};
        int unitIndex = 0;
        while (value >= 1024.0 && unitIndex < units.length - 1) {
            value /= 1024.0;
            unitIndex++;
        }
        return String.format(Locale.US, "%.1f %s", value, units[unitIndex]);
    }

    private void failLaunch(String message, Throwable error) {
        runOnMainThread(() -> {
            if (error != null) {
                Log.e(TAG, message, error);
            } else {
                Log.e(TAG, message);
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            launching = false;
            if (launchProgress != null) {
                launchProgress.setVisibility(View.GONE);
                launchProgress.setIndeterminate(false);
                launchProgress.setProgressCompat(0, false);
            }
            if (launchStatus != null) {
                launchStatus.setVisibility(View.GONE);
                launchStatus.setText("");
            }
            if (launchButton != null) {
                launchButton.setEnabled(gameInstalled);
                launchButton.setAlpha(gameInstalled ? 1f : 0.45f);
            }
        });
    }

    private void runOnMainThread(Runnable runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run();
        } else {
            runOnUiThread(runnable);
        }
    }

    private void initializeFusion(FusionConfig config) {
        Log.i(TAG, "Initializing Fusion for " + config.gamePackageId + " via " + config.gameLauncherName);

        try {
            NativeLibraryManager.addFusionLibrary("main");
            NativeLibraryManager.addFusionLibrary("fusion");
            if (!config.isIl2Cpp2Mono) {
                NativeLibraryManager.addCacheLibrary("il2cpp");
            } else {
                NativeLibraryManager.addDotnetLibrary("il2cpp");
                NativeLibraryManager.addDotnetLibrary("monosgen-2.0");
            }
            NativeLibraryManager.addCacheLibrary("unity");
            NativeLibraryManager.setupLibraryHooks(config);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to initialize Fusion library routing", t);
        }
    }

    private Map<String, String> resolveIl2CppApiMap(File gameLibDir, File codeCacheScoped,
                                                    boolean useOriginalLibUnity, File DeobfuscationDir) {
        File gameLibIl2Cpp = new File(gameLibDir, "libil2cpp.so");
        File cachedLibUnity = new File(codeCacheScoped, "libunity.so");

        if (!useOriginalLibUnity) {
            try {
                Map<String, String> map = Il2CppApiMapper.prepare(
                        new File(gameLibDir, "libunity.so"), gameLibIl2Cpp, cachedLibUnity);
                if (!map.isEmpty()) {
                    return map;
                }
            } catch (IOException e) {
                Log.e(TAG, "Failed to map obfuscated il2cpp exports automatically", e);
            }
        }

        try {
            if (!Il2CppApiMapper.hasObfuscatedExports(gameLibIl2Cpp)) {
                return new HashMap<>();
            }
        } catch (IOException e) {
            Log.e(TAG, "Failed to read il2cpp exports", e);
            return new HashMap<>();
        }

        File mapFile = new File(DeobfuscationDir, IL2CPP_API_MAP);
        if (!mapFile.isFile()) {
            Uri selected = promptForFile(R.string.boostrap_file_request_il2cpp_map, "map");
            if (selected == null) {
                runOnMainThread(() -> Toast.makeText(this, "WARNING: no il2cpp api deobfuscation map selected. are you sure you know what you are doing?", Toast.LENGTH_LONG).show());
                return new HashMap<>();
            }
            try {
                copyUriToFile(selected, mapFile);
            } catch (IOException e) {
                Log.e(TAG, "Couldn't copy the deobfuscated il2cpp api map!", e);
                return new HashMap<>();
            }
        }

        Map<String, String> map = GetIL2CPPMap(DeobfuscationDir);
        if (!useOriginalLibUnity && !map.isEmpty()) {
            try {
                Il2CppApiMapper.patchLibUnity(cachedLibUnity, map);
            } catch (IOException e) {
                Log.e(TAG, "Failed to apply il2cpp api map to libunity", e);
            }
        }
        return map;
    }

    private void applyGlobalMetadataOverride(String targetPackage, File copiedData) {
        if (!GlobalMetadata.hasValidOverride(targetPackage)) {
            return;
        }
        File target = new File(copiedData, "Managed/Metadata/" + GlobalMetadata.FILE_NAME);
        try (InputStream in = new FileInputStream(GlobalMetadata.getOverrideFile(targetPackage));
             FileOutputStream out = new FileOutputStream(target, false)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = in.read(buffer)) != -1) {
                out.write(buffer, 0, count);
            }
            Log.i(TAG, "Applied global-metadata override to " + target.getAbsolutePath());
        } catch (IOException e) {
            Log.e(TAG, "Failed to apply global-metadata override", e);
        }
    }

    private static File getRuntimeDir(Context context) {
        return context.getDir("fusion_runtime", Context.MODE_PRIVATE);
    }

    HashMap<String, String> GetIL2CPPMap(File DeobfuscationDir) {
        File MapFile = new File(DeobfuscationDir, IL2CPP_API_MAP);
        HashMap<String, String> map = new HashMap<>();
        if (!MapFile.exists() || !MapFile.isFile()) {
            return map;
        }
        try (BufferedReader reader = new BufferedReader(new FileReader(MapFile))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) {
                    continue;
                }
                int colonIndex = line.indexOf(':');
                if (colonIndex > 0) {
                    String normal = line.substring(0, colonIndex).trim();
                    String deobfuscated = line.substring(colonIndex + 1).trim();
                    if (!normal.isEmpty() && !deobfuscated.isEmpty()) {
                        map.put(normal, deobfuscated);
                    }
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Failed to parse IL2CPP API map file: " + MapFile.getAbsolutePath(), e);
        }
        return map;
    }

    private FusionConfig prepareConfig(Context appContext,
                                       Context gameContext,
                                       ComponentName launcherComponent,
                                       String targetPackage,
                                       boolean useOriginalLibUnity,
                                       boolean useIl2Cpp2Mono) {

        String gameLibDir = gameContext.getApplicationInfo().nativeLibraryDir;
        String appLibDir = appContext.getApplicationInfo().nativeLibraryDir;

        String targetGameAbi = resolveTargetGameAbi(gameLibDir);
        File appDataDir = new File(appContext.getFilesDir(), targetPackage);

        File mangoDataDir = new File(appContext.getExternalFilesDir(null), "MangoData");
        File dataOnSdCard = new File(mangoDataDir, targetPackage);
        File bepInExDir = new File(dataOnSdCard, "BepInEx");
        File pluginDir = new File(bepInExDir, "plugins");
        if (!pluginDir.exists() && !pluginDir.mkdirs()) {
            throw new IllegalStateException("Could not create BepInEx plugin directory: " + pluginDir);
        }
        File runtimeDir = getRuntimeDir(appContext);
        File codeCacheScoped = new File(runtimeDir, targetPackage);

        CrashDetector.checkForPreviousCrash(appContext);
        if (CrashDetector.hasPendingAssemblyReset(appContext)) {
            setPhaseStatus(getString(R.string.bootstrap_status_resetting));
            Utilities.resetAssembliesForRecovery(bepInExDir, runtimeDir, codeCacheScoped, useIl2Cpp2Mono);
            CrashDetector.clearPendingAssemblyReset(appContext);
        }
        CrashDetector.setGameStarted(appContext, false);

        setPhaseStatus(getString(R.string.bootstrap_status_copy_assets));
        File Assets = new File(dataOnSdCard, "Assets");
        File PersistentData = new File(dataOnSdCard, "PersistentData");
        boolean copied = Utilities.copyAssets(gameContext.getApplicationInfo(), Assets);
        if (!copied) {
            Log.e(TAG, "Failed to copy Unity Data assets! BepInEx may not work correctly.");
        }
        File copiedData = new File(Assets, "bin/Data");
        applyGlobalMetadataOverride(targetPackage, copiedData);
        File DeobfuscationDir = new File(bepInExDir, "Deobfuscation");
        setPhaseStatus(getString(R.string.bootstrap_status_detecting_version));
        String version = UnityUtils.TryGetVersion(copiedData);
        if (version == null) {
            Log.e(TAG, "Failed to determine Unity version! BepInEx may not work correctly.");
            version = BACKUP_UNITY_VERSION;
            useOriginalLibUnity = true;
        } else if (useOriginalLibUnity) {
            Log.i(TAG, "Skipping libunity download");
        } else {
            Log.i(TAG, "Determined Unity version: " + version);
            if (LibUnityDownloader.downloadAndCacheSafely(codeCacheScoped, version, targetGameAbi, new LibUnityDownloader.DownloadProgressListener() {
                @Override
                public void onDownloadStarted(String url, long totalBytes) {
                    setDownloadStatus(0L, totalBytes);
                }

                @Override
                public void onDownloadProgress(long downloadedBytes, long totalBytes) {
                    setDownloadStatus(downloadedBytes, totalBytes);
                }

                @Override
                public void onDownloadFinished(boolean success, boolean usedCache) {
                }
            })) {
                Log.i(TAG, "Successfully downloaded libunity for version " + version + " and ABI " + targetGameAbi);
            } else {
                Log.e(TAG, "Failed to download libunity for version " + version + " and ABI " + targetGameAbi + ", falling back to original.");
                useOriginalLibUnity = true;
            }
        }

        setPhaseStatus(getString(R.string.bootstrap_status_extracting_runtime));
        File dotnetDir;
        if (!useIl2Cpp2Mono) {
            dotnetDir = new File(getRuntimeDir(appContext), "dotnet");
            Utilities.extractZipFromAssets(appContext, "BepInEx-arm64.zip", bepInExDir, "config/");
            if (!BACKUP_UNITY_VERSION.equals(version)) {
                UnityBaseLibraries.resolve(bepInExDir, version);
            }
            Utilities.extractZipFromAssets(appContext, "dotnet-arm64.zip", dotnetDir);
        } else {
            dotnetDir = new File(getRuntimeDir(appContext), "mono");
            Utilities.extractZipFromAssets(appContext, "il2cpp2mono-arm64.zip", dotnetDir);
            ensureManagedDllsForMono(PersistentData);
        }

        Map<String, String> il2cppMap = useIl2Cpp2Mono
                ? GetIL2CPPMap(DeobfuscationDir)
                : resolveIl2CppApiMap(new File(gameLibDir), codeCacheScoped, useOriginalLibUnity, DeobfuscationDir);

        return new FusionConfig(
                targetPackage,
                launcherComponent.flattenToString(),
                gameLibDir,
                appLibDir,
                appDataDir.getAbsolutePath(),
                codeCacheScoped.getAbsolutePath(),
                bepInExDir.getAbsolutePath(),
                dotnetDir.getAbsolutePath(),
                copiedData.getAbsolutePath(),
                version,
                useOriginalLibUnity,
                useIl2Cpp2Mono,
                new String[]{},
                new String[]{pluginDir.getAbsolutePath()},
                il2cppMap
        );
    }

    private void copyUriToFile(Uri sourceUri, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Failed to create parent directory: " + parent.getAbsolutePath());
        }

        try (InputStream in = getContentResolver().openInputStream(sourceUri);
             FileOutputStream out = new FileOutputStream(target, false)) {
            if (in == null) {
                throw new IOException("Unable to open input stream for URI: " + sourceUri);
            }
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                out.write(buffer, 0, count);
            }
        }
    }

    private void ensureManagedDllsForMono(File GameDir) {
        File managedDir = new File(GameDir, "mono");
        File[] existingFiles = managedDir.listFiles();
        if (managedDir.exists() && existingFiles != null && existingFiles.length > 0) {
            Log.i(TAG, "Managed DLLs already present in " + managedDir.getAbsolutePath() + ", skipping selection prompt.");
            return;
        }

        Uri zipUri = promptForFile(R.string.bootstrap_request_dlls, "zip");
        if (zipUri == null) {
            throw new IllegalStateException("No Managed Zip file selected!");
        }

        setPhaseStatus(getString(R.string.bootstrap_status_extracting_mono_dlls));
        if (!extractZipFile(zipUri, managedDir)) {
            throw new IllegalStateException("Invalid or corrupted Managed Zip file provided!");
        }
    }

    public Uri promptForFile(int messageResId, @androidx.annotation.Nullable String extension) {
        filePickerLatch = new CountDownLatch(1);
        selectedFileUri.set(null);

        final String cleanExt = extension != null ? extension.trim().toLowerCase(Locale.ROOT).replace(".", "") : "";

        runOnMainThread(() -> {
            if (isFinishing() || isDestroyed()) {
                if (filePickerLatch != null) {
                    filePickerLatch.countDown();
                }
                return;
            }
            Toast.makeText(this, messageResId, Toast.LENGTH_LONG).show();
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);

            if (!cleanExt.isEmpty()) {
                String mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(cleanExt);
                intent.setType(Objects.requireNonNullElse(mimeType, "*/*"));
            } else {
                intent.setType("*/*");
            }
            try {
                selectFileLauncher.launch(intent);
            } catch (Exception e) {
                Log.e(TAG, "Failed to launch file picker for extension: " + extension, e);
                if (filePickerLatch != null) {
                    filePickerLatch.countDown();
                }
            }
        });

        try {
            filePickerLatch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            Log.e(TAG, "Interrupted while waiting for file picker result", e);
            return null;
        }

        Uri resultUri = selectedFileUri.get();
        if (resultUri != null && !cleanExt.isEmpty()) {
            String fileName = getFileNameFromUri(resultUri);
            if (fileName != null && !fileName.toLowerCase(Locale.ROOT).endsWith("." + cleanExt)) {
                Log.w(TAG, "Selected file '" + fileName + "' does not match required extension: ." + cleanExt);
                runOnMainThread(() -> Toast.makeText(this, "Selected file must be a ." + cleanExt + " file", Toast.LENGTH_LONG).show());
                return null;
            }
        }

        return resultUri;
    }

    private String getFileNameFromUri(Uri uri) {
        if (uri == null) return null;
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (index != -1) {
                        String name = cursor.getString(index);
                        if (name != null && !name.isEmpty()) {
                            return name;
                        }
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to query display name for URI: " + uri, e);
            }
        }
        String path = uri.getPath();
        if (path != null) {
            int cut = path.lastIndexOf('/');
            if (cut != -1) {
                return path.substring(cut + 1);
            }
            return path;
        }
        return null;
    }

    private boolean extractZipFile(Uri uri, File Target) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) {
                Log.e(TAG, "openInputStream returned null for URI: " + uri);
                return false;
            }
            Utilities.extractZipFromInputStream(is, Target);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to extract zip from URI: " + uri, e);
            return false;
        }
    }

    private int resolveTargetOrientation(ComponentName launcher) {
        try {
            ActivityInfo info = getPackageManager().getActivityInfo(launcher, 0);
            if (info.screenOrientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                Log.i(TAG, "Target orientation unspecified; locking to normal landscape");
                return ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
            }
            if (info.screenOrientation == ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
                    || info.screenOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    || info.screenOrientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                    || info.screenOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                Log.i(TAG, "Mapping target landscape orientation " + info.screenOrientation
                        + " to normal landscape");
                return ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
            }
            return info.screenOrientation;
        } catch (PackageManager.NameNotFoundException e) {
            return ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        }
    }

    private String resolveTargetGameAbi(String gameLibDir) {
        if (gameLibDir == null || gameLibDir.isEmpty()) {
            return null;
        }

        String abi = new File(gameLibDir).getName();
        if (abi.isEmpty()) {
            return null;
        }

        return abi;
    }

    private final ActivityResultLauncher<String[]> requestPermissionsLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), isGrantedMap -> {
                awaitingPermissionResult = false;
                String packageName = pendingLaunchPackage;
                pendingLaunchPackage = null;
                if (packageName != null) launchBootstrap(packageName);
            });

    private void maybeLaunchBootstrap(String packageName) {
        if (!hasExternalStorageManagerAccess()) {
            pendingLaunchPackage = packageName;
            requestExternalStorageManagerAccess();
            return;
        }
        if (requestMetadataIfNeeded(packageName)) return;

        try {
            PackageInfo gameInfo = getPackageManager().getPackageInfo(packageName, PackageManager.GET_PERMISSIONS);
            PackageInfo ownInfo = getPackageManager().getPackageInfo(getPackageName(), PackageManager.GET_PERMISSIONS);
            Set<String> ownPermissions = new HashSet<>();
            if (ownInfo.requestedPermissions != null) {
                Collections.addAll(ownPermissions, ownInfo.requestedPermissions);
            }
            ArrayList<String> newPerms = new ArrayList<>();
            if (gameInfo.requestedPermissions != null) {
                for (String permission : gameInfo.requestedPermissions) {
                    if (!ownPermissions.contains(permission)) continue;
                    if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                        newPerms.add(permission);
                    }
                }
            }
            if (!newPerms.isEmpty()) {
                pendingLaunchPackage = packageName;
                awaitingPermissionResult = true;
                try {
                    requestPermissionsLauncher.launch(newPerms.toArray(new String[0]));
                    return;
                } catch (Exception e) {
                    Log.e(TAG, "Could not request game permissions; launching anyway", e);
                    awaitingPermissionResult = false;
                    pendingLaunchPackage = null;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failure getting package info for " + packageName, e);
        }
        launchBootstrap(packageName);
    }

    private final ActivityResultLauncher<String[]> pickMetadataLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                String packageName = pendingMetadataPackage;
                pendingMetadataPackage = null;
                if (uri == null || packageName == null) return;
                new Thread(() -> {
                    boolean installed;
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        installed = in != null && GlobalMetadata.installOverride(in, packageName);
                    } catch (Exception e) {
                        Log.e(TAG, "Failed to install metadata override for " + packageName, e);
                        installed = false;
                    }
                    boolean success = installed;
                    runOnUiThread(() -> {
                        if (success) maybeLaunchBootstrap(packageName);
                        else Toast.makeText(this, getString(R.string.selector_metadata_invalid), Toast.LENGTH_LONG).show();
                    });
                }).start();
            });

    private boolean requestMetadataIfNeeded(String packageName) {
        if (FusionSettings.getUseIl2Cpp2Mono(this, packageName)) return false;
        if (GlobalMetadata.hasValidOverride(packageName)) return false;
        try {
            if (!GlobalMetadata.isEncrypted(getPackageManager().getApplicationInfo(packageName, 0))) {
                return false;
            }
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.selector_metadata_title)
                .setMessage(getString(R.string.selector_metadata_message))
                .setPositiveButton(R.string.selector_metadata_select, (dialog, which) -> {
                    pendingMetadataPackage = packageName;
                    pickMetadataLauncher.launch(new String[]{"*/*"});
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        return true;
    }

    private boolean hasExternalStorageManagerAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true;
        return Environment.isExternalStorageManager();
    }

    private void requestExternalStorageManagerAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        Toast.makeText(this, getString(R.string.selector_storage_permission_prompt), Toast.LENGTH_LONG).show();
        Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
        intent.setData(Uri.parse("package:" + getPackageName()));
        try {
            startActivityForResult(intent, REQUEST_MANAGE_EXTERNAL_STORAGE);
        } catch (Exception e) {
            Log.w(TAG, "Failed to open app-specific all-files access screen, opening generic page", e);
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                        REQUEST_MANAGE_EXTERNAL_STORAGE);
            } catch (Exception inner) {
                Log.e(TAG, "Failed to open all-files access settings", inner);
                Toast.makeText(this, getString(R.string.selector_storage_permission_open_failed), Toast.LENGTH_LONG).show();
            }
        }
    }
}
