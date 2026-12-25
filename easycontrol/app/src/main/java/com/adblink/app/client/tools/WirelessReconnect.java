package com.adblink.app.client.tools;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.widget.Toast;

import com.adblink.app.R;
import com.adblink.app.adb.Adb;
import com.adblink.app.adb.pairing.AdbMdnsScanner;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.RecentDevices;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Opt-in routing for paired wireless devices. Discovery only supplies a candidate. */
public final class WirelessReconnect {
  private static final ConcurrentHashMap<String, FutureTask<Adb>> pending = new ConcurrentHashMap<>();
  private WirelessReconnect() {}

  private static SharedPreferences prefs() {
    return AppData.applicationContext.getSharedPreferences("wireless_peers", Context.MODE_PRIVATE);
  }

  public static boolean enabled(Device device) {
    return device.isNetworkDevice() && !device.isTempDevice() && prefs().contains(device.uuid);
  }

  static boolean connecting(Device device) { return pending.containsKey(device.uuid); }

  public static void forget(Device device) {
    prefs().edit().remove(device.uuid).apply();
    cancel(device);
  }

  static void cancel(Device device) {
    FutureTask<Adb> task = pending.remove(device.uuid);
    if (task != null) task.cancel(true);
  }

  static String digest(String value) throws Exception {
    byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    return new java.math.BigInteger(1, bytes).toString(16);
  }

  private static String identity(Adb adb) throws Exception {
    FutureTask<String> query = new FutureTask<>(() -> adb.runAdbCmd("settings get secure android_id").trim());
    new Thread(query, "wireless-identity").start();
    String value;
    try {
      value = query.get(4, TimeUnit.SECONDS);
    } finally { query.cancel(true); }
    if (!value.matches("[0-9a-fA-F]{1,16}") || value.matches("0+")) throw new IOException("Missing device identity");
    return digest(value);
  }

  private static final class Peer {
    final String name, host;
    final int port;
    Peer(String name, String host, int port) { this.name = name; this.host = host; this.port = port; }
  }

  private static Peer discover(String expected, String host, int port) throws Exception {
    CountDownLatch done = new CountDownLatch(1);
    Peer[] result = {null};
    AdbMdnsScanner scanner = new AdbMdnsScanner(AppData.applicationContext);
    AppData.uiHandler.post(() -> scanner.startConnect(new AdbMdnsScanner.Listener() {
      @Override public void onServiceFound(String name, String address, int servicePort) {
        try {
          if (expected == null ? address.equals(host) && servicePort == port : expected.equals(digest(name))) {
            result[0] = new Peer(name, address, servicePort);
            scanner.stop();
            done.countDown();
          }
        } catch (Exception ignored) {}
      }
      @Override public void onTimeout() { done.countDown(); }
      @Override public void onError(String message) { done.countDown(); }
    }, 3500));
    try {
      if (!done.await(4, TimeUnit.SECONDS)) return null;
      return result[0];
    } finally { AppData.uiHandler.post(scanner::stop); }
  }

  public static void remember(Device device, Adb session, Runnable render) {
    new Thread(() -> {
      String key = null;
      try {
        Peer peer = discover(null, session.peerAddress(), device.adbPort);
        if (peer != null) key = digest(peer.name) + "/" + identity(session);
      } catch (Exception ignored) {}
      String result = key;
      AppData.uiHandler.post(() -> {
        if (AdbTools.current(device) != session) {
          render.run();
          return;
        }
        if (result != null) prefs().edit().putString(device.uuid, result).apply();
        render.run();
        Toast.makeText(AppData.applicationContext, result == null ? R.string.smart_fail : R.string.smart_ok, Toast.LENGTH_LONG).show();
      });
    }, "remember-wireless").start();
  }

  static Adb connect(Device device) throws Exception {
    if (Looper.myLooper() == Looper.getMainLooper()) throw new IOException("Connection on UI thread");
    FutureTask<Adb> task = new FutureTask<>(() -> resolve(device));
    FutureTask<Adb> other = pending.putIfAbsent(device.uuid, task);
    if (other != null) task = other;
    else AppData.uiHandler.post(WirelessReconnect::refresh);
    try {
      task.run();
      Adb result = task.get();
      Device current = AppData.dbHelper.getByUUID(device.uuid);
      if (AdbTools.current(current) != result) throw new IOException("Connection expired");
      if (device.address.equals(device.name)) device.name = current.name;
      device.address = current.address;
      device.adbPort = current.adbPort;
      return result;
    } finally {
      if (task.isDone() && pending.remove(device.uuid, task)) AppData.uiHandler.post(WirelessReconnect::refresh);
    }
  }

  private static void refresh() {
    if (AppData.mainActivity != null) AppData.mainActivity.refreshConnections();
  }

  private static Adb resolve(Device device) throws Exception {
    String saved = prefs().getString(device.uuid, "");
    String[] ids = saved.split("/");
    if (ids.length != 2) throw new IOException("Wireless profile changed");
    String original = AdbSessions.endpoint(device);
    Peer peer = discover(ids[0], null, 0);
    Device probe = device.clone(UUID.randomUUID().toString());
    if (peer != null) {
      probe.address = peer.host;
      probe.adbPort = peer.port;
    }
    try {
      Adb verified = AdbTools.connectDirect(probe);
      if (!ids[1].equals(identity(verified))) throw new IOException("Wireless identity mismatch");
      FutureTask<Boolean> commit = new FutureTask<>(() -> {
        Device latest = AppData.dbHelper.getByUUID(device.uuid);
        if (latest == null || !original.equals(AdbSessions.endpoint(latest))
          || !saved.equals(prefs().getString(device.uuid, "")) || !connecting(device)) return false;
        latest = latest.clone(latest.uuid);
        String old = latest.address;
        latest.address = probe.address;
        latest.adbPort = probe.adbPort;
        if (old.equals(latest.name)) latest.name = latest.address;
        if (!AdbTools.attachVerified(probe, verified, latest)) return false;
        try {
          AppData.dbHelper.update(latest);
          RecentDevices.record(AppData.applicationContext, latest);
          return true;
        } catch (RuntimeException error) {
          AdbTools.disconnect(latest);
          throw error;
        }
      });
      AppData.uiHandler.post(commit);
      try {
        if (!commit.get(3, TimeUnit.SECONDS)) throw new IOException("Profile changed");
      } finally { commit.cancel(false); }
      return verified;
    } finally { AdbTools.disconnect(probe); }
  }
}
