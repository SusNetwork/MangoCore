package org.susnetwork.mangocore.tools;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Shared storage helpers for game mods and their metadata sidecar files. */
public final class ModStore {
    private static final String TAG = "FusionCore";
    public static final String TARGET_PACKAGE = "com.innersloth.spacemafia";

    private ModStore() {}

    public static File pluginsDirectory(Context context) {
        return new File(context.getExternalFilesDir(null),
                "MangoData/" + TARGET_PACKAGE + "/BepInEx/plugins");
    }

    public static File modInfoDirectory(Context context) {
        File dir = new File(context.getExternalFilesDir(null),
                "MangoData/" + TARGET_PACKAGE + "/ModInfo");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static File modIconFile(Context context, File mod) {
        return new File(modInfoDirectory(context), mod.getName() + ".png");
    }

    public static File modNameFile(Context context, File mod) {
        return new File(modInfoDirectory(context), mod.getName() + ".txt");
    }

    public static File modVersionFile(Context context, File mod) {
        return new File(modInfoDirectory(context), mod.getName() + ".version");
    }

    // Icons downloaded from the Shop live apart from user-uploaded icons so they can be locked.
    public static File modShopIconFile(Context context, File mod) {
        return new File(modInfoDirectory(context), mod.getName() + ".shop.png");
    }

    public static File modShopIconUrlFile(Context context, File mod) {
        return new File(modInfoDirectory(context), mod.getName() + ".shopiconurl");
    }

    public static String readShopIconUrl(Context context, File mod) {
        File urlFile = modShopIconUrlFile(context, mod);
        if (!urlFile.isFile()) return null;
        try (BufferedReader reader = new BufferedReader(new FileReader(urlFile))) {
            String url = reader.readLine();
            return url == null || url.trim().isEmpty() ? null : url.trim();
        } catch (Exception e) {
            Log.w(TAG, "Could not read Shop icon URL for " + mod.getName(), e);
            return null;
        }
    }

    public static void saveShopIconUrl(Context context, File mod, String url) throws IOException {
        try (FileOutputStream out = new FileOutputStream(modShopIconUrlFile(context, mod), false)) {
            out.write(url.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static boolean isShopManagedIcon(Context context, File mod) {
        return readShopIconUrl(context, mod) != null;
    }

    public static File displayIconFile(Context context, File mod) {
        File shopIcon = modShopIconFile(context, mod);
        if (isShopManagedIcon(context, mod) && shopIcon.isFile()) return shopIcon;
        File customIcon = modIconFile(context, mod);
        return customIcon.isFile() ? customIcon : null;
    }

    public static String readInstalledShopVersion(Context context, File mod) {
        File versionFile = modVersionFile(context, mod);
        if (!versionFile.isFile()) return null;
        try (BufferedReader reader = new BufferedReader(new FileReader(versionFile))) {
            String version = reader.readLine();
            return version == null || version.trim().isEmpty() ? null : version.trim();
        } catch (Exception e) {
            Log.w(TAG, "Could not read installed Shop mod version for " + mod.getName(), e);
            return null;
        }
    }

    public static void saveInstalledShopVersion(Context context, File mod, String version) throws IOException {
        try (FileOutputStream out = new FileOutputStream(modVersionFile(context, mod), false)) {
            out.write(version.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static String modNameWithoutDll(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".dll.disabled")) {
            return fileName.substring(0, fileName.length() - ".dll.disabled".length());
        }
        return lower.endsWith(".dll") ? fileName.substring(0, fileName.length() - 4) : fileName;
    }

    public static boolean isDisabledModFile(File mod) {
        return mod.getName().toLowerCase(Locale.ROOT).endsWith(".dll.disabled");
    }

    public static File disabledModFile(File mod) {
        if (isDisabledModFile(mod)) return mod;
        return new File(mod.getParentFile(), mod.getName() + ".disabled");
    }

    public static File enabledModFile(File mod) {
        if (!isDisabledModFile(mod)) return mod;
        String name = mod.getName();
        return new File(mod.getParentFile(), name.substring(0, name.length() - ".disabled".length()));
    }

    public static void moveModInfoFiles(Context context, File from, File to) {
        moveOneModInfo(context, from, to, ".png");
        moveOneModInfo(context, from, to, ".txt");
        moveOneModInfo(context, from, to, ".version");
        moveOneModInfo(context, from, to, ".shop.png");
        moveOneModInfo(context, from, to, ".shopiconurl");
    }

    private static void moveOneModInfo(Context context, File from, File to, String suffix) {
        File source = new File(modInfoDirectory(context), from.getName() + suffix);
        if (!source.isFile()) return;
        File destination = new File(modInfoDirectory(context), to.getName() + suffix);
        //noinspection ResultOfMethodCallIgnored
        destination.delete();
        if (!source.renameTo(destination)) Log.w(TAG, "Could not move mod info " + source.getName());
    }

    public static void deleteModInfoFiles(Context context, File mod) {
        String[] suffixes = {".png", ".txt", ".version", ".shop.png", ".shopiconurl"};
        for (String suffix : suffixes) {
            File info = new File(modInfoDirectory(context), mod.getName() + suffix);
            //noinspection ResultOfMethodCallIgnored
            info.delete();
        }
    }

    public static String modDisplayName(Context context, File mod) {
        File metadata = modNameFile(context, mod);
        if (metadata.isFile()) {
            try (BufferedReader reader = new BufferedReader(new FileReader(metadata))) {
                String value = reader.readLine();
                if (value != null && !value.trim().isEmpty()) {
                    return modNameWithoutDll(value.trim());
                }
            } catch (Exception e) {
                Log.w(TAG, "Could not read mod name", e);
            }
        }
        return modNameWithoutDll(mod.getName());
    }

    public static List<File> listMods(Context context) {
        File[] files = pluginsDirectory(context).listFiles((dir, name) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            return lower.endsWith(".dll") || lower.endsWith(".dll.disabled");
        });
        List<File> mods = files == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(files));
        Collections.sort(mods, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return mods;
    }
}
