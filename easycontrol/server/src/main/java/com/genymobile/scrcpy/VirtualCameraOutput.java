package com.genymobile.scrcpy;

import android.companion.virtualcamera.Format;
import android.companion.virtualcamera.IVirtualCameraCallback;
import android.companion.virtualcamera.IVirtualCameraService;
import android.companion.virtualcamera.LensFacing;
import android.companion.virtualcamera.SensorOrientation;
import android.companion.virtualcamera.SupportedStreamConfiguration;
import android.companion.virtualcamera.VirtualCameraConfiguration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Binder;
import android.os.IBinder;
import android.view.Surface;

import com.adblink.protocol.QrProtocol;
import com.genymobile.scrcpy.wrappers.ServiceManager;

/** Optional AOSP service, subject to the remote system's CREATE_VIRTUAL_DEVICE permission. */
final class VirtualCameraOutput extends IVirtualCameraCallback.Stub {
    private final IBinder token = new Binder();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private IVirtualCameraService service;
    private Surface target;
    private int currentId;
    private boolean closed;
    private volatile boolean registered;

    int open() throws Exception {
        service = IVirtualCameraService.Stub.asInterface(ServiceManager.getVirtualCameraService());
        if (service == null) return QrProtocol.UNSUPPORTED;
        SupportedStreamConfiguration stream = new SupportedStreamConfiguration();
        stream.width = 640;
        stream.height = 480;
        stream.pixelFormat = Format.RGBA_8888;
        stream.maxFps = 30;
        VirtualCameraConfiguration config = new VirtualCameraConfiguration();
        config.supportedStreamConfigs = new SupportedStreamConfiguration[] {stream};
        config.virtualCameraCallback = this;
        config.lensFacing = LensFacing.BACK;
        config.sensorOrientation = SensorOrientation.ORIENTATION_90;
        registered = service.registerCamera(token, config, 0);
        return registered ? QrProtocol.READY : QrProtocol.REGISTRATION_FAILED;
    }

    @Override public synchronized void onStreamConfigured(int id, Surface surface, int width, int height, int format) {
        if (target != null) target.release();
        currentId = id;
        target = surface;
        if (closed) onStreamClosed(id);
    }

    @Override public void onProcessCaptureRequest(int id, int frame) {
        // Frames arrive at the controller's preview rate.
    }

    @Override public synchronized void onStreamClosed(int id) {
        if (currentId == id && target != null) {
            target.release();
            target = null;
        }
    }

    synchronized boolean hasConsumer() {
        if (!service.asBinder().isBinderAlive()) throw new IllegalStateException();
        return target != null && target.isValid();
    }

    boolean post(byte[] jpeg) throws Exception {
        if (!service.asBinder().isBinderAlive()) throw new IllegalStateException();
        Surface surface;
        synchronized (this) {
            surface = target;
            if (surface == null || !surface.isValid()) return false;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
        if (!QrProtocol.validFrame(bounds.outWidth, bounds.outHeight)) throw new IllegalArgumentException();
        Bitmap image = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (image == null) throw new IllegalArgumentException();
        try {
            Canvas canvas = surface.lockCanvas(null);
            try {
                canvas.drawColor(Color.BLACK);
                canvas.translate(canvas.getWidth() / 2f, canvas.getHeight() / 2f);
                canvas.rotate(-90);
                float scale = Math.min((float) canvas.getHeight() / image.getWidth(),
                        (float) canvas.getWidth() / image.getHeight());
                canvas.scale(scale, scale);
                canvas.drawBitmap(image, -image.getWidth() / 2f, -image.getHeight() / 2f, paint);
            } finally {
                surface.unlockCanvasAndPost(canvas);
            }
            return true;
        } catch (IllegalStateException | IllegalArgumentException e) {
            synchronized (this) {
                if (target != surface) return false;
            }
            throw e;
        } finally {
            image.recycle();
        }
    }

    void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
        }
        try {
            if (registered) service.unregisterCamera(token);
        } catch (Exception ignored) {
            // The service may already have died.
        } finally {
            synchronized (this) {
                onStreamClosed(currentId);
            }
        }
    }
}
