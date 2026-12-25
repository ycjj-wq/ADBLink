package com.adblink.app.client.tools;

import com.adblink.app.adb.Adb;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only catalog constants and parsed numeric Android user IDs may enter a pm command. */
public final class TelemetryOps {
  // Package identities adapted from Eynnzerr/TelemetryCleaner c057ec1 (MIT, see third_party).
  public enum Component {
    HELPER("com.mobiletools.systemhelper", "SystemHelper", "China Unicom"),
    OPPO("com.oppo.ctautoregist", "CTAutoRegist", "OPPO"),
    COLOR("com.coloros.regservice", "RegService", "ColorOS"),
    OLC("com.oplus.olc", "OLC", "ColorOS"),
    XIAOMI("com.xiaomi.registration", "AutoRegistration", "Xiaomi"),
    MIUI("com.miui.dmregservice", "RegService", "MIUI"),
    ONETRACK("com.xiaomi.security.onetrack", "Security Onetrack", "Xiaomi"),
    MISIGHT("com.miui.misightservice", "MiSight", "Xiaomi"),
    ANALYTICS("com.miui.analytics", "Analytics", "Xiaomi"),
    VIVO("com.vivo.devicereg", "Device Management", "vivo / iQOO"),
    HUAWEI_UE("com.huawei.android.UEInfoCheck", "UEInfoCheck", "Huawei"),
    HUAWEI_SMS("com.huawei.android.AutoRegSms", "AutoRegSms", "Huawei"),
    HUAWEI("com.huawei.regservice", "RegService", "Huawei"),
    HONOR_UE("com.hihonor.android.UEInfoCheck", "UEInfoCheck", "HONOR"),
    HONOR_SMS("com.hihonor.android.AutoRegSms", "AutoRegSms", "HONOR"),
    HONOR("com.hihonor.regservice", "RegService", "HONOR"),
    MEIZU("com.meizu.regservice", "RegService", "Flyme"),
    MOTO("com.motorola.regservice", "RegService", "Motorola / Lenovo"),
    NUBIA("cn.nubia.register", "RegisterApplication", "Nubia");

    public final String pkg, name, vendor;
    Component(String pkg, String name, String vendor) {
      this.pkg = pkg;
      this.name = name;
      this.vendor = vendor;
    }
  }

  public enum State { INSTALLED, DISABLED, REMOVED, RESTRICTED, UNKNOWN }
  public enum Action {
    DISABLE("disable-user"), ENABLE("enable"), REMOVE("uninstall"), RESTORE("install-existing");
    final String command;
    Action(String command) { this.command = command; }
    public boolean permits(Record record) {
      switch (this) {
        case DISABLE: case REMOVE: return true;
        case ENABLE: return confirmedDisabled(record);
        case RESTORE: return record.installed.equals("false");
        default: return false;
      }
    }

    private static boolean confirmedDisabled(Record record) {
      return record.installed.equals("true") && record.enabled == 3;
    }

    boolean confirmed(Record after) {
      switch (this) {
        case DISABLE: return confirmedDisabled(after);
        case ENABLE: return after.installed.equals("true") && after.enabled == 1;
        case REMOVE: return after.installed.equals("false");
        case RESTORE: return after.installed.equals("true");
        default: return false;
      }
    }
  }

  public static final class Space {
    public final int id;
    public final String name;
    private Space(int id, String name) { this.id = id; this.name = name; }
    public String label() { return name.isEmpty() ? "#" + id : name + " · #" + id; }
  }

  public static final class Scan {
    public final List<Space> spaces;
    public final Space space;
    public final List<Record> records;
    public final boolean complete;
    Scan(List<Space> spaces, Space space, List<Record> records, boolean complete) {
      this.complete = complete;
      this.spaces = Collections.unmodifiableList(spaces);
      this.space = space;
      this.records = Collections.unmodifiableList(records);
    }
    public int count(State state) {
      int n = 0;
      for (Record r : records) if (r.state == state) n++;
      return n;
    }
  }

  public static final class Record {
    public final Component component;
    public final Space space;
    public final State state;
    public final String version, path, versionCode;
    public final Set<String> requested, granted;
    final int appId, enabled;
    final String installed;

    private Record(Component component, Space space, State state, Fields data) {
      this.component = component;
      this.space = space;
      this.state = state;
      version = data.version;
      path = data.path;
      appId = data.appId;
      versionCode = data.versionCode;
      enabled = data.enabled;
      installed = data.duplicate ? "" : data.installed;
      requested = Collections.unmodifiableSet(data.requested);
      granted = Collections.unmodifiableSet(data.granted);
    }

    // Missing dumpsys fields are not evidence that the user selected a different package.
    private boolean samePackage(Record other) {
      return component == other.component && space.id == other.space.id
        && (appId < 0 || other.appId < 0 || appId == other.appId)
        && compatible(path, other.path) && compatible(versionCode, other.versionCode)
        && compatible(version, other.version);
    }

