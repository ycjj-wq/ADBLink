package com.adblink.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.inputmethod.InputMethodManager;
import android.view.View;
import android.widget.Toast;


import com.adblink.app.adb.Adb;
import com.adblink.app.client.Client;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.databinding.ActivityMainBinding;
import com.adblink.app.databinding.ViewDeviceHeaderBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.DeviceListAdapter;
import com.adblink.app.helper.DeviceRules;
import com.adblink.app.helper.DeviceShortcut;
import com.adblink.app.helper.MyBroadcastReceiver;
import com.adblink.app.helper.RecentDevices;
import com.adblink.app.helper.RouteMotion;
import com.adblink.app.helper.ViewTools;

public class MainActivity extends Activity {

  private ActivityMainBinding activityMainBinding;
  private ViewDeviceHeaderBinding deviceHeader;
  private DeviceListAdapter deviceListAdapter;
  private final SharedPreferences.OnSharedPreferenceChangeListener historyListener = (preferences, uuid) -> {
    // Successful small-window sessions do not necessarily trigger onResume.
    if (uuid != null && preferences.contains(uuid)) deviceListAdapter.update();
  };
  private String pushFileUuid;
  private String pushSession;
  private String locale;
  private boolean adding;
  private boolean searching;
  private int filter;
  private final Runnable autoConnect = () -> {
    for (Device device : deviceListAdapter.history().targets) {
      if (device.connectOnStart) Client.startDevice(device);
      else DeviceRules.trigger(device, DeviceRules.START);
    }
  };

  // 广播
  private final MyBroadcastReceiver myBroadcastReceiver = new MyBroadcastReceiver();

  @Override
  public void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    AppData.mainActivity = this;
    locale = AppData.setting.getLocale();
    if (savedInstanceState != null) {
      pushFileUuid = savedInstanceState.getString("push");
      pushSession = savedInstanceState.getString("pushSession");
    }
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activityMainBinding = ActivityMainBinding.inflate(this.getLayoutInflater());
    setContentView(activityMainBinding.getRoot());
    // 设置设备列表适配器
    deviceListAdapter = new DeviceListAdapter(this);
    // Keep history reachable in landscape and at large font sizes.
    deviceHeader = ViewDeviceHeaderBinding.inflate(getLayoutInflater(), activityMainBinding.devicesList, false);
    activityMainBinding.devicesList.addHeaderView(deviceHeader.getRoot(), null, false);
    activityMainBinding.devicesList.setAdapter(deviceListAdapter);

