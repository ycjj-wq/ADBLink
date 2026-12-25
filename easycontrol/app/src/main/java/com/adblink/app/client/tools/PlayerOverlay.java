package com.adblink.app.client.tools;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import java.util.Locale;

/** Draw on the container, leaving the TextureView, captured frames and touch targets untouched. */
final class PlayerOverlay extends Drawable {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final View video;
  private final float dp;
  private final Touchpad pad;
  private ViewGroup owner;
  private boolean pointer;
  private String rate, details;

  PlayerOverlay(View video, Touchpad pad) {
    this.video = video;
    this.pad = pad;
    dp = video.getResources().getDisplayMetrics().density;
    paint.setTypeface(android.graphics.Typeface.MONOSPACE);
    video.addOnLayoutChangeListener((v,l,t,r,b,a,c,d,e) -> layout());
    video.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
      public void onViewAttachedToWindow(View v) {
        owner = (ViewGroup) video.getParent();
        owner.getOverlay().add(PlayerOverlay.this);
        layout();
      }
      public void onViewDetachedFromWindow(View v) {
        pad.cancel();
        if (owner != null) owner.getOverlay().remove(PlayerOverlay.this);
        owner = null;
      }
    });
  }

  private void layout() {
    setBounds(video.getLeft(), video.getTop(), video.getRight(), video.getBottom());
    invalidateSelf();
  }

  void pointer(boolean enabled) {
    pointer = enabled;
    invalidateSelf();
  }

  void show(StreamStats.Sample sample, int width, int height) {
    rate = String.format(Locale.ROOT, "%.0f fps  %.2f Mbps  %s ms", sample.fps, sample.mbps,
      sample.latencyMs < 0 ? "—" : Long.toString(sample.latencyMs));
    details = String.format(Locale.ROOT, "%d×%d  %.1f MB", width, height, sample.bytes / 1000000.0);
    invalidateSelf();
  }

  void clear() {
    rate = null;
    invalidateSelf();
  }

  @Override public void draw(Canvas c) {
    if (getBounds().isEmpty() || (rate == null && !pointer)) return;
    c.save();
    c.clipRect(getBounds());
    c.translate(getBounds().left, getBounds().top);
    int w = getBounds().width(), h = getBounds().height();
    if (rate != null) {
      paint.setStyle(Paint.Style.FILL);
      paint.setTextSize(11 * dp);
      float width = Math.max(paint.measureText(rate), paint.measureText(details)) + 16 * dp;
      c.save();
      c.translate(5 * dp, Math.max(0, Math.min(42 * dp, h - 48 * dp)));
      float scale = Math.min(1f, Math.max(0, w - 10 * dp) / width);
      c.scale(scale, scale);
      paint.setColor(0xD4111826);
      c.drawRoundRect(0, 0, width, 42 * dp, 9 * dp, 9 * dp, paint);
      paint.setColor(0xFF81F5CA);
      c.drawText(rate, 8 * dp, 16 * dp, paint);
      paint.setColor(0xFFFFFFFF);
      c.drawText(details, 8 * dp, 32 * dp, paint);
      c.restore();
    }
    if (pointer) {
      float x = pad.x() * (w - 1), y = pad.y() * (h - 1);
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(pad.pressed() ? 0xC034EBC2 : 0xAA162340);
      c.drawCircle(x, y, 11 * dp, paint);
      paint.setColor(0xFFFFFFFF);
      c.drawCircle(x, y, 2 * dp, paint);
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(2 * dp);
      c.drawCircle(x, y, 9 * dp, paint);
    }
    c.restore();
  }

  @Override public void setAlpha(int alpha) {}
  @Override public void setColorFilter(ColorFilter filter) {}
  @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
