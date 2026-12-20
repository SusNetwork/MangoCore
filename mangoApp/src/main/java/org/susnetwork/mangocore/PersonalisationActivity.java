package org.susnetwork.mangocore;

import android.content.Context;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;

import org.susnetwork.mangocore.tools.ThemeUtils;
import org.susnetwork.mangocore.tools.Utilities;

public class PersonalisationActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeUtils.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_personalisation);
        Utilities.applyWindowInsets(findViewById(R.id.personalisation_root), 0);

        ((MaterialToolbar) findViewById(R.id.personalisation_toolbar))
                .setNavigationOnClickListener(v -> finish());

        String[] themes = getResources().getStringArray(R.array.app_themes);
        String savedTheme = ThemeUtils.currentThemeName(this);
        AutoCompleteTextView themeDropdown = findViewById(R.id.app_theme_spinner);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.item_dropdown, themes);
        themeDropdown.setAdapter(adapter);
        themeDropdown.setText(savedTheme, false);
        themeDropdown.setOnItemClickListener((parent, view, position, id) -> {
            String selected = (String) parent.getItemAtPosition(position);
            if (selected == null || selected.equals(savedTheme)) return;
            getSharedPreferences("appearance", Context.MODE_PRIVATE).edit()
                    .putString("theme", selected).apply();
            recreate();
        });
    }
}
