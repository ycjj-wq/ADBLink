package com.adblink.app.qr;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Color;

import com.adblink.app.adb.pairing.QrCodeGenerator;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(application = Application.class, sdk = 28)
public class QrScreenTest {
  private static final String TEXT = "https://example.org/scan/123456789?item=screen&language=zh&format=qr";

  private static byte[] screen(int width, int height, int size, String prefix) throws Exception {
    Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    image.eraseColor(Color.WHITE);
    Bitmap qr = QrCodeGenerator.encodeToBitmap(TEXT, size, 4);
    int[] pixels = new int[size * size];
    qr.getPixels(pixels, 0, size, 0, 0, size, size);
    image.setPixels(pixels, 0, size, width - size - 37, height - size - 55, size, size);
    qr.recycle();
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    buffer.write(prefix.getBytes(StandardCharsets.UTF_8));
    assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, buffer));
    image.recycle();
    return buffer.toByteArray();
  }

  @Test public void decodesSmallCodeOnTallScreen() throws Exception {
    byte[] data = screen(1080, 2400, 120, "");
    assertEquals(TEXT, QrReader.screenshot(data, data.length));
  }

  @Test public void commandWarningBeforePngDoesNotHideTheCode() throws Exception {
    byte[] data = screen(720, 1280, 320, "Warning: multiple displays\r\n");
    assertEquals(TEXT, QrReader.screenshot(data, data.length));
  }

  @Test public void blackScreenIsDistinctFromMissingQr() throws Exception {
    Bitmap black = Bitmap.createBitmap(480, 960, Bitmap.Config.ARGB_8888);
    black.eraseColor(Color.BLACK);
    black.setPixel(40, 4, Color.WHITE);
    assertThrows(QrReader.BlackScreenException.class, () -> QrReader.decodeScreen(black));
    assertTrue(black.isRecycled());
    Bitmap blank = Bitmap.createBitmap(480, 960, Bitmap.Config.ARGB_8888);
    blank.eraseColor(Color.WHITE);
    assertNull(QrReader.decodeScreen(blank));
  }

  @Test public void invalidResponseIsNotAnEmptyScreenshot() {
    byte[] data = "screencap: operation failed".getBytes(StandardCharsets.UTF_8);
    assertThrows(java.io.IOException.class, () -> QrReader.screenshot(data, data.length));
  }

  @Test public void fullResolutionCodeInCornerIsReadable() throws Exception {
    byte[] data = screen(1080, 1800, 74, "");
    assertEquals(TEXT, QrReader.screenshot(data, data.length));
  }
}
