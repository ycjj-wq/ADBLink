package com.adblink.app.qr;

import com.adblink.app.buffer.BufferStream;
import com.adblink.protocol.QrProtocol;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Collections;

import static org.junit.Assert.*;

public class QrReaderTest {
  @Test public void decodesUnicodeAndInvertedCodesWithoutInterpretingText() throws Exception {
    String value = "扫码 ' $(echo test)\nhttps://example.org/a?b=1&c=2";
    BitMatrix qr = new QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 240, 240,
        Collections.singletonMap(EncodeHintType.CHARACTER_SET, "UTF-8"));
    int[] pixels = new int[320 * 480];
    for (boolean inverse : new boolean[]{true, false}) {
      java.util.Arrays.fill(pixels, inverse ? 0 : -1);
      for (int y = 0; y < 240; y++) {
        for (int x = 0; x < 240; x++) {
          pixels[(y + 60) * 320 + x + 24] = qr.get(x, y) ^ inverse ? 0 : -1;
        }
      }
      assertEquals(value, QrReader.decode(new RGBLuminanceSource(320, 480, pixels)));
    }
  }

  @Test public void blankImageAndInvalidFramesAreRejected() {
    assertNull(QrReader.decode(new RGBLuminanceSource(256, 256, new int[256 * 256])));
    assertFalse(QrProtocol.validFrame(0, 480));
    assertFalse(QrProtocol.validFrame(Integer.MAX_VALUE, Integer.MAX_VALUE));
    assertTrue(QrProtocol.validFrame(480, 640));
  }

  private BufferStream channel() throws Exception {
    return new BufferStream(new BufferStream.UnderlySocketFunction() {
      public void connect(BufferStream stream) {}
      public void write(BufferStream stream, ByteBuffer packet) {}
      public void flush(BufferStream stream) {}
      public void close(BufferStream stream) {}
    });
  }

  @Test public void statusSurvivesStreamFragmentationAndImmediateExit() throws Exception {
    for (int status : new int[]{QrProtocol.READY, QrProtocol.DENIED, QrProtocol.UNSUPPORTED,
        QrProtocol.FAILED, QrProtocol.WAITING, QrProtocol.DELIVERED, QrProtocol.TOO_OLD, QrProtocol.REGISTRATION_FAILED}) {
      BufferStream stream = channel();
      stream.pushSource(ByteBuffer.wrap(new byte[]{10, 87, 10}));
      for (byte b : ByteBuffer.allocate(4).putInt(status).array()) stream.pushSource(ByteBuffer.wrap(new byte[]{b}));
      stream.close();
      assertEquals(status, QrChannel.readStatus(stream));
    }
  }

  @Test public void closedOrUnboundedResponseCannotBeSuccess() throws Exception {
    for (int length : new int[]{0, 3, 2049}) {
      BufferStream stream = channel();
      stream.pushSource(ByteBuffer.wrap(new byte[length]));
      stream.close();
      assertThrows(IOException.class, () -> QrChannel.readStatus(stream));
    }
  }
}
