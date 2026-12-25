package com.adblink.app.client.tools;

import com.adblink.app.buffer.BufferStream;

import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.Assert.*;

public class StreamProtocolTest {
  private static BufferStream stream() throws Exception {
    return new BufferStream(new BufferStream.UnderlySocketFunction() {
      public void connect(BufferStream stream) {}
      public void write(BufferStream stream, ByteBuffer buffer) {}
      public void flush(BufferStream stream) {}
      public void close(BufferStream stream) {}
    });
  }

  private static BufferStream video() throws Exception {
    BufferStream stream = stream();
    ByteBuffer preamble = ByteBuffer.allocate(69);
    preamble.putInt(65, 0x68323634);
    stream.pushSource(preamble);
    return stream;
  }

  @Test(timeout = 2000) public void sessionResetIsNotAFrameLength() throws Exception {
    BufferStream stream = video();
    VideoPackets packets = new VideoPackets(stream);
    ByteBuffer wire = ByteBuffer.allocate(50);
    wire.putInt(0x80000000).putInt(720).putInt(1280);
    wire.putLong(1L << 62).putInt(1).put((byte) 7);
    wire.putInt(0x80000001).putInt(1280).putInt(720);
    wire.putLong((1L << 61) | 12345L).putInt(1).put((byte) 5);
    for (byte b : wire.array()) stream.pushSource(ByteBuffer.wrap(new byte[]{b}));
    ArrayList<String> events = new ArrayList<>();
    VideoPackets.Receiver receiver = new VideoPackets.Receiver() {
      public void start(int codec, int width, int height) {
        assertEquals(0x68323634, codec);
        events.add(width + "x" + height);
      }
      public void frame(ClientStream.Frame frame) {
        events.add(frame.isConfig() ? "config" : frame.isKeyFrame() ? "sync " + frame.ptsUs() : "other");
      }
    };
    for (int i = 0; i < 4; ++i) packets.read(receiver);
    assertEquals(Arrays.asList("720x1280", "config", "1280x720", "sync 12345"), events);
    assertTrue(stream.isEmpty());
  }

  @Test(expected = IOException.class) public void rejectMissingSessionBeforeAllocating() throws Exception {
    BufferStream stream = video();
    stream.pushSource(ByteBuffer.allocate(12).putInt(8, Integer.MAX_VALUE));
    new VideoPackets(stream).read(null);
  }

  @Test(timeout = 2000) public void shellOutputSurvivesImmediateClose() throws Exception {
    BufferStream stream = stream();
    stream.pushSource(ByteBuffer.wrap(new byte[]{1}));
    stream.pushSource(ByteBuffer.wrap(new byte[]{2}));
    stream.close();
    assertEquals(1, stream.readChunk().get());
    assertEquals(2, stream.readChunk().get());
    assertNull(stream.readChunk());
  }

  @Test public void previewAndFinalFixPreserveProviderAndBothFlags() {
    AdbTools.LocationInfo preview = AdbTools.parseLocationOutput("EASYLOC\tPREVIEW\tlast_known\t1.5\t-2.0\t30\t1234\ttrue\tfalse");
    assertTrue(preview.success);
    assertEquals("last_known", preview.source);
    assertTrue(preview.locationEnabledBefore);
    assertFalse(preview.gpsEnabledBefore);
    AdbTools.LocationInfo result = AdbTools.parseLocationOutput("EASYLOC\tFIX\tfused\t1.6\t-2.1\t8\t1250\ttrue\ttrue");
    assertTrue(result.success);
    assertEquals("active", result.source);
    assertEquals("fused", result.provider);
    assertEquals(1250L, result.timeMillis);
    assertFalse(AdbTools.parseLocationOutput("EASYLOC\tFIX\tgps\tNaN\t0\t8\t0\ttrue\ttrue").success);
  }

  @Test public void qualityPacketHasBoundedBigEndianLimits() {
    assertArrayEquals(new byte[]{(byte)128, 7, (byte)128, 60, 8}, ControlPacket.quality(1920,60,8).array());
    assertEquals(129, ControlPacket.TYPE_SYNC_FRAME);
    assertThrows(IllegalArgumentException.class, () -> ControlPacket.quality(1920, 0, 8));
    assertThrows(IllegalArgumentException.class, () -> ControlPacket.quality(1920, 60, 256));
    assertThrows(IllegalArgumentException.class, () -> ControlPacket.quality(65536, 60, 8));
  }
}