    private static boolean compatible(String a, String b) {
      return a.isEmpty() || b.isEmpty() || a.equals(b);
    }

    private boolean unchanged(Record other) {
      return samePackage(other) && compatible(installed, other.installed)
        && (enabled < 0 || other.enabled < 0 || enabled == other.enabled);
    }
  }

  public static final class Outcome {
    public final boolean success, changed, rejected;
    public final String response;
    Outcome(boolean success, boolean changed, boolean rejected, String response) {
      this.success = success;
      this.changed = changed;
      this.rejected = rejected;
      this.response = response.length() > 400 ? response.substring(0, 400) + "…" : response;
    }
  }

  public interface Remote {
    boolean current();
    String shell(String command) throws Exception;
  }

  private final Remote remote;
  public TelemetryOps(Remote remote) { this.remote = remote; }

  public TelemetryOps(Adb session, PackageOps.SessionCheck check) {
    this(new Remote() {
      public boolean current() { return check.current(); }
      public String shell(String command) throws Exception { return session.runAdbCmd(command); }
    });
  }

  private void check() throws InterruptedException {
    if (Thread.currentThread().isInterrupted() || !remote.current()) throw new InterruptedException();
  }

  private String run(String command) throws Exception {
    check();
    String output = remote.shell(command);
    check();
    return output.replace("\r", "").trim();
  }

  static final String USERS = "pm list users && echo __USERS__; am get-current-user";
  private static final Pattern USER = Pattern.compile("^\\s*UserInfo\\{(\\d+):(.*):[0-9a-fA-F]+\\}.*$");
  private static final Pattern HEADER = Pattern.compile("^\\s+Package \\[([^\\]]+)\\](?: \\([^)]*\\))?:.*$");
  private static final Pattern FLAGS = Pattern.compile("^(?:pkgFlags|flags)=\\[([^\\]]*)\\]");
  private static final Pattern USER_STATE = Pattern.compile("^User (\\d+):\\s+(.*)$");
  private static final Pattern REQUEST = Pattern.compile("^[a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+$");
  private static final Pattern GRANT = Pattern.compile("^([\\w.]+):\\s+granted=true\\b.*$");

  private static int number(String value) {
    try { return Integer.parseInt(value); }
    catch (NumberFormatException invalid) { return -1; }
  }

  private static Map<Integer, Space> spaces(String users) throws IOException {
    int end = users.indexOf("__USERS__");
    if (end < 0) throw new IOException("Missing Android user list");
    Map<Integer, Space> result = new LinkedHashMap<>();
    for (String line : users.substring(0, end).split("\n")) {
      Matcher m = USER.matcher(line);
      if (!m.matches()) continue;
      int id = number(m.group(1));
      if (id < 0 || result.containsKey(id)) throw new IOException("Invalid Android user");
      result.put(id, new Space(id, m.group(2).trim()));
    }
    if (result.isEmpty()) throw new IOException("No visible Android users");
    return result;
  }

  /** A null space means the foreground user on the remote device, never an implicit user 0. */
  public Scan scan(Integer userId) throws Exception {
    String output = run(USERS);
    Map<Integer, Space> users = spaces(output);
    int current = number(output.substring(output.indexOf("__USERS__") + "__USERS__".length()).trim());
    Space target = users.get(userId == null ? current : userId);
    List<Space> choices = new ArrayList<>(users.values());
    List<Record> records = new ArrayList<>();
    if (target == null) return new Scan(choices, null, records, false);
    try {
      inventory(target, records);
      return new Scan(choices, target, records, true);
    } catch (IOException failed) {
      check();
      return new Scan(choices, target, Collections.emptyList(), false);
    }
  }

  private void inventory(Space target, List<Record> records) throws Exception {
    String inventory = run("pm list packages -u --user " + target.id + " && echo __PACKAGES__");
    Set<String> names = new HashSet<>();
    for (String row : inventory.split("\n")) {
      if (row.startsWith("package:")) names.add(row.substring(8).trim());
      else if (!row.equals("__PACKAGES__") && !row.trim().isEmpty()) throw new IOException("Unexpected package list");
    }
    if (!inventory.endsWith("__PACKAGES__") || !names.contains("android")) throw new IOException("Incomplete package list");
    for (Component component : Component.values()) {
      if (names.contains(component.pkg)) records.add(read(component, target));
    }
  }

  private Record read(Component component, Space space) throws Exception {
    try {
      String report = run("dumpsys package " + component.pkg + " && echo __TC_END__");
      if (report.endsWith("__TC_END__")) return parse(component, space, report);
    } catch (IOException unavailable) {
      check(); // A metadata failure must not discard a package already returned by pm.
    }
    return new Record(component, space, State.UNKNOWN, new Fields());
  }

  private static final class Fields {
    String version = "", versionCode = "", path = "";
    boolean system, missing, restricted, duplicate, foundUser;
    int appId = -1, enabled = -1;
    String installed = "";
    final Set<String> requested = new LinkedHashSet<>(), granted = new LinkedHashSet<>();

