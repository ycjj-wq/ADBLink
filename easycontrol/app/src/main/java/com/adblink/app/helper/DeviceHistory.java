package com.adblink.app.helper;

import com.adblink.app.entity.Device;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One refresh, two views: saved profiles on the home page and usable targets for actions. */
public final class DeviceHistory {
  static final class Entry {
    final Device device;
    final long lastUsed;
    final boolean available;

    Entry(Device device, long lastUsed, boolean available) {
      this.device = device;
      this.lastUsed = lastUsed;
      this.available = available;
    }
  }

  private final Set<String> repeatedNames = new HashSet<>();
  final List<Entry> saved;
  public final List<Device> targets;

  DeviceHistory(List<Device> profiles, Map<String, ?> timestamps, Set<String> attachedUsb, boolean recentFirst) {
    List<Entry> rows = new ArrayList<>();
    for (Device device : profiles) {
      if (device.isTempDevice() || (!device.isNetworkDevice() && !device.isLinkDevice())) continue;
      Object value = timestamps.get(device.uuid);
      long time = value instanceof Long ? Math.max(0L, (Long) value) : 0L;
      rows.add(new Entry(device, time, device.isNetworkDevice() || attachedUsb.contains(device.address)));
    }
    // Stable sort preserves database order for ties and profiles without history.
    if (recentFirst) Collections.sort(rows, (a, b) -> Long.compare(b.lastUsed, a.lastUsed));
    saved = Collections.unmodifiableList(rows);

    List<Device> available = new ArrayList<>();
    Set<String> names = new HashSet<>();
    for (Entry entry : rows) {
      if (!names.add(displayName(entry.device))) repeatedNames.add(displayName(entry.device));
      if (entry.available) available.add(entry.device);
    }
    targets = Collections.unmodifiableList(available);
  }

  public static String displayName(Device device) {
    // Older network profiles used their generated UUID as the default name.
    if (device.name == null || device.name.trim().isEmpty()
      || (device.isNetworkDevice() && device.uuid.equals(device.name))) return device.address;
    return device.name;
  }

  public String label(Device device) {
    String name = displayName(device);
    if (!repeatedNames.contains(name)) return name;
    String endpoint = device.isNetworkDevice() ? device.address + " · " + device.adbPort : "USB · " + device.address;
    return java.util.Objects.equals(device.address, name) ? endpoint : name + " · " + endpoint;
  }

  public Device target(String uuid) {
    for (Device device : targets) if (device.uuid.equals(uuid)) return device;
    return null;
  }
}
