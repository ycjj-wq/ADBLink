package com.adblink.app;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.TextView;
import android.widget.Toast;

import com.adblink.app.client.tools.ConsoleStream;
import com.adblink.app.databinding.ActivitySystemLogBinding;
import com.adblink.app.databinding.DialogLogFilterBinding;
import com.adblink.app.databinding.ItemSystemLogBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.LogWindow;
import com.adblink.app.helper.SystemLogEntry;
import com.adblink.app.helper.ViewTools;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

public class SystemLogActivity extends DeviceManagerActivity {
  private ActivitySystemLogBinding ui;
  private final LogAdapter adapter = new LogAdapter();
  private final LogWindow logs = new LogWindow();
  private LogWindow.Filter filter = new LogWindow.Filter();
  private ConsoleStream stream;
  private boolean started, cleared, fallback, received;
  private String[] levels;
  private List<SystemLogEntry> exporting;
  private final Runnable tick = () -> read(false);
  private final Runnable timeout = () -> {
    cancel();
    ui.empty.setText(R.string.toast_log_fail);
    if (ui.buttonAuto.isChecked()) scheduleSnapshot();
  };

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    ui = ActivitySystemLogBinding.inflate(getLayoutInflater());
    setContentView(ui.getRoot());
    if (!bindDevice(state)) return;
    levels = new String[]{getString(R.string.log_all), getString(R.string.log_info_up), getString(R.string.log_warn_up),
      getString(R.string.log_error_up), getString(R.string.log_fatal)};
    filter.pid = getIntent().getStringExtra("pid");
    if (filter.pid == null) filter.pid = "";
    if (state != null) {
      filter.pid = state.getString("pid", "");
      filter.tag = state.getString("tag", "");
      filter.query = state.getString("query", "");
      filter.severity = state.getInt("severity");
      cleared = state.getBoolean("cleared");
    }
    ui.logSurface.setClipToOutline(true);
    ui.logView.setEmptyView(ui.empty);
    ui.logView.setAdapter(adapter);
    ui.logView.setOnItemClickListener((parent, view, position, id) -> showEntry(adapter.getItem(position)));
    ui.backButton.setOnClickListener(v -> finish());
    ui.buttonRefresh.setOnClickListener(v -> read(ui.buttonAuto.isChecked()));
    ui.buttonAuto.setChecked(state == null || state.getBoolean("auto", true));
    ui.buttonAuto.setOnCheckedChangeListener((button, checked) -> {
      if (checked) read(true);
      else {
        cancel();
        if (adapter.getCount() == 0) ui.empty.setText(filter.applied() ? R.string.log_no_match : R.string.log_empty);
      }
    });
    ui.buttonClear.setOnClickListener(v -> {
      ui.buttonAuto.setChecked(false);
      cancel();
      cleared = true;
      logs.clear();
      display();
    });
    ui.filter.setOnClickListener(v -> filters());
    ui.activeFilter.setOnClickListener(v -> { filter = new LogWindow.Filter(); display(); });
    ui.latest.setOnClickListener(v -> display());
    ui.export.setOnClickListener(v -> export());
    display();
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putBoolean("auto", ui.buttonAuto.isChecked());
    state.putBoolean("cleared", cleared);
    state.putString("pid", filter.pid);
    state.putString("tag", filter.tag);
    state.putString("query", filter.query);
    state.putInt("severity", filter.severity);
  }

  @Override protected void onStart() {
    super.onStart();
    started = true;
    if (!isFinishing() && !cleared && (ui.buttonAuto.isChecked() || !received)) read(ui.buttonAuto.isChecked());
  }

  @Override protected void onStop() {
    started = false;
    cancel();
    super.onStop();
  }

  private void cancel() {
    AppData.uiHandler.removeCallbacks(tick);
    AppData.uiHandler.removeCallbacks(timeout);
    if (stream != null) stream.close();
    stream = null;
  }

  private void scheduleSnapshot() {
    if (!started || !ui.buttonAuto.isChecked() || !active()) return;
    if (!fallback) toast(R.string.log_snapshot);
    fallback = true;
    AppData.uiHandler.postDelayed(tick, 3000);
  }

  private void read(boolean live) {
    if (!started || !active()) return;
    cancel();
    if (live) fallback = false;
    cleared = false;
    if (adapter.getCount() == 0) ui.empty.setText(R.string.log_loading);
    String command = live ? "logcat -v threadtime -T 500" : "logcat -v threadtime -d -t 500";
    stream = new ConsoleStream(device, session, command, new ConsoleStream.Listener() {
      boolean first = true;
      public void opened() {
        if (live) AppData.uiHandler.removeCallbacks(timeout);
      }
      public void output(String text, boolean cut) {
        if (first) logs.clear();
        logs.append(text, cut, false);
        if (live) update(first && !fallback);
        first = false;
        received = true;
      }
      public void ended() {
        AppData.uiHandler.removeCallbacks(timeout);
        stream = null;
        if (!started || !active()) return;
        if (!first) {
          logs.append("", false, true);
          update(!live && !fallback);
        } else {
          ui.empty.setText(R.string.toast_log_fail);
          if (!ui.buttonAuto.isChecked()) toast(R.string.toast_log_fail);
        }
        scheduleSnapshot();
      }
    });
    AppData.uiHandler.postDelayed(timeout, 12000);
    stream.start();
  }

  private void update(boolean force) {
    if (!force && (ui.latest.getVisibility() == View.VISIBLE || ui.logView.canScrollVertically(1))) {
      ui.latest.setVisibility(View.VISIBLE);
    } else display();
  }

  private void display() {
    List<SystemLogEntry> visible = logs.select(filter);
    ui.empty.setText(cleared ? R.string.log_cleared : filter.applied() ? R.string.log_no_match : R.string.log_empty);
    ui.latest.setVisibility(View.GONE);
    ui.activeFilter.setVisibility(filter.applied() ? View.VISIBLE : View.GONE);
    if (filter.applied()) {
      String summary = levels[filter.severity];
      if (!filter.pid.isEmpty()) summary += " · PID " + filter.pid;
      if (!filter.tag.isEmpty()) summary += " · " + filter.tag;
      if (!filter.query.isEmpty()) summary += " · " + filter.query;
      ui.activeFilter.setText(getString(R.string.log_filter_hint, visible.size(), summary));
      ui.activeFilter.setContentDescription(summary + " · " + getString(R.string.log_reset));
    }
    adapter.replace(visible);
    ui.export.setEnabled(!visible.isEmpty());
    ui.export.setAlpha(visible.isEmpty() ? .4f : 1f);
    if (!visible.isEmpty()) ui.logView.setSelection(visible.size() - 1);
  }

  private void filters() {
    DialogLogFilterBinding form = DialogLogFilterBinding.inflate(getLayoutInflater());
    form.query.setText(filter.query);
    form.pid.setText(filter.pid);
    form.tagName.setText(filter.tag);
    form.severity.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, levels));
    form.severity.setSelection(filter.severity);
    new AlertDialog.Builder(this).setTitle(R.string.log_filter).setView(form.getRoot())
      .setPositiveButton(R.string.log_apply, (d, w) -> {
        filter.pid = form.pid.getText().toString().trim();
        filter.tag = form.tagName.getText().toString().trim();
        filter.query = form.query.getText().toString().trim();
        filter.severity = form.severity.getSelectedItemPosition();
        display();
      }).setNeutralButton(R.string.log_reset, (d, w) -> { filter = new LogWindow.Filter(); display(); })
      .setNegativeButton(android.R.string.cancel, null).show();
  }

  private void toast(int message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

  private void showEntry(SystemLogEntry entry) {
    AlertDialog.Builder builder = new AlertDialog.Builder(this).setMessage(entry.raw)
      .setPositiveButton(android.R.string.copy, (d, which) -> {
        AppData.clipBoard.setPrimaryClip(ClipData.newPlainText("logcat", entry.raw));
        toast(R.string.toast_copy);
      }).setNegativeButton(android.R.string.cancel, null);
    if (!entry.pid.isEmpty()) builder.setNeutralButton(R.string.log_only_pid, (d, w) -> {
      filter.pid = entry.pid;
      display();
    });
    AlertDialog dialog = builder.show();
    TextView message = dialog.findViewById(android.R.id.message);
    if (message != null) message.setTextIsSelectable(true);
  }

  private void export() {
    exporting = adapter.entries;
    try {
      startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        .setType("text/plain").putExtra(Intent.EXTRA_TITLE, "logcat-" + System.currentTimeMillis() + ".txt"), 1);
    } catch (android.content.ActivityNotFoundException unavailable) {
      exporting = null;
      toast(R.string.log_export_fail);
    }
  }

  @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode != 1) return;
    List<SystemLogEntry> rows = exporting;
    exporting = null;
    if (resultCode != RESULT_OK) return;
    Uri uri = data == null ? null : data.getData();
    if (uri == null || !"content".equals(uri.getScheme()) || rows == null) { toast(R.string.log_export_fail); return; }
    new Thread(() -> {
      try (OutputStream out = new java.io.BufferedOutputStream(getContentResolver().openOutputStream(uri))) {
        for (SystemLogEntry line : rows) out.write((line.raw + "\n").getBytes(StandardCharsets.UTF_8));
      } catch (Exception failure) {
        AppData.uiHandler.post(() -> toast(R.string.log_export_fail));
        return;
      }
      AppData.uiHandler.post(() -> toast(R.string.log_export_ok));
    }, "log-export").start();
  }

  private class LogAdapter extends BaseAdapter {
    private List<SystemLogEntry> entries = Collections.emptyList();

    void replace(List<SystemLogEntry> rows) {
      entries = rows;
      notifyDataSetChanged();
    }

    @Override public int getCount() { return entries.size(); }
    @Override public SystemLogEntry getItem(int position) { return entries.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override public View getView(int position, View recycled, ViewGroup parent) {
      ItemSystemLogBinding row;
      if (recycled == null) {
        row = ItemSystemLogBinding.inflate(getLayoutInflater(), parent, false);
        row.getRoot().setTag(row);
      } else row = (ItemSystemLogBinding) recycled.getTag();
      SystemLogEntry entry = getItem(position);
      boolean plain = entry.level.isEmpty();
      row.header.setVisibility(plain ? View.GONE : View.VISIBLE);
      row.metadata.setVisibility(plain ? View.GONE : View.VISIBLE);
      row.metadata.setText(entry.metadata);
      row.source.setText(entry.source);
      row.message.setText(entry.message);
      row.level.setText(entry.level);
      int foreground = R.color.primary, background = R.color.secondary;
      switch (entry.level) {
        case "W": foreground = R.color.orange; background = R.color.peach; break;
        case "E": case "F": case "A": foreground = R.color.alert; background = R.color.dangerSoft; break;
        case "I": foreground = R.color.teal; background = R.color.mint; break;
      }
      row.level.setTextColor(getResources().getColor(foreground));
      row.level.setBackgroundTintList(ColorStateList.valueOf(getResources().getColor(background)));
      return row.getRoot();
    }
  }
}
