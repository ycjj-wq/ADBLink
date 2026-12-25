package com.adblink.app.client.view;

import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

/** Constrained to the player's own window, so no additional overlay permission is needed. */
final class FloatingButton implements View.OnTouchListener {
  private final int slop;
  private final View button;
  private final Runnable dim;
  private float x, y, downX, downY;
  private boolean moved;

  @SuppressLint("ClickableViewAccessibility")
  FloatingButton(View button) {
    this.button = button;
    slop = ViewConfiguration.get(button.getContext()).getScaledTouchSlop();
    dim = () -> button.animate().alpha(.64f).setDuration(220).start();
    button.setOnTouchListener(this);
    button.postDelayed(dim, 2400);
    ((View) button.getParent()).addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
      if (r-l != or-ol || b-t != ob-ot) button.post(() -> dock(false));
    });
  }

  private void dock(boolean animate) {
    if (!(button.getParent() instanceof ViewGroup)) return;
    ViewGroup parent = (ViewGroup) button.getParent();
    float right = Math.max(0, parent.getWidth() - button.getWidth());
    float endX = button.getX() > right / 2 ? right : 0;
    float endY = Math.max(0, Math.min(parent.getHeight()-button.getHeight(), button.getY()));
    if (animate) button.animate().x(endX).y(endY).setDuration(160).start();
    else {
      button.setX(endX);
      button.setY(endY);
    }
  }

  @Override public boolean onTouch(View v, MotionEvent e) {
    switch (e.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        v.removeCallbacks(dim);
        v.animate().cancel();
        v.setAlpha(1);
        x = v.getX();
        y = v.getY();
        downX = e.getRawX();
        downY = e.getRawY();
        moved = false;
        break;
      case MotionEvent.ACTION_MOVE:
        float dx = e.getRawX() - downX;
        float dy = e.getRawY() - downY;
        moved |= Math.hypot(dx, dy) > slop;
        if (moved) {
          View parent = (View) v.getParent();
          v.setX(Math.max(0, Math.min(parent.getWidth() - v.getWidth(), x + dx)));
          v.setY(Math.max(0, Math.min(parent.getHeight() - v.getHeight(), y + dy)));
        }
        break;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        if (moved) dock(true);
        else if (e.getActionMasked() == MotionEvent.ACTION_UP) v.performClick();
        v.postDelayed(dim, 2400);
        break;
    }
    return true;
  }
}
