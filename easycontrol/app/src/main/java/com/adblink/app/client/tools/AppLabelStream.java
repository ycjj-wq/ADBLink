package com.adblink.app.client.tools;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** ADB chunks may split a record in the middle of a UTF-8 character. */
final class AppLabelStream {
  private final Set<String> packages;
  private final Map<String, String> labels = new HashMap<>();
  private final ByteArrayOutputStream line = new ByteArrayOutputStream();
  private boolean overflow;

  AppLabelStream(Set<String> packages) { this.packages = packages; }

  void read(ByteBuffer chunk) {
    while (chunk.hasRemaining()) {
      byte value = chunk.get();
      if (value == '\n') {
        if (!overflow) {
          String[] fields = new String(line.toByteArray(), StandardCharsets.UTF_8).split("\t", 3);
          if (fields.length == 3 && fields[0].equals("EASYLABEL")) add(fields[1], fields[2]);
        }
        line.reset();
        overflow = false;
      } else if (line.size() < 4096) line.write(value);
      else overflow = true;
    }
  }

  synchronized void add(String pkg, String label) {
    if (!packages.contains(pkg) || label == null) return;
    String name = label.trim();
    if (name.isEmpty() || name.equals(pkg) || name.contains("\t") || name.contains("\n") || name.contains("\r")) return;
    labels.put(pkg, name);
  }

  synchronized int size() { return labels.size(); }
  synchronized Map<String, String> snapshot() { return new HashMap<>(labels); }
}
