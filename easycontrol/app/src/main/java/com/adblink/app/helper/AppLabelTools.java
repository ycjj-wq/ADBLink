package com.adblink.app.helper;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.util.Locale;
import java.util.HashMap;
import java.util.Map;

/**
 * 应用显示名：优先使用主控端同包名的 PackageManager 标签（零流量），否则用包名最后一段兜底。
 * 思路参考 skyadb 的 AppDisplayEnricher。
 */
public final class AppLabelTools {

  private static final Map<String, String> labelCache = new HashMap<>();

  private AppLabelTools() {
  }

  public static String getLabel(Context context, String packageName) {
    synchronized (labelCache) {
      String cached = labelCache.get(packageName);
      if (cached != null) return cached;
    }
    try {
      PackageManager packageManager = context.getPackageManager();
      ApplicationInfo applicationInfo = packageManager.getApplicationInfo(packageName, 0);
      String label = packageManager.getApplicationLabel(applicationInfo).toString().trim();
      if (!label.isEmpty() && !label.equals(applicationInfo.name) && !isWeakLabel(label, packageName)) {
        synchronized (labelCache) {
          labelCache.put(packageName, label);
        }
        return label;
      }
    } catch (Exception ignored) {
    }
    String fallback = fallbackLabel(packageName);
    synchronized (labelCache) {
      labelCache.put(packageName, fallback);
    }
    return fallback;
  }

  private static boolean isWeakLabel(String label, String packageName) {
    return label.equals(packageName) || label.equals(packageName.substring(packageName.lastIndexOf('.') + 1));
  }

  private static String fallbackLabel(String packageName) {
    String last = packageName.substring(packageName.lastIndexOf('.') + 1);
    if (last.isEmpty()) last = packageName;
    return last.substring(0, 1).toUpperCase(Locale.ROOT) + last.substring(1);
  }
}
