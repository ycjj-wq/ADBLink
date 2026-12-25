package com.adblink.app.client.tools;

import com.adblink.app.buffer.BufferStream;

import java.io.IOException;
import java.nio.ByteBuffer;

/** scrcpy 5.2 interleaves session headers (including resizes) with media packets. */
final class VideoPackets {
  static final long CONFIG = 1L << 62;
  static final long KEY_FRAME = 1L << 61;
  static final long PTS_MASK = KEY_FRAME - 1;
  private final BufferStream stream;
  private final int codec;
  private boolean configured;

  interface Receiver {
    void start(int codec, int width, int height) throws Exception;
    void frame(ClientStream.Frame frame) throws Exception;
  }

  VideoPackets(BufferStream stream) throws Exception {
    this.stream = stream;
    stream.readByte(); // dummy
    stream.readByteArray(64); // device name
    codec = stream.readInt();
    if (codec == 0 || codec == 1) throw new IOException("Video unavailable (" + codec + ")");
  }

  void read(Receiver receiver) throws Exception {
    ByteBuffer header = stream.readByteArray(12);
    long flags = header.getLong();
    int size = header.getInt();
    if (flags < 0) {
      int width = (int) flags;
      if (width <= 0 || width > 65535 || size <= 0 || size > 65535) throw new IOException("Invalid video dimensions");
      receiver.start(codec, width, size);
      configured = true;
      return;
    }
    if (!configured || size < 0 || size > 32 * 1024 * 1024) throw new IOException("Invalid video packet");
    receiver.frame(new ClientStream.Frame(flags, stream.readByteArray(size)));
  }
}
