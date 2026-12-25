package com.adblink.app.helper;

import android.content.Context;
import android.widget.Toast;

import com.adblink.app.R;
import com.adblink.app.adb.Adb;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/** Opt-in triggers on saved profiles only. Discovery probes and temporary displays never run rules. */
public final class DeviceRules {
  public static final int START = 1, USB = 2, WAKE = 4, HOME = 8;
  private static final Set<Adb> handled = Collections.newSetFromMap(new WeakHashMap<>());
  private DeviceRules() {}

  public static int title(int rule) {
    switch (rule) {
      case START: return R.string.multi_rule_boot;
      case USB: return R.string.multi_rule_usb;
      case WAKE: return R.string.multi_rule_wake;
      case HOME: return R.string.multi_rule_home;
      default: return R.string.multi_rule_clear;
    }
  }

  public static String summary(Context context, int flags) {
    List<String> rules = new ArrayList<>();
    for (int rule : new int[]{START, USB, WAKE, HOME})
      if ((flags & rule) != 0) rules.add(context.getString(title(rule)));
    return android.text.TextUtils.join(" · ", rules);
  }

  static boolean enabled(Device device, int rule) {
    return device != null && !device.isTempDevice() && AppData.applicationContext != null
      && (new DeviceGroups(AppData.applicationContext).rules(device.uuid) & rule) != 0;
  }

  public static void trigger(Device device, int event) {
    if (!enabled(device, event) || (event == USB && !device.isLinkDevice()) ||
        AdbTools.connected(device) || AdbTools.connecting(device)) return;
    DeviceBatch.Target target = new DeviceBatch.Target(device);
    new DeviceBatch().submit(DeviceBatch.Action.CONNECT, target, event, (t, status) -> {
      if (status == R.string.multi_failed) report(device);
    });
  }

  public static void connected(Device device, Adb session) {
    if (!enabled(device, WAKE | HOME) || session == null || AdbTools.current(device) != session) return;
    DeviceBatch.Target target = new DeviceBatch.Target(device);
    if (target.session != session || !target.unchanged()) return;
    synchronized (handled) { if (!handled.add(session)) return; }
    new Thread(() -> {
      try {
        if (enabled(device, WAKE) && !DeviceBatch.key(target, DeviceBatch.Action.WAKE)) report(device);
        if (enabled(device, HOME) && !DeviceBatch.key(target, DeviceBatch.Action.HOME)) report(device);
      } catch (Exception failed) { report(device); }
    }, "adb-rules").start();
  }

  private static void report(Device device) {
    AppData.uiHandler.post(() -> {
      Context context = AppData.applicationContext;
      Toast.makeText(context, context.getString(R.string.multi_rule_fail, DeviceHistory.displayName(device)), Toast.LENGTH_LONG).show();
    });
  }
}
