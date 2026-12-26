package com.adblink.app.qr;

import android.annotation.SuppressLint;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.TextureView;
import android.view.ViewGroup;

/** Preview only. The Activity owns sampling, permission and the foreground lifetime. */
@SuppressWarnings("deprecation")
public final class QrPreview implements TextureView.SurfaceTextureListener, AutoCloseable {
  private final HandlerThread thread = new HandlerThread("qr-preview");
  private final Handler worker;
  private final TextureView view;
  private final Runnable frame;
  private final Runnable error;
  private final int rotation;
  private Camera camera;
  private volatile boolean closed;
  private boolean ready;
  private long nextFrame;

  public QrPreview(TextureView view, int rotation, Runnable frame, Runnable error) {
    this.view = view;
    this.rotation = rotation;
    this.frame = frame;
    this.error = error;
    thread.start();
    worker = new Handler(thread.getLooper());
    view.setSurfaceTextureListener(this);
    if (view.isAvailable()) {
      SurfaceTexture texture = view.getSurfaceTexture();
      worker.post(() -> open(texture));
    }
  }

  @SuppressLint("MissingPermission")
  private void open(SurfaceTexture texture) {
    try {
      if (closed) return;
      if (texture == null) throw new IllegalStateException();
      Camera.CameraInfo info = new Camera.CameraInfo();
      for (int id = 0; id < Camera.getNumberOfCameras(); id++) {
        Camera.getCameraInfo(id, info);
        if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) {
          camera = Camera.open(id);
          break;
        }
      }
      if (closed) return;
      if (camera == null) throw new IllegalStateException();
      camera.setErrorCallback((code, source) -> fail());
      Camera.Parameters params = camera.getParameters();
      Camera.Size best = null;
      for (Camera.Size size : params.getSupportedPreviewSizes()) {
        if (best == null || score(size) < score(best)) best = size;
      }
      if (best == null) throw new IllegalStateException();
      params.setPreviewSize(best.width, best.height);
      if (params.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
        params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
      } else if (params.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO)) {
        params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO);
      }
      camera.setParameters(params);
      int angle = (info.orientation - rotation + 360) % 360;
      camera.setDisplayOrientation(angle);
      camera.setPreviewTexture(texture);
      camera.startPreview();
      final float aspect = angle % 180 == 0 ? (float) best.width / best.height : (float) best.height / best.width;
      view.post(() -> fit(aspect));
    } catch (Exception failed) {
      fail();
    }
  }

  private static int score(Camera.Size size) {
    return Math.abs(size.width - 960) + Math.abs(size.height - 720) + Math.abs(3 * size.width - 4 * size.height);
  }

  private void fit(float aspect) {
    if (closed) return;
    ViewGroup parent = (ViewGroup) view.getParent();
    if (parent == null) return;
    ViewGroup.LayoutParams params = view.getLayoutParams();
    params.width = Math.min(parent.getWidth(), Math.round(parent.getHeight() * aspect));
    params.height = Math.round(params.width / aspect);
    view.setLayoutParams(params);
    ready = true;
  }

  private void fail() {
    view.post(() -> { if (!closed) error.run(); });
  }

  @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
    worker.post(() -> open(texture));
  }

  @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {}

  @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
    if (!closed) error.run();
    return true;
  }

  @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {
    long now = SystemClock.uptimeMillis();
    if (!closed && ready && now >= nextFrame) {
      nextFrame = now + 150;
      frame.run();
    }
  }

  @Override public void close() {
    if (closed) return;
    closed = true;
    view.setSurfaceTextureListener(null);
    worker.post(() -> {
      if (camera != null) {
        try {
          camera.release();
        } catch (RuntimeException ignored) {
          // Camera service may have died.
        }
      }
      thread.quitSafely();
    });
  }
}
