package com.adblink.app.client.tools;

import android.os.SystemClock;
import android.widget.Toast;

import com.adblink.app.R;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.CameraRecording;
import com.adblink.app.helper.RecordingFileHelper;

/** One recording per player. Never consume a decoder's ByteBuffer position. */
public final class ScreenRecorder {
  private final Device device;
  private int codec, width, height;
  private byte[] config, aac;
  private volatile CameraRecording recording;
  private volatile long started;
  private volatile long pausedAt;
  private boolean closed;

  ScreenRecorder(Device device) { this.device = device; }

  synchronized void videoSize(int codec, int width, int height) {
    if (this.width != width || this.height != height || this.codec != codec) stop();
    this.codec = codec;
    this.width = width;
    this.height = height;
    config = null;
  }

  private static byte[] copy(ClientStream.Frame frame) {
    byte[] bytes = new byte[frame.data.remaining()];
    frame.data.duplicate().get(bytes);
    return bytes;
  }

  void video(ClientStream.Frame frame) {
    if (frame.isConfig()) {
      synchronized (this) { config = copy(frame); }
      return;
    }
    CameraRecording current = recording;
    if (current == null) return;
    try {
      if (current.write(frame)) synchronized (this) {
        if (recording == current) started = SystemClock.elapsedRealtime();
      }
    } catch (Exception failed) {
      synchronized (this) { if (recording == current) stop(); }
    }
  }

  void audio(ClientStream.Frame frame) {
    if (frame.isConfig()) {
      synchronized (this) { aac = copy(frame); }
      return;
    }
    CameraRecording current = recording;
    if (current == null) return;
    try {
      current.writeAudio(frame);
    } catch (RuntimeException failed) {
      synchronized (this) { if (recording == current) stop(); }
    }
  }

  public boolean active() { return recording != null; }

  public boolean waiting() { return active() && started == 0; }
  public boolean paused() { return pausedAt != 0; }

  public synchronized void pause(boolean pause) {
    if (!active() || waiting() || paused() == pause) return;
    recording.pause(pause);
    if (pause) pausedAt = SystemClock.elapsedRealtime();
    else {
      started += SystemClock.elapsedRealtime() - pausedAt;
      pausedAt = 0;
    }
  }

  public String elapsed() {
    long time = started;
    return RecordingFileHelper.formatElapsed(time == 0 ? 0 : ((paused() ? pausedAt : SystemClock.elapsedRealtime()) - time) / 1000);
  }

  public synchronized boolean start() {
    if (active() || closed) return false;
    if (config == null || config.length == 0) {
      Toast.makeText(AppData.applicationContext, R.string.screen_wait, Toast.LENGTH_SHORT).show();
      return false;
    }
    String filename = RecordingFileHelper.buildFileName("Screen", device.name, device.uuid.substring(0, Math.min(6, device.uuid.length())), "mp4");
    started = 0;
    pausedAt = 0;
    recording = new CameraRecording(AppData.applicationContext, filename, codec, width, height, config, aac, "Screen");
    return true;
  }

  public synchronized void stop() {
    CameraRecording done = recording;
    if (done == null) return;
    recording = null;
    pausedAt = 0;
    new Thread(() -> {
      String path = done.finish(AppData.applicationContext);
      AppData.uiHandler.post(() -> {
        String message = path == null ? AppData.applicationContext.getString(R.string.camera_record_fail)
          : AppData.applicationContext.getString(R.string.camera_saved) + path;
        Toast.makeText(AppData.applicationContext, message, Toast.LENGTH_LONG).show();
      });
    }, "screen-save").start();
  }

  synchronized void close() {
    closed = true;
    stop();
  }
}
