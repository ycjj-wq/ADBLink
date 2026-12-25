package com.adblink.app.helper;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class LogWindow {
  private final ArrayDeque<SystemLogEntry> entries = new ArrayDeque<>();
  private int length;
  private String partial = "";
  private boolean skipping;

  public void clear() {
    entries.clear();
    length = 0;
    partial = "";
    skipping = false;
  }

  public void append(String text, boolean cut, boolean eof) {
    if (cut) {
      skipping = true;
      partial = "";
    }
    if (skipping) {
      int end = text.indexOf('\n');
      if (end < 0) return;
      text = text.substring(end + 1);
      skipping = false;
    }
    String block = partial + text;
    int boundary = eof ? block.length() : block.lastIndexOf('\n') + 1;
    partial = block.substring(boundary);
    if (partial.length() > 32768) {
      partial = "";
      skipping = true;
    }
    for (SystemLogEntry line : SystemLogEntry.parse(block.substring(0, boundary))) {
      entries.addLast(line);
      length += line.raw.length();
      while (entries.size() > 1500 || length > 524288) length -= entries.removeFirst().raw.length();
    }
  }

  public static final class Filter {
    public String query = "", pid = "", tag = "";
    public int severity;

    public boolean applied() { return severity != 0 || !query.isEmpty() || !pid.isEmpty() || !tag.isEmpty(); }
  }

  public List<SystemLogEntry> select(Filter filter) {
    List<SystemLogEntry> rows = new ArrayList<>();
    String needle = filter.query.toLowerCase(Locale.ROOT);
    for (SystemLogEntry row : entries) {
      if (!filter.pid.isEmpty() && !filter.pid.equals(row.pid)) continue;
      if (!filter.tag.isEmpty() && !filter.tag.equals(row.source)) continue;
      if (filter.severity != 0 && (row.level.isEmpty() || " IWEFA".indexOf(row.level) < filter.severity)) continue;
      if (needle.isEmpty() || row.raw.toLowerCase(Locale.ROOT).contains(needle)) rows.add(row);
    }
    return rows;
  }
}
