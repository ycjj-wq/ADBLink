package com.adblink.app.client.view;

import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowManager;

import com.adblink.app.R;
import com.adblink.app.client.Client;
import com.adblink.app.client.tools.ClientController;
import com.adblink.app.client.tools.ClientStream;
import com.adblink.app.client.tools.ControlPacket;
import java.nio.ByteBuffer;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.entity.Setting;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowSettings;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Proxy;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(application = Application.class, sdk = 28, qualifiers = "zh-rCN-w360dp-h800dp-mdpi",
  shadows = {OverlayPermissionTest.Session.class, OverlayPermissionTest.Stream.class}, instrumentedPackages = "com.adblink.app.client")
public class OverlayPermissionTest {
  @Implements(value = Client.class, isInAndroidSdk = false)
  public static class Session {
    static Device device;
    static ClientController player;
    @Implementation protected static Device getDevice(String uuid) { return device; }
    static Device second;
    static ClientController target;
    @Implementation protected static ClientController getClientController(String uuid) {
      return device.uuid.equals(uuid) ? player : target;
    }
    @Implementation protected static java.util.List<Device> otherDisplays(String uuid) {
      return java.util.Collections.singletonList(second);
    }
    @Implementation protected static boolean isMirroring(String uuid) { return target != null; }
  }

  @Implements(value = ClientStream.class, isInAndroidSdk = false)
  public static class Stream {
    static final java.util.List<ByteBuffer> sent = new java.util.concurrent.CopyOnWriteArrayList<>();
    @Implementation protected void writeToControl(ByteBuffer message) { sent.add(message); }
  }

  private ActivityController<FullActivity> host;
  private FullActivity full;
  private ClientController player;

  @Before public void setup() {
    Context app = RuntimeEnvironment.getApplication();
    app.setTheme(R.style.AppTheme);
    AppData.applicationContext = app;
    AppData.uiHandler = new Handler(Looper.getMainLooper());
    AppData.setting = new Setting(app.getSharedPreferences("setting", Context.MODE_PRIVATE));
    AppData.windowManager = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
    AppData.sensorManager = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
    ShadowSettings.setCanDrawOverlays(false);
    Session.device = new Device("phone", Device.TYPE_NETWORK);
    Session.device.listenClip = false;
    Stream.sent.clear();
    ClientStream stream = org.robolectric.shadow.api.Shadow.newInstanceOf(ClientStream.class);
    Session.player = player = new ClientController(Session.device, stream, () -> {});
    host = Robolectric.buildActivity(FullActivity.class,
      new Intent(app, FullActivity.class).putExtra("uuid", Session.device.uuid).putExtra("playerId", player.playerId)).setup();
    full = host.get();
  }

  @After public void close() {
    if (player != null) {
      HandlerThread worker = ReflectionHelpers.getField(player, "mainThread");
      worker.quit();
      SmallView small = ReflectionHelpers.getField(player, "smallView");
      if (small != null) small.hide();
      MiniView mini = ReflectionHelpers.getField(player, "miniView");
      if (mini != null) mini.hide();
    }
    if (host != null) host.close();
    Session.player = null;
  }

  private void waitFor(BooleanSupplier condition) throws Exception {
    for (int i = 0; i < 250; i++) {
      shadowOf(Looper.getMainLooper()).idle();
      if (condition.getAsBoolean()) return;
      Thread.sleep(10);
    }
    fail("Window did not reach expected state");
  }

  @Test public void obsoleteWindowCannotAttachToAnotherPlayerForTheSameProfile() {
    Intent stale = new Intent(full, FullActivity.class).putExtra("uuid", Session.device.uuid).putExtra("playerId", "old");
    try (ActivityController<FullActivity> launched = Robolectric.buildActivity(FullActivity.class, stale).setup()) {
      assertTrue(launched.get().isFinishing());
      assertSame(full.findViewById(R.id.texture_view_layout), player.getTextureView().getParent());
    }
  }

  @Test public void repeatedPresentationLeavesTheVisiblePlayerAndFocusIntact() {
    assertFalse(player.present());
    assertTrue(full.findViewById(R.id.edit_text).isFocusableInTouchMode());
    assertNull(shadowOf(full).getNextStartedActivity());
    assertFalse(full.isFinishing());
  }

  @Test public void touchpadAndStatsToggleOnTheCurrentPlayer() {
    full.findViewById(R.id.button_more).performClick();
    full.findViewById(R.id.control_pad).performClick();
    assertTrue(player.touchpad());
    assertEquals(android.view.View.GONE, full.findViewById(R.id.bar_view).getVisibility());
    full.findViewById(R.id.button_more).performClick();
    full.findViewById(R.id.control_stats).performClick();
    assertTrue(player.performance());
    full.findViewById(R.id.button_more).performClick();
    assertEquals(android.view.View.VISIBLE, full.findViewById(R.id.stats_note).getVisibility());
    full.findViewById(R.id.control_pad).performClick();
    assertFalse(player.touchpad());
    assertTrue(player.performance());
  }

