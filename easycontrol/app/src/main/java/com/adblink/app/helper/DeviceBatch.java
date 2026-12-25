package com.adblink.app.helper;

import android.net.Uri;

import com.adblink.app.R;
import com.adblink.app.adb.Adb;
import com.adblink.app.client.Client;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.client.tools.PackageOps;
import com.adblink.app.client.tools.TelemetryOps;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.entity.MyInterface;

import java.io.InputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Interactive actions only use the exact ADB transport captured before confirmation. */
public final class DeviceBatch {
  private final Uri file;
  private final String name;

  public DeviceBatch() { this(null, null); }
  public DeviceBatch(Uri file, String name) {
    this.file = file;
    this.name = name;
  }

  private static final ExecutorService workers = Executors.newFixedThreadPool(3);
  public enum Action {
    CONNECT(R.string.multi_connect, 0), WAKE(R.string.multi_wake, 224), HOME(R.string.multi_home, 3),
    VOLUME_UP(R.string.multi_volume_up, 24), VOLUME_DOWN(R.string.multi_volume_down, 25),
    LOCK(R.string.multi_sleep, 223), DISCONNECT(R.string.multi_disconnect, 0),
    SEND(R.string.multi_send, 0), INSTALL(R.string.multi_install, 0),
    TELEMETRY(R.string.tc_multi, 0);

    public final int title;
    final int key;
    Action(int title, int key) { this.title = title; this.key = key; }
  }

  public static final class Target {
    public final Device device;
    public final Adb session;
    public Target(Device device) {
      this.device = device.clone(device.uuid);
      session = AdbTools.current(device);
    }

    public boolean unchanged() {
      Device saved = AppData.dbHelper.getByUUID(device.uuid);
      return saved != null && saved.type == device.type && saved.address.equals(device.address)
        && saved.adbPort == device.adbPort && AdbTools.current(saved) == session;
    }
  }

  public static String label(Device device) {
    String address = device.isNetworkDevice() ? device.address + ":" + device.adbPort : "USB · " + device.address;
    String name = DeviceHistory.displayName(device);
    return name.equals(device.address) || name.equals(address) ? address : name + "  ·  " + address;
  }

  public interface Result {
    void finished(Target target, int status);
    default void progress(Target target, int percent) {}
    default void scanned(Target target, TelemetryOps.Scan scan) {}
  }

  private final Set<String> sessions = new HashSet<>();
  private volatile boolean stopped;

  public void stop() { stopped = true; }

  public void submit(Action action, Target target, Result result) {
    submit(action, target, 0, result);
  }

  void submit(Action action, Target target, int rule, Result result) {
    // Connection membership is per profile. Run other commands once per shared transport.
    boolean duplicate = action != Action.CONNECT && action != Action.DISCONNECT && target.session != null
      && !sessions.add(target.session.sessionId);
    Runnable task = () -> {
      int status;
      try {
        if (stopped || (rule != 0 && !DeviceRules.enabled(target.device, rule))) status = R.string.multi_skip;
        else if (duplicate) status = R.string.multi_duplicate;
        else {
          AppData.uiHandler.post(() -> result.progress(target, -1));
          if (action == Action.TELEMETRY) status = scan(target, result);
          else status = execute(action, target, pct -> AppData.uiHandler.post(() -> result.progress(target, pct)));
        }
      } catch (Exception failed) {
        status = (action == Action.SEND || action == Action.INSTALL) && !target.unchanged()
          ? R.string.multi_changed : R.string.multi_failed;
      }
      int outcome = status;
      AppData.uiHandler.post(() -> result.finished(target, outcome));
    };
    if (action == Action.DISCONNECT) AppData.uiHandler.post(task);
    else workers.execute(task);
  }

  private int scan(Target target, Result result) throws Exception {
    if (!target.unchanged()) return R.string.multi_changed;
    if (target.session == null) return R.string.multi_offline;
    TelemetryOps ops = new TelemetryOps(target.session, target::unchanged);
    FutureTask<TelemetryOps.Scan> command = new FutureTask<>(() -> ops.scan(null));
    new Thread(command, "multi-telemetry").start();
    try {
      TelemetryOps.Scan scan = command.get(35, TimeUnit.SECONDS);
      if (!target.unchanged()) return R.string.multi_changed;
      if (!scan.complete) return R.string.multi_failed;
      AppData.uiHandler.post(() -> result.scanned(target, scan));
      return R.string.multi_done;
    } finally { command.cancel(true); }
  }

  private int execute(Action action, Target target, MyInterface.MyFunctionInt progress) throws Exception {
    if (!target.unchanged()) return R.string.multi_changed;
    Device device = target.device;
    if (action == Action.CONNECT) {
      if (target.session != null || AdbTools.connecting(device)) return R.string.multi_skip;
      if (device.isLinkDevice() && !AdbTools.usbDevicesList.containsKey(device.address)) return R.string.multi_offline;
      Adb opened = AdbTools.connectADB(device);
      Device saved = AppData.dbHelper.getByUUID(device.uuid);
      if (AdbTools.current(saved) != opened) return R.string.multi_changed;
      RecentDevices.record(AppData.applicationContext, saved);
    } else if (target.session == null) return R.string.multi_offline;
    else if (action == Action.DISCONNECT) Client.disconnect(device);
    else if (action == Action.SEND || action == Action.INSTALL) {
      if (file == null || name == null || !AdbTools.validFileName(name)) return R.string.multi_failed;
      PackageOps.Source source = () -> {
        if (!target.unchanged()) throw new java.io.IOException("Connection changed");
        InputStream input = AppData.applicationContext.getContentResolver().openInputStream(file);
        if (input == null) throw new java.io.IOException("Cannot open file");
        return input;
      };
      if (action == Action.SEND) {
        try (InputStream input = source.open()) {
          if (!AdbTools.sendFile(target.session, input, AdbTools.REMOTE_DOWNLOAD, name, progress, target::unchanged))
            return R.string.queue_skipped;
        }
      } else {
        if (!PackageOps.isApk(name) && !PackageOps.isArchive(name)) return R.string.queue_not_apk;
        new PackageOps(target.session, target::unchanged).install(Collections.singletonList(source),
          PackageOps.isArchive(name), progress);
      }
    } else {
      boolean ok = key(target, action);
      if (!target.unchanged()) return R.string.multi_changed;
      if (!ok) return R.string.multi_failed;
    }
    return R.string.multi_done;
  }

  static boolean key(Target target, Action action) throws Exception {
    if (target.session == null || action.key == 0) return false;
    FutureTask<Boolean> command = new FutureTask<>(() -> target.unchanged()
      && AdbTools.runShellChecked(target.session, "input keyevent " + action.key));
    new Thread(command, "multi-key").start();
    try { return command.get(8, TimeUnit.SECONDS); }
    finally { command.cancel(true); }
  }
}
