package com.adblink.app.helper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A logcat threadtime record. Keep the original text for inspection and copying. */
public final class SystemLogEntry {
  private static final Pattern THREADTIME = Pattern.compile(
    "^(\\d{2}-\\d{2} +\\d{2}:\\d{2}:\\d{2}\\.\\d+)\\s+(\\d+)\\s+(\\d+)\\s+([VDIWEFAS])\\s+([^:]*): ?(.*)$");

  public final String raw;
  public final String metadata;
  public final String pid;
  public final String level;
  public final String source;
  public final String message;

  private SystemLogEntry(String line) {
    raw = line;
    Matcher match = THREADTIME.matcher(line);
    if (match.matches()) {
      pid = match.group(2);
      metadata = match.group(1) + "   ·   PID " + match.group(2) + "   TID " + match.group(3);
      level = match.group(4);
      source = match.group(5).trim();
      message = match.group(6);
    } else {
      pid = metadata = level = source = "";
      message = line;
    }
  }

  public static List<SystemLogEntry> parse(String text) {
    List<SystemLogEntry> rows = new ArrayList<>();
    for (String line : text.split("\\r*\\n")) {
      if (!line.isEmpty()) rows.add(new SystemLogEntry(line));
    }
    return rows;
  }
}
