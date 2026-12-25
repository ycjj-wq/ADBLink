package com.adblink.app.client.tools;

import android.hardware.usb.UsbDevice;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.adblink.app.adb.Adb;
import com.adblink.app.buffer.BufferStream;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.AppInfo;
import com.adblink.app.entity.Device;
import com.adblink.app.entity.MyInterface;
import com.adblink.app.entity.RemoteFileEntry;
import com.adblink.app.helper.AppLabelTools;
import com.adblink.app.helper.DiagnosticLogger;
import com.adblink.app.helper.PublicTools;

public class AdbTools {
  // Interpreted by the remote Android shell, independent of the controller's storage volume.
  @android.annotation.SuppressLint("SdCardPath")
  public static final String REMOTE_DOWNLOAD = "/sdcard/Download/ADBLink/";

  private static final AdbSessions sessions = new AdbSessions(() -> AppData.uiHandler.post(() -> {
    if (AppData.mainActivity != null) AppData.mainActivity.refreshConnections();
  }));
  public static final ConcurrentHashMap<String, UsbDevice> usbDevicesList = new ConcurrentHashMap<>();
  private static final String APP_LABEL_TOOL_CLASS = "com.genymobile.scrcpy.AppLabelTool";
  private static final String LOCATION_TOOL_CLASS = "com.genymobile.scrcpy.LocationTool";
  private static final String LOCATION_MARKER = "EASYLOC\t";
  private static final Pattern NON_LOCALIZED_LABEL = Pattern.compile("nonLocalizedLabel=(.*?) icon=0x", Pattern.DOTALL);
  private static final Pattern DUMPSYS_LOCATION = Pattern.compile(
    "Location\\[(\\w+)\\s+(-?\\d+(?:\\.\\d+)?)\\s*,\\s*(-?\\d+(?:\\.\\d+)?)(.*?)\\]",
    Pattern.DOTALL);
  private static final Pattern DUMPSYS_ACCURACY = Pattern.compile("(?:acc|hAcc|accuracy|mAcc)\\s*=\\s*(-?\\d+(?:\\.\\d+)?)");

  public static Adb current(Device device) {
    if (device == null || (device.isLinkDevice() && !usbDevicesList.containsKey(device.address))) return null;
    return sessions.current(device);
  }

  public static boolean connected(Device device) {
    return current(device) != null;
  }

  public static boolean connecting(Device device) {
    return WirelessReconnect.connecting(device) || sessions.connecting(device);
  }

  public static Adb connectADB(Device device) throws Exception {
    Adb live = current(device);
    if (live != null) return live;
    Adb opened = WirelessReconnect.enabled(device) ? WirelessReconnect.connect(device) : connectDirect(device);
    com.adblink.app.helper.DeviceRules.connected(device, opened);
    return opened;
  }

  static Adb connectDirect(Device device) throws Exception {
    return sessions.connect(device, () -> createADB(device));
  }

  static boolean attachVerified(Device probe, Adb verified, Device saved) {
    return sessions.attachVerified(probe, verified, saved);
  }

  public static void disconnect(Device device) {
    WirelessReconnect.cancel(device);
    sessions.disconnect(device);
  }

  public static Adb requireADB(Device device) throws java.io.IOException {
    Adb adb = current(device);
    if (adb == null) {
      throw new java.io.IOException("ADB disconnected");
    }
    return adb;
  }

  // 创建独立 ADB 连接（用于可超时的独立查询，不影响主连接）
  private static Adb createADB(Device device) throws Exception {
    if (device.isLinkDevice()) return new Adb(usbDevicesList.get(device.address), AppData.keyPair);
    return new Adb(PublicTools.getIp(device.address), device.adbPort, AppData.keyPair);
  }

  public static void runOnceCmd(Device device, String cmd, MyInterface.MyFunctionBoolean handle) {
    new Thread(() -> {
      try {
        Adb adb = requireADB(device);
        adb.runAdbCmd(cmd);
        handle.run(true);
      } catch (Exception ignored) {
        handle.run(false);
      }
    }).start();
  }

  public static String safeFileName(String name) {
    if (name == null || name.trim().isEmpty() || name.equals(".") || name.equals("..")) return "adblink_push_file";
    return name.replace('/', '_').replace('\\', '_').replace('\0', '_');
  }

