package com.adblink.app.client.tools;

import java.nio.ByteBuffer;
import org.junit.Test;
import static org.junit.Assert.*;

public class StreamStatsTest {
  @Test public void totalsIncludeConfigurationButFpsDoesNot() {
    StreamStats stats = new StreamStats(1000);
    stats.video(100, true);
    for (int i = 0; i < 30; i++) stats.video(2000, false);
    StreamStats.Sample first = stats.sample(2000);
    assertEquals(60100, first.bytes);
    assertEquals(30, first.fps, .01);
    assertEquals(.4808, first.mbps, .0001);
    assertEquals(30, stats.sample(2050).fps, .01);
    StreamStats.Sample idle = stats.sample(3000);
    assertEquals(0, idle.fps, .01);
    assertEquals(0, idle.mbps, .01);
    assertEquals(first.bytes, idle.bytes);
  }

  @Test public void delayedOrOutOfOrderEchoCannotOverwriteNewerLatency() {
    StreamStats stats = new StreamStats(0);
    stats.pong(100, 145);
    stats.pong(90, 150);
    stats.pong(210, 180);
    assertEquals(45, stats.sample(300).latencyMs);
    assertEquals(-1, stats.sample(5200).latencyMs);
  }

  @Test public void adaptiveRequiresDistinctSamplesAndFreezesWhileRecording() {
    StreamQuality quality = new StreamQuality(1280, 60, 3);
    quality.select(3, true, 0);
    for (int i = 0; i < 10; i++) assertEquals(3, quality.suggested(reply(0, 200), 8100, false));
    assertEquals(3, quality.suggested(reply(1, 200), 9000, false));
    assertEquals(3, quality.suggested(reply(2, 200), 10000, true));
    assertEquals(3, quality.suggested(reply(3, 200), 12000, false));
    assertEquals(3, quality.suggested(reply(4, 200), 14000, false));
    assertEquals(2, quality.suggested(reply(5, 200), 16000, false));
    quality.select(2, true, 16000);
    for (int i = 6; i < 9; i++) assertEquals(2, quality.suggested(reply(i, 20), 21000, false));
    for (int i = 9; i < 14; i++) assertEquals(2, quality.suggested(reply(i, 20), 25000 + i * 2000, false));
    assertEquals(3, quality.suggested(reply(14, 20), 53000, false));
  }

  @Test public void customLimitsAreSessionLocalAndNeverAdapt() {
    StreamQuality quality = new StreamQuality(1280, 60, 3);
    quality.setCustom(1920, 90, 12);
    quality.select(StreamQuality.CUSTOM, false, 0);
    assertArrayEquals(new int[]{1920, 90, 12}, quality.get(quality.index()));
    assertArrayEquals(new int[]{1280, 60, 3}, quality.get(0));
    assertThrows(IllegalArgumentException.class, () -> quality.setCustom(5000, 120, 8));
    for (int i = 0; i < 12; i++) assertEquals(StreamQuality.CUSTOM, quality.suggested(reply(i, 300), 10000+i, false));
  }

  private StreamStats.Sample reply(long id, long delay) { return new StreamStats.Sample(0, 0, 0, id, delay); }

  @Test public void controlProbeAndMouseScrollMatchServerFraming() {
    ByteBuffer ping = ControlPacket.ping(0x1020304050607080L);
    assertEquals(130, ping.get() & 255);
    assertEquals(0x1020304050607080L, ping.getLong());
    assertFalse(ping.hasRemaining());
    ByteBuffer scroll = ControlPacket.scroll(200, 320, 400, 640, -.5f, 20);
    assertEquals(3, scroll.get());
    assertEquals(200, scroll.getInt());
    assertEquals(320, scroll.getInt());
    assertEquals(400, scroll.getShort());
    assertEquals(640, scroll.getShort());
    assertEquals(-1024, scroll.getShort());
    assertEquals(32767, scroll.getShort());
    assertEquals(0, scroll.getInt());
    assertFalse(scroll.hasRemaining());
  }
}
