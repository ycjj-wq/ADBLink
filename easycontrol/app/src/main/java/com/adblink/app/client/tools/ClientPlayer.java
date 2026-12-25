package com.adblink.app.client.tools;

import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;

import java.nio.ByteBuffer;

import com.adblink.app.client.Client;
import com.adblink.app.client.decode.AudioDecode;
import com.adblink.app.client.decode.VideoDecode;

public class ClientPlayer {
  private volatile boolean isClose = false;
  private final ClientController clientController;
  private final ClientStream clientStream;
  private final Thread controlStreamInThread = new Thread(this::controlStreamIn);
  private final Thread videoStreamInThread = new Thread(this::videoStreamIn);
  private final Thread audioStreamInThread = new Thread(this::audioStreamIn);
  private Handler playHandler = null;
  private final HandlerThread playHandlerThread = new HandlerThread("adblink_play", Thread.MAX_PRIORITY);

  private static final long PACKET_FLAG_CONFIG = 1L << 62;
  private static final long PACKET_PTS_MASK = (1L << 61) - 1;

  public ClientPlayer(String uuid, ClientStream clientStream) {
    clientController = Client.getClientController(uuid);
    this.clientStream = clientStream;
    if (clientController == null) return;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      playHandlerThread.start();
      playHandler = new Handler(playHandlerThread.getLooper());
    }
    controlStreamInThread.start();
    videoStreamInThread.start();
    if (clientStream.isAudioEnabled()) audioStreamInThread.start();
  }

  // 控制通道：接收设备消息（剪切板等）
  private void controlStreamIn() {
    try {
      while (!Thread.interrupted()) {
        int type = clientStream.readByteFromControl() & 0xff;
        switch (type) {
          case ControlPacket.TYPE_PING:
            clientController.stats.pong(clientStream.readFromControl(8).getLong(), android.os.SystemClock.elapsedRealtime());
            break;
          case 0: // TYPE_CLIPBOARD
            int size = clientStream.readIntFromControl();
            if (size < 0 || size > 1024 * 1024) throw new java.io.IOException("Invalid clipboard size");
            clientController.handleAction("setClipBoard", clientStream.readFromControl(size), 0);
            break;
          case 1: // TYPE_ACK_CLIPBOARD
            clientStream.readFromControl(8);
            break;
          case 2: // TYPE_UHID_OUTPUT
            clientStream.readFromControl(2);
            int uhidSize = clientStream.readShortFromControl() & 0xffff;
            clientStream.readFromControl(uhidSize);
            break;
          default:
            throw new java.io.IOException("Unknown control message " + type);
        }
      }
    } catch (InterruptedException ignored) {
    } catch (Exception e) {
      if (!isClose) clientController.streamFailed(e);
    }
  }

  private void videoStreamIn() {
    class Playback implements VideoPackets.Receiver {
      VideoDecode decoder;
      Surface surface;

      @Override public void start(int codec, int width, int height) throws Exception {
        clientController.recorder.videoSize(codec, width, height);
        release();
        ByteBuffer dimensions = ByteBuffer.allocate(8);
        dimensions.putInt(width).putInt(height);
        dimensions.flip();
        clientController.handleAction("updateVideoSize", dimensions, 0);
        surface = new Surface(clientController.getTextureView().getSurfaceTexture());
        decoder = new VideoDecode(codec, width, height, surface, playHandler);
      }

      @Override public void frame(ClientStream.Frame frame) throws Exception {
        clientController.stats.video(frame.data.remaining(), frame.isConfig());
        clientController.recorder.video(frame);
        if ((frame.ptsAndFlags & VideoPackets.CONFIG) != 0) decoder.decodeConfig(frame.data);
        else decoder.decodeIn(frame.data, frame.ptsAndFlags & VideoPackets.PTS_MASK);
      }

      void release() {
        if (decoder != null) decoder.release();
        if (surface != null) surface.release();
        decoder = null;
        surface = null;
      }
    }
    Playback playback = new Playback();
    try {
      VideoPackets packets = clientStream.videoPackets();
      while (!isClose && !Thread.currentThread().isInterrupted()) packets.read(playback);
    } catch (Exception e) {
      if (!isClose) clientController.streamFailed(e);
    } finally {
      playback.release();
    }
  }

  // 音频通道：codec id -> 帧
  private void audioStreamIn() {
    AudioDecode audioDecode = null;
    try {
      int codecId = clientStream.readIntFromAudio();
      // 服务端无法采集音频时会写入 0 作为禁用码
      if (codecId == 0) return;
      while (!Thread.interrupted()) {
        ClientStream.Frame frame = clientStream.readFrameFromAudio();
        if (codecId == 0x00616163) clientController.recorder.audio(frame);
        if ((frame.ptsAndFlags & PACKET_FLAG_CONFIG) != 0) {
          if (audioDecode == null) audioDecode = new AudioDecode(codecId, frame.data, playHandler);
        } else if (audioDecode != null) {
          audioDecode.decodeIn(frame.data, frame.ptsAndFlags & PACKET_PTS_MASK);
        }
      }
    } catch (Exception ignored) {
    } finally {
      if (audioDecode != null) audioDecode.release();
    }
  }

  public void close() {
    if (isClose) return;
    isClose = true;
    controlStreamInThread.interrupt();
    videoStreamInThread.interrupt();
    audioStreamInThread.interrupt();
    if (playHandlerThread.isAlive()) playHandlerThread.quitSafely();
  }
}
