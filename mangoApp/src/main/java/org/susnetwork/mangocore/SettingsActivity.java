package org.susnetwork.mangocore;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;

import org.susnetwork.mangocore.tools.ModStore;
import org.susnetwork.mangocore.tools.ShopCatalog;
import org.susnetwork.mangocore.tools.ThemeUtils;
import org.susnetwork.mangocore.tools.Utilities;

public class SettingsActivity extends AppCompatActivity {
    private static final String TAG = "FusionCore";
    private static final String TARGET_PACKAGE = ModStore.TARGET_PACKAGE;
    private String appliedTheme;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        appliedTheme = ThemeUtils.currentThemeName(this);
        ThemeUtils.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        Utilities.applyWindowInsets(findViewById(R.id.settings_root), 0);

        ((MaterialToolbar) findViewById(R.id.settings_toolbar))
                .setNavigationOnClickListener(v -> finish());
        findViewById(R.id.settings_github_link).setOnClickListener(v -> openExternalLink("https://github.com/SusNetwork"));
        findViewById(R.id.settings_website_link).setOnClickListener(v -> openExternalLink("https://susnetwork.isroot.in"));

        findViewById(R.id.log_files_entry).setOnClickListener(v ->
                startActivity(new Intent(SettingsActivity.this, LogFilesActivity.class)));
        findViewById(R.id.personalisation_entry).setOnClickListener(v ->
                startActivity(new Intent(SettingsActivity.this, PersonalisationActivity.class)));

        MaterialSwitch libUnitySwitch = findViewById(R.id.home_switch_libunity);
        libUnitySwitch.setChecked(true);
        libUnitySwitch.setEnabled(false);

        setupCustomShopAddress();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!ThemeUtils.currentThemeName(this).equals(appliedTheme)) recreate();
    }

    private void openExternalLink(String address) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(address)));
        } catch (Exception e) {
            Log.w(TAG, "Could not open link: " + address, e);
            Toast.makeText(this, R.string.settings_link_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void setupCustomShopAddress() {
        TextInputEditText addressField = findViewById(R.id.custom_shop_address);
        addressField.setText(ShopCatalog.readShopAddress(this));
        addressField.setOnFocusChangeListener((view, hasFocus) -> {
            if (!hasFocus) ShopCatalog.saveShopAddress(this, addressField.getText().toString());
        });
        addressField.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_NEXT) {
                ShopCatalog.saveShopAddress(this, addressField.getText().toString());
                view.clearFocus();
            }
            return false;
        });
    }
}
