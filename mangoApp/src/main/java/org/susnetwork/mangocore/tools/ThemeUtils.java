package org.susnetwork.mangocore.tools;

import android.app.Activity;
import android.content.Context;

import org.susnetwork.mangocore.R;

/** Resolves and applies the app-wide Material 3 theme. */
public final class ThemeUtils {
    private static final String PREFS = "appearance";
    private static final String KEY = "theme";
    private static final String DEFAULT_THEME = "Black";

    private ThemeUtils() {}

    public static String currentThemeName(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, DEFAULT_THEME);
    }

    public static int resolveTheme(String theme) {
        switch (theme) {
            case "Light": return R.style.MangoTheme_Light;
            case "Red": return R.style.MangoTheme_Red;
            case "Black (AMOLED)": return R.style.MangoTheme_Amoled;
            default: return R.style.MangoTheme_Black;
        }
    }

    public static void applyTheme(Activity activity) {
        activity.setTheme(resolveTheme(currentThemeName(activity)));
    }
}
