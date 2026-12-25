package com.genymobile.scrcpy.video;

import android.media.MediaCodec;

public class CaptureControl {

    public static final int RESET_REASON_TERMINATED = 1;
    public static final int RESET_REASON_DISPLAY_PROPERTIES_CHANGED = 1 << 1;
    public static final int RESET_REASON_CLIENT_RESET = 1 << 2;
    public static final int RESET_REASON_CLIENT_RESIZED = 1 << 3;

    private int reset = 0;

    // Current instance of MediaCodec to "interrupt" on reset
    private MediaCodec runningMediaCodec;

    private int[] pendingQuality;

    public synchronized void requestQuality(int[] quality) {
        if (quality[0] < 480 || quality[0] > 4096 || quality[1] < 1 || quality[1] > 120 || quality[2] < 1 || quality[2] > 50) {
            return;
        }
        pendingQuality = quality;
        reset(RESET_REASON_CLIENT_RESET);
    }

    synchronized int[] consumeQuality() {
        int[] quality = pendingQuality;
        pendingQuality = null;
        return quality;
    }

    public synchronized void requestSyncFrame() {
        if (runningMediaCodec == null) {
            return;
        }
        android.os.Bundle params = new android.os.Bundle();
        params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
        try {
            runningMediaCodec.setParameters(params);
        } catch (RuntimeException ignored) {
            // Some encoders only supply periodic sync samples.
        }
    }

    public synchronized boolean isResetRequested() {
        return reset != 0;
    }

    public synchronized int consumeReset() {
        int value = reset;
        reset = 0;
        return value;
    }

    public synchronized void reset(int reason) {
        assert reason != 0;
        reset |= reason;
        if (runningMediaCodec != null) {
            try {
                runningMediaCodec.signalEndOfInputStream();
            } catch (IllegalStateException e) {
                // ignore
            }
        }
    }

    public synchronized void setRunningMediaCodec(MediaCodec runningMediaCodec) {
        this.runningMediaCodec = runningMediaCodec;
    }
}
