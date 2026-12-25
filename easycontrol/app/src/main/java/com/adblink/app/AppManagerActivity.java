package com.adblink.app;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Pair;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ListView;
import android.widget.BaseAdapter;
import android.widget.Toast;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.client.tools.PackageOps;
import com.adblink.app.databinding.ActivityAppManagerBinding;
import com.adblink.app.databinding.DialogAppActionsBinding;
import com.adblink.app.databinding.ItemAppBinding;
import com.adblink.app.databinding.ItemLoadingBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.AppInfo;
import com.adblink.app.helper.DiagnosticLogger;
import com.adblink.app.helper.PublicTools;
import com.adblink.app.helper.ViewTools;

public class AppManagerActivity extends DeviceManagerActivity {

  private static final int REQUEST_INSTALL_APK = 1;
  private static final int REQUEST_EXPORT_APK = 2;
  private static final int REQUEST_QUEUE = 3;

  private ActivityAppManagerBinding activityAppManagerBinding;
  private final ArrayList<AppInfo> allApps = new ArrayList<>();
  private final ArrayList<AppInfo> shownApps = new ArrayList<>();
  private AppListAdapter appListAdapter;
  private String exportPackage;
  private ArrayList<String> exportPaths;
  private int category;
  private Thread loader;
  private boolean localPicker;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activityAppManagerBinding = ActivityAppManagerBinding.inflate(getLayoutInflater());
    setContentView(activityAppManagerBinding.getRoot());

    if (!bindDevice(savedInstanceState)) return;
    localPicker = getIntent().getBooleanExtra("localPicker", false);
    if (localPicker) {
      activityAppManagerBinding.pageTitle.setText(R.string.local_apps);
      activityAppManagerBinding.buttonInstall.setVisibility(View.GONE);
    }

