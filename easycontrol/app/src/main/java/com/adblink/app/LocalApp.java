package com.adblink.app;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import com.adblink.app.client.tools.PackageOps;
import com.adblink.app.entity.AppInfo;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Only the local package manager supplies paths. Never accept APK paths from an intent. */
final class LocalApp extends AppInfo {
  final long updated, code;
  final String version;
  private final List<String> paths = new ArrayList<>();

  LocalApp(PackageManager manager, PackageInfo info) {
    super(info.packageName, label(manager, info.applicationInfo),
      (info.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0, info.applicationInfo.enabled);
    updated = info.lastUpdateTime;
    code = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    version = info.versionName == null ? Long.toString(code) : info.versionName;
    paths.add(info.applicationInfo.sourceDir);
    String[] splits = info.applicationInfo.splitSourceDirs;
    if (splits != null) Collections.addAll(paths, splits);
  }

  private static String label(PackageManager manager, ApplicationInfo app) {
    try {
      CharSequence text = app.loadLabel(manager);
      if (text != null) return text.toString().replace('\n', ' ').replace('\r', ' ').trim();
    } catch (RuntimeException unavailable) {
      // A package can disappear while the list loads.
    }
    return app.packageName;
  }

  static LocalApp resolve(PackageManager manager, String pkg, long code, long updated) throws IOException {
    try {
      PackageInfo info = manager.getPackageInfo(pkg, 0);
      if (info.applicationInfo == null) throw new IOException("Local app changed");
      LocalApp app = new LocalApp(manager, info);
      if (code != app.code || updated != app.updated || !pkg.equals(app.packageName)) throw new IOException("Local app changed");
      return app;
    } catch (PackageManager.NameNotFoundException | SecurityException unavailable) {
      throw new IOException("Local app changed", unavailable);
    }
  }

  int count() { return paths.size(); }

  long size() throws IOException {
    long total = 0;
    for (String path : paths) {
      if (path == null) throw new IOException("Unreadable file");
      File file = new File(path);
      if (!file.isFile() || !file.canRead() || file.length() == 0) throw new IOException("Unreadable file");
      total += file.length();
    }
    return total;
  }

  List<PackageOps.Source> sources(PackageManager manager) throws IOException {
    LocalApp current = resolve(manager, packageName, code, updated);
    if (!paths.equals(current.paths)) throw new IOException("Local app changed");
    size();
    List<PackageOps.Source> parts = new ArrayList<>();
    for (String path : paths) parts.add(() -> {
      try { return new FileInputStream(path); }
      catch (IOException | SecurityException failed) { throw new IOException("Unreadable file", failed); }
    });
    return parts;
  }
}