  /** Publish only after a successful sync acknowledgement. Existing targets are never overwritten. */
  public static boolean sendFile(Adb adb, InputStream file, String dir, String name,
                                 MyInterface.MyFunctionInt progress, PackageOps.SessionCheck session) throws Exception {
    if (!session.current()) throw new java.io.IOException("Connection changed");
    if (!dir.startsWith("/") || !dir.endsWith("/") || !validFileName(name)) throw new java.io.IOException("Invalid destination");
    String dest = shellQuote(dir + name);
    String check = adb.runAdbCmd("mkdir -p " + shellQuote(dir) + " && { if [ -e " + dest + " ] || [ -L " + dest
      + " ]; then echo exists; else echo ready; fi; }").trim();
    if ("exists".equals(check)) return false;
    if (!"ready".equals(check)) throw new java.io.IOException("Cannot open destination");
    String temp = dir + ".adblink-" + UUID.randomUUID() + ".part";
    String source = shellQuote(temp);
    boolean published = false;
    try {
      if (!session.current()) throw new java.io.IOException("Connection changed");
      adb.pushFile(file, temp, progress);
      if (!session.current()) throw new java.io.IOException("Connection changed");
      published = runShellChecked(adb, "[ ! -e " + dest + " ] && [ ! -L " + dest + " ] && mv -n " + source + " " + dest
        + " && [ ! -e " + source + " ]");
      if (!published) throw new java.io.IOException("Cannot publish file");
      return true;
    } finally {
      if (!published && !adb.isClosed()) adb.runAdbCmd("rm -f " + source);
    }
  }

  // 读取被控端应用列表（完整版：远程应用名 + 列表）
  public static ArrayList<AppInfo> getApps(Device device) throws Exception {
    Adb adb = requireADB(device);
    ArrayList<AppInfo> apps = getAppsQuick(adb);
    Set<String> allPackages = new HashSet<>();
    for (AppInfo app : apps) allPackages.add(app.packageName);
    DiagnosticLogger.record("AppManager", "packages: " + allPackages.size());
    Map<String, String> remoteLabels = fetchRemoteLabels(device, adb, allPackages);
    DiagnosticLogger.record("AppManager", "remote labels: " + remoteLabels.size());
    boolean changed = false;
    for (AppInfo app : apps) {
      String remoteLabel = remoteLabels.get(app.packageName);
      if (remoteLabel != null && !remoteLabel.trim().isEmpty()) {
        app.label = remoteLabel.trim();
        changed = true;
      }
    }
    if (changed) sortApps(apps);
    return apps;
  }

  // 快速版：一次 pm 查询拿到包名，先用本地/包名兜底显示名，避免等待远程标签查询
  public static ArrayList<AppInfo> getAppsQuick(Adb adb) throws Exception {
    String output = adb.runAdbCmd(
      "echo __SEC3__; pm list packages -3; echo __SECS__; pm list packages -s; echo __SECD__; pm list packages -d; echo __SECEND__");
    if (!output.contains("__SECEND__")) throw new java.io.IOException("Incomplete package list");
    Set<String> thirdPartyPackages = parseSection(output, "__SEC3__", "__SECS__");
    Set<String> systemPackages = parseSection(output, "__SECS__", "__SECD__");
    Set<String> disabledPackages = parseSection(output, "__SECD__", "__SECEND__");
    ArrayList<AppInfo> apps = new ArrayList<>();
    for (String packageName : thirdPartyPackages) {
      apps.add(new AppInfo(packageName, AppLabelTools.getLabel(AppData.applicationContext, packageName), false, !disabledPackages.contains(packageName)));
    }
    for (String packageName : systemPackages) {
      apps.add(new AppInfo(packageName, AppLabelTools.getLabel(AppData.applicationContext, packageName), true, !disabledPackages.contains(packageName)));
    }
    sortApps(apps);
    return apps;
  }

  private static void sortApps(ArrayList<AppInfo> apps) {
    Collections.sort(apps, new Comparator<AppInfo>() {
      @Override
      public int compare(AppInfo app1, AppInfo app2) {
        return app1.label.compareToIgnoreCase(app2.label);
      }
    });
  }

  // 按两个分隔标记截取 pm 输出片段
  private static Set<String> parseSection(String output, String startMarker, String endMarker) {
    Set<String> packages = new HashSet<>();
    int start = output.indexOf(startMarker);
    if (start < 0) return packages;
    int end = output.indexOf(endMarker, start + startMarker.length());
    if (end < 0) end = output.length();
    for (String line : output.substring(start + startMarker.length(), end).split("\\r?\\n")) {
      String trim = line.trim();
      if (trim.startsWith("package:")) {
        String packageName = trim.substring("package:".length()).trim();
        if (PackageOps.validPackage(packageName)) packages.add(packageName);
      }
    }
    return packages;
  }

