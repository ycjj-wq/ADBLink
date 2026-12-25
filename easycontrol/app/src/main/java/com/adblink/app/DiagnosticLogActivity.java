package com.adblink.app;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

import com.adblink.app.databinding.ActivityDiagnosticsBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.DiagnosticLogger;
import com.adblink.app.helper.ViewTools;

public class DiagnosticLogActivity extends Activity {

  private static final int REQUEST_EXPORT_PERMISSION = 100;

  private ActivityDiagnosticsBinding activityDiagnosticsBinding;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activityDiagnosticsBinding = ActivityDiagnosticsBinding.inflate(getLayoutInflater());
    setContentView(activityDiagnosticsBinding.getRoot());

    activityDiagnosticsBinding.backButton.setOnClickListener(v -> finish());
    activityDiagnosticsBinding.buttonRefresh.setOnClickListener(v -> refresh());
    activityDiagnosticsBinding.buttonCopy.setOnClickListener(v -> copy());
    activityDiagnosticsBinding.buttonExport.setOnClickListener(v -> exportLogs());
    activityDiagnosticsBinding.buttonClear.setOnClickListener(v ->
      new android.app.AlertDialog.Builder(this).setMessage(R.string.diagnostics_confirm_clear)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.log_clear, (dialog, which) -> {
          DiagnosticLogger.clear();
          refresh();
        }).show());
    refresh();
  }

  private void refresh() {
    ArrayList<String> logs = DiagnosticLogger.getLogs();
    for (android.view.View action : new android.view.View[]{
        activityDiagnosticsBinding.buttonCopy, activityDiagnosticsBinding.buttonExport}) {
      action.setEnabled(!logs.isEmpty());
      action.setAlpha(logs.isEmpty() ? .45f : 1f);
    }
    if (logs.isEmpty()) {
      activityDiagnosticsBinding.diagnosticsView.setText(R.string.diagnostics_empty);
    } else {
      StringBuilder builder = new StringBuilder();
      for (String log : logs) builder.append(log).append('\n');
      activityDiagnosticsBinding.diagnosticsView.setText(builder.toString());
    }
  }

  private void copy() {
    CharSequence text = activityDiagnosticsBinding.diagnosticsView.getText();
    if (text == null || text.length() == 0) return;
    AppData.clipBoard.setPrimaryClip(ClipData.newPlainText(ClipDescription.MIMETYPE_TEXT_PLAIN, text));
    Toast.makeText(this, R.string.toast_copy, Toast.LENGTH_SHORT).show();
  }

  private void exportLogs() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      writeExportLog();
      return;
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
      checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_EXPORT_PERMISSION);
      return;
    }
    writeExportLog();
  }

  @Override
  public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    if (requestCode == REQUEST_EXPORT_PERMISSION) {
      if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) writeExportLog();
      else Toast.makeText(this, R.string.toast_log_export_fail, Toast.LENGTH_SHORT).show();
    }
  }

  private void writeExportLog() {
    String text = activityDiagnosticsBinding.diagnosticsView.getText().toString();
    activityDiagnosticsBinding.buttonExport.setEnabled(false);
    new Thread(() -> {
      String result;
      try {
        String fileName = "adblink_log_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(new Date()) + ".txt";
        result = getString(R.string.log_exported) + saveToDownloads(fileName, text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      } catch (Exception e) {
        result = getString(R.string.toast_log_export_fail);
      }
      String message = result;
      runOnUiThread(() -> {
        if (isFinishing() || isDestroyed()) return;
        activityDiagnosticsBinding.buttonExport.setEnabled(activityDiagnosticsBinding.buttonCopy.isEnabled());
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
      });
    }, "export-diagnostics").start();
  }

  private String saveToDownloads(String fileName, byte[] content) throws Exception {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ContentValues values = new ContentValues();
      values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
      values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
      values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ADBLink");
      values.put(MediaStore.MediaColumns.IS_PENDING, 1);
      Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
      if (uri == null) throw new Exception("create file failed");
      try {
        try (OutputStream outputStream = getContentResolver().openOutputStream(uri)) {
          if (outputStream == null) throw new Exception("open file failed");
          outputStream.write(content);
        }
        values.clear();
        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
        if (getContentResolver().update(uri, values, null, null) <= 0) throw new Exception("publish failed");
      } catch (Exception failure) {
        getContentResolver().delete(uri, null, null);
        throw failure;
      }
      return Environment.DIRECTORY_DOWNLOADS + "/ADBLink/" + fileName;
    } else {
      File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ADBLink");
      if (!dir.exists()) dir.mkdirs();
      File file = new File(dir, fileName);
      try (FileOutputStream outputStream = new FileOutputStream(file)) {
        outputStream.write(content);
      }
      return file.getAbsolutePath();
    }
  }
}
