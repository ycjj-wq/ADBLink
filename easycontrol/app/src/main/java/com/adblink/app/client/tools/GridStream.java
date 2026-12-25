package com.adblink.app.client.tools;

import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;

import com.adblink.app.adb.Adb;
import com.adblink.app.buffer.BufferStream;
import com.adblink.app.client.decode.VideoDecode;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Random;

/** One read-only preview. Never owns the ADB connection or a regular mirror session. */
public final class GridStream implements VideoPackets.Receiver {
  public interface Listener {
    void size(int width, int height);
    void failed();
  }

  private final Device device;
  private final Adb session;
  private final Surface surface;
  private final Listener listener;
  private final Thread worker = new Thread(this::stream, "grid-video");
  private final HandlerThread codecThread = new HandlerThread("grid-codec");
  private final Runnable timeout = worker::interrupt;
  private volatile boolean closed;
  private VideoDecode decoder;
  private Handler codecHandler;

  public GridStream(Device device, Adb session, Surface surface, Listener listener) {
    this.device = device;
    this.session = session;
    this.surface = surface;
    this.listener = listener;
  }

  public void start() {
    AppData.uiHandler.postDelayed(timeout, 18000);
    worker.start();
  }

  public void firstFrame() { AppData.uiHandler.removeCallbacks(timeout); }

  public void close() {
    closed = true;
    firstFrame();
    worker.interrupt();
  }

  static String command(int id) {
    return "app_process -Djava.class.path=" + ClientStream.getServerName()
      + " / com.genymobile.scrcpy.Server " + ClientStream.SERVER_VERSION
      + " scid=" + Integer.toHexString(id) + " tunnel_forward=true video=true audio=false control=false"
      + " video_codec=h264 max_size=640 max_fps=8 video_bit_rate=650000"
      + " send_dummy_byte=true send_device_meta=true send_frame_meta=true send_stream_meta=true"
      + " power_on=false power_off_on_close=false stay_awake=false cleanup=false clipboard_autosync=false\n";
  }

  private void check() throws InterruptedException {
    if (closed || Thread.currentThread().isInterrupted() || AdbTools.current(device) != session)
      throw new InterruptedException();
  }

  private void stream() {
    BufferStream shell = null, video = null;
    try {
      check();
      ClientStream.ensureServer(session, false);
      check();
      int id = new Random().nextInt(Integer.MAX_VALUE);
      String socket = String.format(Locale.ROOT, "scrcpy_%08x", id);
      shell = session.getShell();
      shell.write(ByteBuffer.wrap(command(id).getBytes(StandardCharsets.UTF_8)));
      for (int i = 0; i < 40 && video == null; i++) {
        check();
        if (shell.isClosed()) throw new IOException("Preview server stopped");
        try { video = session.localSocketForward(socket); }
        catch (IOException notReady) { Thread.sleep(250); }
      }
      if (video == null) throw new IOException("Preview timeout");
      VideoPackets packets = new VideoPackets(video);
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        codecThread.start();
        codecHandler = new Handler(codecThread.getLooper());
      }
      while (true) {
        check();
        packets.read(this);
      }
    } catch (Exception failure) {
      if (!closed) AppData.uiHandler.post(() -> { if (!closed) listener.failed(); });
    } finally {
      firstFrame();
      if (video != null) video.close();
      if (shell != null) shell.close();
      if (decoder != null) decoder.release();
      if (codecThread.isAlive()) codecThread.quitSafely();
      surface.release();
    }
  }

  @Override public void start(int codec, int width, int height) throws Exception {
    if (decoder != null) decoder.release();
    decoder = null;
    check();
    decoder = new VideoDecode(codec, width, height, surface, codecHandler);
    AppData.uiHandler.post(() -> { if (!closed) listener.size(width, height); });
  }

  @Override public void frame(ClientStream.Frame frame) throws Exception {
    if (frame.isConfig()) decoder.decodeConfig(frame.data);
    else decoder.decodeIn(frame.data, frame.ptsUs());
  }
}
