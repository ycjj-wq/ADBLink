package com.adblink.app.client.tools;

import java.nio.ByteBuffer;
import java.util.Random;

import com.adblink.app.BuildConfig;
import com.adblink.app.R;
import com.adblink.app.adb.Adb;
import com.adblink.app.buffer.BufferStream;
import com.adblink.app.client.decode.DecodecTools;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.entity.MyInterface;
import com.adblink.app.helper.PublicTools;

public class ClientStream {
  static final String SERVER_VERSION = "5.2";

  public static class Frame {
    public final long ptsAndFlags;
    public final ByteBuffer data;

    public Frame(long ptsAndFlags, ByteBuffer data) {
      this.ptsAndFlags = ptsAndFlags;
      this.data = data;
    }

    public boolean isConfig() { return (ptsAndFlags & VideoPackets.CONFIG) != 0; }
    public boolean isKeyFrame() { return (ptsAndFlags & VideoPackets.KEY_FRAME) != 0; }
    public long ptsUs() { return ptsAndFlags & VideoPackets.PTS_MASK; }
  }

  private volatile boolean isClose;
  private final Device device;
  private Adb adb;
  private BufferStream videoStream;
  private BufferStream audioStream;
  private BufferStream controlStream;
  private BufferStream shell;
  private Thread connectThread = null;

  private final int scid;
  private final String socketName;
  private final boolean audioEnabled;
  private static final boolean supportH265 = DecodecTools.isSupportH265();
  private static final String serverName = "/data/local/tmp/adblink_server_" + BuildConfig.APPLICATION_ID + "_" + BuildConfig.VERSION_CODE + ".jar";
  private static final int timeoutDelay = 1000 * 15;

  public static String getServerName() {
    return serverName;
  }

  // 确保被控端存在 Scrcpy Server（force=true 时强制重新推送，用于调试版本）
  public static void ensureServer(Adb adb, boolean force) throws Exception {
    if (force || !adb.runAdbCmd("ls " + serverName + " 2>/dev/null").trim().equals(serverName)) {
      // An interrupted upload must never be treated as a cached, executable server.
      String staging = serverName + "." + java.util.UUID.randomUUID() + ".part";
      try {
        adb.pushFile(AppData.applicationContext.getResources().openRawResource(R.raw.adblink_server), staging, null);
        if (!"ok".equals(adb.runAdbCmd("mv -f " + staging + " " + serverName + " && echo ok").trim())) {
          throw new java.io.IOException("Could not install the mirroring server");
        }
      } catch (Exception failed) {
        if (!(failed instanceof InterruptedException) && !adb.isClosed()) {
          try { adb.runAdbCmd("rm -f " + staging); } catch (Exception ignored) {}
        }
        throw failed;
      }
    }
  }

  public ClientStream(Device device, Adb expected, MyInterface.MyFunctionBoolean handle) {
    this.device = device;
    this.audioEnabled = device.isAudio;
    this.scid = new Random().nextInt(0x7fffffff);
    this.socketName = String.format("scrcpy_%08x", scid);
    final java.util.concurrent.atomic.AtomicBoolean completed = new java.util.concurrent.atomic.AtomicBoolean();
    // 超时
    Thread timeOutThread = new Thread(() -> {
      try {
        Thread.sleep(timeoutDelay);
        if (!completed.compareAndSet(false, true)) return;
        PublicTools.logToast("stream", AppData.applicationContext.getString(R.string.toast_timeout), true);
        handle.run(false);
        if (connectThread != null) connectThread.interrupt();
      } catch (InterruptedException ignored) {
      }
    });
    // 连接
    connectThread = new Thread(() -> {
      try {
        adb = expected == null ? AdbTools.connectADB(device) : expected;
        if (AdbTools.current(device) != adb) throw new java.io.IOException("Connection changed");
        if (completed.get()) return;
        startServer();
        connectServer();
        if (completed.compareAndSet(false, true)) handle.run(true);
        else close();
      } catch (Exception e) {
        close();
        if (completed.compareAndSet(false, true)) {
          PublicTools.logToast("stream", e.toString(), true);
          handle.run(false);
        }
      } finally {
        timeOutThread.interrupt();
      }
    });
    connectThread.start();
    timeOutThread.start();
  }

