package com.adblink.app.helper;

import android.content.Context;
import android.content.SharedPreferences;

import com.adblink.app.entity.Device;

import java.util.Map;

/** Keep the original UUID keys so existing installs retain their history. */
public final class RecentDevices {
  private static final String PREF_NAME = "recent_devices";

  private RecentDevices() {}

  public static SharedPreferences preferences(Context context) {
    return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
  }

  public static void record(Context context, Device device) {
    if (device.isTempDevice()) return;
    preferences(context).edit().putLong(device.uuid, System.currentTimeMillis()).apply();
  }

  static void forget(Context context, String uuid) {
    preferences(context).edit().remove(uuid).apply();
  }

  static Map<String, ?> snapshot(Context context) {
    return preferences(context).getAll();
  }
}
