package com.adblink.app.client.tools;

import org.junit.Test;
import static org.junit.Assert.*;

public class ProcessStatsTest {
  @Test public void onlyMainProcessCountersAreMatched() {
    ProcessStats s = new ProcessStats("test.one",
      "** MEMINFO in pid 25 [test.one:extra] **\nTOTAL PSS: 100\n"
      + "** MEMINFO in pid 23 [test.one] **\n Java Heap: 1,000\n Native Heap: 300\n TOTAL PSS: 2,048 TOTAL RSS: 12345\n"
      + "__CPU__\n 18% 25/test.one:extra: 17% user\n 4.1% 23/test.one: 4% user\n"
      + "__GFX__\n** Graphics info for pid 23 [test.one] **\nTotal frames rendered: 99\nJanky frames: 4 (4.04%)\n"
      + "** Graphics info for pid 25 [test.one:extra] **\nTotal frames rendered: 16\n__END__");
    assertEquals(23, s.pid);
    assertEquals(2048, s.pss);
    assertEquals(1000, s.javaHeap);
    assertEquals(300, s.nativeHeap);
    assertEquals("4.1%", s.cpu);
    assertEquals(99, s.frames);
    assertEquals(4, s.janky);
  }

  @Test public void counterGapsNeverShowZeroOrOtherProcesses() {
    ProcessStats s = new ProcessStats("test.one", "** MEMINFO in pid 1 [test.one] **\n TOTAL: 512\n"
      + "__CPU__\n 1% 21/test.one: system\n__GFX__\n** Graphics info for pid 2 [test.one] **\nTotal frames rendered: 15\n__END__");
    assertEquals(512, s.pss);
    assertNull(s.cpu);
    assertEquals(-1, s.nativeHeap);
    assertEquals(-1, s.frames);
    assertTrue(new ProcessStats("test.one", "No process found for: test.one\n__CPU__\n__GFX__\n__END__").stopped);
    assertFalse(new ProcessStats("test.one", "Permission denied\n__CPU__\n__GFX__\n__END__").stopped);
    assertThrows(IllegalArgumentException.class, () -> new ProcessStats("test.one", "partial"));
    assertThrows(IllegalArgumentException.class, () -> ProcessStats.command("test.one; echo bad"));
  }
}
