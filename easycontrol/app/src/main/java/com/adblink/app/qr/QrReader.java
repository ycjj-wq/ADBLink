package com.adblink.app.qr;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.view.TextureView;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;

public final class QrReader {
  private static final int MAX_SIDE = 4096;
  private static final int MAX_PIXELS = 1440 * 3200;
  private static final byte[] PNG = {(byte) 0x89, 80, 78, 71, 13, 10, 26, 10};

  private QrReader() {}

  public static Bitmap snapshot(TextureView view, int maxSide) {
    return snapshot(view, view.getWidth(), view.getHeight(), maxSide);
  }

  public static Bitmap mirror(TextureView view, android.util.Pair<Integer, Integer> videoSize) {
    if (videoSize == null) return snapshot(view, MAX_SIDE);
    return snapshot(view, videoSize.first, videoSize.second, MAX_SIDE);
  }

  private static Bitmap snapshot(TextureView view, int width, int height, int maxSide) {
    if (!view.isAvailable() || width <= 0 || height <= 0) return null;
    // The mirror's view may be only a thumbnail. Sample the decoded texture at its video size.
    double scale = Math.min(1d, Math.min((double) maxSide / Math.max(width, height),
        Math.sqrt((double) MAX_PIXELS / width / height)));
    return view.getBitmap(Math.max(1, (int) (width * scale)), Math.max(1, (int) (height * scale)));
  }

  private static boolean fits(int w, int h) {
    return w > 0 && h > 0 && w <= MAX_SIDE && h <= MAX_SIDE && (long) w * h <= MAX_PIXELS;
  }

  private static void sample(BitmapFactory.Options options) throws IOException {
    int w = options.outWidth, h = options.outHeight;
    if (w <= 0 || h <= 0 || Math.max(w, h) > 65536) throw new IOException();
    // Keep individual QR modules intact on 1080p and 1440p phone screens.
    int n = 1;
    while (!fits((w + n - 1) / n, (h + n - 1) / n)) n *= 2;
    options.inSampleSize = n;
    options.inJustDecodeBounds = false;
  }

  public static String photo(ContentResolver resolver, Uri uri) throws IOException {
    if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) throw new IOException();
    BitmapFactory.Options options = new BitmapFactory.Options();
    options.inJustDecodeBounds = true;
    try (InputStream input = resolver.openInputStream(uri)) {
      BitmapFactory.decodeStream(input, null, options);
    }
    sample(options);
    try (InputStream input = resolver.openInputStream(uri)) {
      return decode(BitmapFactory.decodeStream(input, null, options), false, true);
    }
  }

  static String screenshot(byte[] png, int length) throws IOException {
    // ADB exec can merge diagnostics and the PNG in one stream.
    if (length > png.length) throw new IOException();
    outer: for (int start = 0; start <= Math.min(4096, length - PNG.length); start++) {
      for (int i = 0; i < PNG.length; i++) if (png[start + i] != PNG[i]) continue outer;
      BitmapFactory.Options options = new BitmapFactory.Options();
      options.inJustDecodeBounds = true;
      BitmapFactory.decodeByteArray(png, start, length - start, options);
      sample(options);
      return decodeScreen(BitmapFactory.decodeByteArray(png, start, length - start, options));
    }
    throw new IOException();
  }

  public static final class BlackScreenException extends IOException {}

  public static String decodeScreen(Bitmap bitmap) throws IOException {
    return decode(bitmap, true, true);
  }

  public static String camera(Bitmap bitmap) throws IOException {
    return decode(bitmap, false, false);
  }

  /** Takes ownership of the frame. Never persist the photo, screen or decoded content. */
  private static String decode(Bitmap bitmap, boolean screen, boolean still) throws IOException {
    if (bitmap == null) throw new IOException();
    int w = bitmap.getWidth(), h = bitmap.getHeight();
    byte[] luma;
    try {
      if (!fits(w, h)) throw new IOException();
      // Match ZXing RGBLuminanceSource without retaining a second full ARGB image.
      luma = new byte[w * h];
      int[] pixels = new int[w * Math.min(h, 32)];
      for (int y = 0; y < h; y += 32) {
        int rows = Math.min(32, h - y);
        bitmap.getPixels(pixels, 0, w, 0, y, w, rows);
        for (int i = 0; i < w * rows; i++) {
          int rgb = pixels[i];
          int sum = ((rgb >> 16) & 255) + ((rgb >> 7) & 510) + (rgb & 255);
          luma[y * w + i] = (byte) (sum >> 2);
        }
      }
    } finally {
      bitmap.recycle();
    }
    String text = decode(new PlanarYUVLuminanceSource(luma, w, h, 0, 0, w, h, false), still);
    if (screen && text == null) {
      // Ignore status and navigation bars. A dark QR itself still has bright modules.
      for (int i = w * (h / 10); i < w * (h - h / 10); i++) {
        if ((luma[i] & 255) > 16) return null;
      }
      throw new BlackScreenException();
    }
    return text;
  }

  static String decode(LuminanceSource source) {
    return decode(source, true);
  }

  private static String decode(LuminanceSource source, boolean still) {
    for (int pass = 0; pass < (still ? 4 : 2); pass++) {
      if (Thread.currentThread().isInterrupted()) return null;
      LuminanceSource input = (pass & 1) == 0 ? source : source.invert();
      BinaryBitmap image = new BinaryBitmap(pass < 2 ? new HybridBinarizer(input) : new GlobalHistogramBinarizer(input));
      try {
        return new QRCodeReader().decode(image, Collections.singletonMap(DecodeHintType.TRY_HARDER, true)).getText();
      } catch (ReaderException ignored) {
        // Screens can have a uniform background or an inverted code.
      }
      if (pass >= 2) {
        try {
          return new QRCodeReader().decode(image, Collections.singletonMap(DecodeHintType.PURE_BARCODE, true)).getText();
        } catch (ReaderException ignored) {
          // A bare QR may be too small to locate via the three finder patterns.
        }
      }
    }
    return null;
  }
}
