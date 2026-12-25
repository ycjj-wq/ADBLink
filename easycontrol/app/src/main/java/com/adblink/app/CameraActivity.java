package com.adblink.app;

import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.Toast;

import com.adblink.app.client.decode.VideoDecode;
import com.adblink.app.client.tools.CaptureSession;
import com.adblink.app.client.tools.ClientStream;
import com.adblink.app.databinding.ActivityCameraBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.CameraRecording;
import com.adblink.app.helper.DiagnosticLogger;
import com.adblink.app.helper.RecordingFileHelper;
import com.adblink.app.helper.ViewTools;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CameraActivity extends DeviceManagerActivity implements TextureView.SurfaceTextureListener {
  private final ExecutorService captures = Executors.newSingleThreadExecutor();
  private final ExecutorService files = Executors.newSingleThreadExecutor();
  private ActivityCameraBinding ui;
  private Preview current;
  private String facing = "back";
  private int width, height;
  private long recordStart;
  private boolean visible;

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    ui = ActivityCameraBinding.inflate(getLayoutInflater());
    setContentView(ui.getRoot());
    if (!bindDevice(state)) return;
    if (state != null) facing = state.getString("facing", facing);
    ui.backButton.setOnClickListener(v -> finish());
    ui.buttonSwitch.setOnClickListener(v -> {
      facing = facing.equals("back") ? "front" : "back";
      startPreview();
    });
    ui.buttonRecord.setOnClickListener(v -> toggleRecord());
    enable(ui.buttonRecord, false);
    enable(ui.buttonSwitch, false);
    ui.textureView.setSurfaceTextureListener(this);
  }

  private static void enable(View view, boolean enabled) {
    view.setEnabled(enabled);
    view.setAlpha(enabled ? 1f : .45f);
  }

  private void startPreview() {
    stopPreview();
    SurfaceTexture texture = ui.textureView.getSurfaceTexture();
    if (!visible || texture == null || !active()) return;
    ui.cameraStatus.setText(R.string.camera_connecting);
    ui.previewCover.setVisibility(View.VISIBLE);
    current = new Preview(texture);
    current.session.start(captures);
  }

  private void stopPreview() {
    if (current != null) {
      stopRecording();
      current.session.close();
      current = null;
    }
    width = height = 0;
    enable(ui.buttonRecord, false);
    enable(ui.buttonSwitch, false);
  }

  // A queued preview cannot touch the previous decoder. Only the active preview updates the UI.
  private final class Preview implements CaptureSession.Listener {
    final CaptureSession session = new CaptureSession(device, CameraActivity.this.session, CaptureSession.MODE_CAMERA, facing, this);
    final SurfaceTexture texture;
    volatile CameraRecording recording;
    byte[] config;
    int codec;
    int generation;
    int displayedGeneration;
    int recordingGeneration;
    Surface surface;
    VideoDecode decoder;
    HandlerThread callbacks;

    Preview(SurfaceTexture texture) { this.texture = texture; }

    void post(Runnable action) {
      AppData.uiHandler.post(() -> {
        if (current == this && active()) action.run();
      });
    }

    @Override public void onVideoStarted(int id, int w, int h) throws Exception {
      if (decoder != null) onVideoStopped();
      int idForStream = ++generation;
      callbacks = new HandlerThread("camera-decoder");
      callbacks.start();
      surface = new Surface(texture);
      decoder = new VideoDecode(id, w, h, surface, new Handler(callbacks.getLooper()));
      post(() -> {
        displayedGeneration = idForStream;
        codec = id;
        width = w;
        height = h;
        fit();
        enable(ui.buttonSwitch, true);
      });
    }

    @Override public void onVideoFrame(ClientStream.Frame frame) throws Exception {
      if (frame.isConfig()) {
        byte[] bytes = new byte[frame.data.remaining()];
        frame.data.duplicate().get(bytes);
        decoder.decodeConfig(frame.data);
        post(() -> {
          config = bytes;
          if (recording == null) showResolution();
          enable(ui.buttonRecord, bytes.length > 0);
        });
        return;
      }
      CameraRecording active = recording;
      if (active != null && recordingGeneration == generation) {
        try {
          if (active.write(frame)) post(() -> {
            if (recording != active) return;
            recordStart = SystemClock.elapsedRealtime();
            timer.run();
          });
        } catch (Exception error) {
          DiagnosticLogger.record("Camera", "MP4 write: " + error);
          post(() -> { if (recording == active) stopRecording(); });
        }
      }
      decoder.decodeIn(frame.data, frame.ptsUs());
    }

    @Override public void onVideoStopped() {
      post(() -> {
        stopRecording();
        config = null;
        enable(ui.buttonRecord, false);
        ui.previewCover.setVisibility(View.VISIBLE);
        enable(ui.buttonSwitch, true);
        ui.cameraStatus.setText(R.string.camera_interrupted);
      });
      if (decoder != null) decoder.release();
      if (surface != null) surface.release();
      if (callbacks != null) callbacks.quitSafely();
      decoder = null;
      surface = null;
      callbacks = null;
    }

    @Override public void onReconnecting(int attempt) {
      post(() -> ui.cameraStatus.setText(getString(R.string.capture_reconnecting, attempt)));
    }

    @Override public void onError(String message) {
      post(() -> ui.cameraStatus.setText(R.string.camera_interrupted));
    }

    @Override public void onConnected() {}
    @Override public void onAudioStarted(int codecId) {}
    @Override public void onAudioFrame(ClientStream.Frame frame) {}
  }

  private void toggleRecord() {
    if (!active() || current == null || current.config == null) return;
    if (current.recording != null) {
      stopRecording();
      return;
    }
    String name = RecordingFileHelper.buildFileName("camera", device.name, facing, "mp4");
    current.recordingGeneration = current.displayedGeneration;
    current.recording = new CameraRecording(this, name, current.codec, width, height, current.config);
    ui.buttonRecord.setBackgroundResource(R.drawable.danger_action);
    ui.buttonRecord.setTextColor(getResources().getColor(R.color.alert));
    ui.buttonRecord.setText(R.string.camera_stop);
    ui.cameraStatus.setText(R.string.camera_wait_key);
  }

  private void stopRecording() {
    CameraRecording done = current.recording;
    if (done == null) return;
    current.recording = null;
    AppData.uiHandler.removeCallbacks(timer);
    ui.buttonRecord.setBackgroundResource(R.drawable.primary_action);
    ui.buttonRecord.setTextColor(getResources().getColor(R.color.onPrimary));
    ui.buttonRecord.setText(R.string.camera_record);
    showResolution();
    android.content.Context context = getApplicationContext();
    files.execute(() -> {
      String path = done.finish(context);
      String text = path == null ? context.getString(R.string.camera_record_fail) : context.getString(R.string.camera_saved) + path;
      AppData.uiHandler.post(() -> Toast.makeText(context, text, Toast.LENGTH_LONG).show());
    });
  }

  private final Runnable timer = new Runnable() {
    @Override public void run() {
      long seconds = (SystemClock.elapsedRealtime() - recordStart) / 1000;
      ui.cameraStatus.setText(getString(R.string.camera_recording_timer, RecordingFileHelper.formatElapsed(seconds)));
      AppData.uiHandler.postDelayed(this, 1000);
    }
  };

  private void showResolution() {
    ui.cameraStatus.setText(getString(facing.equals("back") ? R.string.camera_back_resolution : R.string.camera_front_resolution, width, height));
  }

  private void fit() {
    float w = ui.textureView.getWidth(), h = ui.textureView.getHeight();
    if (width <= 0 || height <= 0 || w <= 0 || h <= 0) return;
    float ratio = (width * h) / (height * w);
    Matrix matrix = new Matrix();
    matrix.setScale(Math.min(1f, ratio), Math.min(1f, 1f / ratio), w / 2, h / 2);
    ui.textureView.setTransform(matrix);
  }

  @Override protected void onStart() {
    super.onStart();
    visible = true;
    if (device != null && ui.textureView.isAvailable() && current == null) startPreview();
  }

  @Override protected void onStop() {
    visible = false;
    stopPreview();
    super.onStop();
  }

  @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int w, int h) {
    if (current == null) startPreview();
  }
  @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int w, int h) { fit(); }
  @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {
    if (current != null && current.config != null) ui.previewCover.setVisibility(View.GONE);
  }
  @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
    stopPreview();
    return true;
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    state.putString("facing", facing);
    super.onSaveInstanceState(state);
  }

  @Override protected void onDestroy() {
    ui.textureView.setSurfaceTextureListener(null);
    stopPreview();
    captures.shutdown();
    files.shutdown();
    super.onDestroy();
  }
}
