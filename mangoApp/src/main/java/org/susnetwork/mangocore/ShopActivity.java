package org.susnetwork.mangocore;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.radzivon.bartoshyk.avif.coder.HeifCoder;
import com.radzivon.bartoshyk.avif.coder.PreferredColorConfig;
import com.radzivon.bartoshyk.avif.coder.ScaleMode;
import com.radzivon.bartoshyk.avif.coder.ScalingQuality;

import org.json.JSONObject;
import org.susnetwork.mangocore.tools.ModStore;
import org.susnetwork.mangocore.tools.ShopCatalog;
import org.susnetwork.mangocore.tools.ShopCatalog.RemoteBytes;
import org.susnetwork.mangocore.tools.ShopCatalog.ShopMod;
import org.susnetwork.mangocore.tools.ThemeUtils;
import org.susnetwork.mangocore.tools.Utilities;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class ShopActivity extends AppCompatActivity {
    private static final String TAG = "FusionCore";

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService executor =
            java.util.concurrent.Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> imageCache = new LruCache<String, Bitmap>(8 * 1024) {
        @Override protected int sizeOf(@NonNull String key, @NonNull Bitmap bitmap) {
            return Math.max(1, bitmap.getByteCount() / 1024);
        }
    };
    private final LruCache<String, String> readmeCache = new LruCache<String, String>(64) {
        @Override protected int sizeOf(@NonNull String key, @NonNull String value) {
            return Math.max(1, value.length());
        }
    };

    private int loadGeneration;
    private int detailGeneration;
    private boolean showingDetail;
    private ListView list;
    private View catalogContent;
    private View detailContent;
    private MaterialToolbar toolbar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeUtils.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_shop);
        Utilities.applyWindowInsets(findViewById(R.id.shop_root), 0);

        toolbar = findViewById(R.id.shop_toolbar);
        toolbar.setNavigationOnClickListener(v -> handleBack());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                handleBack();
            }
        });

        list = findViewById(R.id.shop_list);
        catalogContent = findViewById(R.id.shop_catalog_content);
        detailContent = findViewById(R.id.shop_detail_content);
        findViewById(R.id.shop_retry).setOnClickListener(v -> loadShopCatalog());
        loadShopCatalog();
    }

    private void handleBack() {
        if (showingDetail) showCatalog();
        else finish();
    }

    @Override
    protected void onDestroy() {
        loadGeneration++;
        executor.shutdownNow();
        super.onDestroy();
    }

    private void loadShopCatalog() {
        int requestGeneration = ++loadGeneration;
        list.setAdapter(null);
        showLoading();

        String address = ShopCatalog.readShopAddress(this).trim();
        if (address.isEmpty()) {
            showEmpty();
            return;
        }
        if (!ShopCatalog.isHttpUrl(address)) {
            showError(false);
            return;
        }

        executor.execute(() -> {
            try {
                List<ShopMod> mods = ShopCatalog.fetchShopCatalog(address);
                File pluginsDir = ModStore.pluginsDirectory(this);
                for (ShopMod mod : mods) {
                    File installedMod = new File(pluginsDir, ShopCatalog.shopDllFileName(mod));
                    if (installedMod.isFile()) ShopCatalog.syncShopIconFromCatalog(this, mod, installedMod);
                }
                uiHandler.post(() -> {
                    if (isFinishing() || requestGeneration != loadGeneration) return;
                    if (mods.isEmpty()) {
                        showEmpty();
                        return;
                    }
                    findViewById(R.id.shop_loading).setVisibility(View.GONE);
                    findViewById(R.id.shop_empty).setVisibility(View.GONE);
                    findViewById(R.id.shop_error_container).setVisibility(View.GONE);
                    list.setVisibility(View.VISIBLE);
                    list.setAdapter(new ShopModAdapter(mods));
                });
            } catch (Exception e) {
                Log.e(TAG, "Could not load Shop catalog", e);
                boolean invalidJson = e instanceof IllegalArgumentException;
                uiHandler.post(() -> {
                    if (isFinishing() || requestGeneration != loadGeneration) return;
                    if (invalidJson) showFormatWarning();
                    showError(invalidJson);
                });
            }
        });
    }

    private void showLoading() {
        list.setVisibility(View.GONE);
        findViewById(R.id.shop_empty).setVisibility(View.GONE);
        findViewById(R.id.shop_error_container).setVisibility(View.GONE);
        findViewById(R.id.shop_loading).setVisibility(View.VISIBLE);
    }

    private void showEmpty() {
        list.setVisibility(View.GONE);
        findViewById(R.id.shop_loading).setVisibility(View.GONE);
        findViewById(R.id.shop_error_container).setVisibility(View.GONE);
        findViewById(R.id.shop_empty).setVisibility(View.VISIBLE);
    }

    private void showError(boolean invalidJson) {
        list.setVisibility(View.GONE);
        findViewById(R.id.shop_loading).setVisibility(View.GONE);
        findViewById(R.id.shop_empty).setVisibility(View.GONE);
        ((TextView) findViewById(R.id.shop_error)).setText(
                invalidJson ? R.string.shop_invalid_json : R.string.shop_load_failed);
        findViewById(R.id.shop_error_container).setVisibility(View.VISIBLE);
    }

    private void showFormatWarning() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.shop_format_warning_title)
                .setMessage(R.string.shop_format_warning)
                .setPositiveButton(R.string.shop_format_warning_ok, null)
                .show();
    }

    private void showCatalog() {
        showingDetail = false;
        toolbar.setTitle(R.string.mods_shop_title);
        loadGeneration++;
        catalogContent.setVisibility(View.VISIBLE);
        detailContent.setVisibility(View.GONE);
    }

    private void showModDetail(ShopMod mod) {
        showingDetail = true;
        toolbar.setTitle(mod.name());
        catalogContent.setVisibility(View.GONE);
        detailContent.setVisibility(View.VISIBLE);
        ((TextView) findViewById(R.id.shop_detail_name)).setText(mod.name());
        ImageView image = findViewById(R.id.shop_detail_image);
        image.setImageResource(R.drawable.ic_mod_placeholder);
        if (!mod.imageUrl().equalsIgnoreCase("none")) loadShopImage(mod.imageUrl(), image);

        TextView repository = findViewById(R.id.shop_detail_repository);
        if (mod.repositoryLink().isEmpty()) {
            repository.setVisibility(View.GONE);
        } else {
            repository.setText(getString(R.string.shop_repository_link) + ": " + mod.repositoryLink());
            repository.setVisibility(View.VISIBLE);
            repository.setOnClickListener(v -> openShopLink(mod.repositoryLink()));
        }
        TextView license = findViewById(R.id.shop_detail_license);
        license.setText(getString(R.string.shop_license_link, mod.license()));
        license.setOnClickListener(v -> openShopLink(mod.licenseLink()));
        findViewById(R.id.shop_detail_install).setOnClickListener(v -> confirmShopInstall(mod));
        loadShopReadme(mod);
    }

    private final class ShopModAdapter extends ArrayAdapter<ShopMod> {
        ShopModAdapter(List<ShopMod> mods) {
            super(ShopActivity.this, R.layout.item_shop_mod, R.id.shop_mod_name, mods);
        }

        @NonNull
        @Override
        public View getView(int position, View convertView, @NonNull ViewGroup parent) {
            View row = convertView != null
                    ? convertView
                    : LayoutInflater.from(ShopActivity.this).inflate(R.layout.item_shop_mod, parent, false);
            ShopMod mod = getItem(position);
            if (mod == null) return row;
            ((TextView) row.findViewById(R.id.shop_mod_name)).setText(mod.name());
            row.setOnClickListener(v -> showModDetail(mod));
            ImageView imageView = row.findViewById(R.id.shop_mod_image);
            if (mod.imageUrl().equalsIgnoreCase("none")) {
                imageView.setTag(null);
                imageView.setImageResource(R.drawable.ic_mod_placeholder);
            } else {
                loadShopImage(mod.imageUrl(), imageView);
            }
            return row;
        }
    }

    private void loadShopReadme(ShopMod mod) {
        int generation = ++detailGeneration;
        View title = findViewById(R.id.shop_detail_readme_title);
        View loading = findViewById(R.id.shop_detail_readme_loading);
        TextView readme = findViewById(R.id.shop_detail_readme);
        TextView error = findViewById(R.id.shop_detail_readme_error);
        title.setVisibility(View.GONE);
        loading.setVisibility(View.GONE);
        readme.setVisibility(View.GONE);
        error.setVisibility(View.GONE);
        readme.setText("");

        String apiUrl = githubReadmeApiUrl(mod.repositoryLink());
        if (apiUrl == null) return;

        String cached = readmeCache.get(apiUrl);
        if (cached != null) {
            title.setVisibility(View.VISIBLE);
            readme.setText(renderReadmeMarkdown(cached));
            readme.setVisibility(View.VISIBLE);
            return;
        }

        title.setVisibility(View.VISIBLE);
        loading.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            String markdown = null;
            boolean notFound = false;
            try {
                RemoteBytes response = ShopCatalog.fetchRemoteBytes(
                        apiUrl, ShopCatalog.MAX_SHOP_README_BYTES, "application/vnd.github+json");
                JSONObject object = new JSONObject(new String(response.bytes(), StandardCharsets.UTF_8));
                markdown = object.optString("content", "");
                if (!markdown.isEmpty()) {
                    markdown = new String(android.util.Base64.decode(markdown, android.util.Base64.DEFAULT),
                            StandardCharsets.UTF_8);
                }
            } catch (IOException e) {
                notFound = e.getMessage() != null && e.getMessage().contains("HTTP 404");
                Log.w(TAG, "Could not load README for " + mod.repositoryLink(), e);
            } catch (Exception e) {
                Log.w(TAG, "Could not parse README for " + mod.repositoryLink(), e);
            }
            String result = markdown;
            boolean resultNotFound = notFound;
            uiHandler.post(() -> {
                if (isFinishing() || generation != detailGeneration) return;
                loading.setVisibility(View.GONE);
                if (result != null && !result.isEmpty()) {
                    readmeCache.put(apiUrl, result);
                    readme.setText(renderReadmeMarkdown(result));
                    readme.setVisibility(View.VISIBLE);
                } else {
                    error.setText(resultNotFound ? R.string.shop_readme_unavailable : R.string.shop_readme_failed);
                    error.setVisibility(View.VISIBLE);
                }
            });
        });
    }

    private String githubReadmeApiUrl(String repositoryLink) {
        if (repositoryLink == null || repositoryLink.isEmpty() || !ShopCatalog.isHttpUrl(repositoryLink)) return null;
        Uri uri = Uri.parse(repositoryLink);
        String host = uri.getHost();
        if (host == null) return null;
        host = host.toLowerCase(Locale.ROOT);
        if (!host.equals("github.com") && !host.equals("www.github.com")) return null;
        List<String> segments = uri.getPathSegments();
        if (segments == null || segments.size() < 2) return null;
        String owner = segments.get(0);
        String repo = segments.get(1);
        if (repo.endsWith(".git")) repo = repo.substring(0, repo.length() - 4);
        if (owner.isEmpty() || repo.isEmpty()) return null;
        return "https://api.github.com/repos/" + Uri.encode(owner) + "/" + Uri.encode(repo) + "/readme";
    }

    private CharSequence renderReadmeMarkdown(String markdown) {
        String result = markdown.replace("\r\n", "\n");
        String[] lines = result.split("\n", -1);
        android.text.SpannableStringBuilder spanned = new android.text.SpannableStringBuilder();
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            int headingLevel = 0;
            while (headingLevel < line.length() && line.charAt(headingLevel) == '#') headingLevel++;
            String content;
            boolean bold = false;
            boolean larger = false;
            if (headingLevel > 0 && headingLevel <= 6 && line.length() > headingLevel && line.charAt(headingLevel) == ' ') {
                content = line.substring(headingLevel + 1).trim();
                bold = true;
                larger = headingLevel <= 2;
            } else if (line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ")) {
                content = "\u2022 " + line.substring(2).trim();
            } else if (line.length() > 2 && Character.isDigit(line.charAt(0))) {
                int end = 0;
                while (end < line.length() && Character.isDigit(line.charAt(end))) end++;
                content = line.substring(end).trim();
                if (content.startsWith(".") || content.startsWith(")")) content = content.substring(1).trim();
                content = line.substring(0, end) + ". " + content;
            } else {
                content = line;
            }
            int start = spanned.length();
            spanned.append(applyInlineMarkdown(content));
            int end = spanned.length();
            if (end > start) {
                if (bold) spanned.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                        start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (larger) spanned.setSpan(new android.text.style.RelativeSizeSpan(1.25f),
                        start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (i < lines.length - 1) spanned.append("\n");
        }
        return spanned;
    }

    private String applyInlineMarkdown(String text) {
        String result = text;
        result = result.replaceAll("!\\[([^]]*)]\\([^)]*\\)", "$1");
        result = result.replaceAll("\\[([^]]*)]\\(([^)]*)\\)", "$1");
        result = result.replaceAll("\\*\\*([^*]+)\\*\\*", "$1");
        result = result.replaceAll("__([^_]+)__", "$1");
        result = result.replaceAll("\\*([^*]+)\\*", "$1");
        result = result.replaceAll("^```.*$|```", "");
        result = result.replaceAll("`([^`]+)`", "$1");
        result = result.replaceAll("<[^>]+>", "");
        return result;
    }

    private void openShopLink(String address) {
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(address)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.shop_load_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void loadShopImage(String address, ImageView imageView) {
        imageView.setTag(address);
        Bitmap cached = imageCache.get(address);
        if (cached != null) {
            imageView.setImageBitmap(cached);
            return;
        }
        imageView.setImageResource(R.drawable.ic_mod_placeholder);
        executor.execute(() -> {
            try {
                RemoteBytes response = ShopCatalog.fetchRemoteBytes(address, ShopCatalog.MAX_SHOP_IMAGE_BYTES);
                if (!ShopCatalog.isSupportedShopImage(address, response.contentType())) return;
                Bitmap bitmap = decodeShopImage(response.bytes());
                if (bitmap == null) return;
                imageCache.put(address, bitmap);
                uiHandler.post(() -> {
                    if (!isFinishing() && address.equals(imageView.getTag())) {
                        imageView.setImageBitmap(bitmap);
                    }
                });
            } catch (Exception | LinkageError e) {
                Log.w(TAG, "Could not load Shop image: " + address, e);
            }
        });
    }

    private Bitmap decodeShopImage(byte[] bytes) {
        HeifCoder avifCoder = new HeifCoder();
        if (avifCoder.isAvif(bytes)) {
            int target = Math.round(96 * getResources().getDisplayMetrics().density);
            return avifCoder.decodeSampled(bytes, target, target,
                    PreferredColorConfig.RGBA_8888, ScaleMode.FIT, ScalingQuality.DEFAULT);
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int target = Math.round(96 * getResources().getDisplayMetrics().density);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = calculateImageSampleSize(bounds.outWidth, bounds.outHeight, target);
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    private int calculateImageSampleSize(int width, int height, int target) {
        int sampleSize = 1;
        while (width / (sampleSize * 2) >= target && height / (sampleSize * 2) >= target) {
            sampleSize *= 2;
        }
        return sampleSize;
    }

    private void confirmShopInstall(ShopMod mod) {
        File target = new File(ModStore.pluginsDirectory(this), ShopCatalog.shopDllFileName(mod));
        int message = target.exists() ? R.string.shop_replace_prompt : R.string.shop_install_prompt;
        new MaterialAlertDialogBuilder(this)
                .setTitle(mod.name())
                .setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.shop_install, (dialog, which) -> installShopMod(mod, target))
                .show();
    }

    private void installShopMod(ShopMod mod, File target) {
        Toast.makeText(this, R.string.shop_installing, Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                downloadAndInstallShopMod(mod, target);
                uiHandler.post(() -> {
                    if (isFinishing()) return;
                    Toast.makeText(this, R.string.shop_install_success, Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                Log.e(TAG, "Could not install Shop mod " + mod.name(), e);
                uiHandler.post(() -> {
                    if (isFinishing()) return;
                    Toast.makeText(this, R.string.shop_install_failed, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void downloadAndInstallShopMod(ShopMod mod, File target) throws IOException {
        File directory = target.getParentFile();
        if (!directory.exists() && !directory.mkdirs()) throw new IOException("Could not create plugin directory");
        File temporary = new File(directory, target.getName() + ".download-" + System.nanoTime());
        try {
            RemoteBytes response = ShopCatalog.fetchRemoteBytes(mod.dllUrl(), ShopCatalog.MAX_SHOP_DLL_BYTES);
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(response.bytes());
            }
            if (target.exists() && !target.delete()) throw new IOException("Could not replace existing mod");
            if (!temporary.renameTo(target)) throw new IOException("Could not move downloaded mod into place");
            ModStore.saveInstalledShopVersion(this, target, mod.version());
            ShopCatalog.syncShopIconFromCatalog(this, mod, target);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temporary.delete();
        }
    }
}
