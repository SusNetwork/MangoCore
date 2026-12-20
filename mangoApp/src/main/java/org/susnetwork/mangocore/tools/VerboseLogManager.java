package org.susnetwork.mangocore.tools;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Captures this app process' logcat stream to private storage for each game launch. */
public final class VerboseLogManager {
    private static final String TAG = "VerboseLogs";
    private static final String PREFS = "verbose_logs";
    private static final String ACTIVE_FILE = "active_session";
    private static java.lang.Process captureProcess;

    private VerboseLogManager() { }

    public static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply();
    }

    public static synchronized void start(Context context, String gamePackage) {
        if (!isEnabled(context)) return;
        File directory = getDirectory(context);
        if (!directory.exists() && !directory.mkdirs()) {
            Log.e(TAG, "Cannot create verbose log directory: " + directory);
            return;
        }
        recoverInterruptedSession(context);
        String stamp = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date());
        File logFile = new File(directory, stamp + "_" + safeName(gamePackage) + ".log");
        File statusFile = statusFile(logFile);
        try {
            writeText(statusFile, "running\n" + logFile.getName());
            writeText(logFile, "MangoCore verbose log\nGame: " + gamePackage + "\nStarted: " + new Date() + "\n\n");
            captureProcess = new ProcessBuilder("logcat", "-v", "threadtime", "--pid=" + android.os.Process.myPid(), "-f", logFile.getAbsolutePath())
                    .redirectErrorStream(true).start();
            java.lang.Process process = captureProcess;
            Thread drain = new Thread(() -> {
                try (java.io.InputStream errors = process.getInputStream()) {
                    byte[] buffer = new byte[1024];
                    while (errors.read(buffer) >= 0) { /* drain command diagnostics */ }
                } catch (IOException ignored) { }
            }, "verbose-logcat-diagnostics");
            drain.setDaemon(true);
            drain.start();
            writeText(new File(directory, ACTIVE_FILE), logFile.getName() + "\n" + gamePackage);
            Log.i(TAG, "Verbose capture started: " + logFile.getName());
        } catch (IOException e) {
            writeText(statusFile, "capture_failed\n" + e);
            Log.e(TAG, "Could not start logcat capture", e);
        }
    }

    /** Called when the user returns to MangoCore after closing the game. */
    public static synchronized void finish(Context context) {
        if (captureProcess == null) {
            recoverInterruptedSession(context);
            return;
        }
        File active = activeLog(context);
        String gamePackage = activePackage(context);
        if (captureProcess != null) {
            stopCaptureProcess(captureProcess);
            captureProcess = null;
        }
        if (active != null) {
            appendBepInExLog(context, active, gamePackage);
            writeText(statusFile(active), "completed\n" + active.getName());
        }
        new File(getDirectory(context), ACTIVE_FILE).delete();
    }

    public static synchronized List<LogEntry> list(Context context) {
        recoverInterruptedSession(context);
        File[] files = getDirectory(context).listFiles((dir, name) -> name.endsWith(".log"));
        List<LogEntry> entries = new ArrayList<>();
        if (files != null) {
            Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (File file : files) {
                String status = readFirstLine(statusFile(file));
                boolean crashed = "crash".equals(status);
                entries.add(new LogEntry(file, crashed));
            }
        }
        return entries;
    }

    public static File getDirectory(Context context) {
        return new File(context.getFilesDir(), "verbose-logs");
    }

    public static void delete(Context context, File logFile) {
        if (logFile != null && logFile.getParentFile().equals(getDirectory(context))) {
            logFile.delete();
            statusFile(logFile).delete();
        }
    }

    public static String getStatus(LogEntry entry) {
        return readFirstLine(statusFile(entry.file));
    }

    private static void recoverInterruptedSession(Context context) {
        File active = activeLog(context);
        if (active == null) return;
        String state = readFirstLine(statusFile(active));
        if ("running".equals(state)) {
            String contents = readTail(active, 512 * 1024);
            boolean crashed = contents.contains("FATAL EXCEPTION") || contents.contains("Fatal signal")
                    || contents.contains("nativeHidePreservedContent") || contents.contains("ANR in ");
            appendBepInExLog(context, active, activePackage(context));
            writeText(statusFile(active), (crashed ? "crash" : "interrupted") + "\n" + active.getName());
        } else if (captureProcess != null) {
            writeText(statusFile(active), "completed\n" + active.getName());
        }
        new File(getDirectory(context), ACTIVE_FILE).delete();
    }

    private static File activeLog(Context context) {
        File pointer = new File(getDirectory(context), ACTIVE_FILE);
        String name = readFirstLine(pointer);
        if (name == null || name.isEmpty()) return null;
        File candidate = new File(getDirectory(context), name);
        return candidate.getParentFile().equals(getDirectory(context)) && candidate.isFile() ? candidate : null;
    }

    private static String activePackage(Context context) {
        return readSecondLine(new File(getDirectory(context), ACTIVE_FILE));
    }

    private static String readSecondLine(File file) {
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(file))) {
            reader.readLine();
            return reader.readLine();
        } catch (Exception ignored) { return null; }
    }

    private static void appendBepInExLog(Context context, File outputLog, String gamePackage) {
        if (gamePackage == null || gamePackage.trim().isEmpty()) return;
        File externalFiles = context.getExternalFilesDir(null);
        if (externalFiles == null) return;
        File bepinexLog = new File(new File(new File(new File(externalFiles, "MangoData"), gamePackage), "BepInEx"), "LogOutput.log");
        if (!bepinexLog.isFile() || bepinexLog.length() == 0) return;
        byte[] buffer = new byte[8192];
        try (FileInputStream input = new FileInputStream(bepinexLog);
             OutputStream output = new FileOutputStream(outputLog, true)) {
            output.write("\n\n========== BepInEx LogOutput.log ==========\n".getBytes(StandardCharsets.UTF_8));
            output.write(("Source: " + bepinexLog.getAbsolutePath() + "\n\n").getBytes(StandardCharsets.UTF_8));
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            Log.i(TAG, "Added BepInEx log to verbose session: " + outputLog.getName());
        } catch (IOException e) {
            Log.e(TAG, "Could not append BepInEx log to verbose session", e);
        }
    }

    private static void stopCaptureProcess(java.lang.Process process) {
        process.destroy();
        for (int attempt = 0; attempt < 20; attempt++) {
            try {
                process.exitValue();
                return;
            } catch (IllegalThreadStateException stillRunning) {
                try { Thread.sleep(25L); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            process.destroyForcibly();
        } else {
            process.destroy();
        }
    }

    private static File statusFile(File log) { return new File(log.getParentFile(), log.getName() + ".status"); }
    private static String safeName(String name) { return name.replaceAll("[^A-Za-z0-9._-]", "_"); }

    private static String readFirstLine(File file) {
        try (java.io.FileInputStream input = new java.io.FileInputStream(file)) {
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            int count;
            while ((count = input.read(buffer)) >= 0) {
                int newline = -1;
                for (int i = 0; i < count; i++) if (buffer[i] == '\n') { newline = i; break; }
                output.write(buffer, 0, newline >= 0 ? newline : count);
                if (newline >= 0) break;
            }
            String text = new String(output.toByteArray(), StandardCharsets.UTF_8);
            int newline = text.indexOf('\n');
            return (newline >= 0 ? text.substring(0, newline) : text).trim();
        } catch (Exception ignored) { return null; }
    }

    private static String readTail(File file, int maxBytes) {
        try (java.io.RandomAccessFile input = new java.io.RandomAccessFile(file, "r")) {
            int length = (int) Math.min(input.length(), maxBytes);
            byte[] bytes = new byte[length];
            input.seek(input.length() - length);
            input.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Exception ignored) { return ""; }
    }

    private static void writeText(File file, String value) {
        try (FileOutputStream output = new FileOutputStream(file, false)) {
            output.write(value.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) { Log.e(TAG, "Could not write " + file, e); }
    }

    public static final class LogEntry {
        public final File file;
        public final boolean crashed;
        public LogEntry(File file, boolean crashed) { this.file = file; this.crashed = crashed; }
    }
}
