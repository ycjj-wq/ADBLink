package com.adblink.app.client.tools;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** Converts local relative motion into a normalized pointer on one remote display. */
final class Touchpad {
  interface Output {
    void touch(int action, float x, float y);
    void scroll(float x, float y, float horizontal, float vertical);
    void redraw();
  }

  private final View host;
  private final Output output;
  private final int slop;
  private final float scrollUnit;
  private final Runnable hold;
  private float x = .5f, y = .5f, lastX, lastY;
  private boolean tracking, moved, dragging, scrolling;

  Touchpad(View host, Output output) {
    this.host = host;
    this.output = output;
    slop = ViewConfiguration.get(host.getContext()).getScaledTouchSlop();
    scrollUnit = 42 * host.getResources().getDisplayMetrics().density;
    hold = () -> {
      if (!tracking || moved || scrolling) return;
      dragging = true;
      output.touch(MotionEvent.ACTION_DOWN, x, y);
      output.redraw();
    };
  }

  float x() { return x; }
  float y() { return y; }
  boolean pressed() { return dragging; }

  void cancel() {
    host.removeCallbacks(hold);
    if (dragging) output.touch(MotionEvent.ACTION_UP, x, y);
    tracking = dragging = scrolling = moved = false;
    output.redraw();
  }

  void accept(MotionEvent event) {
    int action = event.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
      cancel();
      tracking = true;
      lastX = event.getX();
      lastY = event.getY();
      host.postDelayed(hold, ViewConfiguration.getLongPressTimeout());
      return;
    }
    if (!tracking) return;
    switch (action) {
      case MotionEvent.ACTION_POINTER_DOWN:
        if (event.getPointerCount() != 2 || dragging) { cancel(); return; }
        host.removeCallbacks(hold);
        scrolling = true;
        lastX = (event.getX(0) + event.getX(1)) / 2;
        lastY = (event.getY(0) + event.getY(1)) / 2;
        break;
      case MotionEvent.ACTION_MOVE:
        if (scrolling && event.getPointerCount() != 2) { cancel(); return; }
        float px = scrolling ? (event.getX(0) + event.getX(1)) / 2 : event.getX();
        float py = scrolling ? (event.getY(0) + event.getY(1)) / 2 : event.getY();
        float dx = px - lastX, dy = py - lastY;
        if (!moved && !dragging && Math.hypot(dx, dy) <= slop) return;
        host.removeCallbacks(hold);
        moved = true;
        lastX = px;
        lastY = py;
        if (scrolling) {
          output.scroll(x, y, -dx / scrollUnit, dy / scrollUnit);
        } else {
          x = clamp(x + 1.25f * dx / Math.max(1, host.getWidth()));
          y = clamp(y + 1.25f * dy / Math.max(1, host.getHeight()));
          if (dragging) output.touch(MotionEvent.ACTION_MOVE, x, y);
          output.redraw();
        }
        break;
      case MotionEvent.ACTION_UP:
        if (!dragging && !scrolling && !moved && Math.hypot(event.getX()-lastX, event.getY()-lastY) <= slop) {
          output.touch(MotionEvent.ACTION_DOWN, x, y);
          output.touch(MotionEvent.ACTION_UP, x, y);
        }
        cancel();
        break;
      case MotionEvent.ACTION_POINTER_UP:
      case MotionEvent.ACTION_CANCEL:
        cancel();
        break;
    }
  }

  private static float clamp(float value) { return Math.min(1, Math.max(0, value)); }
}
