package com.adblink.app.client.tools;

import com.adblink.app.client.tools.TelemetryOps.Action;
import com.adblink.app.client.tools.TelemetryOps.Component;
import com.adblink.app.client.tools.TelemetryOps.Outcome;
import com.adblink.app.client.tools.TelemetryOps.Record;
import com.adblink.app.client.tools.TelemetryOps.Scan;
import com.adblink.app.client.tools.TelemetryOps.State;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;
import static org.junit.Assert.*;

public class TelemetryOpsTest {
  private static final String PKG = "com.miui.analytics";
  private static final String USERS = "Users:\r\n  UserInfo{0:Owner:c13} running\r\n  UserInfo{10:Work:profile:30} running\n__USERS__\n10";
  private static final String INVENTORY = "package:android\npackage:com.miui.analytics.extra\npackage:" + PKG + "\n__PACKAGES__";
  private static final String INSTALLED = "Packages:\n  Package [" + PKG + "] (abc):\n"
    + "    userId=10081\n    codePath=/system/app/Analytics\n    versionCode=12 minSdk=28\n    versionName=1.2\n"
    + "    pkgFlags=[ SYSTEM HAS_CODE ]\n    requested permissions:\n      android.permission.INTERNET\n"
    + "      android.permission.CAMERA\n    install permissions:\n      android.permission.INTERNET: granted=true\n"
    + "    User 0: installed=true hidden=false enabled=3\n      runtime permissions:\n        android.permission.CAMERA: granted=true\n"
    + "    User 10: installed=true hidden=false enabled=0\n      runtime permissions:\n        android.permission.CAMERA: granted=false\n"
    + "Hidden system packages:\n  Package [" + PKG + "] (def):\n    User 10: installed=false enabled=0\n";
  private static final String OFF = INSTALLED.replace("User 10: installed=true hidden=false enabled=0",
    "User 10: installed=true hidden=false enabled=3");
  private static final String REMOVED = INSTALLED.replace("User 10: installed=true", "User 10: installed=false");

  private static final class Remote implements TelemetryOps.Remote {
    final List<String> commands = new ArrayList<>();
    String users = USERS, inventory = INVENTORY, dump = INSTALLED, next = OFF, reply = "Success";
    boolean current = true, drop, truncated;
    public boolean current() { return current; }
    public String shell(String command) {
      commands.add(command.replace(" || echo PM_FAILED_EXIT=$?", ""));
      if (command.equals(TelemetryOps.USERS)) return users;
      if (command.startsWith("pm list packages -u --user ")) return inventory;
      if (command.equals("dumpsys package " + PKG + " && echo __TC_END__")) {
        if (drop) current = false;
        return truncated ? dump : dump + "\n__TC_END__";
      }
      assertTrue(command.endsWith(" || echo PM_FAILED_EXIT=$?"));
      command = command.substring(0, command.indexOf(" || echo"));
      if (!command.matches("pm (disable-user|enable|uninstall|install-existing) --user 10 com\\.miui\\.analytics"))
        fail("Unexpected command " + command);
      dump = next;
      return reply;
    }
  }

  private final Remote remote = new Remote();
  private final TelemetryOps ops = new TelemetryOps(remote);
  private Record record() throws Exception { return ops.scan(null).records.get(0); }

  @Test public void exactPackageDirectoryAndUserPermissionsAreIsolated() throws Exception {
    Set<String> names = new HashSet<>();
    for (Component entry : Component.values()) {
      assertTrue(names.add(entry.pkg));
      assertTrue(PackageOps.validPackage(entry.pkg));
    }
    assertEquals(19, names.size());
    Scan scan = ops.scan(null);
    assertTrue(scan.complete);
    assertEquals(10, scan.space.id);
    assertEquals("Work:profile", scan.space.name);
    assertEquals(1, scan.records.size());
    assertEquals(1, scan.count(State.INSTALLED));
    Record item = scan.records.get(0);
    assertEquals("1.2", item.version);
    assertEquals("12", item.versionCode);
    assertEquals(2, item.requested.size());
    assertTrue(item.granted.contains("android.permission.INTERNET"));
    assertFalse(item.granted.contains("android.permission.CAMERA"));
    Record owner = ops.scan(0).records.get(0);
    assertEquals(State.DISABLED, owner.state);
    assertTrue(owner.granted.contains("android.permission.CAMERA"));
    remote.inventory = INVENTORY.replace("\npackage:" + PKG + "\n", "\n");
    assertTrue(ops.scan(null).records.isEmpty());
  }

  @Test public void refusesUnknownOrMissingSpacesAndTruncatedInventory() throws Exception {
    remote.users = USERS.replace("__USERS__\n10", "__USERS__\nError");
    assertNull(ops.scan(null).space);
    assertFalse(ops.scan(7).complete);
    assertEquals(2, remote.commands.size());
    remote.inventory = "SecurityException\n__PACKAGES__";
    assertFalse(ops.scan(10).complete);
    remote.inventory = "package:android\n";
    assertFalse(ops.scan(0).complete);
    remote.users = "permission denied";
    assertThrows(IOException.class, () -> ops.scan(0));
  }

