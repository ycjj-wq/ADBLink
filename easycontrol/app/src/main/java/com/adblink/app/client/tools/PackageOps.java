package com.adblink.app.client.tools;

import com.adblink.app.adb.Adb;
import com.adblink.app.entity.MyInterface;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Android package operations on one authenticated transport. */
public final class PackageOps {
  private static final Pattern SESSION = Pattern.compile("(?m)^Success:.*\\[(\\d{1,10})\\]\\s*$");
  private static final Pattern SUCCESS = Pattern.compile("(?m)^Success(?:$|:)");
  private static final Pattern ERROR = Pattern.compile("INSTALL_(?:FAILED|PARSE_FAILED)_[A-Z0-9_]+");
  private static final int MAX_PARTS = 256;
  private static final long MAX_EXPANDED = 8L * 1024 * 1024 * 1024;

  public interface Source {
    InputStream open() throws Exception;
  }

  interface Transport {
    String shell(String command) throws Exception;
    void push(InputStream input, String path, MyInterface.MyFunctionInt progress) throws Exception;
    void pull(String path, OutputStream output) throws Exception;
    default boolean current() { return true; }
  }

  private final Transport transport;

  public interface SessionCheck { boolean current(); }

  public PackageOps(Adb session, SessionCheck check) {
    this(new Transport() {
      public boolean current() { return check.current(); }
      public String shell(String command) throws Exception { return session.runAdbCmd(command); }
      public void push(InputStream input, String path, MyInterface.MyFunctionInt progress) throws Exception {
        session.pushFile(input, path, progress);
      }
      public void pull(String path, OutputStream output) throws Exception { session.pullFile(path, output); }
    });
  }

  PackageOps(Transport transport) { this.transport = transport; }

  public static boolean validPackage(String name) {
    return name != null && name.matches("[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z0-9_]+)*");
  }

  public static boolean isArchive(String name) {
    return name.toLowerCase(Locale.ROOT).endsWith(".apks");
  }

  public static boolean isApk(String name) {
    return name.toLowerCase(Locale.ROOT).endsWith(".apk");
  }

  public static final class Details {
    public final String version, code, installed, updated, sdk;
    public final int parts;
    public final long bytes;

    Details(String text) {
      version = field(text, "versionName");
      code = field(text, "versionCode");
      installed = field(text, "firstInstallTime");
      updated = field(text, "lastUpdateTime");
      sdk = field(text, "targetSdk");
      int count = 0;
      long sum = 0;
      Matcher sizes = Pattern.compile("(?m)^apk_size=(\\d{1,14})\\r?$").matcher(text);
      while (sizes.find()) {
        sum += Long.parseLong(sizes.group(1));
        count++;
      }
      parts = count;
      bytes = sum;
    }

    private static String field(String data, String key) {
      String regex = key.equals("versionCode") || key.equals("targetSdk") ? "(\\d+)" : "([^\\r\\n]+)";
      Matcher match = Pattern.compile("(?m)(?:^|[ \\t])" + key + "=" + regex).matcher(data);
      return match.find() ? match.group(1).trim() : "—";
    }
  }

  public Details details(String name) throws Exception {
    if (!validPackage(name)) throw new IOException("Invalid package");
    String data = transport.shell("dumpsys package " + name
      + " | grep -E 'versionName=|versionCode=|firstInstallTime=|lastUpdateTime=|targetSdk='; "
      + "pm path " + name + " | while IFS= read -r line; do stat -c 'apk_size=%s' \"${line#package:}\" 2>/dev/null; done");
    if (!data.contains("versionCode=") && !data.contains("apk_size=")) throw new IOException("Missing package");
    return new Details(data);
  }

  public ArrayList<String> paths(String name) throws Exception {
    if (!validPackage(name)) throw new IOException("Invalid package");
    ArrayList<String> result = new ArrayList<>();
    String listing = transport.shell("pm path " + name + " && echo __PATHS_END__");
    if (!listing.trim().endsWith("__PATHS_END__")) throw new IOException("Incomplete package paths");
    for (String line : listing.split("\\r?\\n")) {
      if (!line.startsWith("package:")) continue;
      if (!line.startsWith("package:/") || !line.endsWith(".apk")) throw new IOException("Invalid package path");
      String path = line.substring(8);
      if (path.contains("/../") || result.contains(path)) throw new IOException("Invalid package path");
      if (path.endsWith("/base.apk")) result.add(0, path);
      else result.add(path);
    }
    if (result.isEmpty() || result.size() > MAX_PARTS) throw new IOException("No package paths");
    return result;
  }

