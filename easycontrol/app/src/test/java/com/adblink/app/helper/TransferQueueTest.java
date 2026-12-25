package com.adblink.app.helper;

import static com.adblink.app.helper.TransferQueue.State.*;
import static org.junit.Assert.*;

import org.junit.Test;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class TransferQueueTest implements TransferQueue.Worker {
  private final TransferQueue queue = new TransferQueue(Arrays.asList("a", "b", "c", "d"));
  private final List<Integer> executed = new ArrayList<>();
  private boolean online = true, first = true;

  public boolean connected() { return online; }
  public void changed(int index) { assertTrue(queue.count(RUNNING) <= 1); }
  public boolean execute(int index) throws Exception {
    assertEquals(RUNNING, queue.items.get(index).state);
    executed.add(index);
    if (first && index == 2) {
      queue.stop();
      throw new IOException("read failed");
    }
    return index != 1;
  }

  @Test public void retriesOnlyFailedAndUnstartedItems() {
    assertTrue(queue.start());
    assertFalse(queue.start());
    queue.run(this);
    assertEquals(Arrays.asList(0, 1, 2), executed);
    assertEquals(1, queue.count(DONE));
    assertEquals(1, queue.count(SKIPPED));
    assertEquals(1, queue.count(FAILED));
    assertEquals("read failed", queue.items.get(2).reason);
    assertEquals(WAITING, queue.items.get(3).state);
    first = false;
    assertTrue(queue.start());
    assertNull(queue.items.get(2).reason);
    queue.run(this);
    assertEquals(Arrays.asList(0, 1, 2, 2, 3), executed);
    assertEquals(3, queue.count(DONE));
    assertFalse(queue.start());
  }

  @Test public void disconnectAndStopPreventStartingAnotherTransfer() {
    online = false;
    assertTrue(queue.start());
    queue.run(this);
    online = true;
    assertTrue(queue.start());
    queue.stop();
    queue.run(this);
    assertTrue(executed.isEmpty());
    assertEquals(4, queue.count(WAITING));
  }
}
