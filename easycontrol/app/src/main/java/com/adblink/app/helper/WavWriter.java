package com.adblink.app.helper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;

/** 简单的 16bit/48k 双声道 WAV 写入器。 */
public class WavWriter {

  private final File file;
  private final FileOutputStream outputStream;
  private boolean closed;
  private long dataSize = 0;

  public WavWriter(File file) throws IOException {
    this.file = file;
    outputStream = new FileOutputStream(file);
    outputStream.write(new byte[44]); // 先写占位头，关闭时回填
  }

  public synchronized void writePcm(ByteBuffer buffer, int size) throws IOException {
    if (closed) return;
    byte[] bytes = new byte[size];
    buffer.duplicate().get(bytes, 0, size);
    outputStream.write(bytes);
    dataSize += size;
  }

  public synchronized void close() throws IOException {
    if (closed) return;
    closed = true;
    outputStream.close();
    try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
      raf.seek(0);
      raf.writeBytes("RIFF");
      writeInt(raf, (int) (36 + dataSize));
      raf.writeBytes("WAVE");
      raf.writeBytes("fmt ");
      writeInt(raf, 16);
      writeShort(raf, 1);
      writeShort(raf, 2);
      writeInt(raf, 48000);
      writeInt(raf, 48000 * 2 * 2);
      writeShort(raf, 2 * 2);
      writeShort(raf, 16);
      raf.writeBytes("data");
      writeInt(raf, (int) dataSize);
    }
  }

  private static void writeInt(RandomAccessFile raf, int value) throws IOException {
    raf.write(value & 0xff);
    raf.write((value >> 8) & 0xff);
    raf.write((value >> 16) & 0xff);
    raf.write((value >> 24) & 0xff);
  }

  private static void writeShort(RandomAccessFile raf, int value) throws IOException {
    raf.write(value & 0xff);
    raf.write((value >> 8) & 0xff);
  }
}
