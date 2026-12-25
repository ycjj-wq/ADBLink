package com.adblink.app.client.tools;

import android.os.SystemClock;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executor;

import com.adblink.app.adb.Adb;
import com.adblink.app.buffer.BufferStream;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.DiagnosticLogger;

/**
 * 独立采集会话：摄像头画面 / 麦克风录音。
 * 复用 Scrcpy Server 的 camera/mic 能力，被控端系统提示保持可见，不做隐藏处理。
 *
 * 针对“首帧后断开”做了三重处理：
 * 1. 采集失败自动重连（最多 3 次），并逐档回退编码器/编码格式；
 * 2. 持续读取被控端 server 的控制台输出，断开时随诊断日志带回完整服务端报错；
 * 3. 拉取 logcat 时按 server 进程 PID 取全量日志，避免被 -t 300 截断丢失关键错误。
 */
public class CaptureSession {

  public static final int MODE_CAMERA = 1;
  public static final int MODE_MIC = 2;

  private static final int MAX_ATTEMPTS = 3;
  private static final long QUICK_FAIL_MS = 6000;
  private static final long RETRY_DELAY_MS = 1500;

  public interface Listener {
    void onConnected();

    void onVideoStarted(int codecId, int width, int height) throws Exception;

    void onVideoFrame(ClientStream.Frame frame) throws Exception;

    default void onVideoStopped() {}

    void onAudioStarted(int codecId);

    void onAudioFrame(ClientStream.Frame frame);

    default void onReconnecting(int attempt) {
    }

    void onError(String message);
  }

  private volatile boolean isClose = false;
  private final Device device;
  private final int mode;
  private final String cameraFacing;
  private final Listener listener;
  private final int scid = new Random().nextInt(0x7fffffff);
  private final String socketName = String.format("scrcpy_%08x", scid);

  private final Adb adb;
  private BufferStream shell;
  private BufferStream videoStream;
  private BufferStream audioStream;
  private Thread streamThread;

  // 成功建立采集流的时间点。重连判定以"连接成功后短时间断开"为准，
  // 否则服务端 jar 推送耗时会把 startedAt 拉长，导致首帧后断开误判为非快速失败而放弃回退。
  private long connectedAt;

  // 服务端控制台输出缓存（Ln 同时输出到 stdout/stderr，经 adb shell 流返回）
  private final StringBuilder serverLog = new StringBuilder();
  private final List<String> failedAttemptLogs = new ArrayList<>();
  private Thread serverLogThread;

  public CaptureSession(Device device, Adb adb, int mode, String cameraFacing, Listener listener) {
    this.device = device;
    this.adb = adb;
    this.mode = mode;
    this.cameraFacing = cameraFacing;
    this.listener = listener;
  }

  public void start(Executor executor) {
    executor.execute(() -> {
      synchronized (this) {
        if (isClose) return;
        streamThread = Thread.currentThread();
      }
      try {
        run();
      } finally {
        synchronized (this) { streamThread = null; }
      }
    });
  }

