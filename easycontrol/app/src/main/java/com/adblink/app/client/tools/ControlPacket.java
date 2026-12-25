package com.adblink.app.client.tools;

import android.view.KeyEvent;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Scrcpy v5.2 控制消息写入器（与上游 ControlMessageReader 对应）。
 */
public final class ControlPacket {

  public static final int TYPE_INJECT_KEYCODE = 0;
  public static final int TYPE_INJECT_TEXT = 1;
  public static final int TYPE_INJECT_TOUCH_EVENT = 2;
  public static final int TYPE_INJECT_SCROLL_EVENT = 3;
  public static final int TYPE_BACK_OR_SCREEN_ON = 4;
  public static final int TYPE_EXPAND_NOTIFICATION_PANEL = 5;
  public static final int TYPE_EXPAND_SETTINGS_PANEL = 6;
  public static final int TYPE_COLLAPSE_PANELS = 7;
  public static final int TYPE_GET_CLIPBOARD = 8;
  public static final int TYPE_SET_CLIPBOARD = 9;
  public static final int TYPE_SET_DISPLAY_POWER = 10;
  public static final int TYPE_ROTATE_DEVICE = 11;
  public static final int TYPE_OPEN_HARD_KEYBOARD_SETTINGS = 15;
  public static final int TYPE_START_APP = 16;
  public static final int TYPE_RESIZE_DISPLAY = 21;

  // Extensions understood by the bundled ADBLink server.
  public static final int TYPE_VIDEO_QUALITY = 128;
  public static final int TYPE_SYNC_FRAME = 129;
  public static final int TYPE_PING = 130;

  public static ByteBuffer ping(long sequence) {
    ByteBuffer packet = ByteBuffer.allocate(9);
    packet.put((byte) TYPE_PING).putLong(sequence);
    packet.flip();
    return packet;
  }

  public static ByteBuffer quality(int size, int fps, int mbps) {
    if (size < 480 || size > 4096 || fps < 1 || fps > 120 || mbps < 1 || mbps > 50)
      throw new IllegalArgumentException("Invalid encoding limits");
    ByteBuffer packet = ByteBuffer.allocate(5);
    packet.put((byte) TYPE_VIDEO_QUALITY).putShort((short) size).put((byte) fps).put((byte) mbps);
    packet.flip();
    return packet;
  }

  private static final int CLIPBOARD_TEXT_MAX_LENGTH = (1 << 18) - 14;
  private static final int INJECT_TEXT_MAX_LENGTH = 300;

  private ControlPacket() {
    // only static methods
  }

  public static ByteBuffer createInjectKeycode(int action, int keycode, int repeat, int metaState) {
    ByteBuffer byteBuffer = ByteBuffer.allocate(14);
    byteBuffer.put((byte) TYPE_INJECT_KEYCODE);
    byteBuffer.put((byte) action);
    byteBuffer.putInt(keycode);
    byteBuffer.putInt(repeat);
    byteBuffer.putInt(metaState);
    byteBuffer.flip();
    return byteBuffer;
  }

  // 按下 + 抬起组合消息（一次写入两条控制消息）
  public static ByteBuffer createKeyEvent(int keycode, int metaState) {
    ByteBuffer down = createInjectKeycode(KeyEvent.ACTION_DOWN, keycode, 0, metaState);
    ByteBuffer up = createInjectKeycode(KeyEvent.ACTION_UP, keycode, 0, metaState);
    ByteBuffer combined = ByteBuffer.allocate(down.remaining() + up.remaining());
    combined.put(down);
    combined.put(up);
    combined.flip();
    return combined;
  }

  public static ByteBuffer createInjectText(String text) {
    byte[] raw = text.getBytes(StandardCharsets.UTF_8);
    if (raw.length > INJECT_TEXT_MAX_LENGTH) return null;
    ByteBuffer byteBuffer = ByteBuffer.allocate(5 + raw.length);
    byteBuffer.put((byte) TYPE_INJECT_TEXT);
    byteBuffer.putInt(raw.length);
    byteBuffer.put(raw);
    byteBuffer.flip();
    return byteBuffer;
  }

