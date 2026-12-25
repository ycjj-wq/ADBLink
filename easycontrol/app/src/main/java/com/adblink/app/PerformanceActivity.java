package com.adblink.app;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.client.tools.PackageOps;
import com.adblink.app.client.tools.ProcessStats;
import com.adblink.app.databinding.ActivityPerformanceBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.DeviceBatch;
import com.adblink.app.helper.ViewTools;

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

public final class PerformanceActivity extends DeviceManagerActivity {
  private ActivityPerformanceBinding ui;
  private String pkg;
  private int pid;
  private boolean started, sampled;
  private Thread job;
  private final Runnable tick = this::sample;
  private final Runnable timeout = () -> {
    if (job != null) {
      job.interrupt();
      complete(job, null);
    }
  };

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    ui = ActivityPerformanceBinding.inflate(getLayoutInflater());
    setContentView(ui.getRoot());
    pkg = getIntent().getStringExtra("package");
    if (!PackageOps.validPackage(pkg) || !bindDevice(state)) { finish(); return; }
    ui.appName.setText(getIntent().getStringExtra("label"));
    ui.appTarget.setText(pkg);
    ui.appTarget.append("\n");
    ui.appTarget.append(DeviceBatch.label(device));
    ui.backButton.setOnClickListener(v -> finish());
    ui.buttonRefresh.setOnClickListener(v -> sample());
    ui.sampleAuto.setChecked(state == null || state.getBoolean("auto", true));
    ui.sampleAuto.setOnCheckedChangeListener((button, checked) -> {
      if (checked) sample();
      else cancel();
    });
    ui.processLog.setOnClickListener(v -> {
      if (pid > 0 && active()) startActivity(new Intent(this, SystemLogActivity.class)
        .putExtra("uuid", device.uuid).putExtra("sessionId", session.sessionId).putExtra("pid", String.valueOf(pid)));
    });
    clearMetrics();
  }

  @Override protected void onStart() {
    super.onStart();
    started = true;
    if (!sampled || ui.sampleAuto.isChecked()) sample();
  }

  @Override protected void onStop() {
    started = false;
    cancel();
    super.onStop();
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putBoolean("auto", ui.sampleAuto.isChecked());
  }

  private void cancel() {
    AppData.uiHandler.removeCallbacks(tick);
    AppData.uiHandler.removeCallbacks(timeout);
    if (job != null) job.interrupt();
    job = null;
    ui.buttonRefresh.setEnabled(true);
    ui.buttonRefresh.setAlpha(1f);
    if (!sampled) ui.sampleStatus.setText(R.string.perf_missing);
  }

  private void sample() {
    if (!started || job != null || !active()) return;
    AppData.uiHandler.removeCallbacks(tick);
    ui.buttonRefresh.setEnabled(false);
    ui.buttonRefresh.setAlpha(.45f);
    if (!sampled) ui.sampleStatus.setText(R.string.loading_text);
    job = new Thread(() -> {
      Thread worker = Thread.currentThread();
      ProcessStats stats = null;
      try {
        if (AdbTools.current(device) == session) stats = new ProcessStats(pkg, session.runAdbCmd(ProcessStats.command(pkg)));
      } catch (Exception unavailable) { /* Report unavailable counters without fabricating a zero. */ }
      ProcessStats result = stats;
      AppData.uiHandler.post(() -> complete(worker, result));
    }, "adb-process-stats");
    AppData.uiHandler.postDelayed(timeout, 12000);
    job.start();
  }

  private String memory(long kb) {
    return kb < 0 ? getString(R.string.perf_missing) : String.format(Locale.getDefault(), "%.1f MiB", kb / 1024d);
  }

  private void clearMetrics() {
    pid = 0;
    ui.pss.setText(R.string.perf_missing);
    ui.statCpu.setText(R.string.perf_missing);
    ui.statJava.setText(R.string.perf_missing);
    ui.statNative.setText(R.string.perf_missing);
    ui.statJank.setText(R.string.perf_missing);
    ui.processLog.setVisibility(View.GONE);
    ui.range.setVisibility(View.GONE);
    ui.trend.reset();
    ui.trend.setVisibility(View.GONE);
  }

  private void complete(Thread worker, ProcessStats stats) {
    if (!started || job != worker || !active()) return;
    sampled = true;
    job = null;
    cancel();
    if (stats == null || stats.pid <= 0) {
      clearMetrics();
      ui.sampleStatus.setText(stats != null && stats.stopped ? R.string.perf_wait : R.string.perf_failed);
    } else {
      if (pid != stats.pid) ui.trend.reset();
      pid = stats.pid;
      String time = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(new Date());
      ui.sampleStatus.setText(getString(R.string.perf_running, pid, time));
      ui.pss.setText(memory(stats.pss));
      ui.statCpu.setText(stats.cpu == null ? getString(R.string.perf_missing) : stats.cpu);
      ui.statJava.setText(memory(stats.javaHeap));
      ui.statNative.setText(memory(stats.nativeHeap));
      ui.statJank.setText(stats.janky >= 0 && stats.frames >= 0 ? stats.janky + " / " + stats.frames : getString(R.string.perf_missing));
      ui.processLog.setVisibility(View.VISIBLE);
      ui.trend.setVisibility(stats.pss < 0 ? View.GONE : View.VISIBLE);
      ui.range.setVisibility(ui.trend.getVisibility());
      if (stats.pss >= 0) {
        ui.trend.add(stats.pss);
        ui.range.setText(getString(R.string.perf_range, ui.trend.count(), memory(ui.trend.min()), memory(ui.trend.max())));
      }
    }
    if (ui.sampleAuto.isChecked()) AppData.uiHandler.postDelayed(tick, 3000);
  }
}
