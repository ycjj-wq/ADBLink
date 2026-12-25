package com.adblink.app.client.tools;

import com.adblink.app.R;
import com.adblink.app.adb.Adb;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.RecentDevices;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Changes transport only on the explicitly selected, authenticated session. */
public final class AdbTcp {
  public static final int PORT = 5555;
  private static final Set<String> pending = new HashSet<>(); // main thread
  private static final Pattern INTERFACE = Pattern.compile(
    "(?m)^\\s*\\d+:\\s+(wlan\\d+|eth\\d+|wifi\\d+)(?:@\\S+)?\\s+inet\\s+([0-9.]+)/");
  private static final Pattern WIFI_ROUTE = Pattern.compile("(?m)^.*\\bdev wlan0\\s+.*\\bsrc ([0-9.]+)\\b");
  // Only compare within the operation. Neither the boot ID nor the fallback ID is stored or logged.
  private static final String IDENTITY = "id=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null); "
    + "if [ -z \"$id\" ]; then id=$(getprop ro.serialno); fi; "
    + "if [ -z \"$id\" ] || [ \"$id\" = unknown ]; then id=$(settings get secure android_id 2>/dev/null); fi; "
    + "echo identity=$id";
  private static final String INFO = IDENTITY + "; echo port=$(getprop service.adb.tcp.port); "
    + "ip -o -4 addr show scope global 2>/dev/null; ip -4 route show dev wlan0 2>/dev/null; "
    + "echo wifi=$(getprop dhcp.wlan0.ipaddress)";

  private AdbTcp() {}

  public interface Callback {
    void finished(int message, String endpoint, Device connected);
  }

  public static String endpoint(String host) {
    return endpoint(host, PORT);
  }

  public static String endpoint(String host, int port) {
    return (host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host) + ":" + port;
  }

  static String field(String data, String key) {
    for (String line : data.split("\\r?\\n")) {
      if (line.startsWith(key + "=")) return line.substring(key.length() + 1).trim();
    }
    return "";
  }

  private static boolean missingIdentity(String value) {
    return value.isEmpty() || value.equals("null") || value.equals("unknown");
  }

  static String lanAddress(String info) {
    Matcher matcher = INTERFACE.matcher(info);
    String fallback = field(info, "wifi");
    while (matcher.find()) {
      if (!validIp(matcher.group(2))) continue;
      if (matcher.group(1).equals("wlan0")) return matcher.group(2);
      fallback = matcher.group(2);
    }
    // Some vendor versions of ip do not support the one-line address format.
    Matcher route = WIFI_ROUTE.matcher(info);
    while (route.find()) if (validIp(route.group(1))) return route.group(1);
    return validIp(fallback) ? fallback : null;
  }

