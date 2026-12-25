package com.adblink.app.helper;

import java.util.ArrayList;
import java.util.List;

/** A queue belongs to one screen and one ADB connection. Only unfinished items may run again. */
public final class TransferQueue {
  public enum State { WAITING, RUNNING, DONE, SKIPPED, FAILED }

  public static final class Item {
    public final String name;
    public volatile State state = State.WAITING;
    public volatile String reason;
    Item(String name) { this.name = name; }
  }

  public interface Worker {
    boolean connected();
    boolean execute(int index) throws Exception;
    void changed(int index);
  }

  public final List<Item> items = new ArrayList<>();
  private volatile boolean stopping;
  private boolean running;

  public TransferQueue(List<String> labels) {
    for (String label : labels) items.add(new Item(label));
  }

  public synchronized boolean start() {
    if (running) return false;
    boolean any = false;
    for (Item item : items) {
      if (item.state == State.WAITING || item.state == State.FAILED) {
        item.state = State.WAITING;
        item.reason = null;
        any = true;
      }
    }
    stopping = false;
    running = any;
    return any;
  }

  public void stop() { stopping = true; }

  public int count(State state) {
    int result = 0;
    for (Item item : items) if (item.state == state) result++;
    return result;
  }

  public void run(Worker worker) {
    try {
      for (int i = 0; i < items.size(); i++) {
        Item item = items.get(i);
        if (item.state != State.WAITING) continue;
        if (stopping || !worker.connected()) break;
        item.state = State.RUNNING;
        worker.changed(i);
        try {
          item.state = worker.execute(i) ? State.DONE : State.SKIPPED;
        } catch (Exception failed) {
          item.reason = failed.getMessage();
          item.state = State.FAILED;
        }
        worker.changed(i);
      }
    } finally {
      synchronized (this) { running = false; }
    }
  }
}
