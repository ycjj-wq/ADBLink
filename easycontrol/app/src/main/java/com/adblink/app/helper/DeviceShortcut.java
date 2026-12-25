package com.adblink.app.helper;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.widget.Toast;

import com.adblink.app.BuildConfig;
import com.adblink.app.MainActivity;
import com.adblink.app.R;
import com.adblink.app.entity.Device;

import java.util.UUID;

public final class DeviceShortcut {
  private static final String ACTION = BuildConfig.APPLICATION_ID + ".MIRROR_SHORTCUT";
  private DeviceShortcut() {}

  private static SharedPreferences prefs(Context context) {
    return context.getSharedPreferences("device_shortcuts", Context.MODE_PRIVATE);
  }

  static void pin(Context context, Device device, String name) {
    try {
      if (Build.VERSION.SDK_INT >= 26 && requestPin(context, device, name)) return;
    } catch (IllegalStateException | IllegalArgumentException | SecurityException ignored) {}
    Toast.makeText(context, R.string.shortcut_fail, Toast.LENGTH_LONG).show();
  }

  @android.annotation.TargetApi(26)
  private static boolean requestPin(Context context, Device device, String name) {
    ShortcutManager manager = context.getSystemService(ShortcutManager.class);
    if (manager == null || !manager.isRequestPinShortcutSupported()) return false;
    String token = prefs(context).getString(device.uuid, null);
    if (token == null) token = UUID.randomUUID().toString();
    prefs(context).edit().putString(device.uuid, token).apply();
    Intent launch = new Intent(context, MainActivity.class).setAction(ACTION)
      .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
      .putExtra("profile", device.uuid).putExtra("shortcutKey", token);
    ShortcutInfo info = new ShortcutInfo.Builder(context, "mirror-" + device.uuid)
      .setShortLabel(name).setIcon(Icon.createWithResource(context, context.getApplicationInfo().icon))
      .setIntent(launch).build();
    return manager.requestPinShortcut(info, null);
  }

  public static boolean matches(Intent intent) {
    return intent != null && ACTION.equals(intent.getAction());
  }

  public static String resolve(Context context, Intent intent) {
    if (!matches(intent)) return null;
    String uuid = intent.getStringExtra("profile");
    String token = intent.getStringExtra("shortcutKey");
    return uuid != null && token != null && token.equals(prefs(context).getString(uuid, null)) ? uuid : null;
  }

  public static void forget(Context context, String uuid) {
    prefs(context).edit().remove(uuid).apply();
  }
}
