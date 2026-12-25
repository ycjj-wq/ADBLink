package com.adblink.app.helper;

import android.content.Context;
import android.content.SharedPreferences;

import com.adblink.app.entity.Device;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Group membership follows a saved profile, including when its verified wireless port changes. */
public final class DeviceGroups {
  private final SharedPreferences prefs;

  public DeviceGroups(Context context) {
    prefs = context.getSharedPreferences("device_groups", Context.MODE_PRIVATE);
  }

  public String group(String id) { return prefs.getString("group/" + id, ""); }
  public boolean pinned(String id) { return prefs.getBoolean("pin/" + id, false); }
  public int rules(String id) { return prefs.getInt("rules/" + id, 0); }

  public void move(List<Device> devices, String group) {
    SharedPreferences.Editor edit = prefs.edit();
    for (Device device : devices) edit.putString("group/" + device.uuid, group);
    edit.apply();
  }

  public void pin(List<Device> devices, boolean pin) {
    SharedPreferences.Editor edit = prefs.edit();
    for (Device device : devices) edit.putBoolean("pin/" + device.uuid, pin);
    edit.apply();
  }

  public void setRule(List<Device> devices, int rule, boolean on) {
    SharedPreferences.Editor edit = prefs.edit();
    for (Device device : devices) {
      int old = rules(device.uuid);
      int next = rule == 0 ? 0 : on ? old | rule : old & ~rule;
      edit.putInt("rules/" + device.uuid, next);
    }
    edit.apply();
  }

  public void forget(String id) {
    prefs.edit().remove("group/" + id).remove("pin/" + id).remove("rules/" + id).apply();
  }

  public List<String> names(List<Device> devices) {
    ArrayList<String> groups = new ArrayList<>();
    for (Device device : devices) {
      String name = group(device.uuid);
      if (!name.isEmpty() && !groups.contains(name)) groups.add(name);
    }
    Collections.sort(groups, String.CASE_INSENSITIVE_ORDER);
    return groups;
  }
}
