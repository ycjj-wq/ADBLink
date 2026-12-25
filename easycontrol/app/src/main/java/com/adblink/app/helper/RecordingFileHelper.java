package com.adblink.app.helper;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 录像/录音文件的命名与保存位置工具：统一发布到公共下载目录 Download/ADBLink/{Camera,Mic}。 */
public final class RecordingFileHelper {

  private RecordingFileHelper() {
  }

  /** 生成文件名：前缀_设备名_朝向_时间.扩展名，非法字符替换为下划线。 */
  public static String buildFileName(String kind, String deviceName, String facing, String ext) {
    String time = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(new Date());
    StringBuilder sb = new StringBuilder();
    sb.append(kind).append('_').append(sanitize(deviceName));
    if (facing != null && !facing.isEmpty()) {
      sb.append('_').append(facing);
    }
    sb.append('_').append(time).append('.').append(ext);
    return sb.toString();
  }

  private static String sanitize(String name) {
    if (name == null || name.trim().isEmpty()) return "device";
    String s = name.replaceAll("[\\\\/:*?\"<>|\\s]+", "_").trim();
    if (s.isEmpty()) s = "device";
    if (s.length() > 30) s = s.substring(0, 30);
    return s;
  }

  /** 把录制完成的临时文件发布到公共下载目录，返回展示路径；失败返回 null（原文件保留在应用目录）。 */
  public static String publishToDownloads(Context context, File source, String fileName, String mime, String subDir) {
    try {
      String relativePath = Environment.DIRECTORY_DOWNLOADS + "/ADBLink/" + subDir + "/";
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) return null;
        boolean published = false;
        try {
          try (OutputStream outputStream = context.getContentResolver().openOutputStream(uri)) {
            if (outputStream == null) return null;
            copy(source, outputStream);
          }
          values.clear();
          values.put(MediaStore.MediaColumns.IS_PENDING, 0);
          published = context.getContentResolver().update(uri, values, null, null) > 0;
          if (!published) return null;
        } finally {
          if (!published) context.getContentResolver().delete(uri, null, null);
        }
        source.delete();
        return relativePath + fileName;
      }

      File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ADBLink/" + subDir);
      if (!dir.exists() && !dir.mkdirs()) return null;
      File dest = new File(dir, fileName);
      try (FileOutputStream outputStream = new FileOutputStream(dest)) {
        copy(source, outputStream);
      }
      source.delete();
      return dest.getAbsolutePath();
    } catch (Exception ignored) {
      return null;
    }
  }

  private static void copy(File source, OutputStream outputStream) throws Exception {
    try (FileInputStream inputStream = new FileInputStream(source)) {
      byte[] buffer = new byte[64 * 1024];
      int len;
      while ((len = inputStream.read(buffer)) > 0) {
        outputStream.write(buffer, 0, len);
      }
    }
  }

  /** 录制计时显示：00:12 或 01:02:03。 */
  public static String formatElapsed(long seconds) {
    long h = seconds / 3600;
    long m = (seconds % 3600) / 60;
    long s = seconds % 60;
    if (h > 0) return String.format(Locale.ROOT, "%02d:%02d:%02d", h, m, s);
    return String.format(Locale.ROOT, "%02d:%02d", m, s);
  }
}