  public interface LabelProgress {
    void update(Map<String, String> labels);
  }

  public static Map<String, String> fetchRemoteLabels(Device device, Adb adb, Set<String> packages) {
    return fetchRemoteLabels(device, adb, packages, null);
  }

  // The OPEN request stays constant in size even on devices with thousands of packages.
  public static Map<String, String> fetchRemoteLabels(Device device, Adb adb, Set<String> packages, LabelProgress progress) {
    if (packages.isEmpty() || current(device) != adb) return Collections.emptyMap();
    AppLabelStream labels = new AppLabelStream(packages);
    Thread worker = new Thread(() -> {
      try {
        ClientStream.ensureServer(adb, false);
        if (current(device) != adb || Thread.currentThread().isInterrupted()) return;
        String command = "exec app_process -Djava.class.path=" + ClientStream.getServerName() + " / " + APP_LABEL_TOOL_CLASS;
        BufferStream stream = adb.shellCommand(command);
        try {
          ByteBuffer chunk;
          int delivered = 0;
          while ((chunk = stream.readChunk()) != null) {
            if (Thread.currentThread().isInterrupted() || current(device) != adb) return;
            labels.read(chunk);
            int count = labels.size();
            if (progress != null && count > 0 && (delivered == 0 || count - delivered >= 64)) {
              progress.update(labels.snapshot());
              delivered = count;
            }
          }
        } finally {
          stream.close();
        }
        Map<String, String> received = labels.snapshot();
        if (received.isEmpty()) return;
        int remaining = 10;
        for (String pkg : packages) {
          if (remaining == 0 || Thread.currentThread().isInterrupted() || current(device) != adb) break;
          if (!received.containsKey(pkg) && PackageOps.validPackage(pkg)) {
            remaining--;
            labels.add(pkg, getNonLocalizedLabel(adb, pkg));
          }
        }
      } catch (Exception ignored) {
        // Keep completed records when a transfer is interrupted.
      }
    }, "adb-labels");
    worker.setDaemon(true);
    worker.start();
    try {
      worker.join(15000);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
    if (worker.isAlive()) worker.interrupt();
    if (Thread.currentThread().isInterrupted() || current(device) != adb) return Collections.emptyMap();
    return labels.snapshot();
  }

  private static String getNonLocalizedLabel(Adb adb, String packageName) {
    try {
      Matcher matcher = NON_LOCALIZED_LABEL.matcher(adb.runAdbCmd("dumpsys package " + packageName));
      while (matcher.find()) {
        String label = matcher.group(1).trim();
        if (!label.isEmpty() && !label.equals("null")) return label;
      }
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    } catch (Exception ignored) {
    }
    return null;
  }

  // 执行命令并检查退出码
  public static boolean runShellChecked(Device device, String command) throws Exception {
    return runShellChecked(requireADB(device), command);
  }

  public static boolean runShellChecked(Adb adb, String command) throws Exception {
    String output = adb.runAdbCmd(command + "; echo __RC:$?");
    String[] lines = output.split("\\r?\\n");
    for (int i = lines.length - 1; i >= 0; i--) {
      String line = lines[i].trim();
      if (line.startsWith("__RC:")) return line.equals("__RC:0");
    }
    return false;
  }

  public static boolean validFileName(String name) {
    return !name.isEmpty() && !name.equals(".") && !name.equals("..") && name.indexOf('/') < 0
      && name.indexOf('\0') < 0 && name.indexOf('\t') < 0 && name.indexOf('\n') < 0 && name.indexOf('\r') < 0;
  }

  // 读取目录列表（迁移自 skyadb 的 buildListFilesCommand 解析）
  public static ArrayList<RemoteFileEntry> listFiles(Adb adb, String remotePath) throws Exception {
    String output = adb.runAdbCmd(buildListFilesCommand(remotePath));
    if (!output.trim().endsWith("__FINDLIST_END__")) throw new java.io.IOException("Incomplete directory listing");
    ArrayList<RemoteFileEntry> files = new ArrayList<>();
    for (String line : output.split("\\r?\\n")) {
      if (line.startsWith("__FINDLIST_END__")) continue;
      String[] parts = line.split("\t", -1);
      if (parts.length != 3) continue;
      String type = parts[0];
      boolean isDirectory = type.equals("D") || type.equals("d");
      // find 快速路径返回单字符类型（f/d/l/s/p 等），非目录一律按文件处理，与旧逻辑一致
      boolean isEntry = isDirectory || type.equals("F") || type.equals("f") || type.length() == 1;
      if (!isEntry) continue;
      String name = parts[1];
      if (!validFileName(name)) continue;
      String parent = remotePath.endsWith("/") ? remotePath.substring(0, remotePath.length() - 1) : remotePath;
      if (parent.isEmpty()) parent = "/";
      String path = parent.equals("/") ? "/" + name : parent + "/" + name;
      files.add(new RemoteFileEntry(name, path, isDirectory, parseLongSafe(parts[2])));
    }
    return files;
  }

  // 新建目录
  public static boolean makeDirectory(Adb adb, String remotePath) throws Exception {
    return runShellChecked(adb, "mkdir -p " + shellQuote(remotePath));
  }

  // 删除文件/目录
  public static boolean deletePath(Adb adb, String remotePath, boolean isDirectory) throws Exception {
    String command = isDirectory ? "rm -rf " + shellQuote(remotePath) : "rm -f " + shellQuote(remotePath);
    return runShellChecked(adb, command);
  }

  // 重命名
  public static boolean renamePath(Adb adb, String remotePath, String newName) throws Exception {
    if (!validFileName(newName) || !remotePath.startsWith("/") || remotePath.equals("/")) return false;
    String parent = remotePath.endsWith("/") ? remotePath.substring(0, remotePath.length() - 1) : remotePath;
    parent = parent.substring(0, parent.lastIndexOf('/') + 1);
    if (parent.isEmpty()) parent = "/";
    String target = parent.equals("/") ? "/" + newName : parent + newName;
    String dest = shellQuote(target);
    String source = shellQuote(remotePath);
    return runShellChecked(adb, "[ ! -e " + dest + " ] && [ ! -L " + dest + " ] && mv -n " + source + " " + dest
        + " && [ ! -e " + source + " ] && [ ! -L " + source + " ]");
  }

  // 截图到本地缓存文件
  public static void captureScreenshot(Adb adb, File localFile) throws Exception {
    String remotePath = "/data/local/tmp/adblink_shot_" + UUID.randomUUID().toString().replace("-", "") + ".png";
    if (!runShellChecked(adb, "screencap -p " + remotePath)) {
      throw new Exception("截图失败");
    }
    try {
      try (OutputStream outputStream = new FileOutputStream(localFile)) {
        adb.pullFile(remotePath, outputStream);
      }
    } finally {
      runShellChecked(adb, "rm -f " + remotePath);
    }
  }

  public interface LocationPreview {
    void show(LocationInfo info);
  }

  public static LocationInfo getLocation(Device device, Adb adb, int timeoutSeconds, LocationPreview preview) throws Exception {
    if (current(device) != adb) throw new java.io.IOException("Connection changed");
    ClientStream.ensureServer(adb, false);
    if (current(device) != adb) throw new java.io.IOException("Connection changed");
    String command = "exec app_process -Djava.class.path=" + ClientStream.getServerName() + " / " + LOCATION_TOOL_CLASS + " " + timeoutSeconds;
    BufferStream stream = adb.shellCommand(command);
    try {
      StringBuilder pending = new StringBuilder();
      ByteBuffer chunk;
      while ((chunk = stream.readChunk()) != null) {
        pending.append(StandardCharsets.UTF_8.decode(chunk));
        int end;
        while ((end = pending.indexOf("\n")) >= 0) {
          String line = pending.substring(0, end).trim();
          pending.delete(0, end + 1);
          if (!line.startsWith(LOCATION_MARKER)) continue;
          LocationInfo info = parseLocationOutput(line);
          if (!info.success) continue;
          if (current(device) != adb) return LocationInfo.failure("disconnected");
          if (line.startsWith(LOCATION_MARKER + "FIX\t")) return info;
          preview.show(info);
        }
        if (pending.length() > 8192) pending.setLength(0);
      }
    } finally {
      stream.close();
    }
    LocationInfo fallback = current(device) == adb ? getDumpsysLocation(adb) : null;
    return fallback != null ? fallback : LocationInfo.failure("no result");
  }

  static LocationInfo parseLocationOutput(String output) {
    for (String line : output.split("\\r?\\n")) {
      if (!line.startsWith(LOCATION_MARKER)) continue;
      String[] parts = line.split("\t", -1);
      if (parts.length < 2) continue;
      if ("ERROR".equals(parts[1])) {
        return LocationInfo.failure(parts.length > 2 ? parts[2] : "unknown");
      }
      if (("FIX".equals(parts[1]) || "PREVIEW".equals(parts[1])) && parts.length >= 8) {
        try {
          LocationInfo info = new LocationInfo();
          info.success = true;
          info.provider = parts[2];
          info.latitude = Double.parseDouble(parts[3]);
          info.longitude = Double.parseDouble(parts[4]);
          info.accuracy = Float.parseFloat(parts[5]);
          info.timeMillis = Long.parseLong(parts[6]);
          info.locationEnabledBefore = Boolean.parseBoolean(parts[7]);
          info.gpsEnabledBefore = parts.length > 8 ? Boolean.parseBoolean(parts[8]) : true;
          if (!(Math.abs(info.latitude) <= 90 && Math.abs(info.longitude) <= 180)) return LocationInfo.failure("invalid coordinates");
          info.source = "last_known".equals(info.provider) ? "last_known" : "active";
          return info;
        } catch (NumberFormatException ignored) {
          return LocationInfo.failure("bad output");
        }
      }
    }
    return LocationInfo.failure("no output");
  }

  // 回退方案：解析 dumpsys location 的 Last Known Locations
  private static LocationInfo getDumpsysLocation(Adb adb) {
    try {
      String mode = adb.runAdbCmd("settings get secure location_mode").trim();
      boolean enabled = !mode.isEmpty() && !mode.equals("null") && !mode.equals("0");
      String output = adb.runAdbCmd("dumpsys location");
      LocationInfo best = null;
      for (String line : output.split("\\r?\\n")) {
        if (!line.contains("Location[") || !line.toLowerCase(java.util.Locale.ROOT).contains("last")) continue;
        Matcher matcher = DUMPSYS_LOCATION.matcher(line);
        if (!matcher.find()) continue;
        LocationInfo info = new LocationInfo();
        info.success = true;
        info.provider = matcher.group(1);
        info.latitude = Double.parseDouble(matcher.group(2));
        info.longitude = Double.parseDouble(matcher.group(3));
        if (!(Math.abs(info.latitude) <= 90 && Math.abs(info.longitude) <= 180)) continue;
        Matcher accuracyMatcher = DUMPSYS_ACCURACY.matcher(matcher.group(4));
        if (accuracyMatcher.find()) info.accuracy = Float.parseFloat(accuracyMatcher.group(1));
        info.locationEnabledBefore = enabled;
        info.gpsEnabledBefore = true;
        info.source = "last_known";
        if (best == null || (info.accuracy > 0 && (best.accuracy <= 0 || info.accuracy < best.accuracy))) {
          best = info;
        }
      }
      return best;
    } catch (Throwable ignored) {
      return null;
    }
  }

  public static class LocationInfo {
    public boolean success;
    public String provider = "";
    public double latitude;
    public double longitude;
    public float accuracy = -1f;
    public long timeMillis;
    public boolean locationEnabledBefore = true;
    public boolean gpsEnabledBefore = true;
    public String source = "";
    public String error = "";

    static LocationInfo failure(String message) {
      LocationInfo info = new LocationInfo();
      info.success = false;
      info.error = message == null ? "unknown" : message;
      return info;
    }
  }

  private static String buildListFilesCommand(String remotePath) {
    String path = shellQuote(remotePath);
    return "dir=" + path + "\n" +
      "[ -d \"$dir\" ] && [ -r \"$dir\" ] && [ -x \"$dir\" ] || exit 2\n" +
      "if find \"$dir\" -mindepth 1 -maxdepth 1 -printf '%y\\t%f\\t%s\\n' 2>/dev/null; then\n" +
      "  echo __FINDLIST_END__\n" +
      "else\n" +
      "  for f in \"$dir\"/* \"$dir\"/.*; do\n" +
      "    [ -e \"$f\" ] || continue\n" +
      "    name=\"${f##*/}\"\n" +
      "    [ \"$name\" = \".\" ] && continue\n" +
      "    [ \"$name\" = \"..\" ] && continue\n" +
      "    if [ -L \"$f\" ]; then printf 'l\\t%s\\t0\\n' \"$name\"; elif [ -d \"$f\" ]; then printf 'D\\t%s\\t0\\n' \"$name\"; else size=$(stat -c %s \"$f\" 2>/dev/null || echo 0); printf 'F\\t%s\\t%s\\n' \"$name\" \"$size\"; fi\n" +
      "  done\n" +
      "  echo __FINDLIST_END__\n" +
      "fi";
  }

  private static String shellQuote(String value) {
    return "'" + value.replace("'", "'\"'\"'") + "'";
  }

  private static long parseLongSafe(String value) {
    try {
      return Long.parseLong(value.trim());
    } catch (Exception e) {
      return 0L;
    }
  }
}
