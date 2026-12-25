package com.adblink.app.helper;

import org.junit.Test;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class WavWriterTest {
  @Test public void savesOnlyTheActivePcmRangeAndIgnoresCallbacksAfterClose() throws Exception {
    File file = File.createTempFile("audio", ".wav");
    try {
      WavWriter writer = new WavWriter(file);
      ByteBuffer frame = ByteBuffer.wrap(new byte[]{8, 8, 1, 2, 3, 4, 8}, 2, 4);
      writer.writePcm(frame, 4);
      assertEquals(2, frame.position());
      writer.close();
      writer.writePcm(frame, 4);
      writer.close();
      byte[] bytes = Files.readAllBytes(file.toPath());
      assertEquals(48, bytes.length);
      assertEquals(4, ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(40));
      assertArrayEquals(new byte[]{1, 2, 3, 4}, java.util.Arrays.copyOfRange(bytes, 44, 48));
    } finally {
      file.delete();
    }
  }
}