  @Test public void customQualityPanelOffersIndependentSliders() throws Exception {
    full.findViewById(R.id.button_more).performClick();
    full.findViewById(R.id.control_quality).performClick();
    android.view.ViewGroup options = full.findViewById(R.id.quality_choices);
    int end = options.getChildCount() - 1;
    options.getChildAt(end - 1).performClick();
    android.view.ViewGroup custom = (android.view.ViewGroup)options.getChildAt(end);
    assertEquals(android.view.View.VISIBLE, custom.getVisibility());
    ((android.widget.SeekBar)custom.getChildAt(1)).setProgress(90);
    ((android.widget.SeekBar)custom.getChildAt(3)).setProgress(39);
    ((android.widget.SeekBar)custom.getChildAt(5)).setProgress(4);
    custom.getChildAt(6).performClick();
    assertArrayEquals(new int[]{1920, 40, 5}, player.quality.get(player.quality.index()));
    assertFalse(player.quality.adaptive());
    assertEquals(1600, Session.device.maxSize);
    waitFor(() -> Stream.sent.contains(ControlPacket.quality(1920, 40, 5)));
  }

  @Test public void menuDismissalDoesNotForwardThatTouchToDevice() throws Exception {
    android.view.View surface = player.getTextureView();
    ReflectionHelpers.setField(player, "videoSize", android.util.Pair.create(720, 1280));
    surface.layout(0, 0, 360, 640);
    full.findViewById(R.id.button_more).performClick();
    for (int n = 0; n < 2; n++) {
      for (int action : new int[]{0, 1}) {
        android.view.MotionEvent e = android.view.MotionEvent.obtain(0, 0, action, 90, 160, 0);
        surface.dispatchTouchEvent(e);
        e.recycle();
      }
      assertEquals(android.view.View.GONE, full.findViewById(R.id.bar_view).getVisibility());
    }
    waitFor(() -> Stream.sent.size() >= 2);
    assertEquals(2, Stream.sent.size());
    assertEquals(ControlPacket.createInjectTouchEvent(0, 0, 180, 320, 720, 1280, 1, 0, 0), Stream.sent.get(0));
    assertEquals(ControlPacket.createInjectTouchEvent(1, 0, 180, 320, 720, 1280, 0, 0, 0), Stream.sent.get(1));
  }

  @Test public void autoStartsAtBalancedAndSendsControlProbe() throws Exception {
    full.findViewById(R.id.button_more).performClick();
    full.findViewById(R.id.control_quality).performClick();
    android.view.ViewGroup presets = full.findViewById(R.id.quality_choices);
    presets.getChildAt(0).performClick();
    assertTrue(player.quality.adaptive());
    player.refreshStats();
    waitFor(() -> Stream.sent.size() >= 2);
    assertEquals(ControlPacket.quality(1600, 60, 4), Stream.sent.get(0));
    assertEquals(ControlPacket.TYPE_PING, Stream.sent.get(1).get(0) & 255);
  }

  @Test public void activeDisplayPickerRejectsStaleSessionsThenOpensOnlyChosenTarget() {
    Device other = Session.second = new Device("tablet", Device.TYPE_NETWORK);
    other.listenClip = false;
    ClientController remote = Session.target = new ClientController(other,
      org.robolectric.shadow.api.Shadow.newInstanceOf(ClientStream.class), () -> {});
    try {
      full.findViewById(R.id.button_more).performClick();
      full.findViewById(R.id.control_switch).performClick();
      android.view.ViewGroup options = full.findViewById(R.id.switch_choices);
      assertEquals(1, options.getChildCount());
      Session.target = null;
      options.getChildAt(0).performClick();
      assertFalse(ReflectionHelpers.<Boolean>getField(remote, "openingFull"));
      Session.target = remote;
      full.findViewById(R.id.button_more).performClick();
      full.findViewById(R.id.control_switch).performClick();
      options.getChildAt(0).performClick();
      assertTrue(ReflectionHelpers.<Boolean>getField(remote, "openingFull"));
      Intent next = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedActivity();
      assertEquals("tablet", next.getStringExtra("uuid"));
      assertFalse(ReflectionHelpers.<Boolean>getField(player, "openingFull"));
    } finally {
      ReflectionHelpers.<HandlerThread>getField(remote, "mainThread").quit();
      Session.second = null;
      Session.target = null;
    }
  }