  private void run() {
    int attempt = 0;
    while (!isClose) {
      attempt++;
      connectedAt = 0;
      long startedAt = SystemClock.elapsedRealtime();
      try {
        try {
          runOnce(attempt);
        } finally {
          if (mode == MODE_CAMERA) listener.onVideoStopped();
        }
        return;
      } catch (Throwable t) {
        if (isClose) {
          // 用户主动停止时关闭数据流会触发 BufferNew/中断异常，这是正常关闭信号，不作为错误上报
          return;
        }
        if (AdbTools.current(device) != adb) {
          fireError("Connection changed");
          return;
        }
        long now = SystemClock.elapsedRealtime();
        // 已建立采集流时，以"连接后短时间断开"作为快速失败；未建立则用尝试开始时间
        boolean quickFail = (connectedAt > 0 && now - connectedAt < QUICK_FAIL_MS)
            || (connectedAt == 0 && now - startedAt < QUICK_FAIL_MS);
        if (quickFail && attempt < MAX_ATTEMPTS && !isClose) {
          DiagnosticLogger.record("Capture", "attempt " + attempt + " failed: " + t + ", reconnecting");
          keepAttemptLog(attempt);
          fireReconnecting(attempt);
          closeStreams();
          try {
            Thread.sleep(RETRY_DELAY_MS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
          }
          continue;
        }

        String serverOutput = getServerOutput();
        StringBuilder allServerOutput = new StringBuilder();
        for (String log : failedAttemptLogs) {
          allServerOutput.append(log).append('\n');
        }
        if (serverOutput != null && !serverOutput.trim().isEmpty()) {
          allServerOutput.append("--- attempt ").append(attempt).append(" ---\n").append(serverOutput);
        }
        if (isClose) return;
        String deviceLog = readDeviceLogcat();
        if (isClose) return;
        String detail = t.toString();
        if (allServerOutput.length() > 0) {
          detail += "\n[server]\n" + allServerOutput;
        }
        if (deviceLog != null) {
          detail += "\n[logcat]\n" + deviceLog;
        }
        fireError(detail);
        return;
      } finally {
        stopServerLogReader();
        closeStreams();
      }
    }
  }

  private void checkSession() throws java.io.IOException {
    if (isClose || AdbTools.current(device) != adb) throw new java.io.IOException("Connection changed");
  }

  private void runOnce(int attempt) throws Exception {
    checkSession();
    DiagnosticLogger.record("Capture",
      "session attempt=" + attempt + " mode=" + (mode == MODE_CAMERA ? "camera" : "mic") + " build=capture-v2");
    ClientStream.ensureServer(adb, false);
    if (isClose) return;
    checkSession();
    wakeScreen();

    if (isClose) return;
    checkSession();
    shell = adb.getShell();
    StringBuilder args = new StringBuilder();
    args.append(ClientStream.SERVER_VERSION);
    args.append(" scid=").append(Integer.toHexString(scid));
    args.append(" tunnel_forward=true");
    args.append(" send_dummy_byte=true");
    args.append(" send_device_meta=true");
    args.append(" send_frame_meta=true");
    args.append(" send_stream_meta=true");
    args.append(" control=false");
    args.append(" cleanup=false");
    args.append(" power_on=true");
    args.append(" log_level=debug");
    if (mode == MODE_CAMERA) {
      args.append(" video=true");
      args.append(" audio=false");
      args.append(" max_size=1280");
      args.append(" max_fps=30");
      args.append(" video_bit_rate=4000000");
      args.append(" video_source=camera");
      // A recording started mid-stream needs a decodable sync sample promptly.
      args.append(" video_codec_options=i-frame-interval=1");
      args.append(" camera_facing=").append(cameraFacing == null ? "back" : cameraFacing);
      if (attempt == 1) {
        args.append(" video_codec=h264");
      } else if (attempt == 2) {
        // 默认编码器（高通 c2.qti.avc.encoder）在该机型上可能首帧后崩溃，先换通用 H.264 编码器
        args.append(" video_codec=h264");
        args.append(" video_encoder=c2.android.avc.encoder");
        args.append(" ignore_video_encoder_constraints=true");
      } else {
        // 再不行就换 H.265，绕开 H.264 编码链路
        args.append(" video_codec=h265");
        args.append(" ignore_video_encoder_constraints=true");
      }
    } else {
      args.append(" video=false");
      args.append(" audio=true");
      args.append(" audio_bit_rate=128000");
      args.append(" audio_source=mic");
      if (attempt == 1) {
        args.append(" audio_codec=aac");
      } else if (attempt == 2) {
        // 默认 AAC 编码器异常时切换 OPUS（客户端已支持）
        args.append(" audio_codec=opus");
      } else {
        // 最后直接推原始 PCM，完全绕开 MediaCodec 编码链路
        args.append(" audio_codec=raw");
      }
    }
    args.append(" \n");
    checkSession();
    shell.write(ByteBuffer.wrap(("exec app_process -Djava.class.path=" + ClientStream.getServerName() + " / com.genymobile.scrcpy.Server " + args).getBytes()));

    startServerLogReader();
    connectServer();
    if (isClose) return;
    fireConnected();
    if (mode == MODE_CAMERA) videoLoop();
    else audioLoop();
  }

  // 被控端息屏/锁屏时，部分机型会掐断 shell 的摄像头/麦克风访问，先尝试点亮屏幕
  private void wakeScreen() {
    try {
      adb.runAdbCmd("input keyevent 224; wm dismiss-keyguard");
    } catch (Throwable ignored) {
    }
  }

  // 持续读取被控端 server 控制台输出，断开后能带回完整报错
  private void startServerLogReader() {
    synchronized (serverLog) {
      serverLog.setLength(0);
    }
    BufferStream console = shell;
    serverLogThread = new Thread(() -> {
      try {
        ByteBuffer chunk;
        while (!Thread.currentThread().isInterrupted() && (chunk = console.readChunk()) != null) {
          byte[] bytes = new byte[chunk.remaining()];
          chunk.get(bytes);
          synchronized (serverLog) {
            serverLog.append(new String(bytes, StandardCharsets.UTF_8));
            if (serverLog.length() > 200000) {
              serverLog.delete(0, serverLog.length() - 100000);
            }
          }
        }
      } catch (Throwable ignored) {
      }
    }, "capture-server-console");
    serverLogThread.start();
  }

  private void stopServerLogReader() {
    if (serverLogThread != null) {
      serverLogThread.interrupt();
      try {
        serverLogThread.join(500);
      } catch (InterruptedException ignored) {
      }
      serverLogThread = null;
    }
  }

  // 保留失败那次的服务端控制台输出，供最终诊断时逐次查看
  private void keepAttemptLog(int attempt) {
    String output = getServerOutput();
    if (output != null && !output.trim().isEmpty()) {
      failedAttemptLogs.add("--- attempt " + attempt + " ---\n" + output);
      if (failedAttemptLogs.size() > 8) {
        failedAttemptLogs.remove(0);
      }
    }
  }

  private String getServerOutput() {
    synchronized (serverLog) {
      if (serverLog.length() > 0) {
        return serverLog.toString();
      }
    }
    return null;
  }

  // 按 server 进程 PID 拉取全量日志（该服务端以 "Device:" 行锚定 PID）；
  // 原生崩溃多发生在编解码进程，PID 日志之外再合并一次系统级 grep，避免 -t 300 截断丢关键错误。
  private String readDeviceLogcat() {
    try {
      if (adb == null || adb.isClosed()) return null;
      // 服务端进程刚退出，其错误日志/tombstone 可能尚未落盘，稍等再拉取
      Thread.sleep(400);
      String pid = adb.runAdbCmd(
        "logcat -d -t 3000 | grep 'scrcpy.*Device:' | tail -1 | tr -s ' ' | cut -d ' ' -f3").trim();
      StringBuilder merged = new StringBuilder();
      if (pid.matches("\\d+")) {
        // 关键判据：服务端进程是否还活着——活着=客户端 ADB 通道断开，死了=服务端被系统杀掉/崩溃
        String alive = adb.runAdbCmd("kill -0 " + pid + " 2>/dev/null && echo ALIVE || echo DEAD").trim();
        merged.append("server_pid=").append(pid).append(" status=").append(alive);
        String pidLog = adb.runAdbCmd("logcat -d --pid=" + pid + " | tail -400");
        if (pidLog != null && !pidLog.trim().isEmpty()) {
          merged.append('\n');
          merged.append(pidLog.trim());
        }
      }
      String broad = adb.runAdbCmd(
        "logcat -d -t 5000 | grep -E 'scrcpy|AndroidRuntime|FATAL|CameraCapture|AudioRecord|libc|DEBUG|tombstone|lowmemorykiller|CameraService|audioserver|AudioFlinger|MediaCodec|media.swcodec' | tail -250");
      if (broad != null && !broad.trim().isEmpty()) {
        if (merged.length() > 0) merged.append('\n');
        merged.append(broad.trim());
      }
      if (merged.length() > 0) {
        String output = merged.toString();
        if (output.length() > 12000) output = output.substring(output.length() - 12000);
        return output;
      }
    } catch (Throwable ignored) {
    }
    return null;
  }

  private void connectServer() throws Exception {
    int reTry = 40;
    for (int i = 0; i < reTry && !isClose; i++) {
      if (shell.isClosed() || adb.isClosed()) break;
      BufferStream stream = null;
      try {
        stream = adb.localSocketForward(socketName);
        if (mode == MODE_CAMERA) videoStream = stream;
        else audioStream = stream;
        connectedAt = SystemClock.elapsedRealtime();
        return;
      } catch (InterruptedException stopped) {
        throw stopped;
      } catch (Exception ignored) {
        // 只关闭本次失败的采集流，绝不关闭 shell（shell 是拿服务端报错的关键通道）
        if (stream != null) {
          try {
            stream.close();
          } catch (Throwable ignored2) {
          }
        }
        try {
          Thread.sleep(375);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw e;
        }
      }
    }
    throw new Exception(AppData.applicationContext.getString(com.adblink.app.R.string.toast_connect_server));
  }

  private void videoLoop() throws Exception {
    VideoPackets packets = new VideoPackets(videoStream);
    VideoPackets.Receiver receiver = new VideoPackets.Receiver() {
      @Override public void start(int codec, int width, int height) throws Exception {
        if (!isClose) listener.onVideoStarted(codec, width, height);
      }

      @Override public void frame(ClientStream.Frame frame) throws Exception {
        if (!isClose) listener.onVideoFrame(frame);
      }
    };
    while (!isClose && !Thread.currentThread().isInterrupted()) {
      checkSession();
      packets.read(receiver);
    }
  }

  private void audioLoop() throws Exception {
    audioStream.readByte(); // dummy byte（纯音频会话会发送在第一个 socket）
    audioStream.readByteArray(64); // 设备信息（纯音频会话同样发送在第一个 socket）
    int codecId = audioStream.readInt();
    if (codecId == 0) throw new Exception("audio unavailable");
    fireAudioStarted(codecId);
    while (!isClose && !Thread.currentThread().isInterrupted()) {
      checkSession();
      ClientStream.Frame frame = readAudioFrame();
      fireAudioFrame(frame);
    }
  }

  private ClientStream.Frame readAudioFrame() throws Exception {
    ByteBuffer header = audioStream.readByteArray(12);
    long ptsAndFlags = header.getLong();
    int size = header.getInt();
    if (size < 0 || size > 1024 * 1024) throw new java.io.IOException("Invalid audio packet");
    return new ClientStream.Frame(ptsAndFlags, audioStream.readByteArray(size));
  }

  private void fireConnected() {
    try {
      if (listener != null) listener.onConnected();
    } catch (Throwable ignored) {
    }
  }

  private void fireAudioStarted(int codecId) {
    try {
      if (listener != null) listener.onAudioStarted(codecId);
    } catch (Throwable ignored) {
    }
  }

  private void fireAudioFrame(ClientStream.Frame frame) {
    try {
      if (listener != null) listener.onAudioFrame(frame);
    } catch (Throwable ignored) {
    }
  }

  private void fireReconnecting(int attempt) {
    try {
      if (listener != null) listener.onReconnecting(attempt);
    } catch (Throwable ignored) {
    }
  }

  private void fireError(String message) {
    DiagnosticLogger.record("Capture", message);
    try {
      if (listener != null) listener.onError(message);
    } catch (Throwable ignored) {
    }
  }

  private void closeStreams() {
    if (videoStream != null) videoStream.close();
    if (audioStream != null) audioStream.close();
    if (shell != null) shell.close();
    videoStream = null;
    audioStream = null;
    shell = null;
  }

  public synchronized void close() {
    if (isClose) return;
    isClose = true;
    // Only the owning worker releases streams, including ones still being opened.
    if (streamThread != null) streamThread.interrupt();
  }
}