  private static boolean validIp(String host) {
    if (!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return false;
    String[] parts = host.split("\\.");
    for (String part : parts) if (Integer.parseInt(part) > 255) return false;
    int first = Integer.parseInt(parts[0]);
    return first > 0 && first != 127 && first < 224;
  }

  static Device profile(Device source, String host) {
    Device copy = source.copyAs(UUID.randomUUID().toString(), Device.TYPE_NETWORK);
    copy.address = host;
    copy.adbPort = PORT;
    copy.connectOnStart = false;
    if (copy.name == null || copy.name.equals(source.uuid) || copy.name.equals(source.address) || copy.name.trim().isEmpty()) {
      copy.name = host;
    }
    return copy;
  }

  static Device existing(List<Device> devices, String host) {
    for (Device device : devices) {
      if (device.isNetworkDevice() && device.adbPort == PORT && host.equals(device.address) && !device.isTempDevice()) return device;
    }
    return null;
  }

  public static void start(Device source, Adb selected, boolean enable, Callback callback) {
    String key = AdbSessions.endpoint(source);
    if (selected == null || selected != AdbTools.current(source)) {
      callback.finished(R.string.adb_lost, "", null);
      return;
    }
    if (!pending.add(key)) {
      callback.finished(R.string.tcp_busy, "", null);
      return;
    }
    new Operation(source, selected, enable, callback).start();
  }

  // Some devices close the transport before replying. An authenticated reconnect is authoritative.
  static String restart(Adb selected, boolean enable) throws InterruptedException {
    FutureTask<String> command = new FutureTask<>(() -> selected.restartTransport(enable));
    new Thread(command, "adb-change-transport").start();
    try {
      return command.get(4, TimeUnit.SECONDS);
    } catch (TimeoutException | ExecutionException ignored) {
      return "";
    } finally {
      command.cancel(true);
    }
  }

  private static final class Operation {
    final Device source;
    final Adb selected;
    final boolean enable;
    final Callback callback;
    final Thread worker = new Thread(this::run, "adb-5555");
    final Runnable timeout = this::expire;
    volatile Device probe;
    volatile boolean expired;
    Adb verified;
    int message = R.string.tcp_unavailable;

    Operation(Device source, Adb selected, boolean enable, Callback callback) {
      this.source = source;
      this.selected = selected;
      this.enable = enable;
      this.callback = callback;
    }

    void start() {
      AppData.uiHandler.postDelayed(timeout, 35000);
      worker.start();
    }

    void expire() {
      expired = true;
      worker.interrupt();
      pending.remove(AdbSessions.endpoint(source));
      Device target = probe;
      if (target != null) AdbTools.disconnect(target);
      int failure = !enable ? R.string.tcp_stop_unconfirmed
        : target == null ? R.string.tcp_unavailable : R.string.tcp_unverified;
      callback.finished(failure, target == null ? "" : endpoint(target.address), null);
    }

    void run() {
      try {
        if (expired || AdbTools.current(source) != selected) {
          message = R.string.adb_lost;
          return;
        }
        if (!enable) {
          String reply = restart(selected, false).toLowerCase(Locale.ROOT);
          message = reply.contains("restarting in usb mode") ? R.string.tcp_stopping : R.string.tcp_stop_unconfirmed;
          return;
        }
        String info = selected.runAdbCmd(INFO);
        String identity = field(info, "identity");
        if (missingIdentity(identity)) return;
        String host = selected.peerAddress();
        if (host == null || host.equals("127.0.0.1") || host.equals("::1") || host.equals("0:0:0:0:0:0:0:1")) {
          String lan = lanAddress(info);
          if (lan != null) host = lan;
        }
        if (host == null) {
          message = R.string.tcp_no_address;
          return;
        }
        if (expired || AdbTools.current(source) != selected) {
          message = R.string.adb_lost;
          return;
        }
        probe = profile(source, host);
        message = R.string.tcp_unverified;
        if (!expired && !"5555".equals(field(info, "port"))) restart(selected, true);
        for (int attempt = 0; attempt < 6; attempt++) {
          if (attempt > 0) Thread.sleep(250L * attempt);
          if (expired || Thread.currentThread().isInterrupted()) return;
          Adb candidate;
          try {
            candidate = AdbTools.connectDirect(probe);
          } catch (Exception failed) {
            if (expired || Thread.currentThread().isInterrupted()) return;
            continue;
          }
          String remoteIdentity = field(candidate.runAdbCmd(IDENTITY), "identity");
          if (missingIdentity(remoteIdentity)) return;
          if (!identity.equals(remoteIdentity)) {
            message = R.string.tcp_wrong_device;
            return;
          }
          verified = candidate;
          return;
        }
      } catch (Exception ignored) {
        // Keep the stage-specific message. Never include shell output in a user-facing error.
      } finally {
        AppData.uiHandler.post(this::finish);
      }
    }

    void finish() {
      if (expired) {
        if (probe != null) AdbTools.disconnect(probe);
        return;
      }
      AppData.uiHandler.removeCallbacks(timeout);
      pending.remove(AdbSessions.endpoint(source));
      Device connected = null;
      try {
        if (verified != null && verified == AdbTools.current(probe)) {
          Device target = existing(AppData.dbHelper.getAll(), probe.address);
          if (target == null) {
            AppData.dbHelper.insert(probe);
            target = AppData.dbHelper.getByUUID(probe.uuid);
          }
          if (target == null) message = R.string.tcp_save_failed;
          else if (AdbTools.attachVerified(probe, verified, target)) {
            connected = target;
            com.adblink.app.helper.DeviceRules.connected(target, verified);
            RecentDevices.record(AppData.applicationContext, target);
            message = R.string.tcp_connected;
          }
        }
      } catch (RuntimeException failed) {
        message = R.string.tcp_save_failed;
      } finally {
        if (probe != null && (connected == null || !probe.uuid.equals(connected.uuid))) AdbTools.disconnect(probe);
      }
      callback.finished(message, probe == null ? "" : endpoint(probe.address), connected);
    }
  }
}