  public void export(List<String> paths, OutputStream output, MyInterface.MyFunctionInt progress) throws Exception {
    checkSession();
    if (paths.size() == 1) {
      transport.pull(paths.get(0), output);
      return;
    }
    try (ZipOutputStream zip = new ZipOutputStream(output)) {
      zip.setLevel(0);
      for (int i = 0; i < paths.size(); i++) {
        checkSession();
        // Canonical flat names also work for preinstalled apps whose base is not called base.apk.
        zip.putNextEntry(new ZipEntry(i == 0 ? "base.apk" : "split_" + i + ".apk"));
        transport.pull(paths.get(i), zip);
        zip.closeEntry();
        progress.run(i + 1);
      }
    }
  }

  private static IOException failure(String output) {
    Matcher error = ERROR.matcher(output);
    return new IOException(error.find() ? error.group() : "Package manager rejected operation");
  }

  private void checked(String command) throws Exception {
    String result = transport.shell(command).trim();
    if (!SUCCESS.matcher(result).find() || result.contains("Failure [")) throw failure(result);
  }

  private void cleanup(String command) {
    try { transport.shell(command); } catch (Exception ignored) {}
  }

  /** All parts of one app share one session. Only commit after every write succeeds. */
  public void install(List<Source> parts, boolean archive, MyInterface.MyFunctionInt progress) throws Exception {
    if (parts.isEmpty() || parts.size() > MAX_PARTS || (archive && parts.size() != 1)) throw new IOException("Invalid APK count");
    checkSession();
    String reply = transport.shell("pm install-create -r -t");
    Matcher created = SESSION.matcher(reply);
    if (!created.find()) throw failure(reply);
    String id = created.group(1);
    boolean committed = false;
    try {
      if (archive) {
        try (ZipInputStream zip = new ZipInputStream(parts.get(0).open())) {
          Set<String> seen = new HashSet<>();
          long remaining = MAX_EXPANDED;
          ZipEntry entry;
          while ((entry = zip.getNextEntry()) != null) {
            String name = entry.getName();
            if (entry.isDirectory() || !isApk(name) || !AdbTools.validFileName(name) || name.contains("\\")
              || !seen.add(name) || seen.size() > MAX_PARTS) {
              throw new IOException("Unsupported APK set");
            }
            if (entry.getSize() > remaining) throw new IOException("APK set too large");
            remaining -= write(id, seen.size() - 1, zip, remaining, null);
            zip.closeEntry();
          }
          if (!seen.contains("base.apk")) throw new IOException("Missing base.apk");
        }
      } else {
        for (int i = 0; i < parts.size(); i++) {
          final int index = i;
          try (InputStream input = parts.get(i).open()) {
            if (input == null) throw new IOException("Unreadable APK");
            write(id, i, input, Long.MAX_VALUE, pct -> progress.run((index * 100 + pct) / parts.size()));
          }
        }
      }
      progress.run(100);
      checkSession();
      checked("pm install-commit " + id);
      committed = true;
    } finally {
      if (!committed) cleanup("pm install-abandon " + id);
    }
  }

  private void checkSession() throws IOException {
    if (!transport.current()) throw new IOException("Session changed");
  }

  private long write(String id, int index, InputStream input, long limit, MyInterface.MyFunctionInt progress) throws Exception {
    checkSession();
    String path = "/data/local/tmp/adblink_" + UUID.randomUUID() + ".apk";
    // Adb.pushFile closes its input. The caller owns it, including archive entry boundaries.
    class Part extends FilterInputStream {
      long size;
      Part(InputStream source) { super(source); }
      private void add(long count) throws IOException {
        if (count > 0 && (size += count) > limit) throw new IOException("APK set too large");
      }
      @Override public int read(byte[] b, int off, int len) throws IOException {
        int count = super.read(b, off, len);
        add(count);
        return count;
      }
      @Override public int read() throws IOException {
        int value = super.read();
        if (value >= 0) add(1);
        return value;
      }
      @Override public void close() {}
    }
    Part part = new Part(input);
    try {
      transport.push(part, path, progress);
      if (part.size == 0) throw new IOException("Empty APK");
      checked("pm install-write -S " + part.size + " " + id + " part" + index + ".apk - < " + path);
      return part.size;
    } finally { cleanup("rm -f " + path); }
  }
}
