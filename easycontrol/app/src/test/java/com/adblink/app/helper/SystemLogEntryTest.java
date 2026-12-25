package com.adblink.app.helper;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class SystemLogEntryTest {
  @Test public void separatesFieldsWithoutLosingRawText() {
    String line = "12-25 10:13:34.629  4896  4896 W adbd    : opening: /dev/usb-ffs/adb/ep0";
    List<SystemLogEntry> entries = SystemLogEntry.parse("--------- beginning of main\r\n" + line + "\r\n    at test()\n");
    assertEquals(3, entries.size());
    assertEquals("--------- beginning of main", entries.get(0).message);
    assertEquals(line, entries.get(1).raw);
    assertEquals("adbd", entries.get(1).source);
    assertEquals("W", entries.get(1).level);
    assertTrue(entries.get(1).metadata.contains("PID 4896"));
    assertEquals("opening: /dev/usb-ffs/adb/ep0", entries.get(1).message);
    assertEquals("    at test()", entries.get(2).message);
    assertTrue(SystemLogEntry.parse("").isEmpty());
  }
}
