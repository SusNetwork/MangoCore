package org.susnetwork.mangocore;

import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.susnetwork.mangocore.tools.ModStore;
import org.susnetwork.mangocore.tools.ThemeUtils;
import org.susnetwork.mangocore.tools.Utilities;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

public class ModDetailActivity extends AppCompatActivity {
    private static final String TAG = "FusionCore";
    public static final String EXTRA_MOD_FILE = "mod_file";

    private File mod;
    private ImageView iconView;
    private TextInputEditText nameInput;
    private TextInputLayout nameLayout;
    private View uploadIconButton;
    private View shopIconLocked;
    private MaterialSwitch enabledSwitch;

    private final ActivityResultLauncher<String[]> modIconPicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), this::saveSelectedModIcon);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeUtils.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_mod_detail);
        Utilities.applyWindowInsets(findViewById(R.id.mod_detail_root), 0);

        String modFile = getIntent().getStringExtra(EXTRA_MOD_FILE);
        if (modFile == null || modFile.isEmpty()) {
            finish();
            return;
        }
        mod = new File(ModStore.pluginsDirectory(this), modFile);
        if (!mod.isFile()) {
            Toast.makeText(this, R.string.mod_delete_failed, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        MaterialToolbar toolbar = findViewById(R.id.mod_detail_toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        iconView = findViewById(R.id.mod_detail_icon);
        nameInput = findViewById(R.id.mod_display_name);
        nameLayout = findViewById(R.id.mod_display_name_layout);
        uploadIconButton = findViewById(R.id.mod_upload_icon);
        shopIconLocked = findViewById(R.id.mod_shop_icon_locked);
        enabledSwitch = findViewById(R.id.mod_enabled_switch);

        findViewById(R.id.mod_save_name).setOnClickListener(v -> saveDisplayName());
        uploadIconButton.setOnClickListener(v -> {
            if (ModStore.isShopManagedIcon(this, mod)) {
                Toast.makeText(this, R.string.mod_icon_shop_locked, Toast.LENGTH_LONG).show();
            } else {
                modIconPicker.launch(new String[]{"image/png", "image/jpeg", "image/*"});
            }
        });
        findViewById(R.id.mod_delete).setOnClickListener(v -> confirmDelete());
        enabledSwitch.setOnCheckedChangeListener((button, checked) -> setModEnabled(checked));

        refreshUi();
    }

    private void refreshUi() {
        MaterialToolbar toolbar = findViewById(R.id.mod_detail_toolbar);
        toolbar.setTitle(ModStore.modDisplayName(this, mod));
        nameInput.setText(ModStore.modDisplayName(this, mod));

        File image = ModStore.displayIconFile(this, mod);
        if (image != null) {
            iconView.setImageURI(Uri.fromFile(image));
            iconView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        } else {
            iconView.setImageResource(R.drawable.ic_mod_placeholder);
            iconView.setScaleType(ImageView.ScaleType.CENTER);
        }

        boolean shopManaged = ModStore.isShopManagedIcon(this, mod);
        uploadIconButton.setVisibility(shopManaged ? View.GONE : View.VISIBLE);
        shopIconLocked.setVisibility(shopManaged ? View.VISIBLE : View.GONE);

        enabledSwitch.setOnCheckedChangeListener(null);
        enabledSwitch.setChecked(!ModStore.isDisabledModFile(mod));
        enabledSwitch.setOnCheckedChangeListener((button, checked) -> setModEnabled(checked));
    }

    private void setModEnabled(boolean enabled) {
        File target = enabled ? ModStore.enabledModFile(mod) : ModStore.disabledModFile(mod);
        if (target.equals(mod)) return;
        if (target.exists()) {
            Toast.makeText(this, R.string.mod_toggle_failed, Toast.LENGTH_LONG).show();
            refreshUi();
            return;
        }
        if (!mod.renameTo(target)) {
            Toast.makeText(this, R.string.mod_toggle_failed, Toast.LENGTH_LONG).show();
            refreshUi();
            return;
        }
        ModStore.moveModInfoFiles(this, mod, target);
        mod = target;
        Toast.makeText(this, enabled ? R.string.mod_enabled : R.string.mod_disabled, Toast.LENGTH_SHORT).show();
        refreshUi();
    }

    private void saveDisplayName() {
        String name = nameInput.getText() == null ? "" : nameInput.getText().toString().trim();
        if (name.isEmpty()) name = ModStore.modNameWithoutDll(mod.getName());
        try (FileOutputStream out = new FileOutputStream(ModStore.modNameFile(this, mod), false)) {
            out.write(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Toast.makeText(this, R.string.mod_name_saved, Toast.LENGTH_SHORT).show();
            refreshUi();
        } catch (Exception e) {
            Log.e(TAG, "Could not save mod name", e);
        }
    }

    private void saveSelectedModIcon(Uri uri) {
        if (uri == null) return;
        if (ModStore.isShopManagedIcon(this, mod)) {
            Toast.makeText(this, R.string.mod_icon_shop_locked, Toast.LENGTH_LONG).show();
            return;
        }
        File image = ModStore.modIconFile(this, mod);
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(image)) {
            if (in == null) throw new java.io.IOException("Cannot read selected icon");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            Toast.makeText(this, R.string.mod_icon_saved, Toast.LENGTH_SHORT).show();
            refreshUi();
        } catch (Exception e) {
            Log.e(TAG, "Could not save mod icon", e);
            Toast.makeText(this, R.string.mod_icon_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void confirmDelete() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.mod_delete_confirm_title)
                .setMessage(getString(R.string.mod_delete_confirm_message, ModStore.modDisplayName(this, mod)))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.mod_delete, (dialog, which) -> {
                    if (mod.delete()) {
                        ModStore.deleteModInfoFiles(this, mod);
                        Toast.makeText(this, R.string.mod_deleted, Toast.LENGTH_SHORT).show();
                        finish();
                    } else {
                        Toast.makeText(this, R.string.mod_delete_failed, Toast.LENGTH_LONG).show();
                    }
                })
                .show();
    }
}
