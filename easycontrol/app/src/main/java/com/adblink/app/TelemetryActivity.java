package com.adblink.app;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import com.adblink.app.client.tools.TelemetryOps;
import com.adblink.app.client.tools.TelemetryOps.Action;
import com.adblink.app.client.tools.TelemetryOps.Component;
import com.adblink.app.client.tools.TelemetryOps.Outcome;
import com.adblink.app.client.tools.TelemetryOps.Record;
import com.adblink.app.client.tools.TelemetryOps.Scan;
import com.adblink.app.client.tools.TelemetryOps.Space;
import com.adblink.app.client.tools.TelemetryOps.State;
import com.adblink.app.databinding.ActivityTelemetryBinding;
import com.adblink.app.databinding.ItemTelemetryBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.DeviceBatch;
import com.adblink.app.helper.ViewTools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public final class TelemetryActivity extends DeviceManagerActivity {
  private ActivityTelemetryBinding ui;
  private TelemetryOps ops;
  private Scan scan;
  private Integer userId;
  private Thread job;
  private boolean writing;
  private final Runnable timeout = () -> {
    cancel();
    showFailure(R.string.tc_timeout);
  };

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    ui = ActivityTelemetryBinding.inflate(getLayoutInflater());
    setContentView(ui.getRoot());
    if (!bindDevice(state)) return;
    if (state != null && state.containsKey("space")) userId = state.getInt("space");
    else if (getIntent().hasExtra("space")) userId = getIntent().getIntExtra("space", -1);
    DeviceBatch.Target pinned = new DeviceBatch.Target(device);
    ops = new TelemetryOps(session, () -> pinned.session == session && pinned.unchanged());
    ui.target.setText(getString(R.string.tc_device, DeviceBatch.label(device)));
    ui.notice.setText(getString(R.string.tc_notice, Component.values().length));
    ui.space.getCompoundDrawablesRelative()[2].mutate().setTint(getResources().getColor(R.color.acid));
    ui.backButton.setOnClickListener(v -> onBackPressed());
    ui.buttonRefresh.setOnClickListener(v -> refresh());
    ui.catalog.setOnClickListener(v -> catalog());
    ui.space.setOnClickListener(v -> chooseSpace());
    ui.actions.setOnClickListener(v -> chooseAction(scan.records));
    refresh();
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (userId != null) state.putInt("space", userId);
  }

  @Override public void onBackPressed() {
    if (!writing) { finish(); return; }
    new AlertDialog.Builder(this).setMessage(R.string.tc_return)
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(android.R.string.ok, (d, w) -> { cancel(); finish(); }).show();
  }

  @Override protected void onStop() {
    if (job != null) {
      boolean changing = writing;
      cancel();
      showFailure(changing ? R.string.tc_interrupted : R.string.tc_failed);
    }
    super.onStop();
  }

  private void cancel() {
    AppData.uiHandler.removeCallbacks(timeout);
    if (job != null) job.interrupt();
    job = null;
    writing = false;
  }

  private void controls() {
    boolean idle = job == null;
    ui.buttonRefresh.setEnabled(idle);
    ui.buttonRefresh.setAlpha(idle ? 1f : .45f);
    ui.space.setEnabled(idle && scan != null && (scan.space == null || scan.spaces.size() > 1));
    boolean available = idle && scan != null && !scan.records.isEmpty();
    ui.actions.setVisibility(available ? View.VISIBLE : View.GONE);
  }

  private void start(Thread thread) {
    job = thread;
    controls();
    ui.packages.removeAllViews();
    ui.scroll.scrollTo(0, 0);
    AppData.uiHandler.postDelayed(timeout, writing ? 90000 : 35000);
    thread.start();
  }

  private void showFailure(int message) {
    ui.summary.setText(message);
    ui.packages.removeAllViews();
    scan = null;
    controls();
  }

  private void refresh() {
    if (job != null || !active()) return;
    Integer requested = userId;
    ui.summary.setText(R.string.tc_progress);
    start(new Thread(() -> {
      Thread worker = Thread.currentThread();
      Scan result;
      try { result = ops.scan(requested); }
      catch (Exception failed) { result = null; }
      Scan snapshot = result;
      AppData.uiHandler.post(() -> {
        if (job != worker || !active()) return;
        cancel();
        if (snapshot == null) { showFailure(R.string.tc_failed); return; }
        scan = snapshot;
        Space space = scan.space;
        if (space != null) userId = space.id;
        ui.space.setText(space == null ? getString(R.string.tc_select)
          : getString(scan.spaces.size() > 1 ? R.string.tc_switch : R.string.tc_space, space.label()));
        controls();
        if (space == null) { ui.summary.setText(R.string.tc_select); chooseSpace(); return; }
        if (!scan.complete) { ui.summary.setText(R.string.tc_failed); return; }
        if (scan.records.isEmpty()) { ui.summary.setText(R.string.tc_empty); return; }
        ui.summary.setText(getString(R.string.tc_summary, scan.records.size(), scan.count(State.INSTALLED),
          scan.count(State.DISABLED), scan.count(State.REMOVED), scan.count(State.UNKNOWN) + scan.count(State.RESTRICTED)));
        for (Record record : scan.records) add(record);
      });
    }, "telemetry-scan"));
  }

  private void chooseSpace() {
    Scan source = scan;
    if (source == null || job != null) return;
    String[] choices = new String[source.spaces.size()];
    for (int i = 0; i < choices.length; i++) choices[i] = source.spaces.get(i).label();
    new AlertDialog.Builder(this).setTitle(R.string.tc_select).setItems(choices, (d, i) -> {
      if (source != scan || job != null) return;
      Space target = source.spaces.get(i);
      userId = target.id;
      ui.space.setText(target.label());
      refresh();
    }).show();
  }

  private int state(State state) {
    switch (state) {
      case INSTALLED: return R.string.tc_state_on;
      case DISABLED: return R.string.tc_state_off;
      case REMOVED: return R.string.tc_state_removed;
      case RESTRICTED: return R.string.tc_state_restricted;
      default: return R.string.tc_state_unknown;
    }
  }

  private int purpose(Component component) {
    switch (component) {
      case OLC: case MISIGHT: case ONETRACK: return R.string.tc_diagnostics;
      case ANALYTICS: return R.string.tc_analytics;
      case HUAWEI_SMS: case HONOR_SMS: return R.string.tc_sms;
      case HELPER: return R.string.tc_helper;
      case OPPO: case XIAOMI: case NUBIA: return R.string.tc_ct;
      case HUAWEI_UE: case HONOR_UE: return R.string.tc_ue;
      case VIVO: case MOTO: return R.string.tc_dual;
      default: return R.string.tc_cm;
    }
  }

  private void catalog() {
    StringBuilder text = new StringBuilder(getString(R.string.tc_catalog_note));
    for (Component item : Component.values()) text.append("\n\n").append(item.vendor).append(" · ")
      .append(getString(purpose(item))).append("\n").append(item.pkg);
    new AlertDialog.Builder(this).setTitle(R.string.tc_catalog).setMessage(text)
      .setPositiveButton(android.R.string.ok, null).show();
  }

  private void add(Record record) {
    ItemTelemetryBinding row = ItemTelemetryBinding.inflate(getLayoutInflater(), ui.packages, false);
    boolean installed = record.state == State.INSTALLED;
    row.status.setText(state(record.state));
    row.status.setTextColor(getResources().getColor(installed ? R.color.orange : R.color.onBackgroundSecond));
    row.status.setCompoundDrawablesRelativeWithIntrinsicBounds(installed ? R.drawable.dot_busy : R.drawable.dot_idle, 0, 0, 0);
    row.title.setText(record.component.name);
    row.description.setText(record.component.vendor);
    row.description.append(" · ");
    row.description.append(getString(purpose(record.component)));
    row.packageName.setText(record.component.pkg);
    row.getRoot().setOnClickListener(v -> details(record));
    bindAction(row.primaryAction, record, Action.DISABLE);
    bindAction(row.removePackage, record, Action.REMOVE);
    if (Action.ENABLE.permits(record) || Action.RESTORE.permits(record)) {
      row.recoveryAction.setVisibility(View.VISIBLE);
      bindAction(row.recoveryAction, record, Action.ENABLE.permits(record) ? Action.ENABLE : Action.RESTORE);
    }
    if (record.state == State.RESTRICTED || record.state == State.UNKNOWN) {
      row.stateNote.setVisibility(View.VISIBLE);
      row.stateNote.setText(record.state == State.RESTRICTED ? R.string.tc_read_restricted : R.string.tc_read_unknown);
    }
    ui.packages.addView(row.getRoot());
  }

  private void bindAction(TextView button, Record record, Action action) {
    button.setText(action == Action.REMOVE ? R.string.tc_uninstall : title(action));
    button.setContentDescription(getString(R.string.tc_action_label, getString(title(action)), record.component.name));
    button.setFilterTouchesWhenObscured(true);
    button.setOnClickListener(v -> confirm(action, Collections.singletonList(record)));
  }

  private String permissions(Set<String> list) {
    return list.isEmpty() ? getString(R.string.tc_no_perm) : TextUtils.join("\n", list);
  }

  private void details(Record r) {
    boolean uncertain = r.state == State.UNKNOWN || r.state == State.RESTRICTED;
    StringBuilder text = new StringBuilder(r.component.pkg).append("\n").append(r.space.label()).append(" · ")
      .append(getString(state(r.state))).append("\n").append(getString(purpose(r.component)));
    if (!r.versionCode.isEmpty()) text.append("\n").append(getString(R.string.tc_version, r.version, r.versionCode));
    if (!r.path.isEmpty()) text.append("\n").append(r.path);
    if (uncertain) text.append("\n\n").append(getString(R.string.tc_unknown_note));
    if (r.component == Component.VIVO || r.component == Component.OLC) text.append("\n\n").append(getString(R.string.tc_protected));
    text.append("\n\n").append(getString(R.string.tc_perms)).append("\n").append(permissions(r.requested))
      .append("\n\n").append(getString(R.string.tc_grants)).append("\n").append(permissions(r.granted));
    AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle(r.component.name).setMessage(text)
      .setNegativeButton(android.R.string.cancel, null);
    builder.setPositiveButton(R.string.tc_disable, (d, w) -> confirm(Action.DISABLE, Collections.singletonList(r)))
      .setNeutralButton(R.string.tc_uninstall, (d, w) -> confirm(Action.REMOVE, Collections.singletonList(r)));
    TextView message = builder.show().findViewById(android.R.id.message);
    if (message != null) message.setTextIsSelectable(true);
  }

  private int title(Action action) {
    switch (action) {
      case DISABLE: return R.string.tc_disable;
      case ENABLE: return R.string.tc_enable;
      case REMOVE: return R.string.tc_remove;
      default: return R.string.tc_restore;
    }
  }

  private void chooseAction(List<Record> source) {
    List<Action> actions = new ArrayList<>();
    List<String> labels = new ArrayList<>();
    for (Action a : Action.values()) for (Record r : source) {
      if (!a.permits(r)) continue;
      actions.add(a);
      labels.add(getString(title(a)));
      break;
    }
    new AlertDialog.Builder(this).setTitle(R.string.tc_manage).setItems(labels.toArray(new String[0]), (d, i) -> {
      Action action = actions.get(i);
      List<Record> allowed = new ArrayList<>();
      for (Record r : source) if (action.permits(r)) allowed.add(r);
      select(action, allowed);
    }).show();
  }

  private void select(Action action, List<Record> allowed) {
    String[] labels = new String[allowed.size()];
    for (int i = 0; i < labels.length; i++) {
      Component item = allowed.get(i).component;
      labels[i] = item.name + "\n" + item.pkg;
    }
    List<Record> selected = new ArrayList<>();
    AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title(action))
      .setMultiChoiceItems(labels, null, (d, i, checked) -> {
        if (checked) selected.add(allowed.get(i)); else selected.remove(allowed.get(i));
        ((AlertDialog)d).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!selected.isEmpty());
      })
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(android.R.string.ok, (d, w) -> confirm(action, selected)).show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
  }

  private void confirm(Action action, List<Record> targets) {
    if (job != null || targets.isEmpty() || !active() || scan == null || !scan.records.containsAll(targets)) return;
    int warning = action == Action.REMOVE ? R.string.tc_remove_risk : action == Action.DISABLE ? R.string.tc_disabled_note
      : action == Action.ENABLE ? R.string.tc_enable_note : R.string.tc_restore_note;
    StringBuilder text = new StringBuilder(getString(R.string.tc_device, DeviceBatch.label(device)))
      .append("\n").append(getString(R.string.tc_space, scan.space.label())).append("\n\n");
    if (action == Action.DISABLE || action == Action.REMOVE) text.append(getString(R.string.tc_risk)).append("\n");
    text.append(getString(warning));
    for (Record r : targets) text.append("\n\n").append(r.component.name).append("\n").append(r.component.pkg);
    AlertDialog dialog = new AlertDialog.Builder(this).setTitle(getString(R.string.tc_confirm, getString(title(action))))
      .setMessage(text).setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(getString(R.string.tc_start, targets.size()), (d, w) -> apply(action, targets)).show();
    TextView button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
    button.setFilterTouchesWhenObscured(true);
    if (action == Action.REMOVE) button.setTextColor(getResources().getColor(R.color.alert));
  }

  private void apply(Action action, List<Record> targets) {
    if (job != null || !active() || scan == null || !scan.records.containsAll(targets)) return;
    setResult(RESULT_OK);
    writing = true;
    start(new Thread(() -> {
      Thread worker = Thread.currentThread();
      StringBuilder report = new StringBuilder();
      int ok = 0;
      for (int i = 0; i < targets.size(); i++) {
        Record r = targets.get(i);
        String progress = getString(R.string.tc_running, i + 1, targets.size(), r.component.name);
        AppData.uiHandler.post(() -> { if (job == worker) ui.summary.setText(progress); });
        report.append(r.component.pkg).append("\n");
        try {
          Outcome outcome = ops.change(r, action);
          if (outcome.success) ok++;
          report.append(getString(outcome.success ? R.string.tc_ok : outcome.changed ? R.string.tc_changed
            : outcome.rejected ? R.string.tc_rejected : R.string.tc_unverified));
          if (!outcome.success && !outcome.response.isEmpty()) report.append("\n").append(outcome.response);
        } catch (Exception failed) {
          if (failed instanceof InterruptedException || Thread.currentThread().isInterrupted()) {
            report.append(getString(R.string.tc_interrupted));
            break;
          }
          report.append(getString(R.string.tc_rejected));
          if (failed.getMessage() != null) report.append("\n").append(failed.getMessage());
        }
        report.append("\n\n");
      }
      String result = getString(R.string.tc_results, ok, targets.size());
      AppData.uiHandler.post(() -> {
        if (job != worker || !active()) return;
        cancel();
        refresh();
        new AlertDialog.Builder(this).setTitle(result).setMessage(report.toString().trim())
          .setPositiveButton(android.R.string.ok, null).show();
      });
    }, "telemetry-change"));
  }
}
