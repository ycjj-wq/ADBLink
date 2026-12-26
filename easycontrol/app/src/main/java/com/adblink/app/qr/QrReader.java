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
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;

public final class QrReader {
  private QrReader() {}

  public static Bitmap snapshot(TextureView view, int maxSide) {
    if (!view.isAvailable() || view.getWidth() == 0 || view.getHeight() == 0) return null;
    float scale = Math.min(1f, (float) maxSide / Math.max(view.getWidth(), view.getHeight()));
    return view.getBitmap(Math.max(1, Math.round(view.getWidth() * scale)), Math.max(1, Math.round(view.getHeight() * scale)));
  }

  private static void sample(BitmapFactory.Options options) throws IOException {
    int max = Math.max(options.outWidth, options.outHeight);
    if (options.outWidth <= 0 || options.outHeight <= 0 || max > 65536) throw new IOException();
    options.inSampleSize = 1;
    while (max > 1920 * options.inSampleSize) options.inSampleSize *= 2;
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
      return decode(BitmapFactory.decodeStream(input, null, options));
    }
  }

  static String screenshot(byte[] png, int length) throws IOException {
    BitmapFactory.Options options = new BitmapFactory.Options();
    options.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(png, 0, length, options);
    sample(options);
    return decode(BitmapFactory.decodeByteArray(png, 0, length, options));
  }

  /** Takes ownership of the frame. Never persist the photo, screen or decoded content. */
  public static String decode(Bitmap bitmap) throws IOException {
    if (bitmap == null) throw new IOException();
    int w = bitmap.getWidth(), h = bitmap.getHeight();
    byte[] luma;
    try {
      if (w > 1920 || h > 1920) throw new IOException();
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
    return decode(new PlanarYUVLuminanceSource(luma, w, h, 0, 0, w, h, false));
  }

  static String decode(LuminanceSource source) {
    for (int pass = 0; pass < 2; pass++) {
      try {
        BinaryBitmap image = new BinaryBitmap(new HybridBinarizer(pass == 0 ? source : source.invert()));
        return new QRCodeReader().decode(image, Collections.singletonMap(DecodeHintType.TRY_HARDER, true)).getText();
      } catch (ReaderException ignored) {
        // Also try light codes on a dark background.
      }
    }
    return null;
  }
}