  // 启动 Scrcpy v5.2 Server
  private void startServer() throws Exception {
    ensureServer(adb, BuildConfig.ENABLE_DEBUG_FEATURE);
    if (Thread.currentThread().isInterrupted() || AdbTools.current(device) != adb) throw new java.io.IOException("Connection changed");
    shell = adb.getShell();
    String videoCodec = (device.useH265 && supportH265) ? "h265" : "h264";
    // AAC can be muxed directly into an MP4 without transcoding on the controller.
    String audioCodec = "aac";
    StringBuilder args = new StringBuilder();
    args.append(ClientStream.SERVER_VERSION);
    args.append(" scid=").append(Integer.toHexString(scid));
    args.append(" tunnel_forward=true");
    args.append(" video=true");
    args.append(" audio=").append(audioEnabled);
    args.append(" control=true");
    args.append(" send_dummy_byte=true");
    args.append(" send_device_meta=true");
    args.append(" send_frame_meta=true");
    args.append(" send_stream_meta=true");
    args.append(" video_codec=").append(videoCodec);
    args.append(" audio_codec=").append(audioCodec);
    args.append(" max_size=").append(device.maxSize);
    args.append(" max_fps=").append(device.maxFps);
    args.append(" video_bit_rate=").append(device.maxVideoBit * 1000000);
    args.append(" audio_bit_rate=128000");
    boolean stayAwake = !device.isTempDevice() && device.keepWakeOnRunning;
    args.append(" stay_awake=").append(stayAwake);
    args.append(" screen_off_timeout=").append(stayAwake ? 600000000 : -1);
    args.append(" clipboard_autosync=").append(device.listenClip);
    args.append(" cleanup=true");
    args.append(" power_off_on_close=").append(!device.isTempDevice() && device.lockOnClose);
    args.append(" power_on=").append(device.wakeOnConnect);
    if (!device.startApp.isEmpty()) {
      args.append(" vd_name=ADBLink vd_desktop_mode=false");
      args.append(" new_display=").append(device.customResolutionWidth).append("x").append(device.customResolutionHeight);
    }
    args.append(" \n");
    shell.write(ByteBuffer.wrap(("app_process -Djava.class.path=" + serverName + " / com.genymobile.scrcpy.Server " + args).getBytes()));
  }

  // 连接 Server：先视频、再音频、最后控制（与上游 DesktopConnection.accept 顺序一致）
  private void connectServer() throws Exception {
    int reTry = 40;
    int reTryTime = timeoutDelay / reTry;
    for (int i = 0; i < reTry; i++) {
      try {
        videoStream = adb.localSocketForward(socketName);
        if (audioEnabled) audioStream = adb.localSocketForward(socketName);
        controlStream = adb.localSocketForward(socketName);
        return;
      } catch (InterruptedException stopped) {
        throw stopped;
      } catch (Exception ignored) {
        closeStreams();
        Thread.sleep(reTryTime);
      }
    }
    throw new Exception(AppData.applicationContext.getString(R.string.toast_connect_server));
  }

  public boolean isAudioEnabled() {
    return audioEnabled;
  }

  public String runShell(String cmd) throws Exception {
    return adb.runAdbCmd(cmd);
  }

  VideoPackets videoPackets() throws Exception {
    return new VideoPackets(videoStream);
  }

  public int readIntFromAudio() throws Exception {
    return audioStream.readInt();
  }

  public Frame readFrameFromAudio() throws Exception {
    ByteBuffer header = audioStream.readByteArray(12);
    long ptsAndFlags = header.getLong();
    int size = header.getInt();
    if (size < 0 || size > 1024 * 1024) throw new java.io.IOException("Invalid audio packet");
    return new Frame(ptsAndFlags, audioStream.readByteArray(size));
  }

  public void writeToControl(ByteBuffer byteBuffer) throws Exception {
    controlStream.write(byteBuffer);
  }

  public byte readByteFromControl() throws Exception {
    return controlStream.readByte();
  }

  public short readShortFromControl() throws Exception {
    return controlStream.readShort();
  }

  public int readIntFromControl() throws Exception {
    return controlStream.readInt();
  }

  public ByteBuffer readFromControl(int size) throws Exception {
    return controlStream.readByteArray(size);
  }

  public boolean uses(Adb session) { return session != null && adb == session; }

  public boolean isDisconnected() {
    BufferStream video = videoStream, control = controlStream;
    return isClose || adb == null || adb.isClosed() || video == null || video.isClosed()
      || control == null || control.isClosed();
  }

  private void closeStreams() {
    if (videoStream != null) videoStream.close();
    if (audioStream != null) audioStream.close();
    if (controlStream != null) controlStream.close();
    videoStream = null;
    audioStream = null;
    controlStream = null;
  }

  public synchronized void close() {
    if (isClose) return;
    isClose = true;
    closeStreams();
    if (shell != null) {
      shell.close();
      PublicTools.logToast("server", new String(shell.readByteArrayBeforeClose().array()), false);
    }
  }
}
