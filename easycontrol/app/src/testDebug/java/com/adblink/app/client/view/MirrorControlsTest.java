package com.adblink.app.client.view;

import android.app.Application;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import com.adblink.app.helper.SectionScrollView;
import android.widget.TextView;

import com.adblink.app.R;
import com.adblink.app.entity.Device;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(application = Application.class, sdk = 28, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
public class MirrorControlsTest {
  @Test public void portrait() { check(true, 320, 540); }

  @Test @Config(qualifiers = "en-rUS-w640dp-h320dp-land-mdpi")
  public void landscape() { check(true, 640, 320); }

  @Test public void floatingWindow() { check(false, 240, 280); }

  @Test public void shortcutsFollowDeviceAcrossWindowTypes() {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.AppTheme);
    View root = bind(context, "first", R.layout.activity_full);
    root.findViewById(R.id.control_edit).performClick();
    android.view.ViewGroup editor = root.findViewById(R.id.shortcut_editor);
    root.findViewById(R.id.tab_audio).performClick();
    assertEquals(View.GONE, ((View)editor.getParent()).getVisibility());
    root.findViewById(R.id.tab_window).performClick();
    assertEquals(View.VISIBLE, ((View)editor.getParent()).getVisibility());
    editor.getChildAt(2).performClick(); // remove back
    editor.getChildAt(2).performClick(); // add back at the end
    editor.getChildAt(1).performClick();
    assertEquals(View.GONE, editor.getVisibility());
    View small = bind(context, "first", R.layout.module_small_view);
    android.view.ViewGroup row = small.findViewById(R.id.shortcuts);
    assertEquals(4, row.getChildCount());
    assertEquals(context.getString(R.string.remote_home), row.getChildAt(0).getContentDescription());
    assertEquals(context.getString(R.string.remote_back), row.getChildAt(3).getContentDescription());
    View other = bind(context, "second", R.layout.activity_full);
    row = other.findViewById(R.id.shortcuts);
    assertEquals(context.getString(R.string.remote_back), row.getChildAt(0).getContentDescription());
  }

  private View bind(Context context, String uuid, int layout) {
    View root = LayoutInflater.from(context).inflate(layout, null);
    android.view.ViewGroup panel = root.findViewById(R.id.bar_view);
    MirrorControls.bind(panel, root.findViewById(R.id.nav_bar), new Device(uuid, Device.TYPE_NETWORK),
      null, () -> {}, root.findViewById(R.id.button_auto_rotate));
    MirrorControls.toggle(panel);
    return root;
  }

  private void check(boolean full, int width, int height) {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.AppTheme);
    RuntimeEnvironment.setFontScale(1.5f);
    View root = LayoutInflater.from(context).inflate(full ? R.layout.activity_full : R.layout.module_small_view, null);
    android.view.ViewGroup panel = root.findViewById(R.id.bar_view);
    View nav = root.findViewById(R.id.nav_bar);
    Device device = new Device("phone", Device.TYPE_NETWORK);
    MirrorControls.bind(panel, nav, device, null, () -> nav.setVisibility(View.GONE), root.findViewById(R.id.button_auto_rotate));
    MirrorControls.toggle(panel);
    root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
    root.layout(0, 0, width, height);
    assertTrue(panel.getBottom() <= height);
    SectionScrollView scroll = panel.findViewById(R.id.mirror_scroll);
    assertTrue(scroll.canScrollVertically(1));
    View tabs = (View) panel.findViewById(R.id.tab_window).getParent();
    assertTrue(tabs.getBottom() <= scroll.getTop());
    scroll.scrollTo(0, 100);
    assertEquals(100, scroll.getScrollY());
    assertEquals(0, panel.getScrollY());
    assertTrue(root.findViewById(R.id.tab_window).isSelected());
    for (int id : new int[]{R.id.control_mode, R.id.control_app, R.id.control_mini, R.id.control_light,
      R.id.control_light_off, R.id.control_power, R.id.control_rotate, R.id.control_nav_bar, R.id.control_up,
      R.id.control_down, R.id.control_close}) {
      if (id == R.id.control_light || id == R.id.control_nav_bar || id == R.id.control_up) {
        panel.findViewById(id == R.id.control_light ? R.id.tab_keys :
          id == R.id.control_nav_bar ? R.id.tab_window : R.id.tab_audio).performClick();
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, width, height);
      }
      if (id == R.id.control_light) assertEquals(0, scroll.getScrollY());
      if (id == R.id.control_nav_bar) assertEquals(100, scroll.getScrollY());
      TextView button = panel.findViewById(id);
      assertTrue(button.hasOnClickListeners());
      assertTrue(button.getText().length() > 0);
      assertTrue(button.getHeight() >= 48);
    }
    assertEquals(View.GONE, root.findViewById(R.id.key_page).getVisibility());
    assertEquals(View.VISIBLE, root.findViewById(R.id.sound_page).getVisibility());
    panel.findViewById(R.id.tab_window).performClick();
    panel.findViewById(R.id.control_nav_bar).performClick();
    assertEquals(View.GONE, nav.getVisibility());
    assertEquals(View.GONE, panel.getVisibility());
    MirrorControls.toggle(panel);
    assertTrue(panel.isFocusable());
    assertTrue(panel.performClick());
    assertEquals(View.GONE, panel.getVisibility());
    assertEquals(View.VISIBLE, root.findViewById(full ? R.id.button_more : R.id.bar).getVisibility());
  }
}
