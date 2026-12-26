package com.adblink.app.helper;

import android.app.Application;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.MotionEvent;
import android.widget.TextView;
import com.adblink.app.R;
import com.adblink.app.databinding.ViewDeviceToolsBinding;
import com.adblink.app.databinding.ActivitySetBinding;
import com.adblink.app.databinding.ActivitySystemLogBinding;
import com.adblink.app.databinding.ActivityDeviceDetailBinding;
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
public class DeviceLayoutTest {
  private void check(int width, float scale) {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.AppTheme);
    RuntimeEnvironment.setFontScale(scale);
    LayoutInflater inflater = LayoutInflater.from(context);
    ViewDeviceToolsBinding tools = ViewDeviceToolsBinding.inflate(inflater);
    assertNotNull(tools.menuAddress);
    for (boolean pressed : new boolean[]{true, false}) {
      tools.liveToggle.setPressed(pressed);
      android.graphics.drawable.GradientDrawable surface =
        (android.graphics.drawable.GradientDrawable) tools.liveToggle.getBackground().getCurrent();
      assertTrue(android.graphics.Color.alpha(surface.getColor().getDefaultColor()) < 64);
      assertEquals(context.getResources().getColor(R.color.ice), tools.liveToggle.getCurrentTextColor());
    }
    android.widget.LinearLayout sheet = tools.getRoot();
    RouteMotion.tabs(tools.toolScroll, new View[]{tools.tabControl, tools.tabManage, tools.tabLink},
      new View[]{tools.controlPage, tools.managePage, tools.linkPage}, 0);
    for (View tab : new View[]{tools.tabControl, tools.tabManage, tools.tabLink}) {
      tab.performClick();
      sheet.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY));
      sheet.layout(0, 0, width, 360);
      assertTrue(tab.isSelected());
      assertTrue(tools.toolScroll.canScrollVertically(1));
      TextView[] rows = tab == tools.tabControl
        ? new TextView[]{tools.cardCamera, tools.cardQr, tools.cardScreenshot, tools.cardRemote, tools.cardMic, tools.cardLocation}
        : tab == tools.tabManage
        ? new TextView[]{tools.cardRecover, tools.cardFileManager, tools.cardAppManager, tools.cardTelemetry, tools.cardPushFile,
          tools.cardShell, tools.cardLog, tools.cardDownload}
        : new TextView[]{tools.profile};
      for (TextView tool : rows) {
        assertTrue(tool.getText() + " height=" + tool.getHeight(), tool.getHeight() >= 48);
        assertTrue(tool.getWidth() >= 160);
        assertNotNull(tool.getCompoundDrawablesRelative()[0]);
        assertTrue(tool.getHeight() >= tool.getLayout().getHeight() + tool.getCompoundPaddingTop() + tool.getCompoundPaddingBottom());
      }
    }
    ActivitySetBinding settings = ActivitySetBinding.inflate(inflater);
    measure(settings.getRoot(), width);
    assertTrue(settings.cardDiagnostics.getHeight() >= 72);
    assertTrue(settings.cardFastboot.getHeight() >= 72);
  }
  static void measure(View view, int width) {
    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
    view.layout(0, 0, width, view.getMeasuredHeight());
  }
  @Test public void segmentedTabsUseOneTrackAndEqualTouchTargets() {
    checkTabs();
  }

  @Test @Config(qualifiers = "en-rUS-w320dp-h640dp-night-mdpi")
  public void segmentedTabsInDarkTheme() { checkTabs(); }

  private void checkTabs() {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.AppTheme);
    RuntimeEnvironment.setFontScale(1.5f);
    LayoutInflater inflater = LayoutInflater.from(context);
    for (int[] screen : new int[][]{
      {R.layout.view_device_header, R.id.show_all, 288},
      {R.layout.view_device_tools, R.id.tab_control, 320},
      {R.layout.activity_device_detail, R.id.tab_profile, 320},
      {R.layout.activity_app_manager, R.id.filter_all, 320},
      {R.layout.view_mirror_controls, R.id.tab_window, 224}}) {
      View root = inflater.inflate(screen[0], null);
      View saved = root.findViewById(R.id.saved_devices);
      if (saved != null) saved.setVisibility(View.VISIBLE);
      TextView selected = root.findViewById(screen[1]);
      selected.setSelected(true);
      measure(root, screen[2]);
      android.view.ViewGroup track = (android.view.ViewGroup) selected.getParent();
      assertNotNull(track.getBackground());
      for (int i = 0; i < track.getChildCount(); i++) {
        TextView tab = (TextView) track.getChildAt(i);
        assertTrue(tab.getWidth() >= 48 && tab.getHeight() >= 48);
        assertEquals(selected.getHeight(), tab.getHeight());
        assertTrue(tab.getHeight() >= tab.getLayout().getHeight() + tab.getPaddingTop() + tab.getPaddingBottom());
        assertEquals(context.getResources().getColor(i == 0 ? R.color.onPrimary : R.color.onBackgroundSecond),
          tab.getCurrentTextColor());
        if (i > 0) {
          android.graphics.drawable.ColorDrawable fill = (android.graphics.drawable.ColorDrawable) tab.getBackground().getCurrent();
          assertEquals(0, fill.getAlpha());
        }
      }
    }
  }

  @Test public void scrollIndicatorsAreHiddenButLongContentStillScrolls() {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.AppTheme);
    LayoutInflater inflater = LayoutInflater.from(context);
    for (int layout : new int[]{R.layout.activity_main, R.layout.activity_app_manager, R.layout.activity_file_manager,
        R.layout.view_device_tools, R.layout.activity_device_detail, R.layout.view_mirror_controls, R.layout.activity_telemetry,
        R.layout.activity_shell, R.layout.activity_system_log, R.layout.module_dialog, R.layout.dialog_log_filter}) {
      assertNoBars(inflater.inflate(layout, null));
    }
    ViewDeviceToolsBinding ui = ViewDeviceToolsBinding.inflate(inflater);
    layoutPanel(ui.getRoot());
    ui.toolScroll.scrollTo(0, 60);
    assertEquals(60, ui.toolScroll.getScrollY());
  }

  private void assertNoBars(View view) {
    if (view instanceof android.widget.AbsListView || view instanceof android.widget.ScrollView
        || view instanceof android.widget.HorizontalScrollView) {
      assertFalse(view.isVerticalScrollBarEnabled());
      assertFalse(view.isHorizontalScrollBarEnabled());
    }
    if (view instanceof android.view.ViewGroup) {
      android.view.ViewGroup parent = (android.view.ViewGroup) view;
      for (int i = 0; i < parent.getChildCount(); i++) assertNoBars(parent.getChildAt(i));
    }
  }

  @Test public void telemetryActionsAndFileRowsFitCompactScreens() {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.AppTheme);
    RuntimeEnvironment.setFontScale(1.5f);
    LayoutInflater inflater = LayoutInflater.from(context);
    View card = inflater.inflate(R.layout.item_telemetry, null);
    TextView action = card.findViewById(R.id.primary_action);
    action.setText(R.string.tc_enable);
    measure(card, 264);
    View remove = card.findViewById(R.id.remove_package);
    assertTrue(action.getHeight() >= 48);
    assertEquals(action.getHeight(), remove.getHeight());
    assertTrue(action.getRight() < remove.getLeft());
    View file = inflater.inflate(R.layout.item_file, null);
    TextView name = file.findViewById(R.id.file_name);
    name.setText("2026-12-25 录屏文件 testing a very long file name.mp4");
    measure(file, 256);
    assertTrue(name.getWidth() >= 120);
    assertTrue(name.getLineCount() <= 2);
    assertTrue(file.findViewById(R.id.button_manage).getWidth() >= 48);
  }

  @Test public void classNameIsNotShownAsAnApplicationLabel() {
    Context context = RuntimeEnvironment.getApplication();
    android.content.pm.PackageInfo pkg = new android.content.pm.PackageInfo();
    pkg.packageName = "example.unlabeled.viewer";
    pkg.applicationInfo = new android.content.pm.ApplicationInfo();
    pkg.applicationInfo.packageName = pkg.packageName;
    pkg.applicationInfo.name = "example.unlabeled.ViewerApplication";
    org.robolectric.Shadows.shadowOf(context.getPackageManager()).installPackage(pkg);
    assertEquals("Viewer", AppLabelTools.getLabel(context, pkg.packageName));
  }

  @Test public void qrSourcesAndActionsFitSmallScreensWithLargeFonts() {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.QrTheme);
    RuntimeEnvironment.setFontScale(1.5f);
    View root = LayoutInflater.from(context).inflate(R.layout.activity_remote_qr, null);
    root.findViewById(R.id.result_card).setVisibility(View.VISIBLE);
    root.measure(View.MeasureSpec.makeMeasureSpec(288, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY));
    root.layout(0, 0, 288, 480);
    assertTrue(root.findViewById(R.id.page).canScrollVertically(1));
    for (int id : new int[]{R.id.scan, R.id.photo, R.id.screen, R.id.copy, R.id.send, R.id.push, R.id.stream}) {
      TextView action = root.findViewById(id);
      assertTrue(action.getHeight() >= 48);
      assertTrue(action.getText().toString(), action.getHeight() >= action.getLayout().getHeight()
          + action.getCompoundPaddingTop() + action.getCompoundPaddingBottom());
    }
  }

  @Test public void toolsOnSmallPhone() { check(288, 1f); }
  @Test public void toolsWithLargeFonts() { check(328, 1.5f); }
  @Test public void logToolbarFitsCompactScreens() {
    checkLogToolbar(288, 1f);
    checkLogToolbar(360, 1.5f);
  }

  @Test @Config(qualifiers = "en-rUS-w320dp-h640dp-mdpi")
  public void logToolbarInEnglish() {
    checkLogToolbar(320, 1.3f);
  }

  private void checkLogToolbar(int width, float scale) {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.AppTheme);
    RuntimeEnvironment.setFontScale(scale);
    ActivitySystemLogBinding ui = ActivitySystemLogBinding.inflate(LayoutInflater.from(context));
    View root = ui.getRoot();
    root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY));
    root.layout(0, 0, width, 640);
    assertEquals(1, ui.buttonAuto.getLineCount());
    assertTrue(ui.buttonAuto.getRight() <= ui.buttonRefresh.getLeft());
    assertTrue(ui.buttonRefresh.getRight() <= ui.buttonClear.getLeft());
    assertEquals(ui.buttonRefresh.getHeight(), ui.buttonClear.getHeight());
    assertTrue(ui.buttonClear.getWidth() >= 48);
    assertTrue(ui.logView.getHeight() >= 400);
  }

  private void swipe(View view, int x, int y, int dx, int dy) {
    int[] actions = {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP};
    for (int i = 0; i < actions.length; i++) {
      MotionEvent event = MotionEvent.obtain(0, 40L * i, actions[i], x + dx * i / 2f, y + dy * i / 2f, 0);
      view.dispatchTouchEvent(event);
      event.recycle();
    }
  }

  @Test public void horizontalGestureChangesOnlyOneSectionAndVerticalScrollStaysLocal() {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.AppTheme);
    ViewDeviceToolsBinding ui = ViewDeviceToolsBinding.inflate(LayoutInflater.from(context));
    RouteMotion.tabs(ui.toolScroll, new View[]{ui.tabControl, ui.tabManage, ui.tabLink},
      new View[]{ui.controlPage, ui.managePage, ui.linkPage}, 0);
    View root = ui.getRoot();
    root.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(540, View.MeasureSpec.EXACTLY));
    root.layout(0, 0, 320, 540);
    swipe(ui.toolScroll, 250, 100, -190, -4);
    assertTrue(ui.tabManage.isSelected());
    swipe(ui.toolScroll, 180, 160, -80, -145);
    assertTrue(ui.tabManage.isSelected());
    swipe(ui.toolScroll, 50, 100, 180, 2);
    assertTrue(ui.tabControl.isSelected());
    swipe(ui.toolScroll, 50, 100, 190, 0);
    assertTrue(ui.tabControl.isSelected());
  }

  private void layoutPanel(View root) {
    root.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY));
    root.layout(0, 0, 320, 360);
  }

  @Test public void consolePreservesScrollForEachSection() {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.AppTheme);
    ViewDeviceToolsBinding ui = ViewDeviceToolsBinding.inflate(LayoutInflater.from(context));
    RouteMotion.tabs(ui.toolScroll, new View[]{ui.tabControl, ui.tabManage, ui.tabLink},
      new View[]{ui.controlPage, ui.managePage, ui.linkPage}, 0);
    layoutPanel(ui.getRoot());
    ui.toolScroll.scrollTo(0, 80);
    assertEquals(80, ui.toolScroll.getScrollY());
    ui.tabManage.performClick();
    layoutPanel(ui.getRoot());
    assertEquals(0, ui.toolScroll.getScrollY());
    ui.toolScroll.scrollTo(0, 120);
    ui.tabControl.performClick();
    layoutPanel(ui.getRoot());
    assertEquals(80, ui.toolScroll.getScrollY());
    ui.tabManage.performClick();
    layoutPanel(ui.getRoot());
    assertEquals(120, ui.toolScroll.getScrollY());
  }

  @Test public void editingDeviceNameDoesNotSwipeToOptions() {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.AppTheme);
    ActivityDeviceDetailBinding ui = ActivityDeviceDetailBinding.inflate(LayoutInflater.from(context));
    RouteMotion.tabs(ui.detailScroll, new View[]{ui.tabProfile, ui.tabOptions},
      new View[]{ui.profilePage, ui.optionsPage}, 0);
    layoutPanel(ui.getRoot());
    android.graphics.Rect bounds = new android.graphics.Rect();
    ui.name.getDrawingRect(bounds);
    ui.detailScroll.offsetDescendantRectToMyCoords(ui.name, bounds);
    swipe(ui.detailScroll, bounds.right - 10, bounds.centerY(), -160, 0);
    assertTrue(ui.tabProfile.isSelected());
    swipe(ui.detailScroll, 250, 12, -180, 0);
    assertTrue(ui.tabOptions.isSelected());
  }

  @Test public void licenseListAndFullTextsWorkOffline() throws Exception {
    android.content.res.AssetManager assets = RuntimeEnvironment.getApplication().getAssets();
    assertTrue(LicenseNotices.read(assets, "THIRD_PARTY.md").contains("Easycontrol"));
    assertTrue(LicenseNotices.read(assets, "LICENSE").contains("GNU GENERAL PUBLIC LICENSE"));
    java.util.Set<String> names = LicenseNotices.components(assets);
    assertTrue(names.size() >= 9);
    for (String name : names) assertFalse(LicenseNotices.read(assets, "third_party/" + name + "/LICENSE").isEmpty());
  }

  @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-mdpi")
  public void compactChineseLargeText() { checkScreens(320, 560, 1.5f); }

  @Test @Config(qualifiers = "en-rUS-w568dp-h320dp-land-mdpi")
  public void landscapeEnglishTools() { checkScreens(568, 300, 1.3f); }

  @Test @Config(qualifiers = "en-rUS-w320dp-h640dp-night-mdpi")
  public void compactNightScreensWithLargeText() { checkScreens(288, 560, 1.3f); }

  @Test @Config(qualifiers = "zh-rCN-w568dp-h320dp-land-mdpi")
  public void landscapeToolsAndHistory() { checkScreens(568, 300, 1.3f); }

  private void checkScreens(int width, int height, float scale) {
    Context context = RuntimeEnvironment.getApplication();
    context.setTheme(R.style.AppTheme);
    RuntimeEnvironment.setFontScale(scale);
    LayoutInflater inflater = LayoutInflater.from(context);
    for (int layout : new int[]{R.layout.activity_main, R.layout.activity_send_files, R.layout.activity_multi_device, R.layout.activity_grid,
      R.layout.activity_app_manager, R.layout.activity_telemetry, R.layout.activity_performance, R.layout.activity_camera,
      R.layout.activity_file_manager, R.layout.activity_device_detail, R.layout.activity_location, R.layout.activity_mic,
      R.layout.activity_adb_key, R.layout.activity_online_download, R.layout.activity_screenshot,
      R.layout.activity_remote_control, R.layout.activity_diagnostics, R.layout.activity_fastboot, R.layout.activity_shell}) {
      View root = inflater.inflate(layout, null);
      root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
      root.layout(0, 0, width, height);
      for (int id : new int[]{R.id.batch, R.id.grid, R.id.manage, R.id.pick_all, R.id.button_stop,
        R.id.send, R.id.cancel, R.id.catalog, R.id.button_switch, R.id.button_save, R.id.button_record, R.id.button_capture, R.id.button_send, R.id.ok,
        R.id.current_path, R.id.button_install, R.id.button_set, R.id.back_button}) {
        View action = root.findViewById(id);
        if (action == null || action.getVisibility() != View.VISIBLE) continue;
        android.graphics.Rect bounds = new android.graphics.Rect();
        action.getDrawingRect(bounds);
        ((android.view.ViewGroup)root).offsetDescendantRectToMyCoords(action, bounds);
        String label = context.getResources().getResourceEntryName(layout) + " / "
          + context.getResources().getResourceEntryName(id) + " " + bounds;
        assertTrue(label, action.getWidth() >= 48 && action.getHeight() >= 48);
        assertTrue(label, bounds.left >= 0 && bounds.right <= width);
        // The key editor scrolls to the save action below its two input fields.
        if (layout != R.layout.activity_adb_key) assertTrue(label, bounds.top >= 0 && bounds.bottom <= height);
      }
    }
    View row = inflater.inflate(R.layout.item_devices_item, null);
    TextView action = row.findViewById(R.id.connection_action);
    action.setText(R.string.usb_reconnect);
    ((TextView)row.findViewById(R.id.connection_status)).setText(R.string.usb_pending);
    measure(row, width - 32);
    assertTrue(action.getHeight() >= 48);
    assertTrue(row.findViewById(R.id.device_name).getWidth() >= 96);
  }
}
