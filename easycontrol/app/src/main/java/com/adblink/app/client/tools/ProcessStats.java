package com.adblink.app.client.tools;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only attach CPU and graphics statistics to the exact main PID found in meminfo. */
public final class ProcessStats {
  private static final Pattern PROCESS = Pattern.compile("\\*\\* MEMINFO in pid (\\d+) \\[([^\\]]+)\\] \\*\\*");
  private static final Pattern CPU = Pattern.compile("(?m)^\\s*[+]?\\s*(\\d+(?:[.,]\\d+)?)%\\s+(\\d+)/([^:\\s]+):");
  private static final Pattern GRAPHICS = Pattern.compile("\\*\\* Graphics info for pid (\\d+) \\[([^\\]]+)\\] \\*\\*");
  public final int pid;
  public final long pss, javaHeap, nativeHeap, frames, janky;
  public final String cpu;
  public final boolean stopped;

  public static String command(String pkg) {
    if (!PackageOps.validPackage(pkg)) throw new IllegalArgumentException("Invalid package");
    return "dumpsys meminfo -s " + pkg + "; echo __CPU__; dumpsys cpuinfo | grep -F '/" + pkg + ":'; "
      + "echo __GFX__; dumpsys gfxinfo " + pkg
      + " | grep -E 'Graphics info for pid|Total frames rendered:|Janky frames:'; echo __END__";
  }

  private static long value(String text, String field) {
    Matcher match = Pattern.compile("(?m)^\\s*" + field + "\\s+([0-9,]+)").matcher(text);
    if (match.find()) {
      try { return Long.parseLong(match.group(1).replace(",", "")); }
      catch (NumberFormatException ignored) {}
    }
    return -1;
  }

  private static String section(String text, Pattern header, String pkg, int expected) {
    Matcher match = header.matcher(text);
    while (match.find()) {
      if (!pkg.equals(match.group(2)) || (expected > 0 && !match.group(1).equals(String.valueOf(expected)))) continue;
      int start = match.start();
      return text.substring(start, match.find() ? match.start() : text.length());
    }
    return "";
  }

  public ProcessStats(String pkg, String report) {
    String[] parts = report.trim().split("__(?:CPU|GFX|END)__", -1);
    if (parts.length != 4) throw new IllegalArgumentException("Incomplete report");
    String mem = section(parts[0], PROCESS, pkg, 0);
    Matcher header = PROCESS.matcher(mem);
    pid = header.find() ? Integer.parseInt(header.group(1)) : 0;
    stopped = pid == 0 && (parts[0].contains("No process found") || PROCESS.matcher(parts[0]).find());
    long total = value(mem, "TOTAL PSS:");
    pss = total >= 0 ? total : value(mem, "TOTAL:?");
    javaHeap = value(mem, "Java Heap:");
    nativeHeap = value(mem, "Native Heap:");
    String percent = null;
    Matcher usage = CPU.matcher(parts[1]);
    while (pid > 0 && usage.find()) {
      if (usage.group(2).equals(String.valueOf(pid)) && pkg.equals(usage.group(3))) percent = usage.group(1) + "%";
    }
    cpu = percent;
    String gfx = pid > 0 ? section(parts[2], GRAPHICS, pkg, pid) : "";
    frames = value(gfx, "Total frames rendered:");
    janky = value(gfx, "Janky frames:");
  }
}
