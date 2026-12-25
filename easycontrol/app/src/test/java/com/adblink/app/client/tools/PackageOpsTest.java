package com.adblink.app.client.tools;

import static org.junit.Assert.*;

import com.adblink.app.entity.MyInterface;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class PackageOpsTest implements PackageOps.Transport {
  private final PackageOps ops = new PackageOps(this);
  private final List<String> commands = new ArrayList<>();
  private final List<byte[]> pushed = new ArrayList<>();
  private final byte[] base = {1, 2, 3}, split = {4, 5};
  private boolean failWrite, disconnect;
  private String commitReply = "Success\n";

  public boolean current() { return !disconnect || pushed.isEmpty(); }
  public String shell(String command) {
    commands.add(command);
    if (command.startsWith("pm path incomplete ")) return "package:/data/base.apk\n";
    if (command.startsWith("pm path ")) return "package:/data/split.apk\r\npackage:/data/base.apk\r\n__PATHS_END__\r\n";
    if (command.startsWith("dumpsys package ")) return " versionCode=20200 minSdk=21 targetSdk=34\r\n"
      + " versionName=2.2.0\n   firstInstallTime=2026-01-02 12:00:00\n lastUpdateTime=2026-04-04 18:00:00\n"
      + "apk_size=100\napk_size=200\n";
    if (command.equals("pm install-create -r -t")) return "Success: created install session [42]\n";
    if (command.startsWith("pm install-write ")) return failWrite
      ? "Failure [INSTALL_FAILED_INVALID_APK: bad package]" : "Success: streamed bytes\n";
    if (command.equals("pm install-commit 42")) return commitReply;
    if (command.equals("pm install-abandon 42") || command.startsWith("rm -f ")) return "";
    throw new AssertionError(command);
  }

  public void push(InputStream input, String path, MyInterface.MyFunctionInt progress) throws IOException {
    assertTrue(path.startsWith("/data/local/tmp/adblink_"));
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[2];
    int n;
    while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n);
    input.close();
    pushed.add(out.toByteArray());
  }

  public void pull(String path, OutputStream output) throws IOException {
    output.write(path.endsWith("base.apk") ? base : split);
  }

  private int count(String prefix) {
    int n = 0;
    for (String command : commands) if (command.startsWith(prefix)) n++;
    return n;
  }

  private PackageOps.Source source(byte[] bytes) { return () -> new ByteArrayInputStream(bytes); }

  @Test public void metadataAndPackageValidation() throws Exception {
    assertThrows(IOException.class, () -> ops.paths("x; reboot"));
    assertThrows(IOException.class, () -> ops.details("test.abc\nls"));
    assertTrue(commands.isEmpty());
    PackageOps.Details details = ops.details("com.adblink.app");
    assertEquals("2.2.0", details.version);
    assertEquals("20200", details.code);
    assertEquals("34", details.sdk);
    assertEquals("2026-01-02 12:00:00", details.installed);
    assertEquals("2026-04-04 18:00:00", details.updated);
    assertEquals(300, details.bytes);
    assertEquals(2, details.parts);
  }

  @Test public void rejectsTruncatedPackageList() {
    assertThrows(IOException.class, () -> ops.paths("incomplete"));
  }

  @Test public void exportRawAndRoundTripSplitArchive() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ops.export(Collections.singletonList("/data/base.apk"), out, i -> {});
    assertArrayEquals(base, out.toByteArray());
    out.reset();
    List<String> paths = ops.paths("test.one");
    assertEquals(Arrays.asList("/data/base.apk", "/data/split.apk"), paths);
    ops.export(paths, out, i -> {});
    ops.install(Collections.singletonList(source(out.toByteArray())), true, i -> {});
    assertArrayEquals(base, pushed.get(0));
    assertArrayEquals(split, pushed.get(1));
    verifyCommit();
  }

  @Test public void rawPartsShareASingleSession() throws Exception {
    ops.install(Arrays.asList(source(base), source(split)), false, i -> {});
    verifyCommit();
  }

  private void verifyCommit() {
    assertEquals(1, count("pm install-create"));
    assertEquals(1, count("pm install-write -S 3 42 part0.apk - < "));
    assertEquals(1, count("pm install-write -S 2 42 part1.apk - < "));
    assertEquals(2, count("rm -f "));
    assertEquals(1, count("pm install-commit"));
    assertEquals(0, count("pm install-abandon"));
  }

  @Test public void writeFailureCleansUpAndNeverCommits() {
    failWrite = true;
    IOException error = assertThrows(IOException.class, () ->
      ops.install(Arrays.asList(source(base), source(split)), false, i -> {}));
    assertEquals("INSTALL_FAILED_INVALID_APK", error.getMessage());
    assertEquals(1, count("rm -f "));
    assertEquals(1, count("pm install-abandon"));
    assertEquals(0, count("pm install-commit"));
  }

  @Test public void unknownCommitReplyIsNotSuccess() {
    commitReply = "";
    assertThrows(IOException.class, () -> ops.install(Collections.singletonList(source(base)), false, i -> {}));
    assertEquals(1, count("pm install-abandon"));
  }

  @Test public void sessionChangedBeforeCommit() {
    disconnect = true;
    assertThrows(IOException.class, () -> ops.install(Collections.singletonList(source(base)), false, i -> {}));
    assertEquals(1, count("pm install-abandon"));
    assertEquals(0, count("pm install-commit"));
  }

  @Test public void malformedArchivesAreAbandoned() throws Exception {
    for (String name : Arrays.asList("../base.apk", "nested/base.apk", "split.apk", "other.txt")) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      try (ZipOutputStream zip = new ZipOutputStream(out)) {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(split);
      }
      assertThrows(IOException.class, () -> ops.install(Collections.singletonList(source(out.toByteArray())), true, i -> {}));
    }
    assertEquals(4, count("pm install-abandon"));
    assertEquals(0, count("pm install-commit"));
  }
}
