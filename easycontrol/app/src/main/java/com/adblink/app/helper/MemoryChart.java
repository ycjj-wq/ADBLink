package com.adblink.app.helper;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import com.adblink.app.R;

public final class MemoryChart extends View {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final long[] values = new long[60];
  private int size;
  private long min, max;

  public MemoryChart(Context context, AttributeSet attrs) {
    super(context, attrs);
    paint.setColor(getResources().getColor(R.color.acid));
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeWidth(2.5f * getResources().getDisplayMetrics().density);
  }

  public void reset() { size = 0; invalidate(); }

  public void add(long value) {
    if (size == values.length) {
      size--;
      System.arraycopy(values, 1, values, 0, size);
    }
    values[size++] = value;
    min = max = value;
    for (int i = 0; i < size; i++) {
      min = Math.min(min, values[i]);
      max = Math.max(max, values[i]);
    }
    invalidate();
  }

  public long min() { return min; }
  public long max() { return max; }
  public int count() { return size; }

  @Override protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    if (size == 0) return;
    float pad = paint.getStrokeWidth() * 2;
    float step = (getWidth() - pad * 2) / Math.max(1, size - 1);
    float h = getHeight() - pad * 2;
    paint.setAlpha(45);
    for (int i = 0; i <= 2; i++) canvas.drawLine(pad, pad + i * h / 2, getWidth() - pad, pad + i * h / 2, paint);
    paint.setAlpha(255);
    float previous = 0;
    for (int i = 0; i < size; i++) {
      float x = pad + i * step;
      float y = pad + (max == min ? h / 2 : h * (max - values[i]) / (max - min));
      if (i > 0) canvas.drawLine(x - step, previous, x, y, paint);
      if (i == size - 1) canvas.drawCircle(x, y, paint.getStrokeWidth() * 1.7f, paint);
      previous = y;
    }
  }
}
