package com.adblink.app.helper;

public final class DeviceInput {
  private DeviceInput() {}

  public static int number(String value, int min, int max) {
    try {
      int n = Integer.parseInt(value.trim());
      return n >= min && n <= max ? n : -1;
    } catch (NumberFormatException ignored) {
      return -1;
    }
  }

  public static int port(String value) {
    return number(value, 1, 65535);
  }

  // Keep IPv6 literals and the existing gateway/subnet placeholders.
  public static boolean validHost(String host) {
    if (host.isEmpty() || host.matches(".*[\\s/].*")) return false;
    int colon = host.indexOf(':');
    if (colon < 0) return !host.contains("[") && !host.contains("]");
    if (host.startsWith("[") && !host.endsWith("]")) return false;
    return colon != host.lastIndexOf(':') && !host.contains("]:");
  }
}