  public static ByteBuffer scroll(int x, int y, int width, int height, float horizontal, float vertical) {
    ByteBuffer packet = ByteBuffer.allocate(21);
    packet.put((byte) TYPE_INJECT_SCROLL_EVENT).putInt(x).putInt(y).putShort((short) width).putShort((short) height);
    packet.putShort(wheel(horizontal)).putShort(wheel(vertical)).putInt(0);
    packet.flip();
    return packet;
  }

  private static short wheel(float amount) {
    return (short) Math.max(-32768, Math.min(32767, Math.round(amount * 2048)));
  }

  public static ByteBuffer createInjectTouchEvent(int action, long pointerId, int x, int y, int screenWidth, int screenHeight, float pressure,
    int actionButton, int buttons) {
    ByteBuffer byteBuffer = ByteBuffer.allocate(1 + 1 + 8 + 4 + 4 + 2 + 2 + 2 + 4 + 4);
    byteBuffer.put((byte) TYPE_INJECT_TOUCH_EVENT);
    byteBuffer.put((byte) action);
    byteBuffer.putLong(pointerId);
    byteBuffer.putInt(x);
    byteBuffer.putInt(y);
    byteBuffer.putShort((short) screenWidth);
    byteBuffer.putShort((short) screenHeight);
    byteBuffer.putShort((short) Math.round(pressure * 0xffff));
    byteBuffer.putInt(actionButton);
    byteBuffer.putInt(buttons);
    byteBuffer.flip();
    return byteBuffer;
  }

  public static ByteBuffer createSetClipboard(long sequence, String text, boolean paste) {
    byte[] raw = text.getBytes(StandardCharsets.UTF_8);
    if (raw.length > CLIPBOARD_TEXT_MAX_LENGTH) return null;
    ByteBuffer byteBuffer = ByteBuffer.allocate(1 + 8 + 1 + 4 + raw.length);
    byteBuffer.put((byte) TYPE_SET_CLIPBOARD);
    byteBuffer.putLong(sequence);
    byteBuffer.put((byte) (paste ? 1 : 0));
    byteBuffer.putInt(raw.length);
    byteBuffer.put(raw);
    byteBuffer.flip();
    return byteBuffer;
  }

  public static ByteBuffer createSetDisplayPower(boolean on) {
    ByteBuffer byteBuffer = ByteBuffer.allocate(2);
    byteBuffer.put((byte) TYPE_SET_DISPLAY_POWER);
    byteBuffer.put((byte) (on ? 1 : 0));
    byteBuffer.flip();
    return byteBuffer;
  }

  public static ByteBuffer createRotateDevice() {
    return ByteBuffer.wrap(new byte[]{(byte) TYPE_ROTATE_DEVICE});
  }

  public static ByteBuffer createBackOrScreenOn(int action) {
    ByteBuffer byteBuffer = ByteBuffer.allocate(2);
    byteBuffer.put((byte) TYPE_BACK_OR_SCREEN_ON);
    byteBuffer.put((byte) action);
    byteBuffer.flip();
    return byteBuffer;
  }

  public static ByteBuffer createResizeDisplay(int width, int height) {
    ByteBuffer byteBuffer = ByteBuffer.allocate(5);
    byteBuffer.put((byte) TYPE_RESIZE_DISPLAY);
    byteBuffer.putShort((short) width);
    byteBuffer.putShort((short) height);
    byteBuffer.flip();
    return byteBuffer;
  }

  public static ByteBuffer createStartApp(String name) {
    byte[] raw = name.getBytes(StandardCharsets.UTF_8);
    if (raw.length > 255) return null;
    ByteBuffer byteBuffer = ByteBuffer.allocate(2 + raw.length);
    byteBuffer.put((byte) TYPE_START_APP);
    byteBuffer.put((byte) raw.length);
    byteBuffer.put(raw);
    byteBuffer.flip();
    return byteBuffer;
  }
}
