package com.adblink.app.adb.pairing;

import android.graphics.Bitmap;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;

/**
 * 使用 ZXing 生成二维码位图（Android Studio 的 QrCodeGenerator 同款方案）。
 */
public final class QrCodeGenerator {

  private static final int BLACK = 0xFF000000;
  private static final int WHITE = 0xFFFFFFFF;

  private QrCodeGenerator() {
  }

  public static Bitmap encodeToBitmap(String contents, int size) throws Exception {
    return encodeToBitmap(contents, size, 1);
  }

  public static Bitmap encodeToBitmap(String contents, int size, int margin) throws Exception {
    Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
    hints.put(EncodeHintType.CHARACTER_SET, StandardCharsets.UTF_8.name());
    hints.put(EncodeHintType.MARGIN, margin);

    BitMatrix matrix = new QRCodeWriter().encode(contents, BarcodeFormat.QR_CODE, size, size, hints);
    int[] pixels = new int[size * size];
    for (int y = 0; y < size; y++) {
      for (int x = 0; x < size; x++) {
        pixels[y * size + x] = matrix.get(x, y) ? BLACK : WHITE;
      }
    }
    Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
    bitmap.setPixels(pixels, 0, size, 0, 0, size, size);
    return bitmap;
  }
}
