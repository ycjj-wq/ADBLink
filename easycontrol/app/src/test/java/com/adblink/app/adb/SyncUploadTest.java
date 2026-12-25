package com.adblink.app.adb;

import com.adblink.app.buffer.BufferStream;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class SyncUploadTest {
  private final List<ByteBuffer> sent = new ArrayList<>();
  private final List<Integer> progress = new ArrayList<>();

  private BufferStream peer() throws Exception {
    return new BufferStream(new BufferStream.UnderlySocketFunction() {
      @Override public void connect(BufferStream stream) {}
      @Override public void flush(BufferStream stream) {}
      @Override public void close(BufferStream stream) {}
      @Override public void write(BufferStream stream, ByteBuffer data) {
        sent.add(data.order(ByteOrder.LITTLE_ENDIAN));
      }
    });
  }

  private void header(int index, String tag, int length) {
    assertEquals(AdbProtocol.generateSyncHeader(tag, length), sent.get(index));
  }

  @Test(timeout = 2000)
  public void emptyFileHasNoDataFrame() throws Exception {
    BufferStream stream = peer();
    stream.pushSource(AdbProtocol.generateSyncHeader("OKAY", 0));
    SyncUpload.send(stream, new ByteArrayInputStream(new byte[0]), "/a", progress::add);
    header(0, "SEND", 8);
    assertEquals(4, sent.size());
    assertEquals(0x454e4f44, sent.get(2).getInt());
    header(3, "QUIT", 0);
    assertEquals(Arrays.asList(100), progress);
  }

  @Test(timeout = 2000)
  public void unknownLengthAndUnicodePreserveBytes() throws Exception {
    byte[] content = new byte[11000];
    content[0] = 9;
    content[10999] = 42;
    ByteArrayInputStream file = new ByteArrayInputStream(content) {
      @Override public int available() { return 0; }
    };
    BufferStream stream = peer();
    stream.pushSource(ByteBuffer.wrap(new byte[]{'O','K'}));
    stream.pushSource(ByteBuffer.wrap(new byte[]{'A','Y',0,0,0,0}));
    SyncUpload.send(stream, file, "/目录/文 件.txt", progress::add);
    byte[] target = "/目录/文 件.txt,33206".getBytes(StandardCharsets.UTF_8);
    header(0, "SEND", target.length);
    assertArrayEquals(target, sent.get(1).array());
    header(2, "DATA", 10232);
    header(4, "DATA", 768);
    assertEquals(9, sent.get(3).get(0));
    assertEquals(42, sent.get(5).get(767));
    assertEquals(Arrays.asList(100), progress);
  }

  @Test(timeout = 2000)
  public void remoteErrorNeverReportsSuccess() throws Exception {
    BufferStream stream = peer();
    stream.pushSource(AdbProtocol.generateSyncHeader("FAIL", 6));
    stream.pushSource(ByteBuffer.wrap("denied".getBytes(StandardCharsets.UTF_8)));
    IOException error = assertThrows(IOException.class, () ->
      SyncUpload.send(stream, new ByteArrayInputStream(new byte[30]), "/a", progress::add));
    assertEquals("denied", error.getMessage());
    assertEquals(Arrays.asList(99), progress);
  }

  @Test(timeout = 2000)
  public void unknownReplyIsNotSuccess() throws Exception {
    BufferStream stream = peer();
    stream.pushSource(AdbProtocol.generateSyncHeader("TEST", 0));
    assertThrows(IOException.class, () ->
      SyncUpload.send(stream, new ByteArrayInputStream(new byte[0]), "/a", progress::add));
    assertTrue(progress.isEmpty());
  }

  @Test
  public void openUsesUtf8ByteLengthAndTerminator() {
    String destination = "shell:ls '/目录'";
    byte[] payload = (destination + "\0").getBytes(StandardCharsets.UTF_8);
    ByteBuffer packet = AdbProtocol.generateOpen(1, destination);
    assertEquals(payload.length, packet.getInt(12));
    assertArrayEquals(payload, Arrays.copyOfRange(packet.array(), 24, packet.limit()));
  }
}
