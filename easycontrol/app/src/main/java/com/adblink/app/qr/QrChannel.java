package com.adblink.app.qr;

import android.graphics.Bitmap;

import com.adblink.app.BuildConfig;
import com.adblink.app.adb.Adb;
import com.adblink.app.buffer.BufferStream;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.client.tools.ClientStream;
import com.adblink.app.entity.Device;
import com.adblink.protocol.QrProtocol;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** One session, one reader, one outstanding packet. Closing interrupts blocked reads. */
public final class QrChannel implements AutoCloseable {
  private final Device device;
  private final Adb session;
  private volatile BufferStream stream;
  private volatile boolean closed;
  private volatile boolean live;
  private boolean delivering;

  public QrChannel(Device device, Adb session) {
    this.device = device;
    this.session = session;
  }

  private void check() throws IOException {
    if (closed || session == null || AdbTools.current(device) != session || Thread.currentThread().isInterrupted()) {
      throw new IOException();
    }
  }

  private void exec(String command) throws Exception {
    check();
    stream = session.exec(command);
    if (closed) stream.close();
    check();
  }

  private int open(boolean camera) throws Exception {
    check();
    ClientStream.ensureServer(session, BuildConfig.ENABLE_DEBUG_FEATURE);
    exec("exec app_process -Djava.class.path=" + ClientStream.getServerName()
        + " / com.genymobile.scrcpy.QrTool " + (camera ? "camera" : "clipboard"));
    return readStatus(stream);
  }

  public int camera() throws Exception {
    int status = open(true);
    live = status == QrProtocol.READY;
    return status;
  }

  public boolean clipboard(String text) throws Exception {
    byte[] data = text.getBytes(StandardCharsets.UTF_8);
    if (data.length == 0 || data.length > QrProtocol.MAX_TEXT) throw new IOException();
    return open(false) == QrProtocol.READY && send(data) == QrProtocol.DELIVERED;
  }

  public int frame(Bitmap frame) throws Exception {
    check();
    if (!delivering) {
      ByteBuffer probe = ByteBuffer.allocate(4);
      probe.putInt(QrProtocol.CHECK_STREAM);
      probe.flip();
      stream.write(probe);
      int status = readStatus(stream);
      if (status == QrProtocol.WAITING) return status;
      if (status != QrProtocol.READY) throw new IOException();
      check();
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    if (!QrProtocol.validFrame(frame.getWidth(), frame.getHeight())
        || !frame.compress(Bitmap.CompressFormat.JPEG, 80, out) || out.size() > QrProtocol.MAX_JPEG) throw new IOException();
    int status = send(out.toByteArray());
    delivering = status == QrProtocol.DELIVERED;
    return status;
  }

  private int send(byte[] data) throws Exception {
    check();
    ByteBuffer packet = ByteBuffer.allocate(4 + data.length);
    packet.putInt(data.length).put(data);
    packet.flip();
    stream.write(packet);
    return readStatus(stream);
  }

  // readChunk drains the final response even if app_process has already exited.
  static int readStatus(BufferStream stream) throws Exception {
    int word = 0, count = 0;
    ByteBuffer chunk;
    while ((chunk = stream.readChunk()) != null) {
      while (chunk.hasRemaining()) {
        if (++count > 2048) throw new IOException();
        word = word << 8 | (chunk.get() & 255);
        if (word >= QrProtocol.READY && word <= QrProtocol.REGISTRATION_FAILED) return word;
      }
    }
    throw new IOException();
  }

  private static final class Screenshot extends ByteArrayOutputStream {
    String decode() throws IOException {
      return QrReader.screenshot(buf, count);
    }
  }

  public String screen() throws Exception {
    exec("screencap -p");
    Screenshot png = new Screenshot();
    ByteBuffer chunk;
    while ((chunk = stream.readChunk()) != null) {
      check();
      if (png.size() + chunk.remaining() > 16 * 1024 * 1024) throw new IOException();
      byte[] bytes = new byte[chunk.remaining()];
      chunk.get(bytes);
      png.write(bytes);
    }
    return png.decode();
  }

  @Override public void close() {
    closed = true;
    BufferStream current = stream;
    if (current == null || current.isClosed()) return;
    new Thread(() -> {
      try {
        if (live) {
          // Ask the peer to unregister before closing the ADB subprocess.
          current.write(ByteBuffer.allocate(4));
          for (int i = 0; i < 40 && !current.isClosed(); i++) Thread.sleep(50);
        }
      } catch (Exception ignored) {
        // EOF and the receiver idle timeout also release the camera.
      } finally {
        current.close();
      }
    }, "qr-close").start();
  }
}
