package com.adblink.app.helper;

import android.content.Context;

import com.adblink.app.entity.AppData;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/** Local diagnostic history. Limit both disk growth and the text rendered after a long upgrade gap. */
public final class DiagnosticLogger {
  private static final int MAX_LOGS = 500;
  private static final int TAIL_BYTES = 256 * 1024;
  private static final Pattern ENTRY = Pattern.compile("(?m)(?=^\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3} \\[)");
  private static final String FILE_NAME = "diagnostic_log.txt";

  private DiagnosticLogger() {}

  public static synchronized void record(String module, String message) {
    Context context = AppData.applicationContext;
    if (context == null) return;
    if (message != null && message.length() > 16384) message = message.substring(0, 16384) + "…";
    String time = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(new Date());
    byte[] line = (time + " [" + module + "] " + message + "\n").getBytes(StandardCharsets.UTF_8);
    File file = new File(context.getFilesDir(), FILE_NAME);
    try {
      boolean rotate = file.length() + line.length > TAIL_BYTES * 2;
      String keep = rotate ? tail(file) : null;
      try (FileOutputStream stream = new FileOutputStream(file, !rotate)) {
        if (keep != null) stream.write(keep.getBytes(StandardCharsets.UTF_8));
        stream.write(line);
      }
    } catch (IOException ignored) {}
  }

  private static String tail(File file) throws IOException {
    try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
      int count = (int) Math.min(input.length(), TAIL_BYTES);
      long offset = input.length() - count;
      input.seek(offset);
      byte[] bytes = new byte[count];
      input.readFully(bytes);
      String text = new String(bytes, StandardCharsets.UTF_8);
      if (offset == 0) return text;
      java.util.regex.Matcher start = ENTRY.matcher(text);
      return start.find() ? text.substring(start.start()) : "";
    }
  }

  public static synchronized ArrayList<String> getLogs() {
    ArrayList<String> logs = new ArrayList<>();
    Context context = AppData.applicationContext;
    if (context == null) return logs;
    File file = new File(context.getFilesDir(), FILE_NAME);
    if (!file.isFile()) return logs;
    try {
      String[] entries = ENTRY.split(tail(file));
      for (int i = entries.length - 1; i >= 0 && logs.size() < MAX_LOGS; i--) {
        String entry = entries[i].trim();
        if (!entry.isEmpty()) logs.add(entry);
      }
    } catch (IOException ignored) {}
    return logs;
  }

  public static synchronized void clear() {
    Context context = AppData.applicationContext;
    if (context == null) return;
    new File(context.getFilesDir(), FILE_NAME).delete();
    new File(context.getFilesDir(), "crash_log.txt").delete(); // Older versions also kept a second copy.
  }
}
