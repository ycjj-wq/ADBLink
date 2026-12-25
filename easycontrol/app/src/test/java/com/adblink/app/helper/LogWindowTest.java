package com.adblink.app.helper;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class LogWindowTest {
  private static final String LINE = "12-25 10:13:34.629  123  456 W Link: sample";
  @Test public void filtersCombineWithoutPidOrTagSubstringMatches() {
    LogWindow logs = new LogWindow();
    logs.append("---- main\n" + LINE + "\r", false, false);
    LogWindow.Filter f = new LogWindow.Filter();
    assertEquals(1, logs.select(f).size());
    logs.append("\n" + LINE.replace("123", "1234") + "\n" + LINE.replace("Link", "Linker")
      + "\n" + LINE.replace(" W ", " D ") + "\n" + LINE.replace(" W ", " F "), false, true);
    f.query = "SaMpLe";
    f.pid = "123";
    f.tag = "Link";
    f.severity = 2;
    List<SystemLogEntry> rows = logs.select(f);
    assertEquals(2, rows.size());
    assertEquals(LINE, rows.get(0).raw);
    f.severity = 4;
    assertEquals("F", logs.select(f).get(0).level);
    f.query = "none";
    assertTrue(logs.select(f).isEmpty());
  }

  @Test public void truncationDiscardsBrokenLinesAndLimitsRetention() {
    LogWindow logs = new LogWindow();
    LogWindow.Filter f = new LogWindow.Filter();
    logs.append("unexpected", false, false);
    logs.append("fragment\nok\n", true, false);
    assertEquals("ok", logs.select(f).get(0).raw);
    for (int i = 0; i < 1800; i++) logs.append(i + "\n", false, false);
    assertEquals(1500, logs.select(f).size());
    assertEquals("300", logs.select(f).get(0).raw);
    logs.clear();
    assertTrue(logs.select(f).isEmpty());
  }
}