    if (savedInstanceState != null) {
      exportPackage = savedInstanceState.getString("exportPackage");
      exportPaths = savedInstanceState.getStringArrayList("exportPaths");
    }
    appListAdapter = new AppListAdapter();
    activityAppManagerBinding.appList.setAdapter(appListAdapter);
    activityAppManagerBinding.appList.setEmptyView(activityAppManagerBinding.empty);
    setListener();
    ActivityAppManagerBinding ui = activityAppManagerBinding;
    View[] tabs = {ui.filterAll, ui.filterUser, ui.filterSystem, ui.filterStopped};
    for (int i = 0; i < tabs.length; i++) {
      int index = i;
      tabs[i].setOnClickListener(v -> {
        if (ui.search.hasFocus()) hideKeyboard();
        if (v.isSelected()) {
          ui.appList.smoothScrollToPosition(0);
          return;
        }
        category = index;
        for (View tab : tabs) tab.setSelected(tab == v);
        applyFilter();
        ui.appList.setSelection(0);
      });
    }
    tabs[savedInstanceState == null ? (localPicker ? 1 : 0) : savedInstanceState.getInt("category")].callOnClick();
    loadApps();
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putInt("category", category);
    state.putString("exportPackage", exportPackage);
    state.putStringArrayList("exportPaths", exportPaths);
  }

  private void hideKeyboard() {
    View search = activityAppManagerBinding.search;
    search.clearFocus();
    InputMethodManager input = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
    if (input != null) input.hideSoftInputFromWindow(search.getWindowToken(), 0);
  }

  @Override public void onBackPressed() {
    if (activityAppManagerBinding.search.length() > 0) {
      activityAppManagerBinding.search.setText("");
      hideKeyboard();
    } else super.onBackPressed();
  }

  private void setListener() {
    ActivityAppManagerBinding ui = activityAppManagerBinding;
    ui.backButton.setOnClickListener(v -> onBackPressed());
    ui.clearSearch.setOnClickListener(v -> {
      ui.search.setText("");
      ui.search.requestFocus();
    });
    ui.search.setOnEditorActionListener((v, action, event) -> {
      if (action != EditorInfo.IME_ACTION_SEARCH) return false;
      hideKeyboard();
      return true;
    });
    android.content.res.Configuration config = getResources().getConfiguration();
    if (config.screenWidthDp < 270 * config.fontScale) ui.buttonInstall.setText(R.string.install_compact);
    ui.buttonInstall.setContentDescription(getString(R.string.app_manager_install) + " · " + getString(R.string.local_push));
    ui.buttonRefresh.setOnClickListener(v -> loadApps());
    ui.buttonInstall.setOnClickListener(v -> chooseInstallSource());
    ui.search.addTextChangedListener(new TextWatcher() {
      @Override
      public void beforeTextChanged(CharSequence s, int start, int count, int after) {
      }

      @Override
      public void onTextChanged(CharSequence s, int start, int before, int count) {
        ui.clearSearch.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
        applyFilter();
        ui.appList.setSelection(0);
      }

      @Override
      public void afterTextChanged(Editable s) {
      }
    });
  }

  private void loadApps() {
    if (!active()) return;
    int loadError = localPicker ? R.string.local_list_error : R.string.toast_app_list_fail;
    final int id = beginLoad(loadError);
    if (loader != null) loader.interrupt();
    loader = new Thread(() -> {
      try {
        if (localPicker) {
          PackageManager manager = getPackageManager();
          ArrayList<AppInfo> local = new ArrayList<>();
          for (PackageInfo pkg : manager.getInstalledPackages(0)) {
            if (Thread.currentThread().isInterrupted()) return;
            if (pkg.applicationInfo != null) local.add(new LocalApp(manager, pkg));
          }
          Collections.sort(local, (a, b) -> a.label.compareToIgnoreCase(b.label));
          AppData.uiHandler.post(() -> {
            if (!finishLoad(id, R.string.app_manager_empty)) return;
            allApps.clear();
            allApps.addAll(local);
            applyFilter();
          });
          return;
        }
        ArrayList<AppInfo> apps = AdbTools.getAppsQuick(session);
        Set<String> packages = new HashSet<>();
        for (AppInfo app : apps) packages.add(app.packageName);
        AppData.uiHandler.post(() -> {
          if (!finishLoad(id, R.string.app_manager_empty)) return;
          allApps.clear();
          allApps.addAll(apps);
          applyFilter();
        });
        Map<String, String> result = AdbTools.fetchRemoteLabels(device, session, packages,
          labels -> AppData.uiHandler.post(() -> updateLabels(id, labels, false)));
        AppData.uiHandler.post(() -> updateLabels(id, result, true));
      } catch (Exception e) {
        if (Thread.currentThread().isInterrupted()) return;
        PublicTools.logToast("AppManager", e.toString(), false);
        AppData.uiHandler.post(() -> failLoad(id, loadError));
      }
    }, "app-list");
    loader.start();
  }

  @Override protected void onDestroy() {
    if (loader != null) loader.interrupt();
    super.onDestroy();
  }

  private void updateLabels(int id, Map<String, String> labels, boolean complete) {
    if (!currentLoad(id) || labels.isEmpty()) return;
    ListView list = activityAppManagerBinding.appList;
    int first = list.getFirstVisiblePosition();
    AppInfo anchor = first > 0 && first < shownApps.size() && list.getChildCount() > 0 ? shownApps.get(first) : null;
    int top = anchor == null ? 0 : list.getChildAt(0).getTop();
    for (AppInfo app : allApps) {
      String name = labels.get(app.packageName);
      if (name != null) app.label = name;
    }
    // Render names immediately, but only reorder once at the end of the stream.
    if (complete) Collections.sort(allApps, (a, b) -> a.label.compareToIgnoreCase(b.label));
    applyFilter();
    int position = anchor == null ? -1 : shownApps.indexOf(anchor);
    if (position >= 0) list.setSelectionFromTop(position, top);
  }

  private void applyFilter() {
    String query = String.valueOf(activityAppManagerBinding.search.getText()).trim().toLowerCase(Locale.ROOT);
    shownApps.clear();
    for (AppInfo app : allApps) {
      if ((category == 1 && app.isSystem) || (category == 2 && !app.isSystem) ||
          (category == 3 && app.enabled)) continue;
      if (query.isEmpty() ||
        app.label.toLowerCase(Locale.ROOT).contains(query) ||
        app.packageName.toLowerCase(Locale.ROOT).contains(query)) {
        shownApps.add(app);
      }
    }
    appListAdapter.notifyDataSetChanged();
  }

  private PackageOps packages() {
    return new PackageOps(session, () -> AdbTools.current(device) == session);
  }

  // Interrupt a stalled metadata command without closing other streams on the device.
  private void readMetadata(String name, Runnable query) {
    Thread worker = new Thread(query, name);
    worker.start();
    AppData.uiHandler.postDelayed(worker::interrupt, 20000);
  }

  private void showAppActions(AppInfo app) {
    if (!active()) return;
    DialogAppActionsBinding actionView = DialogAppActionsBinding.inflate(LayoutInflater.from(this));
    actionView.appActionTitle.setText(app.label);
    actionView.appActionPackage.setText(app.packageName);
    actionView.buttonAppToggle.setText(app.enabled ? R.string.app_manager_disable : R.string.app_manager_enable);
    Dialog dialog = ViewTools.createDialog(this, true, actionView.getRoot());

    actionView.detailsToggle.setOnClickListener(v -> {
      if (!active()) return;
      if (actionView.details.getVisibility() == View.VISIBLE) {
        actionView.details.setVisibility(View.GONE);
        return;
      }
      actionView.details.setVisibility(View.VISIBLE);
      actionView.details.setText(R.string.loading_text);
      v.setEnabled(false);
      readMetadata("app-details", () -> {
        String text;
        int parts = 0;
        try {
          PackageOps.Details details = packages().details(app.packageName);
          text = getString(R.string.app_detail_meta, details.version, details.code, details.sdk, details.installed, details.updated);
          parts = details.parts;
          if (parts > 0) text += "\n" + getString(R.string.app_detail_size,
            android.text.format.Formatter.formatFileSize(this, details.bytes), parts);
        } catch (Exception failed) { text = getString(R.string.app_detail_failed); }
        String result = text;
        boolean split = parts > 1;
        postResult(() -> {
          if (!dialog.isShowing()) return;
          actionView.details.setText(result);
          v.setEnabled(true);
          if (split) actionView.buttonAppExport.setText(R.string.app_export_set);
        });
      });
    });
    actionView.buttonPerformance.setOnClickListener(v -> {
      if (!active()) return;
      dialog.dismiss();
      startActivity(new Intent(this, PerformanceActivity.class).putExtra("uuid", device.uuid)
        .putExtra("sessionId", session.sessionId).putExtra("package", app.packageName).putExtra("label", app.label));
    });
    actionView.buttonAppSettings.setOnClickListener(v -> {
      dialog.dismiss();
      runAction("am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:" + app.packageName, null);
    });
    actionView.buttonAppLaunch.setOnClickListener(v -> {
      dialog.cancel();
      runAction("monkey -p " + app.packageName + " 1", null);
    });
    actionView.buttonAppStop.setOnClickListener(v -> {
      dialog.cancel();
      runAction("am force-stop " + app.packageName, null);
    });
    actionView.buttonAppToggle.setOnClickListener(v -> {
      dialog.cancel();
      if (app.enabled) confirmChange(app, R.string.app_manager_disable, R.string.confirm_app_disable, "pm disable-user --user 0 ");
      else runAction("pm enable " + app.packageName, this::loadApps);
    });
    actionView.buttonAppExport.setOnClickListener(v -> {
      dialog.cancel();
      exportApk(app);
    });
    actionView.buttonAppUninstall.setOnClickListener(v -> {
      dialog.cancel();
      confirmChange(app, R.string.app_manager_uninstall, R.string.confirm_app_uninstall, "pm uninstall --user 0 ");
    });
    dialog.show();
  }

  private void confirmChange(AppInfo app, int action, int message, String command) {
    String target = device.isNetworkDevice() ? device.address + " · " + device.adbPort : "USB · " + device.address;
    new AlertDialog.Builder(this).setTitle(action)
      .setMessage(getString(message, app.label) + "\n\n" + app.packageName + "\n" + target)
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(action, (dialog, which) -> runAction(command + app.packageName, this::loadApps))
      .show();
  }

  private void runAction(String command, Runnable onSuccess) {
    if (!active()) return;
    Pair<ItemLoadingBinding, Dialog> loading = operationDialog();
    loading.second.show();
    new Thread(() -> {
      try {
        final boolean success = AdbTools.runShellChecked(session, command);
        postResult(() -> {
          loading.second.cancel();
          Toast.makeText(this, success ? R.string.toast_success : R.string.toast_app_action_fail, Toast.LENGTH_SHORT).show();
          if (success && onSuccess != null) onSuccess.run();
        });
      } catch (Throwable e) {
        PublicTools.logToast("AppManager", e.toString(), false);
        postResult(() -> {
          loading.second.cancel();
          Toast.makeText(this, R.string.toast_app_action_fail, Toast.LENGTH_SHORT).show();
        });
      }
    }).start();
  }

  private void chooseInstallSource() {
    if (!active()) return;
    new AlertDialog.Builder(this).setTitle(R.string.app_manager_install)
      .setItems(new String[]{getString(R.string.install_files), getString(R.string.local_push)}, (dialog, index) -> {
        if (!active()) return;
        if (index == 0) chooseApk();
        else startActivityForResult(new Intent(this, AppManagerActivity.class).putExtra("localPicker", true)
          .putExtra("uuid", device.uuid).putExtra("sessionId", session.sessionId), REQUEST_QUEUE);
      }).show();
  }

  private void chooseApk() {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.setType("*/*");
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
    startActivityForResult(intent, REQUEST_INSTALL_APK);
  }

  private void exportApk(AppInfo app) {
    if (!active()) return;
    Pair<ItemLoadingBinding, Dialog> loading = operationDialog();
    loading.second.show();
    readMetadata("apk-paths", () -> {
      try {
        ArrayList<String> paths = packages().paths(app.packageName);
        postResult(() -> {
          loading.second.dismiss();
          exportPackage = app.packageName;
          exportPaths = paths;
          String filename = app.packageName + (paths.size() > 1 ? ".apks" : ".apk");
          Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, filename);
          startActivityForResult(intent, REQUEST_EXPORT_APK);
        });
      } catch (Exception failed) {
        postResult(() -> {
          loading.second.dismiss();
          Toast.makeText(this, R.string.toast_app_export_fail, Toast.LENGTH_LONG).show();
        });
      }
    });
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (!active() || resultCode != RESULT_OK) return;
    if (requestCode == REQUEST_QUEUE) {
      if (localPicker) {
        setResult(RESULT_OK);
        finish();
      } else loadApps();
    } else if (data != null && requestCode == REQUEST_INSTALL_APK) {
      SendFilesActivity.open(this, data, device, session, null, REQUEST_QUEUE);
    } else if (data != null && requestCode == REQUEST_EXPORT_APK && data.getData() != null) {
      pullApk(data.getData());
    }
  }

  private void pullApk(Uri uri) {
    String name = exportPackage;
    ArrayList<String> paths = exportPaths;
    exportPackage = null;
    exportPaths = null;
    if (name == null || paths == null) return;
    Pair<ItemLoadingBinding, Dialog> loading = operationDialog();
    loading.first.text.setText(R.string.app_manager_export_ing);
    loading.second.show();
    new Thread(() -> {
      try {
        PackageOps ops = packages();
        if (!ops.paths(name).equals(paths)) throw new java.io.IOException("Package changed");
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
          if (out == null) throw new java.io.IOException("Cannot open document");
          ops.export(paths, out, index -> postResult(() ->
            loading.first.text.setText(getString(R.string.app_export_progress, index, paths.size()))));
        }
        postResult(() -> {
          loading.second.dismiss();
          Toast.makeText(this, R.string.toast_success, Toast.LENGTH_SHORT).show();
        });
      } catch (Exception failed) {
        postResult(() -> {
          loading.second.dismiss();
          Toast.makeText(this, R.string.toast_app_export_fail, Toast.LENGTH_LONG).show();
        });
      }
    }, "apk-export").start();
  }

  private String getStatusText(AppInfo app) {
    if (app.isSystem) return getString(app.enabled ? R.string.app_manager_status_system_enabled : R.string.app_manager_status_system_disabled);
    return getString(app.enabled ? R.string.app_manager_status_user_enabled : R.string.app_manager_status_user_disabled);
  }

  private class AppListAdapter extends BaseAdapter {
    private final LayoutInflater inflater = LayoutInflater.from(AppManagerActivity.this);

    @Override
    public int getCount() {
      return shownApps.size();
    }

    @Override
    public AppInfo getItem(int position) {
      return shownApps.get(position);
    }

    @Override
    public long getItemId(int position) {
      return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
      ItemAppBinding itemBinding;
      if (convertView == null) {
        itemBinding = ItemAppBinding.inflate(inflater);
        convertView = itemBinding.getRoot();
        convertView.setTag(itemBinding);
      } else {
        itemBinding = (ItemAppBinding) convertView.getTag();
      }
      final AppInfo app = getItem(position);
      String label = app.label.isEmpty() ? app.packageName : app.label;
      String initial = label.isEmpty() ? "?" : label.substring(0, label.offsetByCodePoints(0, 1));
      itemBinding.appInitial.setText(initial.toUpperCase(Locale.ROOT));
      itemBinding.appInitial.setBackgroundResource(!app.enabled ? R.drawable.app_disabled
        : app.isSystem ? R.drawable.app_system : R.drawable.app_user);
      itemBinding.appInitial.setTextColor(getResources().getColor(!app.enabled ? R.color.alert
        : app.isSystem ? R.color.onBackgroundSecond : R.color.primary));
      itemBinding.appLabel.setText(label);
      itemBinding.appStatus.setTextColor(getResources().getColor(app.enabled ? R.color.onBackgroundSecond : R.color.alert));
      itemBinding.appPackage.setText(app.packageName);
      if (localPicker) {
        LocalApp local = (LocalApp) app;
        itemBinding.appStatus.setText(getString(R.string.local_version, local.version, local.count()));
        itemBinding.buttonManage.setImageResource(R.drawable.ic_upload);
        itemBinding.buttonManage.setContentDescription(getString(R.string.local_push) + " · " + label);
      } else {
        itemBinding.buttonManage.setContentDescription(getString(R.string.app_manager_manage) + " " + label);
        itemBinding.appStatus.setText(getStatusText(app));
      }
      View.OnClickListener listener = v -> {
        if (!active()) return;
        if (localPicker) SendFilesActivity.installLocal(AppManagerActivity.this, (LocalApp) app, device, session, REQUEST_QUEUE);
        else showAppActions(app);
      };
      itemBinding.getRoot().setOnClickListener(listener);
      itemBinding.buttonManage.setOnClickListener(listener);
      return convertView;
    }
  }
}
