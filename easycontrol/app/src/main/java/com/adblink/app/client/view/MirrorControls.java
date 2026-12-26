package com.adblink.app.client.view;

import android.content.Context;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.ByteBuffer;

import com.adblink.app.R;
import com.adblink.app.client.Client;
import com.adblink.app.client.tools.ClientController;
import com.adblink.app.client.tools.ControlPacket;
import com.adblink.app.databinding.ViewMirrorControlsBinding;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.RouteMotion;
import com.adblink.app.helper.SectionScrollView;

/** The panel belongs to its player, including when several floating windows are open. */
final class MirrorControls {
  private MirrorControls() {}

  static void bind(ViewGroup panel, View nav, Device device, ClientController controller,
                   Runnable toggleNav, View rotateLock) {
    ViewMirrorControlsBinding ui = ViewMirrorControlsBinding.bind(panel.getChildAt(0));
    panel.setOnClickListener(v -> panel.setVisibility(View.GONE));
    RouteMotion.tabs(ui.mirrorScroll,
      new View[]{ui.tabWindow, ui.tabKeys, ui.tabAudio},
      new View[]{ui.windowPage, ui.keyPage, ui.soundPage}, 0);
    boolean full = rotateLock != null;
    ui.controlMode.setCompoundDrawablesRelativeWithIntrinsicBounds(
      full ? R.drawable.window_restore : R.drawable.expand, 0, 0, 0);
    ui.controlMode.setText(full ? R.string.mirror_small : R.string.mirror_full);
    ui.controlMode.setOnClickListener(v -> controller.handleAction(full ? "changeToSmall" : "changeToFull", null, 0));
    ui.controlMini.setOnClickListener(v -> controller.handleAction("changeToMini", null, 0));
    ui.controlClose.setOnClickListener(v -> {
      if (controller != null && Client.getClientController(device.uuid) == controller)
        Client.sendAction(device.uuid, "close", null, 0);
    });
    if (!device.startApp.isEmpty()) ui.controlApp.setVisibility(View.GONE);
    action(ui.controlApp, panel, controller, "changeToApp");
    action(ui.controlRotate, panel, controller, "buttonRotate");
    action(ui.controlPower, panel, controller, "buttonPower");
    action(ui.controlLight, panel, controller, "buttonLight");
    action(ui.controlLightOff, panel, controller, "buttonLightOff");
    ui.controlAuto.setVisibility(full ? View.VISIBLE : View.GONE);
    if (full) ui.controlAuto.setOnClickListener(v -> {
      rotateLock.performClick();
      panel.setVisibility(View.GONE);
    });
    Runnable label = () -> ui.controlNavBar.setText(nav.getVisibility() == View.VISIBLE
      ? R.string.mirror_hide_nav : R.string.mirror_show_nav);
    label.run();
    ui.controlNavBar.setOnClickListener(v -> {
      toggleNav.run();
      label.run();
      panel.setVisibility(View.GONE);
    });
    key(ui.controlUp, controller, KeyEvent.KEYCODE_VOLUME_UP);
    key(ui.controlDown, controller, KeyEvent.KEYCODE_VOLUME_DOWN);
    key(ui.controlMute, controller, KeyEvent.KEYCODE_VOLUME_MUTE);
    key(ui.controlPlay, controller, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
    key(ui.controlWake, controller, KeyEvent.KEYCODE_WAKEUP);
    key(ui.controlSleep, controller, KeyEvent.KEYCODE_SLEEP);
    systemPanel(ui.controlNotify, panel, controller, ControlPacket.TYPE_EXPAND_NOTIFICATION_PANEL);
    systemPanel(ui.controlQuick, panel, controller, ControlPacket.TYPE_EXPAND_SETTINGS_PANEL);
    systemPanel(ui.controlCollapse, panel, controller, ControlPacket.TYPE_COLLAPSE_PANELS);
    MirrorShortcuts shortcuts = new MirrorShortcuts(panel, ui, device, controller);
    if (controller != null) bindStream(panel, ui, device, controller, shortcuts);
  }

  private static void bindStream(ViewGroup panel, ViewMirrorControlsBinding ui, Device device,
                                 ClientController controller, MirrorShortcuts shortcuts) {
    Context context = panel.getContext();
    QualityMenu quality = new QualityMenu(panel, ui, controller);
    FrameCapture capture = new FrameCapture();
    ui.controlQr.setOnClickListener(v -> {
      panel.setVisibility(View.GONE);
      com.adblink.app.RemoteQrActivity.fromMirror(context, device, controller);
    });
    ui.controlSnapshot.setOnClickListener(v -> {
      panel.setVisibility(View.GONE);
      capture.save(controller.getTextureView(), device.name);
    });
    ui.controlSwitch.setOnClickListener(v -> {
      if (ui.switchChoices.getVisibility() == View.VISIBLE) {
        ui.switchChoices.setVisibility(View.GONE);
        return;
      }
      ui.qualityChoices.setVisibility(View.GONE);
      ui.switchChoices.removeAllViews();
      for (Device other : Client.otherDisplays(device.uuid)) {
        ClientController target = Client.getClientController(other.uuid);
        if (target == null) continue;
        TextView choice = new TextView(context, null, 0, R.style.MirrorControl);
        choice.setText(context.getString(R.string.mirror_target, other.startApp.isEmpty() ? other.name : other.startApp,
          other.address + (other.isNetworkDevice() ? ":" + other.adbPort : "")));
        choice.setOnClickListener(button -> {
          if (!controller.switchDisplay(target))
            Toast.makeText(context, R.string.mirror_unavailable, Toast.LENGTH_SHORT).show();
          panel.setVisibility(View.GONE);
        });
        ui.switchChoices.addView(choice, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
      }
      if (ui.switchChoices.getChildCount() == 0) {
        Toast.makeText(context, R.string.mirror_no_others, Toast.LENGTH_SHORT).show();
        return;
      }
      ui.switchChoices.setVisibility(View.VISIBLE);
      panel.post(() -> ui.mirrorScroll.smoothScrollTo(0, ui.windowPage.getTop() + ui.controlSwitch.getTop()));
    });
    Runnable render = () -> {
      quality.render();
      ui.controlPad.setText(controller.touchpad() ? R.string.mirror_direct : R.string.mirror_pad);
      ui.controlStats.setText(controller.performance() ? R.string.mirror_hide_stats : R.string.mirror_show_stats);
      ui.statsNote.setVisibility(controller.performance() ? View.VISIBLE : View.GONE);
      shortcuts.refresh();
    };
    render.run();
    ui.controlPad.setOnClickListener(v -> {
      controller.setTouchpad(!controller.touchpad());
      if (controller.touchpad()) Toast.makeText(context, R.string.mirror_pad_help, Toast.LENGTH_LONG).show();
      render.run();
      panel.setVisibility(View.GONE);
    });
    ui.controlStats.setOnClickListener(v -> {
      controller.setPerformance(!controller.performance());
      render.run();
      panel.setVisibility(View.GONE);
    });
    TextView badge = ((View)panel.getParent()).findViewById(R.id.record_badge);
    Runnable update = () -> {
      boolean active = controller.recorder.active();
      ui.controlRecord.setText(active ? R.string.screen_stop : R.string.screen_record);
      shortcuts.refresh();
      badge.setVisibility(active ? View.VISIBLE : View.GONE);
      boolean paused = controller.recorder.paused();
      ui.controlPause.setVisibility(active && !controller.recorder.waiting() ? View.VISIBLE : View.GONE);
      ui.controlPause.setText(paused ? R.string.resume_record : R.string.pause_record);
      if (active) badge.setText(controller.recorder.waiting() ? context.getString(R.string.screen_starting)
        : context.getString(paused ? R.string.screen_paused : R.string.screen_timer, controller.recorder.elapsed()));
    };
    Runnable tick = new Runnable() {
      boolean wasActive;

      @Override public void run() {
        int previous = controller.quality.index();
        if (badge.getWindowVisibility() == View.VISIBLE) controller.refreshStats();
        if (previous != controller.quality.index()) quality.render();
        boolean active = controller.recorder.active();
        if (active || wasActive || badge.getVisibility() == View.VISIBLE) update.run();
        wasActive = active;
        if (badge.isAttachedToWindow()) badge.postDelayed(this, 1000);
      }
    };
    badge.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
      @Override public void onViewAttachedToWindow(View v) { render.run(); update.run(); tick.run(); }
      @Override public void onViewDetachedFromWindow(View v) { v.removeCallbacks(tick); }
    });
    update.run();
    if (badge.isAttachedToWindow()) tick.run();
    ui.controlPause.setOnClickListener(v -> {
      controller.recorder.pause(!controller.recorder.paused());
      if (!controller.recorder.paused()) {
        controller.handleAction("writeByteBuffer", ByteBuffer.wrap(new byte[]{(byte) ControlPacket.TYPE_SYNC_FRAME}), 0);
      }
      update.run();
      panel.setVisibility(View.GONE);
    });
    ui.controlRecord.setOnClickListener(v -> {
      if (controller.recorder.active()) controller.recorder.stop();
      else if (controller.recorder.start()) {
        controller.handleAction("writeByteBuffer", ByteBuffer.wrap(new byte[]{(byte) ControlPacket.TYPE_SYNC_FRAME}), 0);
      }
      update.run();
      panel.setVisibility(View.GONE);
    });
  }

