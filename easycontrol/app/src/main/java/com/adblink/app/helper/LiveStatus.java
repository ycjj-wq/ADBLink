package com.adblink.app.helper;

import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;

import com.adblink.app.R;
import com.adblink.app.adb.Adb;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.databinding.ItemLiveMetricBinding;
import com.adblink.app.databinding.ViewDeviceToolsBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LiveStatus implements Runnable, View.OnAttachStateChangeListener {
  private final Adb session;
  private final Device device;
  private final ViewDeviceToolsBinding ui;
  private final ItemLiveMetricBinding[] rows;
  private Thread request;
  private final Runnable timeout = () -> {
    Thread owner = request;
    if (owner != null) {
      owner.interrupt();
      complete(owner, null, 0);
    }
  };

  LiveStatus(ViewDeviceToolsBinding ui, Device device, Adb session) {
    this.ui = ui;
    this.device = device;
    this.session = session;
    int[] labels = {R.string.live_battery, R.string.live_temperature, R.string.live_memory,
      R.string.live_storage, R.string.live_latency};
    rows = new ItemLiveMetricBinding[labels.length];
    LayoutInflater inflater = LayoutInflater.from(ui.liveInfo.getContext());
    for (int i = 0; i < labels.length; i++) {
      rows[i] = ItemLiveMetricBinding.inflate(inflater, ui.liveInfo, true);
      rows[i].metricLabel.setText(labels[i]);
    }
    ui.liveInfo.addOnAttachStateChangeListener(this);
    ui.liveToggle.setOnClickListener(v -> expand(!v.isSelected()));
    expand(false);
  }

  private void expand(boolean open) {
    stop();
    ui.liveToggle.setSelected(open);
    ui.liveToggle.setContentDescription(ui.liveToggle.getContext().getString(open ? R.string.live_collapse : R.string.live_expand));
    ui.liveToggle.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, open ? R.drawable.ic_up : R.drawable.ic_down, 0);
    ui.liveToggle.getCompoundDrawablesRelative()[2].mutate().setTint(ui.liveToggle.getCurrentTextColor());
    ui.liveInfo.setVisibility(open ? View.VISIBLE : View.GONE);
    if (open) {
      message(R.string.loading_text);
      run();
    }
  }

  private void message(int text) {
    ui.liveMessage.setText(text);
    ui.liveMessage.setVisibility(View.VISIBLE);
    for (ItemLiveMetricBinding row : rows) row.getRoot().setVisibility(View.GONE);
  }

  private static long number(String output, String name) {
    Matcher m = Pattern.compile("(?m)^\\s*" + name + ":\\s*(-?\\d+)").matcher(output);
    if (m.find()) {
      try { return Long.parseLong(m.group(1)); } catch (NumberFormatException ignored) {}
    }
    return Long.MIN_VALUE;
  }

  private static String usage(long total, long used) {
    if (total <= 0 || used < 0 || used > total) return "—";
    return String.format(Locale.getDefault(), "%.1f / %.1f GiB", used / 1048576d, total / 1048576d);
  }

  static String[] parse(String output) {
    long level = number(output, "level"), temp = number(output, "temperature");
    long total = number(output, "MemTotal"), free = number(output, "MemAvailable");
    String disk = "—";
    Matcher row = Pattern.compile("(?m)^\\S+\\s+(\\d{1,15})\\s+(\\d{1,15})\\s+\\d+\\s+\\d+%\\s+\\S+").matcher(output);
    if (row.find()) disk = usage(Long.parseLong(row.group(1)), Long.parseLong(row.group(2)));
    return new String[]{level < 0 || level > 100 ? "—" : level + "%",
      temp < -500 || temp > 1500 ? "—" : String.format(Locale.getDefault(), "%.1f °C", temp / 10d),
      free < 0 ? "—" : usage(total, total - free), disk};
  }

  private boolean active() {
    return ui.liveInfo.isAttachedToWindow() && ui.liveToggle.isSelected() && session == AdbTools.current(device);
  }

  @Override public void run() {
    if (request != null || !active()) return;
    if (!ui.liveInfo.isShown() || !ui.liveInfo.hasWindowFocus()) {
      ui.liveInfo.postDelayed(this, 1500);
      return;
    }
    request = new Thread(this::read, "adb-status");
    ui.liveInfo.postDelayed(timeout, 10000);
    request.start();
  }

  private void read() {
    Thread owner = Thread.currentThread();
    try {
      long start = SystemClock.elapsedRealtime();
      session.runAdbCmd("echo ok");
      long elapsed = SystemClock.elapsedRealtime() - start;
      if (owner.isInterrupted() || session != AdbTools.current(device)) return;
      String[] values = parse(session.runAdbCmd("dumpsys battery; cat /proc/meminfo; df -k /data"));
      AppData.uiHandler.post(() -> complete(owner, values, elapsed));
    } catch (Exception e) {
      AppData.uiHandler.post(() -> complete(owner, null, 0));
    }
  }

  private void complete(Thread owner, String[] values, long elapsed) {
    // A previous expansion may finish after the user has reopened the panel.
    if (request != owner) return;
    request = null;
    ui.liveInfo.removeCallbacks(timeout);
    if (!active()) return;
    if (values == null) {
      message(R.string.live_failed);
    } else {
      ui.liveMessage.setVisibility(View.GONE);
      for (int i = 0; i < rows.length; i++) {
        rows[i].metricValue.setText(i < values.length ? values[i] : elapsed + " ms");
        rows[i].getRoot().setVisibility(View.VISIBLE);
      }
    }
    ui.liveInfo.postDelayed(this, 6000);
  }

  private void stop() {
    ui.liveInfo.removeCallbacks(this);
    ui.liveInfo.removeCallbacks(timeout);
    if (request != null) request.interrupt();
    request = null;
  }

  @Override public void onViewAttachedToWindow(View v) { run(); }
  @Override public void onViewDetachedFromWindow(View v) { stop(); }
}
