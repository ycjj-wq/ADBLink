package com.adblink.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Toast;

import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.client.tools.PackageOps;
import com.adblink.app.client.tools.TelemetryOps;
import com.adblink.app.databinding.ActivityMultiDeviceBinding;
import com.adblink.app.databinding.DialogInputBinding;
import com.adblink.app.databinding.ItemMultiDeviceBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.DeviceBatch.Action;
import com.adblink.app.helper.DeviceBatch.Target;
import com.adblink.app.helper.DeviceBatch;
import com.adblink.app.helper.DeviceGroups;
import com.adblink.app.helper.DeviceHistory;
import com.adblink.app.helper.DeviceRules;
import com.adblink.app.helper.ViewTools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class MultiDeviceActivity extends Activity {
  private ActivityMultiDeviceBinding ui;
  private DeviceGroups groups;
  private final List<Device> all = new ArrayList<>(), visible = new ArrayList<>();
  private final Set<String> selected = new LinkedHashSet<>();
  private final Map<String, Integer> results = new HashMap<>();
  private final Rows rows = new Rows();
  private String filter;
  private DeviceBatch running;
  private static final int REQUEST_FILE = 24;
  private static final int REQUEST_TELEMETRY = 26;
  private final Map<String, ScanSummary> scans = new HashMap<>();

  private static final class ScanSummary {
    final String sessionId;
    final int space, matches, installed;

    ScanSummary(Target target, TelemetryOps.Scan scan) {
      sessionId = target.session.sessionId;
      space = scan.space.id;
      matches = scan.records.size();
      installed = scan.count(TelemetryOps.State.INSTALLED);
    }
  }
  private List<Target> pendingTargets;
  private Action pendingAction;
  private final Map<String, Integer> progress = new HashMap<>();
  private boolean readingFile;
  private String lastConnections = "";
  private int completed, success, failed;

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    groups = new DeviceGroups(this);
    ui = ActivityMultiDeviceBinding.inflate(getLayoutInflater());
    setContentView(ui.getRoot());
    ui.groupFilter.getCompoundDrawablesRelative()[2].mutate().setTint(getResources().getColor(R.color.acid));
    ui.profiles.setAdapter(rows);
    if (state != null) {
      filter = state.getString("filter");
      selected.addAll(state.getStringArrayList("selected"));
    }
    ui.backButton.setOnClickListener(v -> onBackPressed());
    ui.groupFilter.setOnClickListener(v -> chooseGroup(false));
    ui.pickAll.setOnClickListener(v -> {
      boolean clear = selected.size() == visible.size();
      selected.clear();
      if (!clear) for (Device device : visible) selected.add(device.uuid);
      changed();
    });
    ui.profiles.setOnItemClickListener((parent, view, index, id) -> {
      if (running != null || readingFile) return;
      String uuid = visible.get(index).uuid;
      if (!selected.add(uuid)) selected.remove(uuid);
      changed();
    });
    ui.manage.setOnClickListener(v -> manage());
    ui.batch.setOnClickListener(v -> actions());
    ui.grid.setOnClickListener(v -> {
      if (running == null) grid();
      else {
        running.stop();
        ui.grid.setText(R.string.multi_stop_wait);
        enable(ui.grid, false);
      }
    });
  }

  private final Runnable monitor = new Runnable() {
    @Override public void run() {
      StringBuilder states = new StringBuilder();
      for (Device device : visible) states.append(AdbTools.connected(device) ? '1' : AdbTools.connecting(device) ? '2' : '0');
      if (!states.toString().equals(lastConnections)) {
        lastConnections = states.toString();
        if (running == null) render();
      }
      ui.profiles.postDelayed(this, 1500);
    }
  };

  @Override protected void onStart() {
    super.onStart();
    reload();
    ui.profiles.postDelayed(monitor, 1500);
  }

  @Override protected void onStop() {
    ui.profiles.removeCallbacks(monitor);
    super.onStop();
  }

  @Override public void onBackPressed() {
    if (running == null) {
      super.onBackPressed();
      return;
    }
    new AlertDialog.Builder(this).setTitle(R.string.multi_actions).setMessage(R.string.multi_leave)
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(android.R.string.ok, (dialog, which) -> {
        if (running != null) running.stop();
        finish();
      }).show();
  }

  @Override protected void onDestroy() {
    if (running != null) running.stop();
    super.onDestroy();
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putString("filter", filter);
    state.putStringArrayList("selected", new ArrayList<>(selected));
  }

  private void reload() {
    all.clear();
    for (Device d : AppData.dbHelper.getAll()) if (!d.isTempDevice()) all.add(d);
    Collections.sort(all, (a, b) -> Boolean.compare(groups.pinned(b.uuid), groups.pinned(a.uuid)));
    visible.clear();
    for (Device d : all) if (filter == null || groups.group(d.uuid).equals(filter)) visible.add(d);
    if (visible.isEmpty()) {
      filter = null;
      visible.addAll(all);
    }
    Set<String> ids = new HashSet<>();
    for (Device d : visible) ids.add(d.uuid);
    selected.retainAll(ids);
    ui.groupFilter.setText(filter == null ? getString(R.string.multi_all) : groupName(filter));
    render();
  }

  private String groupName(String name) { return name.isEmpty() ? getString(R.string.multi_free) : name; }

  private void clearResults() {
    results.clear();
    scans.clear();
  }

  private void changed() {
    clearResults();
    render();
  }

  private void enable(View view, boolean enabled) {
    view.setEnabled(enabled);
    view.setAlpha(enabled ? 1f : .45f);
  }

  private void render() {
    boolean idle = running == null && !readingFile;
    boolean picked = !selected.isEmpty();
    enable(ui.manage, picked && idle);
    enable(ui.batch, picked && idle);
    enable(ui.pickAll, idle && !visible.isEmpty());
    enable(ui.groupFilter, idle);
    ui.pickAll.setText(picked && selected.size() == visible.size() ? R.string.multi_clear : R.string.multi_pick);
    int online = 0;
    for (Device d : visible) if (selected.contains(d.uuid) && AdbTools.connected(d)) online++;
    ui.grid.setVisibility(online > 0 || running != null ? View.VISIBLE : View.GONE);
    if (running == null) {
      enable(ui.grid, idle && picked);
      ui.grid.setText(R.string.multi_grid);
    }
    if (readingFile) ui.summary.setText(R.string.multi_wait_file);
    else if (!idle) ui.summary.setText(getString(R.string.multi_progress, completed, results.size()));
    else if (!results.isEmpty()) ui.summary.setText(getString(R.string.multi_report, success, failed, completed - success - failed));
    else if (picked) ui.summary.setText(getString(R.string.multi_selected, selected.size(), online));
    else ui.summary.setText(R.string.multi_select_help);
    rows.notifyDataSetChanged();
  }

  private List<Device> picked() {
    List<Device> chosen = new ArrayList<>();
    for (Device d : visible) if (selected.contains(d.uuid)) chosen.add(d);
    return chosen;
  }

  private void manage() {
    String[] choices = {getString(R.string.multi_move), getString(R.string.multi_pin), getString(R.string.multi_unpin),
      getString(R.string.multi_rules)};
    new AlertDialog.Builder(this).setTitle(R.string.multi_setup).setItems(choices, (dialog, i) -> {
      if (i == 0) chooseGroup(true);
      else if (i == 3) rules();
      else {
        groups.pin(picked(), i == 1);
        reload();
      }
    }).show();
  }

  private void chooseGroup(boolean move) {
    List<String> names = groups.names(all);
    boolean ungrouped = false;
    for (Device d : all) if (groups.group(d.uuid).isEmpty()) ungrouped = true;
    if (move || ungrouped) names.add(0, "");
    List<String> choices = new ArrayList<>();
    choices.add(getString(move ? R.string.multi_create : R.string.multi_all));
    for (String name : names) choices.add(groupName(name));
    new AlertDialog.Builder(this).setTitle(move ? R.string.multi_move : R.string.multi_choose)
      .setItems(choices.toArray(new String[0]), (dialog, index) -> {
        if (index == 0 && move) { newGroup(names); return; }
        String group = index == 0 ? null : names.get(index - 1);
        if (move) groups.move(picked(), group);
        filter = group;
        selected.clear();
        clearResults();
        reload();
      }).show();
  }

  private void newGroup(List<String> names) {
    DialogInputBinding input = DialogInputBinding.inflate(getLayoutInflater());
    input.inputTitle.setText(R.string.multi_create);
    Dialog dialog = ViewTools.createDialog(this, true, input.getRoot());
    input.buttonInputConfirm.setOnClickListener(v -> {
      String name = input.inputText.getText().toString().trim();
      boolean valid = !name.isEmpty() && name.length() <= 24 && !name.contains("\n") && !name.contains("\r")
        && !name.equalsIgnoreCase(getString(R.string.multi_all)) && !name.equalsIgnoreCase(getString(R.string.multi_free));
      for (String taken : names) if (name.equalsIgnoreCase(taken)) valid = false;
      if (!valid) { input.inputText.setError(getString(R.string.multi_invalid)); return; }
      groups.move(picked(), name);
      filter = name;
      selected.clear();
      clearResults();
      reload();
      dialog.dismiss();
    });
    dialog.show();
  }

  private String listTargets(List<Device> targets) {
    StringBuilder text = new StringBuilder();
    for (Device d : targets) text.append("\n\n").append(DeviceBatch.label(d));
    return text.toString();
  }

  private void rules() {
    List<Device> targets = picked();
    List<Integer> flags = new ArrayList<>();
    flags.add(DeviceRules.START);
    boolean usb = true;
    for (Device d : targets) if (!d.isLinkDevice()) usb = false;
    if (usb) flags.add(DeviceRules.USB);
    Collections.addAll(flags, DeviceRules.WAKE, DeviceRules.HOME, 0);
    List<String> labels = new ArrayList<>();
    for (int rule : flags) labels.add(getString(DeviceRules.title(rule)));
    new AlertDialog.Builder(this).setTitle(R.string.multi_rules)
      .setItems(labels.toArray(new String[0]), (d, i) -> {
        int rule = flags.get(i);
        AlertDialog.Builder prompt = new AlertDialog.Builder(this).setTitle(DeviceRules.title(rule))
          .setMessage(getString(R.string.multi_rule_note) + listTargets(targets))
          .setNegativeButton(android.R.string.cancel, null)
          .setPositiveButton(rule == 0 ? android.R.string.ok : R.string.multi_rule_enable,
            (confirm, which) -> setRule(targets, rule, true));
        if (rule != 0) prompt.setNeutralButton(R.string.multi_rule_disable, (confirm, which) -> setRule(targets, rule, false));
        prompt.show();
      }).show();
  }

  private void setRule(List<Device> targets, int rule, boolean on) {
    groups.setRule(targets, rule, on);
    changed();
  }

  private void actions() {
    List<Device> devices = picked();
    List<Target> targets = new ArrayList<>();
    for (Device device : devices) targets.add(new Target(device));
    boolean online = false;
    for (Target t : targets) if (t.session != null) online = true;
    Action[] actions = online ? Action.values() : new Action[]{Action.CONNECT};
    String[] labels = new String[actions.length];
    for (int i = 0; i < labels.length; i++) labels[i] = getString(actions[i].title);
    new AlertDialog.Builder(this).setTitle(R.string.multi_actions).setItems(labels, (dialog, index) -> {
      Action action = actions[index];
      if (action == Action.SEND || action == Action.INSTALL) {
        pendingTargets = targets;
        pendingAction = action;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
          .addCategory(Intent.CATEGORY_OPENABLE), REQUEST_FILE);
      } else confirm(action, targets, null, null);
    }).show();
  }

  @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode == REQUEST_TELEMETRY && resultCode == RESULT_OK) changed();
    if (requestCode != REQUEST_FILE) return;
    List<Target> targets = pendingTargets;
    Action action = pendingAction;
    pendingTargets = null;
    pendingAction = null;
    if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
    if (targets == null || action == null) { toast(R.string.multi_file_expired); return; }
    Uri file = data.getData();
    if (!"content".equals(file.getScheme())) { toast(R.string.send_invalid); return; }
    readingFile = true;
    render();
    new Thread(() -> {
      String name = SendFilesActivity.fileName(getContentResolver(), file);
      AppData.uiHandler.post(() -> {
        if (isFinishing() || isDestroyed()) return;
        readingFile = false;
        render();
        if (action == Action.INSTALL && !PackageOps.isApk(name) && !PackageOps.isArchive(name)) {
          toast(R.string.queue_not_apk);
          return;
        }
        confirm(action, targets, file, name);
      });
    }, "multi-file-name").start();
  }

  private void confirm(Action action, List<Target> targets, Uri file, String name) {
    String note = getString(action == Action.CONNECT ? R.string.multi_connect_note :
      action == Action.DISCONNECT ? R.string.multi_disconnect_note : R.string.multi_confirm_note);
    if (action == Action.TELEMETRY) note = getString(R.string.tc_multi_note) + "\n" + note;
    if (action == Action.SEND) note = getString(R.string.multi_send_note, name, AdbTools.REMOTE_DOWNLOAD) + "\n" + note;
    if (action == Action.INSTALL) note = getString(R.string.multi_install_note, name) + "\n" + note;
    List<Device> devices = new ArrayList<>();
    for (Target target : targets) devices.add(target.device);
    AlertDialog dialog = new AlertDialog.Builder(this)
      .setTitle(getString(R.string.multi_confirm, getString(action.title), targets.size()))
      .setMessage(note + listTargets(devices))
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(action == Action.INSTALL ? R.string.queue_install_button : android.R.string.ok,
        (d, which) -> runBatch(action, targets, new DeviceBatch(file, name))).show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
  }

  private void runBatch(Action action, List<Target> targets, DeviceBatch batch) {
    if (running != null || isFinishing() || isDestroyed()) return;
    running = batch;
    completed = success = failed = 0;
    progress.clear();
    clearResults();
    for (Target t : targets) results.put(t.device.uuid, R.string.multi_wait);
    ui.grid.setText(R.string.multi_stop);
    enable(ui.grid, true);
    render();
    DeviceBatch.Result listener = new DeviceBatch.Result() {
      @Override public void scanned(Target t, TelemetryOps.Scan scan) {
        if (running == batch && !isDestroyed() && !isFinishing()) scans.put(t.device.uuid, new ScanSummary(t, scan));
      }
      @Override public void progress(Target t, int percent) {
        if (running != batch || isFinishing() || isDestroyed()) return;
        results.put(t.device.uuid, R.string.multi_running);
        progress.put(t.device.uuid, percent);
        rows.notifyDataSetChanged();
      }
      @Override public void finished(Target t, int status) {
        if (running != batch || isDestroyed() || isFinishing()) return;
        results.put(t.device.uuid, status);
        progress.remove(t.device.uuid);
        completed++;
        if (status == R.string.multi_done) success++;
        if (status == R.string.multi_failed) failed++;
        if (completed == targets.size()) {
          running = null;
          reload();
        } else render();
      }
    };
    for (Target target : targets) batch.submit(action, target, listener);
  }

  private void grid() {
    List<Device> devices = picked();
    if (devices.isEmpty() || devices.size() > 4) { toast(R.string.multi_grid_limit); return; }
    Set<String> unique = new HashSet<>();
    Intent intent = new Intent(this, GridActivity.class);
    ArrayList<String> ids = new ArrayList<>();
    for (Device d : devices) {
      Target target = new Target(d);
      if (target.session == null || !target.unchanged()) { toast(R.string.multi_grid_limit); return; }
      if (!unique.add(target.session.sessionId)) { toast(R.string.multi_grid_duplicate); return; }
      ids.add(d.uuid);
      intent.putExtra("session/" + d.uuid, target.session.sessionId);
    }
    startActivity(intent.putStringArrayListExtra("devices", ids));
  }

  private void toast(int message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

  private class Rows extends BaseAdapter {
    public int getCount() { return visible.size(); }
    public Device getItem(int position) { return visible.get(position); }
    public long getItemId(int position) { return position; }
    public View getView(int i, View convert, ViewGroup parent) {
      ItemMultiDeviceBinding item = convert == null ? ItemMultiDeviceBinding.inflate(getLayoutInflater(), parent, false)
        : (ItemMultiDeviceBinding)convert.getTag();
      item.getRoot().setTag(item);
      Device device = getItem(i);
      String id = device.uuid;
      boolean online = AdbTools.connected(device);
      String state = getString(online ? R.string.adb_online : AdbTools.connecting(device) ? R.string.adb_busy : R.string.adb_offline);
      if (groups.pinned(id)) state += " · " + getString(R.string.multi_pinned);
      if (!groups.group(id).isEmpty()) state += " · " + groups.group(id);
      item.state.setText(state);
      item.state.setTextColor(getResources().getColor(online ? R.color.teal : R.color.onBackgroundSecond));
      item.state.setCompoundDrawablesRelativeWithIntrinsicBounds(online ? R.drawable.dot_connected : R.drawable.dot_idle, 0, 0, 0);
      item.name.setText(DeviceHistory.displayName(device));
      item.address.setText(device.isNetworkDevice() ? device.address + " · " + device.adbPort : getString(R.string.usb_attached, device.address));
      item.picked.setChecked(selected.contains(id));
      item.getRoot().setBackgroundResource(selected.contains(id) ? R.drawable.device_online : R.drawable.surface);
      int flags = groups.rules(id);
      item.rules.setVisibility(flags == 0 ? View.GONE : View.VISIBLE);
      if (flags != 0) item.rules.setText(DeviceRules.summary(MultiDeviceActivity.this, flags));
      Integer result = results.get(id);
      item.result.setVisibility(result == null ? View.GONE : View.VISIBLE);
      item.result.setOnClickListener(null);
      item.result.setClickable(false);
      item.result.setFocusable(false);
      item.result.setMinHeight(0);
      if (result != null) {
        ScanSummary scan = scans.get(id);
        Integer percent = progress.get(id);
        if (percent != null && percent >= 0 && percent < 100) item.result.setText(getString(R.string.multi_progress_one, percent));
        else if (scan != null && result == R.string.multi_done) {
          item.result.setText(getString(R.string.tc_multi_count, scan.space, scan.matches, scan.installed));
          item.result.setMinHeight((int)(48 * getResources().getDisplayMetrics().density));
          item.result.setGravity(android.view.Gravity.CENTER_VERTICAL);
          item.result.setOnClickListener(v -> {
            if (running != null || scans.get(id) != scan) return;
            startActivityForResult(new Intent(MultiDeviceActivity.this, TelemetryActivity.class)
              .putExtra("uuid", id).putExtra("sessionId", scan.sessionId).putExtra("space", scan.space), REQUEST_TELEMETRY);
          });
          item.result.setFocusable(false);
        } else item.result.setText(result);
        item.result.setTextColor(getResources().getColor(result == R.string.multi_done ? R.color.primary
          : result == R.string.multi_failed ? R.color.alert : R.color.onBackgroundSecond));
      }
      return item.getRoot();
    }
  }
}