    State state(Component component) {
      if (duplicate || missing || !foundUser || !system || path.isEmpty() || path.equals("null")
          || versionCode.isEmpty() || (appId < 10000 && appId != 1001 && !(appId == 1000 && component == Component.OLC))) {
        return State.UNKNOWN;
      }
      if ("false".equals(installed)) return State.REMOVED;
      if (!"true".equals(installed)) return State.UNKNOWN;
      if (enabled == 3) return State.DISABLED;
      if (restricted) return State.RESTRICTED;
      if (enabled == 0 || enabled == 1) return State.INSTALLED;
      return enabled == 2 || enabled == 4 ? State.RESTRICTED : State.UNKNOWN;
    }
  }

  static Record parse(Component component, Space space, String dump) {
    Fields data = new Fields();
    boolean packages = false, inRecord = false, found = false;
    int user = -1, requestIndent = -1, grantIndent = -1;
    for (String line : dump.split("\n")) {
      String field = line.trim();
      if (!packages) {
        if (field.equals("Packages:")) packages = true;
        continue;
      }
      if (field.isEmpty()) continue;
      if (!line.startsWith(" ") && field.endsWith(":") && !field.endsWith("overlay paths:")) break;
      Matcher header = HEADER.matcher(line);
      if (header.matches()) {
        inRecord = component.pkg.equals(header.group(1));
        if (inRecord && found) data.duplicate = true;
        if (inRecord) found = true;
        continue;
      }
      if (!inRecord) continue;
      int indent = line.indexOf(field);
      if (indent <= requestIndent) requestIndent = -1;
      if (indent <= grantIndent) grantIndent = -1;
      if (field.equals("requested permissions:")) { requestIndent = indent; continue; }
      if (field.equals("install permissions:") || (field.equals("runtime permissions:") && user == space.id)) {
        grantIndent = indent;
        continue;
      }
      if (requestIndent >= 0 && REQUEST.matcher(field).matches()) data.requested.add(field);
      Matcher grant = GRANT.matcher(field);
      if (grantIndent >= 0 && grant.matches()) data.granted.add(grant.group(1));
      Matcher scope = USER_STATE.matcher(field);
      if (scope.matches()) {
        user = number(scope.group(1));
        if (user != space.id) continue;
        if (data.foundUser) data.duplicate = true;
        data.foundUser = true;
        for (String token : scope.group(2).split("\\s+")) {
          if (token.startsWith("installed=")) data.installed = token.substring(10);
          if (token.startsWith("enabled=")) data.enabled = number(token.substring(8));
          if ("hidden=true".equals(token) || "suspended=true".equals(token)) data.restricted = true;
        }
      }
      if (user != -1) continue;
      Matcher flags = FLAGS.matcher(field);
      if (flags.find()) {
        for (String flag : flags.group(1).trim().split("\\s+"))
          if ("SYSTEM".equals(flag) || "UPDATED_SYSTEM_APP".equals(flag)) data.system = true;
      }
      if (field.startsWith("appId=") || field.startsWith("userId=") || field.startsWith("uid=")) {
        int id = number(field.substring(field.indexOf('=') + 1).split("\\s+")[0]);
        // Only accept an unambiguous base app ID, never a UID from another Android user.
        if (id < 0 || id >= 100000 || (data.appId != -1 && data.appId != id)) data.duplicate = true;
        data.appId = id;
      }
      if (field.startsWith("versionName=")) data.version = field.substring(12);
      if (field.startsWith("versionCode=")) {
        String code = field.substring(12).split("\\s+")[0];
        if (code.matches("[0-9]+")) data.versionCode = code;
      }
      if (field.startsWith("codePath=")) data.path = field.substring(9);
      if (field.equals("pkg=null")) data.missing = true;
    }
    return new Record(component, space, data.state(component), data);
  }

  public Outcome change(Record expected, Action action) throws Exception {
    if (!action.permits(expected)) throw new IllegalArgumentException("Invalid package state");
    Space user = spaces(run(USERS)).get(expected.space.id);
    if (user == null || !user.name.equals(expected.space.name) || !expected.unchanged(read(expected.component, user)))
      return new Outcome(false, true, false, "");
    String response = run("pm " + action.command + " --user " + user.id + " " + expected.component.pkg
      + " || echo PM_FAILED_EXIT=$?");
    if (REJECTION.matcher(response).find()) return new Outcome(false, false, true, response);
    Record after = read(expected.component, user);
    boolean ok = action.confirmed(after) && expected.samePackage(after);
    boolean known = after.installed.equals("false") || (after.installed.equals("true")
      && (after.enabled >= 0 || action == Action.REMOVE || action == Action.RESTORE));
    return new Outcome(ok, false, !ok && known, response);
  }

  private static final Pattern REJECTION = Pattern.compile(
    "(?i)failure|error:|exception|permission deni|denied|not allowed|not installed|unknown package|failed");
}