  private static void action(View view, View panel, ClientController controller, String action) {
    view.setOnClickListener(v -> {
      controller.handleAction(action, null, 0);
      panel.setVisibility(View.GONE);
    });
  }

  private static void key(View view, ClientController controller, int code) {
    view.setOnClickListener(v -> controller.handleAction("writeByteBuffer", ControlPacket.createKeyEvent(code, 0), 0));
  }

  private static void systemPanel(View view, View panel, ClientController controller, int type) {
    view.setOnClickListener(v -> {
      controller.handleAction("writeByteBuffer", java.nio.ByteBuffer.wrap(new byte[]{(byte) type}), 0);
      panel.setVisibility(View.GONE);
    });
  }

  static void toggle(ViewGroup panel) {
    boolean open = panel.getVisibility() != View.VISIBLE;
    panel.animate().cancel();
    panel.setVisibility(open ? View.VISIBLE : View.GONE);
    if (open) {
      panel.findViewById(R.id.quality_choices).setVisibility(View.GONE);
      panel.findViewById(R.id.shortcut_editor).setVisibility(View.GONE);
      panel.findViewById(R.id.switch_choices).setVisibility(View.GONE);
      View window = panel.findViewById(R.id.tab_window);
      if (!window.isSelected()) window.callOnClick();
      SectionScrollView scroll = panel.findViewById(R.id.mirror_scroll);
      scroll.restoreScroll(0);
      RouteMotion.enter(panel, true);
    }
  }
}
