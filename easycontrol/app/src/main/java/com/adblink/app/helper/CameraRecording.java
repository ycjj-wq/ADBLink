package com.adblink.app.helper;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import com.adblink.app.client.tools.ClientStream;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/** A single MP4. Writes run on the capture thread, finalization on a file worker. */
public final class CameraRecording {
  private final File file;
  private final MediaFormat format;
  private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
  private MediaMuxer muxer;
  private int track;
  private final byte[] aac;
  private int audioTrack = -1;
  private long lastAudioPts = -1;
  private final String folder;
  private long firstPts = -1;
  private long lastPts = -1;
  private boolean paused;
  private boolean resumeAtSync;
  private boolean started;
  private boolean finished;
  private boolean failed;

  public CameraRecording(Context context, String name, int codec, int width, int height, byte[] config) {
    this(context, name, codec, width, height, config, null, "Camera");
  }

  public CameraRecording(Context context, String name, int codec, int width, int height, byte[] config,
                         byte[] aac, String folder) {
    this.aac = aac;
    this.folder = folder;
    File root = context.getExternalFilesDir(null);
    file = new File(new File(root != null ? root : context.getFilesDir(), "ADBLink"), name);
    boolean hevc = codec == 0x68323635;
    format = MediaFormat.createVideoFormat(hevc ? MediaFormat.MIMETYPE_VIDEO_HEVC : MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
    int split = hevc ? -1 : ppsOffset(config);
    if (split > 0) {
      format.setByteBuffer("csd-0", ByteBuffer.wrap(config, 0, split).slice());
      format.setByteBuffer("csd-1", ByteBuffer.wrap(config, split, config.length - split).slice());
    } else {
      format.setByteBuffer("csd-0", ByteBuffer.wrap(config));
    }
  }

  static int ppsOffset(byte[] data) {
    for (int i = 2; i + 1 < data.length; i++) {
      if (data[i] == 1 && data[i-1] == 0 && data[i-2] == 0 && (data[i+1] & 31) == 8) {
        return i > 2 && data[i-3] == 0 ? i - 3 : i - 2;
      }
    }
    return -1;
  }

  public synchronized void pause(boolean pause) {
    if (paused == pause) return;
    paused = pause;
    if (!pause) resumeAtSync = started;
  }

  /** Returns true only for the first sample actually written. */
  public synchronized boolean write(ClientStream.Frame frame) throws IOException {
    if (paused || finished || failed || frame.isConfig() || !frame.data.hasRemaining()) return false;
    boolean first = !started;
    if ((first || resumeAtSync) && !frame.isKeyFrame()) return false;
    if (resumeAtSync) {
      // Remove the pause from both timelines, preserving audio/video order.
      firstPts = frame.ptsUs() - Math.max(lastPts, lastAudioPts) - 1;
      resumeAtSync = false;
    }
    try {
      if (first) {
        File dir = file.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create recording folder");
        muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        track = muxer.addTrack(format);
        if (aac != null) {
          MediaFormat sound = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48000, 2);
          sound.setByteBuffer("csd-0", ByteBuffer.wrap(aac));
          audioTrack = muxer.addTrack(sound);
        }
        muxer.start();
        started = true;
        firstPts = frame.ptsUs();
      }
      lastPts = Math.max(lastPts + 1, frame.ptsUs() - firstPts);
      ByteBuffer data = frame.data.duplicate();
      info.set(data.position(), data.remaining(), lastPts, frame.isKeyFrame() ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
      muxer.writeSampleData(track, data, info);
      return first;
    } catch (IOException | RuntimeException error) {
      failed = true;
      throw error;
    }
  }

  public synchronized void writeAudio(ClientStream.Frame frame) {
    if (paused || resumeAtSync || !started || finished || failed || audioTrack < 0 || frame.isConfig() || !frame.data.hasRemaining()) return;
    long pts = frame.ptsUs() - firstPts;
    if (pts <= lastAudioPts) return;
    ByteBuffer data = frame.data.duplicate();
    info.set(data.position(), data.remaining(), pts, 0);
    muxer.writeSampleData(audioTrack, data, info);
    lastAudioPts = pts;
  }

  public String finish(Context context) {
    synchronized (this) {
      if (finished) return null;
      finished = true;
      try {
        if (started) muxer.stop();
      } catch (RuntimeException error) {
        failed = true;
        DiagnosticLogger.record("Camera", "MP4 stop: " + error);
      } finally {
        if (muxer != null) {
          try { muxer.release(); } catch (RuntimeException error) { failed = true; }
        }
      }
      if (!started || failed || file.length() == 0) {
        if (muxer != null) file.delete();
        return null;
      }
    }
    String saved = RecordingFileHelper.publishToDownloads(context, file, file.getName(), "video/mp4", folder);
    return saved != null ? saved : file.getAbsolutePath();
  }
}
