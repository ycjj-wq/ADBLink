package com.adblink.app.qr;

import android.graphics.Bitmap;

import com.adblink.app.adb.Adb;
import com.adblink.app.adb.pairing.QrCodeGenerator;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Keep only generated file names, never the source image or contents. Timers outlive the page. */
public final class QrAlbum {
  @android.annotation.SuppressLint("SdCardPath")
  private static final String DIRECTORY = "/sdcard/Pictures/ADBLink/";
  private static final ConcurrentHashMap<String, QrAlbum> pending = new ConcurrentHashMap<>();
  private final String name = "QR-" + UUID.randomUUID() + ".png";
  private final Device device;
  private final Adb session;

  private QrAlbum(Device device, Adb session) {
    this.device = device;
    this.session = session;
  }

  public static boolean hasFiles(Adb session) {
    for (QrAlbum item : pending.values()) if (item.session == session) return true;
    return false;
  }

  public static boolean clear(Adb session) {
    boolean ok = true;
    for (QrAlbum item : pending.values()) {
      if (item.session == session && !item.remove()) ok = false;
    }
    return ok;
  }

  public static boolean push(Device device, Adb session, String text) throws Exception {
    QrAlbum item = new QrAlbum(device, session);
    Bitmap code = QrCodeGenerator.encodeToBitmap(text, 896, 4);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      if (!code.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException();
    } finally {
      code.recycle();
    }
    if (!AdbTools.sendFile(session, new ByteArrayInputStream(out.toByteArray()), DIRECTORY, item.name,
        progress -> {}, () -> item.current() && !Thread.currentThread().isInterrupted())) throw new IOException();
    pending.put(item.name, item);
    AppData.uiHandler.postDelayed(() -> new Thread(() -> {
      try {
        if (!item.remove()) {
          AppData.uiHandler.post(() -> android.widget.Toast.makeText(AppData.applicationContext,
              com.adblink.app.R.string.qr_cleanup_error, android.widget.Toast.LENGTH_LONG).show());
        }
      } finally {
        pending.remove(item.name);
      }
    }, "qr-expire").start(), 180000);
    return item.index();
  }

  private boolean current() {
    return session != null && AdbTools.current(device) == session;
  }

  private boolean index() {
    try {
      return current() && AdbTools.runShellChecked(session,
          "am broadcast --user current -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://$(readlink -f /sdcard)/Pictures/ADBLink/" + name);
    } catch (Exception failed) {
      return false;
    }
  }

  private synchronized boolean remove() {
    if (!pending.containsKey(name)) return true;
    try {
      if (!current() || !AdbTools.runShellChecked(session, "rm -f " + DIRECTORY + name)) return false;
      pending.remove(name);
      index();
      return true;
    } catch (Exception failed) {
      return false;
    }
  }
}
