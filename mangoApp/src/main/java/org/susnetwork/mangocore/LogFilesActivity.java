package org.susnetwork.mangocore;

import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import org.susnetwork.mangocore.tools.ThemeUtils;
import org.susnetwork.mangocore.tools.Utilities;
import org.susnetwork.mangocore.tools.VerboseLogManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LogFilesActivity extends AppCompatActivity {
    private static final String TAG = "FusionCore";
    private static final int PREVIEW_MAX_BYTES = 128 * 1024;
    private File pendingLogExport;
    private ListView list;
    private TextView empty;
    private final ExecutorService previewExecutor = Executors.newSingleThreadExecutor();

    private final ActivityResultLauncher<String> exportLogLauncher = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("text/plain"), this::exportSelectedLog);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeUtils.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_log_files);
        Utilities.applyWindowInsets(findViewById(R.id.log_files_root), 0);

        ((MaterialToolbar) findViewById(R.id.log_files_toolbar))
                .setNavigationOnClickListener(v -> finish());
        list = findViewById(R.id.log_files_list);
        empty = findViewById(R.id.log_files_empty);

        MaterialSwitch verboseLogsSwitch = findViewById(R.id.verbose_logs_switch);
        verboseLogsSwitch.setChecked(VerboseLogManager.isEnabled(this));
        verboseLogsSwitch.setOnCheckedChangeListener((button, checked) -> VerboseLogManager.setEnabled(this, checked));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshLogFiles();
    }

    @Override
    protected void onDestroy() {
        previewExecutor.shutdownNow();
        super.onDestroy();
    }

    private void refreshLogFiles() {
        List<VerboseLogManager.LogEntry> entries = VerboseLogManager.list(this);
        list.setVisibility(entries.isEmpty() ? View.GONE : View.VISIBLE);
        empty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
        list.setAdapter(new ArrayAdapter<VerboseLogManager.LogEntry>(this, 0, entries) {
            @NonNull @Override public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                View row = convertView == null
                        ? LayoutInflater.from(LogFilesActivity.this).inflate(R.layout.item_log_file, parent, false)
                        : convertView;
                VerboseLogManager.LogEntry entry = getItem(position);
                if (entry == null) return row;
                ((TextView) row.findViewById(R.id.log_file_name)).setText(logDate(entry.file));
                row.setOnClickListener(v -> showLogPreview(entry.file));
                String state = VerboseLogManager.getStatus(entry);
                TextView status = row.findViewById(R.id.log_file_status);
                if (entry.crashed) status.setText(R.string.log_crash_detected);
                else if ("interrupted".equals(state)) status.setText(R.string.log_session_interrupted);
                else status.setText(R.string.log_session_completed);
                row.findViewById(R.id.log_file_export).setOnClickListener(v -> {
                    pendingLogExport = entry.file;
                    exportLogLauncher.launch(entry.file.getName());
                });
                row.findViewById(R.id.log_file_delete).setOnClickListener(v ->
                        new MaterialAlertDialogBuilder(LogFilesActivity.this)
                                .setTitle(R.string.log_delete_confirm_title)
                                .setMessage(R.string.log_delete_confirm_message)
                                .setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                                    VerboseLogManager.delete(LogFilesActivity.this, entry.file);
                                    refreshLogFiles();
                                }).show());
                return row;
            }
        });
    }

    private String logDate(File file) {
        String name = file.getName();
        SimpleDateFormat stampFormat = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
        SimpleDateFormat displayFormat = new SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault());
        Date date = null;
        if (name.length() >= 19) {
            try {
                date = stampFormat.parse(name.substring(0, 19));
            } catch (ParseException ignored) { }
        }
        if (date == null) date = new Date(file.lastModified());
        return displayFormat.format(date);
    }

    private void showLogPreview(File file) {
        previewExecutor.execute(() -> {
            String text;
            try {
                text = readPreview(file);
            } catch (IOException e) {
                Log.e(TAG, "Could not read verbose log", e);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, R.string.log_preview_failed, Toast.LENGTH_LONG).show();
                    }
                });
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                View content = LayoutInflater.from(this).inflate(R.layout.dialog_log_preview, null);
                ((TextView) content.findViewById(R.id.log_preview_text)).setText(text);
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.log_preview_title)
                        .setView(content)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            });
        });
    }

    private String readPreview(File file) throws IOException {
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            long length = input.length();
            int size = (int) Math.min(length, PREVIEW_MAX_BYTES);
            byte[] bytes = new byte[size];
            input.seek(length - size);
            input.readFully(bytes);
            String text = new String(bytes, StandardCharsets.UTF_8);
            return length > size ? "…\n" + text : text;
        }
    }

    private void exportSelectedLog(Uri destination) {
        File source = pendingLogExport;
        pendingLogExport = null;
        if (destination == null || source == null) return;
        try (InputStream input = new FileInputStream(source);
             OutputStream output = getContentResolver().openOutputStream(destination)) {
            if (output == null) throw new IOException("Could not open destination");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) >= 0) output.write(buffer, 0, count);
            Toast.makeText(this, R.string.log_exported, Toast.LENGTH_SHORT).show();
        } catch (IOException e) {
            Log.e(TAG, "Could not export verbose log", e);
            Toast.makeText(this, R.string.log_export_failed, Toast.LENGTH_LONG).show();
        }
    }
}
