package com.adblink.app;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.util.Pair;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.databinding.ActivityScreenshotBinding;
import com.adblink.app.databinding.ItemLoadingBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.PublicTools;
import com.adblink.app.helper.ViewTools;

public class ScreenshotActivity extends DeviceManagerActivity {

  private static final int REQUEST_SAVE = 1;

  private ActivityScreenshotBinding activityScreenshotBinding;
  private final ExecutorService files = Executors.newSingleThreadExecutor();
  private File screenshotFile;
  private Thread captureJob;
  private Runnable timeout;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activityScreenshotBinding = ActivityScreenshotBinding.inflate(getLayoutInflater());
    setContentView(activityScreenshotBinding.getRoot());

    if (!bindDevice(savedInstanceState)) return;

    activityScreenshotBinding.screenshotStatus.setText(R.string.screenshot_status_ready);
    activityScreenshotBinding.backButton.setOnClickListener(v -> finish());
    activityScreenshotBinding.buttonSave.setEnabled(false);
    activityScreenshotBinding.buttonSave.setAlpha(0.45f);
    activityScreenshotBinding.buttonCapture.setOnClickListener(v -> capture());
    activityScreenshotBinding.buttonSave.setOnClickListener(v -> save());
  }

  private void capture() {
    if (captureJob != null || !active()) return;
    Pair<ItemLoadingBinding, Dialog> loading = operationDialog();
    loading.second.show();
    activityScreenshotBinding.screenshotStatus.setText(R.string.screenshot_capturing);
    timeout = () -> {
      if (captureJob == null) return;
      captureJob.interrupt();
      captureJob = null;
      loading.second.dismiss();
      if (active()) activityScreenshotBinding.screenshotStatus.setText(R.string.toast_timeout);
    };
    captureJob = new Thread(() -> {
      Thread owner = Thread.currentThread();
      File target = null;
      try {
        if (AdbTools.current(device) != session) throw new java.io.IOException("Connection changed");
        target = File.createTempFile("adblink_shot_", ".png", getCacheDir());
        AdbTools.captureScreenshot(session, target);
        // Keep the full PNG for export, but bound the memory used by its preview.
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(target.getPath(), options);
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 2048) options.inSampleSize *= 2;
        Bitmap bitmap = BitmapFactory.decodeFile(target.getPath(), options);
        if (bitmap == null) throw new java.io.IOException("Invalid screenshot");
        File completed = target;
        AppData.uiHandler.post(() -> {
          if (owner != captureJob || !active()) {
            completed.delete();
            return;
          }
          AppData.uiHandler.removeCallbacks(timeout);
          captureJob = null;
          loading.second.dismiss();
          if (screenshotFile != null) files.execute(screenshotFile::delete);
          screenshotFile = completed;
          activityScreenshotBinding.screenshotImage.setImageTintList(null);
          activityScreenshotBinding.screenshotImage.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
          activityScreenshotBinding.screenshotImage.setImageBitmap(bitmap);
          activityScreenshotBinding.buttonSave.setEnabled(true);
          activityScreenshotBinding.buttonSave.setAlpha(1f);
          activityScreenshotBinding.screenshotStatus.setText(R.string.screenshot_captured);
        });
      } catch (Exception e) {
        if (target != null) target.delete();
        PublicTools.logToast("Screenshot", e.toString(), false);
        postResult(() -> {
          if (owner != captureJob) return;
          AppData.uiHandler.removeCallbacks(timeout);
          captureJob = null;
          loading.second.dismiss();
          activityScreenshotBinding.screenshotStatus.setText(R.string.toast_screenshot_fail);
          Toast.makeText(this, R.string.toast_screenshot_fail, Toast.LENGTH_LONG).show();
        });
      }
    }, "adb-screenshot");
    captureJob.start();
    AppData.uiHandler.postDelayed(timeout, 30000);
  }

  @Override protected void onDestroy() {
    if (timeout != null) AppData.uiHandler.removeCallbacks(timeout);
    if (captureJob != null) captureJob.interrupt();
    captureJob = null;
    if (screenshotFile != null) files.execute(screenshotFile::delete);
    files.shutdown();
    super.onDestroy();
  }

  private void save() {
    if (screenshotFile == null || !screenshotFile.isFile()) {
      Toast.makeText(this, R.string.toast_screenshot_fail, Toast.LENGTH_SHORT).show();
      return;
    }
    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
    intent.setType("image/png");
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.putExtra(Intent.EXTRA_TITLE, "adblink_screenshot.png");
    try {
      startActivityForResult(intent, REQUEST_SAVE);
    } catch (android.content.ActivityNotFoundException unavailable) {
      Toast.makeText(this, R.string.toast_screenshot_save_fail, Toast.LENGTH_LONG).show();
    }
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode != REQUEST_SAVE || resultCode != RESULT_OK || data == null || data.getData() == null) return;
    Uri uri = data.getData();
    File source = screenshotFile;
    files.execute(() -> {
      try {
        try (InputStream inputStream = new FileInputStream(source);
             OutputStream outputStream = getContentResolver().openOutputStream(uri)) {
          if (outputStream == null) throw new java.io.IOException("无法创建输出文件");
          byte[] buffer = new byte[8192];
          int len;
          while ((len = inputStream.read(buffer)) > 0) outputStream.write(buffer, 0, len);
        }
        postResult(() -> Toast.makeText(this, R.string.toast_success, Toast.LENGTH_SHORT).show());
      } catch (Exception e) {
        PublicTools.logToast("Screenshot", e.toString(), false);
        postResult(() -> Toast.makeText(this, R.string.toast_screenshot_save_fail, Toast.LENGTH_LONG).show());
      }
    });
  }
}