  private void request(int button, boolean openSettings) throws Exception {
    full.findViewById(R.id.button_more).performClick();
    full.findViewById(button).performClick();
    waitFor(() -> ShadowDialog.getLatestDialog() != null && ShadowDialog.getLatestDialog().isShowing());
    AlertDialog prompt = (AlertDialog) ShadowDialog.getLatestDialog();
    assertSame(full.findViewById(R.id.texture_view_layout), player.getTextureView().getParent());
    assertFalse(full.isFinishing());
    prompt.getButton(openSettings ? DialogInterface.BUTTON_POSITIVE : DialogInterface.BUTTON_NEGATIVE).performClick();
    shadowOf(Looper.getMainLooper()).idle();
    Intent intent = shadowOf(full).getNextStartedActivity();
    if (openSettings) {
      assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, intent.getAction());
      assertEquals("package:" + full.getPackageName(), intent.getDataString());
      host.pause().stop();
    } else assertNull(intent);
  }

  @Test public void cancelAndDenyKeepTheSamePlayer() throws Exception {
    request(R.id.control_mode, false);
    request(R.id.control_mode, true);
    host.restart().start().resume();
    shadowOf(Looper.getMainLooper()).idle();
    assertFalse(full.isFinishing());
    assertSame(full.findViewById(R.id.texture_view_layout), player.getTextureView().getParent());
    assertNull(shadowOf(full).getNextStartedActivity());
  }

  @Test public void grantingPermissionMovesExistingPlayerToSmallWindow() throws Exception {
    request(R.id.control_mode, true);
    ShadowSettings.setCanDrawOverlays(true);
    host.restart().start().resume();
    waitFor(full::isFinishing);
    SmallView small = ReflectionHelpers.getField(player, "smallView");
    assertTrue(small.isShow());
    assertNotNull(player.getTextureView().getParent());
    assertNotSame(full.findViewById(R.id.texture_view_layout), player.getTextureView().getParent());
  }

  @Test public void blockedWindowKeepsFullScreenEvenWithPermission() throws Exception {
    ShadowSettings.setCanDrawOverlays(true);
    WindowManager windows = AppData.windowManager;
    boolean[] attempted = {false};
    AppData.windowManager = (WindowManager) Proxy.newProxyInstance(getClass().getClassLoader(),
      new Class[]{WindowManager.class}, (proxy, method, args) -> {
        if ("addView".equals(method.getName())) {
          attempted[0] = true;
          throw new WindowManager.BadTokenException("Overlay denied");
        }
        return method.invoke(windows, args);
      });
    try {
      full.findViewById(R.id.button_more).performClick();
      full.findViewById(R.id.control_mode).performClick();
      waitFor(() -> attempted[0]);
      assertFalse(full.isFinishing());
      assertSame(full.findViewById(R.id.texture_view_layout), player.getTextureView().getParent());
    } finally {
      AppData.windowManager = windows;
    }
  }

  @Test public void miniWindowResumesTheModeThatWasRequested() throws Exception {
    request(R.id.control_mini, true);
    ShadowSettings.setCanDrawOverlays(true);
    host.restart().start().resume();
    waitFor(full::isFinishing);
    assertNotNull(ReflectionHelpers.getField(player, "miniView"));
    assertNull(player.getTextureView().getParent());
  }

  @Test public void mirrorPanelExposesSessionPresetsAndWaitsForVideoBeforeRecording() {
    full.findViewById(R.id.button_more).performClick();
    full.findViewById(R.id.control_quality).performClick();
    android.view.ViewGroup presets = full.findViewById(R.id.quality_choices);
    assertEquals(android.view.View.VISIBLE, presets.getVisibility());
    StringBuilder labels = new StringBuilder();
    for (int i = 0; i < presets.getChildCount(); i++)
      if (presets.getChildAt(i) instanceof android.widget.TextView)
        labels.append(((android.widget.TextView)presets.getChildAt(i)).getText());
    for (int name : new int[]{R.string.quality_default, R.string.quality_low, R.string.quality_fast,
      R.string.quality_normal, R.string.quality_high, R.string.quality_auto, R.string.quality_custom})
      assertTrue(labels.toString().contains(full.getString(name)));
    assertTrue(labels.toString().contains("1920"));
    full.findViewById(R.id.control_record).performClick();
    assertFalse(player.recorder.active());
    assertEquals(android.view.View.GONE, full.findViewById(R.id.record_badge).getVisibility());
    full.findViewById(R.id.button_more).performClick();
    assertEquals(android.view.View.GONE, presets.getVisibility());
  }
}
