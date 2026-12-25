package com.adblink.app.client.tools;

import android.os.SystemClock;

import com.adblink.app.adb.Adb;
import com.adblink.app.buffer.BufferStream;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A single ADB channel. Coalesce UI work while continuously draining the remote output. */
public final class ConsoleStream {
  public interface Listener {
    void opened();
    void output(String text, boolean truncated);
    void ended();
  }

  private final Device device;
  private final Adb session;
  private final String command;
  private final Listener listener;
  private final Thread worker = new Thread(this::read, "adb-console");
  private final ExecutorService writer = Executors.newSingleThreadExecutor();
  private final StringBuilder pending = new StringBuilder();
  private final Runnable render = this::drain;
  private volatile BufferStream channel;
  private volatile boolean closed;
  private boolean queued, truncated;
  private long next;
  // A shared transport can outlive a disconnected profile, including while readChunk is idle.
  private final Runnable monitor = new Runnable() {
    @Override public void run() {
      if (!current()) worker.interrupt();
      else AppData.uiHandler.postDelayed(this, 1000);
    }
  };

  public ConsoleStream(Device device, Adb session, String command, Listener listener) {
    this.device = device;
    this.session = session;
    this.command = command;
    this.listener = listener;
  }

  public void start() {
    AppData.uiHandler.postDelayed(monitor, 1000);
    worker.start();
  }

  public void close() {
    closed = true;
    writer.shutdownNow();
    worker.interrupt();
    AppData.uiHandler.removeCallbacks(monitor);
    AppData.uiHandler.removeCallbacks(render);
  }

  private boolean current() { return !closed && AdbTools.current(device) == session; }

  public boolean send(String text) {
    BufferStream stream = channel;
    if (!current() || stream == null || stream.isClosed() || writer.isShutdown()) return false;
    writer.execute(() -> {
      try {
        if (!current() || stream != channel) return;
        stream.write(ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)));
      } catch (Exception failed) { worker.interrupt(); }
    });
    return true;
  }

  private void read() {
    try {
      if (!current()) return;
      BufferStream stream = session.shellCommand(command);
      channel = stream;
      if (!current()) return;
      AppData.uiHandler.post(() -> { if (current()) listener.opened(); });
      try (InputStreamReader input = new InputStreamReader(new Chunks(stream), StandardCharsets.UTF_8)) {
        char[] chars = new char[4096];
        int n;
        while (current() && (n = input.read(chars)) != -1) {
          synchronized (pending) {
            pending.append(chars, 0, n);
            if (pending.length() > 131072) {
              pending.delete(0, pending.length() - 65536);
              truncated = true;
            }
            if (!queued) {
              queued = true;
              AppData.uiHandler.postAtTime(render, Math.max(SystemClock.uptimeMillis(), next));
            }
          }
        }
      }
    } catch (IOException | InterruptedException ignored) {
      // The owner handles EOF and channel failures, but never reconnects a different transport.
    } finally {
      BufferStream stream = channel;
      channel = null;
      if (stream != null) stream.close();
      AppData.uiHandler.post(() -> {
        if (closed) return;
        AppData.uiHandler.removeCallbacks(monitor);
        AppData.uiHandler.removeCallbacks(render);
        drain();
        writer.shutdownNow();
        listener.ended();
      });
    }
  }

  private void drain() {
    if (closed) return;
    String text;
    boolean cut;
    synchronized (pending) {
      text = pending.toString();
      pending.setLength(0);
      cut = truncated;
      queued = truncated = false;
      next = SystemClock.uptimeMillis() + 160;
    }
    if (!text.isEmpty() && current()) listener.output(text, cut);
  }

  // InputStreamReader preserves UTF-8 code points split across ADB packets.
  private static final class Chunks extends InputStream {
    private final BufferStream stream;
    private ByteBuffer chunk;
    Chunks(BufferStream stream) { this.stream = stream; }

    @Override public int read(byte[] out, int start, int count) throws IOException {
      if (count == 0) return 0;
      try {
        if (chunk == null || !chunk.hasRemaining()) chunk = stream.readChunk();
      } catch (InterruptedException stopped) { throw new IOException(stopped); }
      if (chunk == null) return -1;
      int size = Math.min(count, chunk.remaining());
      chunk.get(out, start, size);
      return size;
    }

    @Override public int read() throws IOException {
      byte[] one = new byte[1];
      return read(one, 0, 1) == -1 ? -1 : one[0] & 255;
    }
  }
}
