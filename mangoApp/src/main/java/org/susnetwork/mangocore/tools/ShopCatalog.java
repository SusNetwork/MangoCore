package org.susnetwork.mangocore.tools;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.susnetwork.mangocore.FusionSettings;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Remote Shop catalog, address config, and Shop icon syncing. */
public final class ShopCatalog {
    private static final String TAG = "FusionCore";
    public static final int MAX_SHOP_JSON_BYTES = 2 * 1024 * 1024;
    public static final int MAX_SHOP_IMAGE_BYTES = 8 * 1024 * 1024;
    public static final int MAX_SHOP_DLL_BYTES = 100 * 1024 * 1024;
    public static final int MAX_SHOP_README_BYTES = 2 * 1024 * 1024;

    private ShopCatalog() {}

    public record ShopMod(String name, String version, String imageUrl, String dllUrl,
                          String repositoryLink, String license, String licenseLink) {}

    public record RemoteBytes(byte[] bytes, String contentType) {}

    public static File configFile(Context context) {
        return new File(context.getFilesDir(), "config.json");
    }

    public static String readShopAddress(Context context) {
        return readShopAddress(configFile(context));
    }

    public static String readShopAddress(File configFile) {
        if (!configFile.isFile()) return FusionSettings.DEFAULT_SHOP_URL;
        try (FileReader reader = new FileReader(configFile)) {
            StringBuilder json = new StringBuilder();
            char[] buffer = new char[4096];
            int count;
            while ((count = reader.read(buffer)) != -1) json.append(buffer, 0, count);
            JSONObject object = new JSONObject(json.toString());
            String shopUrl = object.optString("ShopURL", "").trim();
            return shopUrl.isEmpty() ? FusionSettings.DEFAULT_SHOP_URL : shopUrl;
        } catch (Exception e) {
            Log.e(TAG, "Could not read config.json", e);
            return FusionSettings.DEFAULT_SHOP_URL;
        }
    }

    public static void saveShopAddress(Context context, String value) {
        File configFile = configFile(context);
        JSONObject object = new JSONObject();
        if (configFile.isFile()) {
            try (FileReader reader = new FileReader(configFile)) {
                StringBuilder json = new StringBuilder();
                char[] buffer = new char[4096];
                int count;
                while ((count = reader.read(buffer)) != -1) json.append(buffer, 0, count);
                object = new JSONObject(json.toString());
            } catch (Exception e) {
                Log.e(TAG, "Could not parse config.json; preserving ShopURL in a fresh config", e);
            }
        }
        try (FileOutputStream out = new FileOutputStream(configFile, false)) {
            object.put("ShopURL", value);
            out.write((object.toString(2) + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.e(TAG, "Could not save ShopURL", e);
        }
    }

    public static boolean isHttpUrl(String address) {
        Uri uri = Uri.parse(address);
        String scheme = uri.getScheme();
        return uri.getHost() != null && ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme));
    }

    public static RemoteBytes fetchRemoteBytes(String address, int maxBytes) throws IOException {
        return fetchRemoteBytes(address, maxBytes, null);
    }

    public static RemoteBytes fetchRemoteBytes(String address, int maxBytes, String accept) throws IOException {
        if (!isHttpUrl(address)) throw new IOException("Only HTTP(S) Shop URLs are supported");
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(15000);
        connection.setRequestProperty("User-Agent", "MangoCore/1.0");
        if (accept != null) connection.setRequestProperty("Accept", accept);
        connection.setInstanceFollowRedirects(true);
        try {
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("Shop server returned HTTP " + status);
            if (connection.getContentLengthLong() > maxBytes) throw new IOException("Shop response is too large");
            String contentType = connection.getContentType();
            try (InputStream in = connection.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                int total = 0;
                while ((count = in.read(buffer)) != -1) {
                    total += count;
                    if (total > maxBytes) throw new IOException("Shop response is too large");
                    out.write(buffer, 0, count);
                }
                return new RemoteBytes(out.toByteArray(), contentType);
            }
        } finally {
            connection.disconnect();
        }
    }

