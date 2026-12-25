package com.adblink.app.adb;

import com.adblink.app.buffer.BufferStream;
import com.adblink.app.entity.MyInterface;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

final class SyncUpload {
  private SyncUpload() {}

  static void send(BufferStream stream, InputStream file, String path, MyInterface.MyFunctionInt progress) throws Exception {
    byte[] target = (path + ",33206").getBytes(StandardCharsets.UTF_8);
    stream.write(AdbProtocol.generateSyncHeader("SEND", target.length));
    stream.write(ByteBuffer.wrap(target));

    // Document providers may not know the length. Reserve 100 for the remote acknowledgement.
    long estimate = file.available();
    long sent = 0;
    int previous = 0;
    byte[] block = new byte[10240 - 8];
    int length;
    while ((length = file.read(block)) != -1) {
      if (length == 0) continue;
      stream.write(AdbProtocol.generateSyncHeader("DATA", length));
      stream.write(ByteBuffer.wrap(block, 0, length));
      sent += length;
      if (progress != null && estimate > 0) {
        int percent = (int) Math.min(99, sent * 100 / estimate);
        if (percent > previous) progress.run(percent);
        previous = percent;
      }
    }
    stream.write(AdbProtocol.generateSyncHeader("DONE", (int) (System.currentTimeMillis() / 1000)));
    ByteBuffer response = stream.readByteArray(8).order(ByteOrder.LITTLE_ENDIAN);
    int status = response.getInt();
    int size = response.getInt();
    if (status == 0x4c494146 && size > 0 && size <= 65536) { // FAIL
      throw new IOException(StandardCharsets.UTF_8.decode(stream.readByteArray(size)).toString());
    }
    if (status != AdbProtocol.CMD_OKAY || size != 0) throw new IOException("Invalid ADB sync reply");
    stream.write(AdbProtocol.generateSyncHeader("QUIT", 0));
    if (progress != null) progress.run(100);
  }
}
