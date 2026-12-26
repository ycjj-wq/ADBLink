package com.adblink.app.qr;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.view.TextureView;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.RGBLuminanceSource;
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

  public static String screenshot(byte[] png) throws IOException {
    BitmapFactory.Options options = new BitmapFactory.Options();
    options.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(png, 0, png.length, options);
    sample(options);
    return decode(BitmapFactory.decodeByteArray(png, 0, png.length, options));
  }

  /** Takes ownership of the frame. Never persist the photo, screen or decoded content. */
  public static String decode(Bitmap bitmap) throws IOException {
    if (bitmap == null) throw new IOException();
    try {
      int w = bitmap.getWidth(), h = bitmap.getHeight();
      if (w > 1920 || h > 1920) throw new IOException();
      int[] pixels = new int[w * h];
      bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
      return decode(new RGBLuminanceSource(w, h, pixels));
    } finally {
      bitmap.recycle();
    }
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