    myBroadcastReceiver.setDeviceListAdapter(deviceListAdapter);
    // 设置按钮监听
    setButtonListener();
    deviceListAdapter.setOnListChanged(this::refreshHeader);
    deviceListAdapter.setOnPushFileListener(this::chooseFileToPush);
    if (savedInstanceState != null) {
      String menuId = savedInstanceState.getString("menuDevice");
      if (menuId != null) activityMainBinding.devicesList.post(() -> {
        if (!isFinishing() && !isDestroyed()) deviceListAdapter.restoreMenu(menuId, savedInstanceState.getInt("menuPage"));
      });
    }
    if (savedInstanceState != null) {
      filter = savedInstanceState.getInt("filter");
      adding = savedInstanceState.getBoolean("adding");
      searching = savedInstanceState.getBoolean("searching");
      activityMainBinding.search.setText(savedInstanceState.getString("query", ""));
    }
    applyFilter(false);
    // 注册广播监听
    myBroadcastReceiver.register(this);
    if (savedInstanceState == null) {
      if (DeviceShortcut.matches(getIntent())) openShortcut(getIntent());
      else AppData.uiHandler.postDelayed(autoConnect, 2000);
    }
  }

  @Override protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    if (DeviceShortcut.matches(intent)) openShortcut(intent);
  }

  private void openShortcut(Intent intent) {
    String uuid = DeviceShortcut.resolve(this, intent);
    Device device = uuid == null ? null : AppData.dbHelper.getByUUID(uuid);
    if (device == null || device.isTempDevice()) {
      Toast.makeText(this, R.string.shortcut_missing, Toast.LENGTH_SHORT).show();
      return;
    }
    AppData.uiHandler.removeCallbacks(autoConnect);
    deviceListAdapter.dismissMenu();
    if (device.isLinkDevice() && !AdbTools.usbDevicesList.containsKey(device.address)) showUsbGuide(false);
    else if (Client.isMirroring(uuid)) Client.sendAction(uuid, "changeToFull", null, 0);
    else Client.openFromHistory(device);
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putString("push", pushFileUuid);
    state.putString("pushSession", pushSession);
    state.putInt("filter", filter);
    state.putBoolean("adding", adding);
    state.putBoolean("searching", searching);
    state.putString("query", activityMainBinding.search.getText().toString());
    state.putInt("menuPage", deviceListAdapter.menuPage());
    state.putString("menuDevice", deviceListAdapter.menuId());
  }

  @Override
  protected void onDestroy() {
    deviceListAdapter.dismissMenu();
    AppData.uiHandler.removeCallbacks(autoConnect);
    myBroadcastReceiver.unRegister(this);
    if (AppData.mainActivity == this) AppData.mainActivity = null;
    super.onDestroy();
  }

  @Override
  protected void onStart() {
    super.onStart();
    RecentDevices.preferences(this).registerOnSharedPreferenceChangeListener(historyListener);
  }

  @Override
  protected void onStop() {
    RecentDevices.preferences(this).unregisterOnSharedPreferenceChangeListener(historyListener);
    super.onStop();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (!locale.equals(AppData.setting.getLocale())) {
      recreate();
      return;
    }
    myBroadcastReceiver.updateUSB();
  }

  private void addDevice(String mode) {
    startActivityForResult(new Intent(this, DeviceDetailActivity.class).putExtra("mode", mode), 3);
  }

  // 设置按钮监听
  private void setButtonListener() {
    for (android.graphics.drawable.Drawable icon : deviceHeader.multiDevice.getCompoundDrawablesRelative()) {
      if (icon != null) icon.mutate().setTint(deviceHeader.multiDevice.getCurrentTextColor());
    }
    deviceHeader.multiDevice.setOnClickListener(v -> startActivity(new Intent(this, MultiDeviceActivity.class)));
    deviceHeader.buttonAdd.setOnClickListener(v -> addDevice("manual"));
    deviceHeader.addSaved.setOnClickListener(v -> showChooser(true));
    activityMainBinding.exitAdd.setOnClickListener(v -> showChooser(false));
    deviceHeader.resetFilter.setOnClickListener(v -> {
      filter = 0;
      if (searching) search(false);
      else applyFilter(false);
    });
    deviceHeader.showAll.setOnClickListener(v -> selectFilter(0));
    deviceHeader.showOnline.setOnClickListener(v -> selectFilter(1));
    deviceHeader.showUsb.setOnClickListener(v -> selectFilter(2));
    activityMainBinding.find.setOnClickListener(v -> search(!searching));
    activityMainBinding.endSearch.setOnClickListener(v -> search(false));
    activityMainBinding.search.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
      @Override public void afterTextChanged(Editable text) { applyFilter(false); }
    });
    deviceHeader.quickQr.setOnClickListener(v -> addDevice("qr"));
    deviceHeader.quickScan.setOnClickListener(v -> addDevice("discover"));
    deviceHeader.quickUsb.setOnClickListener(v -> showUsbGuide(true));
    deviceListAdapter.setOnUsbRequired(() -> showUsbGuide(false));
    activityMainBinding.buttonSet.setOnClickListener(v -> startActivity(new Intent(this, SetActivity.class)));
  }

  private void showUsbGuide(boolean fromChooser) {
    boolean requested = myBroadcastReceiver.requestAttachedUsb(this);
    if (fromChooser) {
      // Leave the chooser so a later permission grant can reveal the new device.
      filter = 2;
      showChooser(false);
      myBroadcastReceiver.updateUSB();
      for (Device device : deviceListAdapter.history().targets) {
        if (device.isLinkDevice()) return;
      }
    }
    if (!requested) {
      new AlertDialog.Builder(this).setTitle(R.string.quick_usb).setMessage(R.string.usb_guide)
        .setPositiveButton(android.R.string.ok, null).show();
    }
  }

  private void selectFilter(int mode) {
    if (filter == mode) return;
    filter = mode;
    applyFilter(false);
  }

  private void applyFilter(boolean animate) {
    deviceListAdapter.filter(filter, searching ? activityMainBinding.search.getText().toString() : "", adding);
    activityMainBinding.devicesList.setSelection(0);
    if (animate) RouteMotion.enter(activityMainBinding.devicesList, false);
  }

  private void search(boolean open) {
    searching = open;
    if (!open) {
      InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
      keyboard.hideSoftInputFromWindow(activityMainBinding.search.getWindowToken(), 0);
      activityMainBinding.search.setText("");
    }
    applyFilter(false);
    if (open) {
      activityMainBinding.search.requestFocus();
      activityMainBinding.search.post(() -> {
        if (searching) ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
          .showSoftInput(activityMainBinding.search, InputMethodManager.SHOW_IMPLICIT);
      });
    }
  }

  private void showChooser(boolean show) {
    if (searching) search(false);
    adding = show;
    applyFilter(true);
  }

  @Override public void onBackPressed() {
    if (adding) showChooser(false);
    else if (searching) search(false);
    else super.onBackPressed();
  }

  private void refreshHeader() {
    int saved = deviceListAdapter.savedCount();
    // A deleted last match must not leave the next device hidden by an invisible search.
    if (saved == 0 && (searching || filter != 0)) {
      filter = 0;
      if (searching) search(false);
      else applyFilter(false);
      return;
    }
    boolean choose = adding || saved == 0;
    activityMainBinding.pageTitle.setText(adding ? R.string.main_empty_add : R.string.app_name_simple);
    activityMainBinding.find.setVisibility(choose ? View.GONE : View.VISIBLE);
    activityMainBinding.exitAdd.setVisibility(adding ? View.VISIBLE : View.GONE);
    activityMainBinding.brandMark.setVisibility(adding ? View.GONE : View.VISIBLE);
    activityMainBinding.searchBar.setVisibility(!choose && searching ? View.VISIBLE : View.GONE);
    deviceHeader.showAll.setSelected(filter == 0);
    deviceHeader.showOnline.setSelected(filter == 1);
    deviceHeader.showUsb.setSelected(filter == 2);
    boolean empty = !choose && deviceListAdapter.getCount() == 0;
    deviceHeader.emptyFilter.setVisibility(empty ? View.VISIBLE : View.GONE);
    if (empty) {
      boolean query = searching && !activityMainBinding.search.getText().toString().trim().isEmpty();
      deviceHeader.noMatches.setText(query ? R.string.no_matches
        : filter == 2 ? R.string.no_usb_history : R.string.no_online_devices);
    }
    int connected = 0;
    for (Device device : deviceListAdapter.history().targets) if (AdbTools.connected(device)) connected++;
    deviceHeader.deviceCount.setText(getString(R.string.device_summary, connected, saved));
    deviceHeader.savedDevices.setVisibility(choose ? View.GONE : View.VISIBLE);
    deviceHeader.devicesEmpty.setVisibility(choose ? View.VISIBLE : View.GONE);
    deviceHeader.connectHero.setVisibility(choose ? View.VISIBLE : View.GONE);
  }

  public void refreshConnections() {
    if (deviceListAdapter != null && !isDestroyed()) deviceListAdapter.connectionsChanged();
  }

  private void chooseFileToPush(Device device) {
    Adb session = AdbTools.current(device);
    if (session == null) {
      Toast.makeText(this, R.string.adb_lost, Toast.LENGTH_SHORT).show();
      return;
    }
    pushFileUuid = device.uuid;
    pushSession = session.sessionId;
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.setType("*/*");
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
    startActivityForResult(intent, 2);
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode == 3 && resultCode == RESULT_OK) {
      filter = 0;
      deviceListAdapter.update();
      showChooser(false);
      return;
    }
    if (requestCode != 2) return;
    String uuid = pushFileUuid;
    String expected = pushSession;
    pushFileUuid = null;
    pushSession = null;
    if (resultCode != RESULT_OK || data == null) return;
    Device target = deviceListAdapter.history().target(uuid);
    Adb session = AdbTools.current(target);
    if (session != null && session.sessionId.equals(expected)) SendFilesActivity.open(this, data, target, session, AdbTools.REMOTE_DOWNLOAD, 4);
    else Toast.makeText(this, R.string.adb_lost, Toast.LENGTH_SHORT).show();
  }
}
