package com.adblink.app.helper;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.Spinner;

/** Only the current panel handles paging. Leave text editing and switch dragging to Android. */
public final class SectionScrollView extends ScrollView {
  private final int slop;
  private View[] tabs;
  private float originX, originY;
  private boolean horizontal, vertical;
  private int pendingScroll = -1;

  public SectionScrollView(Context context, AttributeSet attrs) {
    super(context, attrs);
    slop = ViewConfiguration.get(context).getScaledTouchSlop();
  }

  void bind(View[] tabs) { this.tabs = tabs; }

  public void restoreScroll(int y) {
    pendingScroll = y;
    requestLayout();
  }

  @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
    super.onLayout(changed, left, top, right, bottom);
    if (pendingScroll >= 0) {
      scrollTo(0, pendingScroll);
      pendingScroll = -1;
    }
  }

  private static boolean editing(View view, float x, float y) {
    if (view instanceof EditText || view instanceof CompoundButton || view instanceof Spinner || view instanceof android.widget.SeekBar) return true;
    if (!(view instanceof ViewGroup)) return false;
    ViewGroup group = (ViewGroup) view;
    for (int i = group.getChildCount() - 1; i >= 0; i--) {
      View child = group.getChildAt(i);
      if (child.getVisibility() != VISIBLE) continue;
      float localX = x + group.getScrollX() - child.getX();
      float localY = y + group.getScrollY() - child.getY();
      if (localX >= 0 && localX < child.getWidth() && localY >= 0 && localY < child.getHeight()) {
        return editing(child, localX, localY);
      }
    }
    return false;
  }

  @Override public boolean dispatchTouchEvent(MotionEvent event) {
    int action = event.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
      horizontal = false;
      originX = event.getX();
      originY = event.getY();
      vertical = editing(this, originX, originY);
    } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
      vertical = true; // Don't change pages on a multi-touch gesture.
    } else if (action == MotionEvent.ACTION_MOVE && !vertical && !horizontal) {
      float dx = Math.abs(event.getX() - originX);
      float dy = Math.abs(event.getY() - originY);
      if (dx > slop && dx > 2 * dy) {
        horizontal = true;
        // Cancel both item presses and ScrollView's own gesture on empty space.
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
      } else if (dy > slop) {
        vertical = true;
      }
    }
    if (!horizontal) return super.dispatchTouchEvent(event);
    if (action == MotionEvent.ACTION_UP && !vertical && tabs != null) {
      float dx = event.getX() - originX;
      if (Math.abs(dx) >= Math.max(3 * slop, getWidth() * 0.16f)) {
        int step = (dx < 0 ? 1 : -1) * (getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -1 : 1);
        for (int i = 0; i < tabs.length; i++) {
          if (!tabs[i].isSelected()) continue;
          int next = i + step;
          if (next >= 0 && next < tabs.length) tabs[next].performClick();
          break;
        }
      }
    }
    return true;
  }
}
