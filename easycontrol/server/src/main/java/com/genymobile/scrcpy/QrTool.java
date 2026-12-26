package com.genymobile.scrcpy;

import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;

import com.adblink.protocol.QrProtocol;
import com.genymobile.scrcpy.wrappers.ClipboardManager;
import com.genymobile.scrcpy.wrappers.ServiceManager;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** One foreground operation per raw ADB stream. No image or clipboard data in argv or logs. */
public final class QrTool {
    private final DataInputStream input = new DataInputStream(new FileInputStream(FileDescriptor.in));
    private final DataOutputStream output = new DataOutputStream(new FileOutputStream(FileDescriptor.out));
    private volatile long lastPacket = SystemClock.elapsedRealtime();
    private volatile VirtualCameraOutput camera;

    public static void main(String[] args) {
        new QrTool().run(args);
    }

    private void run(String[] args) {
        Thread watchdog = new Thread(() -> {
            while (SystemClock.elapsedRealtime() - lastPacket < 15000) {
                SystemClock.sleep(1000);
            }
            closeCamera();
            System.exit(1);
        });
        watchdog.setDaemon(true);
        watchdog.start();
        try {
            Looper.prepareMainLooper();
            if (args.length == 1 && "clipboard".equals(args[0])) {
                Workarounds.apply();
                ClipboardManager clipboard = ServiceManager.getClipboardManager();
                output.writeInt(QrProtocol.READY);
                String text = new String(readPacket(input.readInt(), QrProtocol.MAX_TEXT), StandardCharsets.UTF_8);
                boolean ok = clipboard != null && clipboard.setQrText(text);
                output.writeInt(ok ? QrProtocol.DELIVERED : QrProtocol.FAILED);
            } else if (args.length == 1 && "camera".equals(args[0])) {
                if (Build.VERSION.SDK_INT < 35) {
                    output.writeInt(QrProtocol.TOO_OLD);
                } else {
                    serveCamera();
                }
            }
        } catch (IOException disconnected) {
            // EOF or an explicit zero-length frame ends the session.
        } catch (SecurityException denied) {
            report(QrProtocol.DENIED);
        } catch (Exception | LinkageError | AssertionError incompatible) {
            report(QrProtocol.FAILED);
        } finally {
            closeCamera();
            // app_process may keep Binder threads running after main returns.
            System.exit(0);
        }
    }

    private void serveCamera() throws Exception {
        VirtualCameraOutput sink = new VirtualCameraOutput();
        camera = sink;
        int status;
        try {
            status = sink.open();
        } catch (SecurityException denied) {
            throw denied;
        } catch (Exception | LinkageError incompatible) {
            status = QrProtocol.REGISTRATION_FAILED;
        }
        output.writeInt(status);
        if (status != QrProtocol.READY) return;
        while (true) {
            int length = input.readInt();
            if (length == QrProtocol.CHECK_STREAM) {
                lastPacket = SystemClock.elapsedRealtime();
                output.writeInt(sink.hasConsumer() ? QrProtocol.READY : QrProtocol.WAITING);
                continue;
            }
            byte[] jpeg = readPacket(length, QrProtocol.MAX_JPEG);
            output.writeInt(sink.post(jpeg) ? QrProtocol.DELIVERED : QrProtocol.WAITING);
        }
    }

    private byte[] readPacket(int length, int limit) throws IOException {
        if (length <= 0 || length > limit) throw new IOException();
        byte[] bytes = new byte[length];
        input.readFully(bytes);
        lastPacket = SystemClock.elapsedRealtime();
        return bytes;
    }

    private void report(int status) {
        try {
            output.writeInt(status);
        } catch (IOException ignored) {
            // Already disconnected.
        }
    }

    private void closeCamera() {
        VirtualCameraOutput sink = camera;
        if (sink != null) sink.close();
    }
}
