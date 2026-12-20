package org.susnetwork.mangocore.tools;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import androidx.annotation.RequiresApi;

import java.io.File;
import java.io.FileWriter;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class CrashDetector {
    public static final String TAG = "CrashDetector";
    private static final String PREFS = "crash_recovery";
    private static final String KEY_LAST_HANDLED = "last_handled_crash_timestamp";
    private static final String KEY_PENDING = "pending_assembly_reset_timestamp";
    private static final String KEY_GAME_STARTED = "game_started";

    public static void init(Context context) {
        setupUncaughtExceptionHandler(context);

        ActivityManager activityManager = context.getSystemService(ActivityManager.class);
        if (activityManager == null) {
            Log.e(TAG, "failed to get activity manager");
            return;
        }

        var fusionFolder = Utilities.getExternalFusionCoreDirectory(null, null);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            List<ApplicationExitInfo> exitInfos = activityManager.getHistoricalProcessExitReasons(context.getPackageName(), 0, 1);

            for (var exitInfo : exitInfos) {
                if (!isCrashReason(exitInfo.getReason())) {
                    Log.i(TAG, "skipping exit info with reason " + exitInfo.getReason());
                    continue;
                }

                if (!wasGameStarted(context)) {
                    scheduleAssemblyReset(context, exitInfo.getTimestamp());
                }

                var outputFile = new File(fusionFolder, "exit_info_" + System.currentTimeMillis() + ".txt");
                writeExitInfo(context, exitInfo, outputFile);
                Log.i(TAG, "wrote exit info log to " + outputFile.getAbsolutePath());
            }
        }
    }

    public static void checkForPreviousCrash(Context context) {
        if (wasGameStarted(context)) return;
        var exitInfo = lastCrashExitInfo(context);
        if (exitInfo != null) scheduleAssemblyReset(context, exitInfo.getTimestamp());
    }

    public static boolean hasPendingAssemblyReset(Context context) {
        try {
            return prefs(context).getLong(KEY_PENDING, -1L) != -1L;
        } catch (Exception e) {
            Log.w(TAG, "Could not read pending assembly reset", e);
            return false;
        }
    }

    public static void clearPendingAssemblyReset(Context context) {
        try {
            SharedPreferences sp = prefs(context);
            long pending = sp.getLong(KEY_PENDING, -1L);
            if (pending == -1L) return;
            sp.edit()
                    .putLong(KEY_LAST_HANDLED, pending)
                    .remove(KEY_PENDING)
                    .apply();
        } catch (Exception e) {
            Log.w(TAG, "Could not clear pending assembly reset", e);
        }
    }

    public static void setGameStarted(Context context, boolean started) {
        try {
            prefs(context).edit().putBoolean(KEY_GAME_STARTED, started).apply();
        } catch (Exception e) {
            Log.w(TAG, "Could not update game started marker", e);
        }
    }

    private static boolean wasGameStarted(Context context) {
        try {
            return prefs(context).getBoolean(KEY_GAME_STARTED, false);
        } catch (Exception e) {
            Log.w(TAG, "Could not read game started marker", e);
            return false;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static ApplicationExitInfo lastCrashExitInfo(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
        try {
            ActivityManager activityManager = context.getSystemService(ActivityManager.class);
            if (activityManager == null) return null;
            List<ApplicationExitInfo> exitInfos = activityManager.getHistoricalProcessExitReasons(
                    context.getPackageName(), 0, 1);
            if (exitInfos == null) return null;
            for (var exitInfo : exitInfos) {
                if (isCrashReason(exitInfo.getReason())) return exitInfo;
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not read exit info", e);
        }
        return null;
    }

    private static void scheduleAssemblyReset(Context context, long timestamp) {
        try {
            SharedPreferences sp = prefs(context);
            if (sp.getLong(KEY_LAST_HANDLED, -1L) == timestamp) return;
            if (sp.getLong(KEY_PENDING, -1L) == timestamp) return;
            sp.edit().putLong(KEY_PENDING, timestamp).apply();
            Log.i(TAG, "Scheduled old assembly/interop cleanup after crash");
        } catch (Exception e) {
            Log.w(TAG, "Could not schedule assembly reset", e);
        }
    }

    private static boolean isCrashReason(int reason) {
        return reason == ApplicationExitInfo.REASON_CRASH
                || reason == ApplicationExitInfo.REASON_CRASH_NATIVE
                || reason == ApplicationExitInfo.REASON_ANR;
    }

    private static void setupUncaughtExceptionHandler(Context context) {
        Thread.UncaughtExceptionHandler defaultHandler = Thread.getDefaultUncaughtExceptionHandler();

        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                File fusionFolder = Utilities.getExternalFusionCoreDirectory(null, null);
                File outputFile = new File(fusionFolder, "java_crash_" + System.currentTimeMillis() + ".txt");

                try (FileWriter writer = new FileWriter(outputFile, false)) {
                    writer.write("FusionCore Java Crash Log:\n");
                    writer.write(buildDeviceData(context));
                    writer.write("=".repeat(50) + "\n");
                    writer.write("Thread: " + thread.getName() + " (ID: " + thread.getId() + ")\n");
                    writer.write("Exception Stack Trace:\n");
                    writer.write(Log.getStackTraceString(throwable));
                }
                Log.i(TAG, "Saved uncaught Java crash trace to " + outputFile.getAbsolutePath());
            } catch (Exception e) {
                Log.e(TAG, "Failed to write uncaught Java exception log", e);
            }

            if (defaultHandler != null) {
                defaultHandler.uncaughtException(thread, throwable);
            }
        });
    }

    private static String buildDeviceData(Context context) {
        PackageInfo packageInfo = null;
        try {
            packageInfo = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException e) {
            Log.e(TAG, "failed to get packageinfo");
        }

        var sb = new StringBuilder()
                .append("API Level: ").append(Build.VERSION.SDK_INT).append("\n")
                .append("Android Version: ").append(Build.VERSION.RELEASE).append("\n")
                .append("Device Model: ").append(Build.MODEL).append("\n")
                .append("Manufacturer: ").append(Build.MANUFACTURER).append("\n")
                .append("Brand: ").append(Build.BRAND).append("\n")
                .append("Product: ").append(Build.PRODUCT).append("\n")
                .append("Device: ").append(Build.DEVICE).append("\n")
                .append("Hardware: ").append(Build.HARDWARE).append("\n")
                .append("Board: ").append(Build.BOARD).append("\n")
                .append("Bootloader: ").append(Build.BOOTLOADER).append("\n")
                .append("Type: ").append(Build.TYPE).append("\n")
                .append("Fingerprint: ").append(Build.FINGERPRINT).append("\n");

        if (packageInfo != null) {
            sb.append("Package Name: ").append(packageInfo.packageName).append("\n")
                    .append("Version Name: ").append(packageInfo.versionName).append("\n")
                    .append("Version Code: ").append(packageInfo.versionCode).append("\n");
        }

        return sb.toString();
    }

    @RequiresApi(api = Build.VERSION_CODES.R)
    private static void writeExitInfo(Context context, ApplicationExitInfo exitInfo, File outputFile) {
        try (var writer = new FileWriter(outputFile, false)) {
            writer.write("FusionCore Exit Log:\n");
            writer.write(buildDeviceData(context));
            writer.write("=".repeat(50) + "\n");
            writer.write(exitInfo.toString() + "\n");

            if (exitInfo.getReason() == ApplicationExitInfo.REASON_CRASH) {
                writer.write("Note: Java runtime crashes do not populate ApplicationExitInfo trace streams.\n");
                writer.write("Description: " + exitInfo.getDescription() + "\n");
                return;
            }

            var inputStream = exitInfo.getTraceInputStream();
            if (inputStream == null) {
                writer.write("failed to get trace input stream\n");
                Log.e(TAG, "No trace input stream");
                return;
            }

            byte[] rawBytes;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                rawBytes = inputStream.readAllBytes();
            } else {
                rawBytes = new byte[inputStream.available()];
                var read = inputStream.read(rawBytes);
                if (read < 0) {
                    writer.write("failed to read trace input stream\n");
                    Log.e(TAG, "No trace input stream bytes");
                    return;
                }
            }
            if (rawBytes == null || rawBytes.length == 0) {
                writer.write("failed to read trace input stream\n");
                Log.e(TAG, "No trace input stream bytes");
                return;
            }

            writer.write("=".repeat(50) + "\n");
            writer.write("Tombstone / Trace Data:\n");

            var decoded = tryDecodeAsUtf8(rawBytes);
            if (decoded != null) {
                writer.write(decoded);
            } else {
                var tombstoneDecoded = org.susnetwork.mangocore.proto.TombstoneProtos.Tombstone.parseFrom(rawBytes);
                writer.write(tombstoneDecoded.toString());
            }

        } catch (Exception e) {
            Log.e(TAG, "failed to extract exit info data", e);
        }
    }

    private static String tryDecodeAsUtf8(byte[] bytes) {
        try {
            var decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return decoder.decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