    public static List<ShopMod> fetchShopCatalog(String address) throws IOException {
        RemoteBytes response = fetchRemoteBytes(address, MAX_SHOP_JSON_BYTES);
        JSONObject catalog;
        try {
            catalog = new JSONObject(new String(response.bytes(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid Shop JSON", e);
        }
        JSONArray modsJson = catalog.optJSONArray("mods");
        if (modsJson == null) throw new IllegalArgumentException("Missing mods array");

        List<ShopMod> mods = new ArrayList<>();
        for (int i = 0; i < modsJson.length(); i++) {
            JSONObject item = modsJson.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("name", "").trim();
            String version = item.optString("version", "").trim();
            String image = item.optString("image", "none").trim();
            String dll = item.optString("dll", "").trim();
            String repositoryLink = item.optString("GitRepositoryLink", "").trim();
            String license = item.optString("License", "").trim();
            String licenseLink = item.optString("LicenseLink", "").trim();
            if (name.isEmpty() || version.isEmpty() || !isHttpUrl(dll) || !isHttpUrl(licenseLink)) continue;
            if (image.isEmpty()) image = "none";
            if (!image.equalsIgnoreCase("none") && !isHttpUrl(image)) image = "none";
            if (!repositoryLink.isEmpty() && !isHttpUrl(repositoryLink)) repositoryLink = "";
            mods.add(new ShopMod(name, version, image, dll, repositoryLink, license, licenseLink));
        }
        return mods;
    }

    public static String shopDllFileName(ShopMod mod) {
        String lastSegment = Uri.parse(mod.dllUrl()).getLastPathSegment();
        if (lastSegment != null && lastSegment.toLowerCase(Locale.ROOT).endsWith(".dll")) {
            return new File(lastSegment).getName();
        }
        String safeName = mod.name().replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        if (safeName.isEmpty()) safeName = "shop-mod";
        return safeName + ".dll";
    }

    public static boolean isSupportedShopImage(String address, String contentType) {
        String mime = contentType == null ? "" : contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (mime.equals("image/png") || mime.equals("image/jpeg") || mime.equals("image/jpg")
                || mime.equals("image/webp") || mime.equals("image/avif")) return true;
        String path = Uri.parse(address).getPath();
        if (path == null) return false;
        path = path.toLowerCase(Locale.ROOT);
        return path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg")
                || path.endsWith(".webp") || path.endsWith(".avif");
    }

    // Downloads the mod's Shop image into its locked icon slot and records the source URL.
    public static void syncShopIconFromCatalog(Context context, ShopMod shopMod, File installedMod) {
        String url = shopMod.imageUrl() == null ? "" : shopMod.imageUrl().trim();
        if (url.isEmpty() || url.equalsIgnoreCase("none") || !isHttpUrl(url)) return;
        if (url.equals(ModStore.readShopIconUrl(context, installedMod))
                && ModStore.modShopIconFile(context, installedMod).isFile()) return;
        try {
            RemoteBytes response = fetchRemoteBytes(url, MAX_SHOP_IMAGE_BYTES);
            if (!isSupportedShopImage(url, response.contentType())) {
                Log.w(TAG, "Unsupported Shop image for " + shopMod.name());
                return;
            }
            File target = ModStore.modShopIconFile(context, installedMod);
            File temporary = new File(ModStore.modInfoDirectory(context),
                    target.getName() + ".download-" + System.nanoTime());
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(response.bytes());
            }
            if (target.exists() && !target.delete()) throw new IOException("Could not replace Shop icon");
            if (!temporary.renameTo(target)) throw new IOException("Could not move Shop icon into place");
            ModStore.saveShopIconUrl(context, installedMod, url);
        } catch (Exception e) {
            Log.w(TAG, "Could not download Shop icon for " + shopMod.name(), e);
        }
    }
}
