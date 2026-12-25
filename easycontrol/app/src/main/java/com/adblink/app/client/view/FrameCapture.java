package com.adblink.app.client.view;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.TextureView;
import android.widget.Toast;

import com.adblink.app.R;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.RecordingFileHelper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

final class FrameCapture {
  private boolean saving;

  void save(TextureView texture, String name) {
    if (saving) return;
    Context context = texture.getContext().getApplicationContext();
    Bitmap image;
    try {
      image = texture.isAvailable() ? texture.getBitmap() : null;
    } catch (RuntimeException | OutOfMemoryError unavailable) {
      image = null;
    }
    if (image == null) {
      Toast.makeText(context, R.string.toast_screenshot_fail, Toast.LENGTH_SHORT).show();
      return;
    }
    saving = true;
    Bitmap frame = image;
    new Thread(() -> {
      String message;
      File output = null;
      try {
        String filename = RecordingFileHelper.buildFileName("Frame", name, null, "png");
        File dir = context.getExternalFilesDir("Screen");
        output = new File(dir == null ? context.getFilesDir() : dir, filename);
        try (FileOutputStream stream = new FileOutputStream(output)) {
          if (!frame.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw new IOException("PNG");
        }
        String path = RecordingFileHelper.publishToDownloads(context, output, filename, "image/png", "Screen");
        message = context.getString(R.string.mirror_snapshot_done, path == null ? output.getAbsolutePath() : path);
      } catch (Exception failure) {
        if (output != null) output.delete();
        message = context.getString(R.string.toast_screenshot_save_fail);
      } finally {
        frame.recycle();
      }
      String result = message;
      AppData.uiHandler.post(() -> {
        saving = false;
        Toast.makeText(context, result, Toast.LENGTH_LONG).show();
      });
    }, "mirror-snapshot").start();
  }
}
