package com.adblink.protocol;

/** Raw ADB exec stream. Status words and payload lengths are big-endian. */
public final class QrProtocol {
    private QrProtocol() {}

    public static final String CLIP_LABEL = "ADBLink.QR";
    public static final int READY = 0x51520101;
    public static final int UNSUPPORTED = 0x51520102;
    public static final int DENIED = 0x51520103;
    public static final int FAILED = 0x51520104;
    public static final int WAITING = 0x51520105;
    public static final int DELIVERED = 0x51520106;
    public static final int TOO_OLD = 0x51520107;
    public static final int REGISTRATION_FAILED = 0x51520108;
    // A control packet with no image data, distinct from a zero-length stop.
    public static final int CHECK_STREAM = -1;
    public static final int MAX_TEXT = 16384;
    public static final int MAX_JPEG = 512 * 1024;
    public static final int MAX_SIDE = 640;

    public static boolean validFrame(int width, int height) {
        return width > 0 && height > 0 && width <= MAX_SIDE && height <= MAX_SIDE;
    }
}