  @Test public void unverifiedAndRestrictedPackagesStillAttemptBothActions() throws Exception {
    remote.truncated = true;
    assertEquals(State.UNKNOWN, record().state);
    remote.truncated = false;
    for (String dump : new String[]{INSTALLED.replace("SYSTEM", "NOT_SYSTEM"), INSTALLED.replace("userId=10081", "appId=1000"),
      INSTALLED.replace("pkgFlags=", "pkg=null\n    pkgFlags="), INSTALLED.replace("User 10:", "User 12:"),
      INSTALLED.replace("Package [" + PKG + "] (abc)", "Package [com.miui.analytics.extra] (abc)"),
      INSTALLED.replace("hidden=false", "hidden=true"), INSTALLED.replace("hidden=false", "suspended=true"),
      INSTALLED.replace("enabled=0", "enabled=2"), INSTALLED.replace("enabled=0", "enabled=4"),
      INSTALLED.replace("codePath=", "oldPath="), "Permission Denial"}) {
      remote.dump = dump;
      Record r = record();
      assertTrue(r.state == State.UNKNOWN || r.state == State.RESTRICTED);
      remote.next = dump;
      remote.reply = "Failure [USER_RESTRICTED]";
      for (Action action : new Action[]{Action.DISABLE, Action.REMOVE}) {
        Outcome result = ops.change(r, action);
        assertEquals("pm " + action.command + " --user 10 " + PKG, remote.commands.get(remote.commands.size() - 1));
        assertTrue(result.rejected);
        assertFalse(result.success);
        assertEquals(remote.reply, result.response);
      }
    }
  }

  @Test public void restrictedComponentsCanBeDisabledAndRestored() throws Exception {
    remote.dump = INSTALLED.replace("hidden=false", "hidden=true");
    remote.next = OFF.replace("hidden=false", "hidden=true");
    assertTrue(ops.change(record(), Action.DISABLE).success);
    assertEquals(State.DISABLED, record().state);
    remote.next = REMOVED.replace("hidden=false", "hidden=true");
    assertTrue(ops.change(record(), Action.REMOVE).success);
    assertEquals(State.REMOVED, record().state);
    remote.next = INSTALLED.replace("hidden=false", "hidden=true");
    assertTrue(ops.change(record(), Action.RESTORE).success);
    assertEquals(State.RESTRICTED, record().state);
  }

  @Test public void unavailableMetadataDoesNotBlockOrFalselyConfirm() throws Exception {
    Record initial = record();
    remote.truncated = true;
    Outcome unknown = ops.change(initial, Action.DISABLE);
    assertTrue(remote.commands.contains("pm disable-user --user 10 " + PKG));
    assertFalse(unknown.success);
    assertFalse(unknown.rejected);
    remote.reply = "PM_FAILED_EXIT=1";
    assertTrue(ops.change(record(), Action.REMOVE).rejected);
    remote.truncated = false;
    remote.dump = OFF.replace("pkgFlags=", "unrecognized=");
    assertEquals(State.UNKNOWN, record().state);
    assertTrue(Action.ENABLE.permits(record()));
    remote.dump = REMOVED.replace("pkgFlags=", "unrecognized=");
    assertTrue(Action.RESTORE.permits(record()));
  }

  @Test public void acceptsBaseUidButRejectsConflictingOrUserScopedIdentity() throws Exception {
    remote.dump = INSTALLED.replace("userId=10081", "uid=10081").replace("  Package [", "    Package [");
    assertEquals(State.INSTALLED, record().state);
    remote.dump = INSTALLED.replace("userId=10081", "uid=1010081");
    assertEquals(State.UNKNOWN, record().state);
    remote.dump = INSTALLED.replace("userId=10081", "appId=10081\n    uid=1000");
    assertEquals(State.UNKNOWN, record().state);
  }

  @Test public void canDisableEnableRemoveAndRestoreOnlyForChosenSpace() throws Exception {
    assertTrue(ops.change(record(), Action.DISABLE).success);
    assertEquals(State.DISABLED, record().state);
    remote.next = INSTALLED.replace("enabled=0", "enabled=1");
    assertTrue(ops.change(record(), Action.ENABLE).success);
    remote.next = REMOVED;
    assertTrue(ops.change(record(), Action.REMOVE).success);
    assertEquals(State.REMOVED, record().state);
    remote.next = INSTALLED;
    assertTrue(ops.change(record(), Action.RESTORE).success);
    for (String action : new String[]{"disable-user", "enable", "uninstall", "install-existing"})
      assertTrue(remote.commands.contains("pm " + action + " --user 10 " + PKG));
  }

  @Test public void commandResponseAloneCannotConfirmChange() throws Exception {
    remote.next = INSTALLED;
    assertFalse(ops.change(record(), Action.REMOVE).success);
    remote.reply = "Failure [DELETE_FAILED_USER_RESTRICTED]";
    Outcome result = ops.change(record(), Action.REMOVE);
    assertFalse(result.success);
    assertEquals(remote.reply, result.response);
    remote.next = REMOVED;
    assertFalse(ops.change(record(), Action.REMOVE).success);
    remote.reply = "Success";
    remote.dump = INSTALLED;
    remote.next = "Unable to find package: " + PKG;
    assertFalse(ops.change(record(), Action.REMOVE).success);
  }

  @Test public void profileChangeOrTransportReplacementPreventsWrite() throws Exception {
    Record initial = record();
    for (String replacement : new String[]{OFF, REMOVED, INSTALLED.replace("versionCode=12", "versionCode=13"),
      INSTALLED.replace("/system/app", "/product/app"), INSTALLED.replace("10081","11082")}) {
      remote.dump = replacement;
      assertTrue(ops.change(initial, Action.REMOVE).changed);
    }
    remote.dump = INSTALLED;
    remote.users = USERS.replace("Work:profile", "New user");
    assertTrue(ops.change(initial, Action.REMOVE).changed);
    remote.users = USERS;
    remote.drop = true;
    assertThrows(InterruptedException.class, () -> ops.change(initial, Action.REMOVE));
    for (String cmd : remote.commands) assertFalse(cmd.startsWith("pm uninstall"));
  }
}
