package com.adblink.app.helper;

import org.junit.Test;

import static org.junit.Assert.*;

public class DeviceInputTest {
  @Test public void portsAreBounded() {
    assertEquals(1, DeviceInput.port("1"));
    assertEquals(65535, DeviceInput.port(" 65535 "));
    for (String invalid : new String[]{"", " ", "0", "-2", "65536", "99999999999", "abc"}) {
      assertEquals(-1, DeviceInput.port(invalid));
    }
  }

  @Test public void checkResolutionBeforeSaving() {
    assertEquals(-1, DeviceInput.number("499", 500, 65535));
    assertEquals(-1, DeviceInput.number("", 500, 65535));
    assertEquals(1080, DeviceInput.number("1080", 500, 65535));
  }

  @Test public void hostAndPortAreSeparateFields() {
    for (String host : new String[]{"192.0.2.1", "adb.local", "2001:db8::1", "[::1]", "*gateway*", "*netAddress*.21"}) {
      assertTrue(host, DeviceInput.validHost(host));
    }
    for (String invalid : new String[]{"", "192.0.2.1:5555", "[::1]:5555", "https://example.org", "foo bar"}) {
      assertFalse(invalid, DeviceInput.validHost(invalid));
    }
  }
}
