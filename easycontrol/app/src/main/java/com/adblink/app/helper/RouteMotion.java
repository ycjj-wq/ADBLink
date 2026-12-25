package com.adblink.app.helper;

import android.animation.ValueAnimator;
import android.os.Build;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.view.inputmethod.InputMethodManager;

/** Animate only the incoming content, never the active video surface or its parent. */
public final class RouteMotion {
  private RouteMotion() {}

  public static void enter(View view, boolean reverse) {
    view.animate().cancel();
    view.setAlpha(1f);
    view.setTranslationX(0);
    if (!view.isLaidOut() || (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())) return;
    view.setTranslationX((reverse ? -16 : 16) * view.getResources().getDisplayMetrics().density);
    view.setAlpha(0.65f);
    view.animate().translationX(0).alpha(1).setInterpolator(new DecelerateInterpolator()).setDuration(180).start();
  }

  public static void tabs(SectionScrollView scroll, View[] tabs, View[] pages, int start) {
    if (tabs.length != pages.length) throw new IllegalArgumentException("Tab and page counts differ");
    scroll.bind(tabs);
    int[] offsets = new int[tabs.length];
    int[] active = {-1};
    for (int i = 0; i < tabs.length; i++) {
      int target = i;
      tabs[i].setOnClickListener(v -> {
        int previous = active[0];
        if (previous == target) {
          scroll.smoothScrollTo(0, 0);
          return;
        }
        if (previous >= 0) {
          offsets[previous] = scroll.getScrollY();
          View focused = pages[previous].findFocus();
          if (focused instanceof EditText) {
            focused.clearFocus();
            InputMethodManager keyboard = (InputMethodManager) scroll.getContext()
              .getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(focused.getWindowToken(), 0);
          }
        }
        active[0] = target;
        for (int j = 0; j < tabs.length; j++) {
          tabs[j].setSelected(j == target);
          pages[j].setVisibility(j == target ? View.VISIBLE : View.GONE);
        }
        if (previous >= 0) {
          scroll.restoreScroll(offsets[target]);
          enter(pages[target], target < previous);
        }
      });
    }
    tabs[start].callOnClick();
  }
}
