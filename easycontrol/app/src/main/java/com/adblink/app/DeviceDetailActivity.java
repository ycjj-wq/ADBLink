package com.adblink.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.util.Pair;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Toast;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.UUID;

import com.adblink.app.client.Client;
import com.adblink.app.helper.DeviceInput;
import com.adblink.app.databinding.ActivityDeviceDetailBinding;
import com.adblink.app.databinding.DialogQrPairBinding;
import com.adblink.app.databinding.ItemLoadingBinding;
import com.adblink.app.databinding.ItemScanAddressListBinding;
import com.adblink.app.databinding.ItemTextBinding;
import com.adblink.app.adb.pairing.AdbMdnsScanner;
import com.adblink.app.adb.pairing.AdbQrPairingData;
import com.adblink.app.adb.pairing.AdbWirelessPairer;
import com.adblink.app.adb.pairing.QrCodeGenerator;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.MyBroadcastReceiver;
import com.adblink.app.helper.PublicTools;
import com.adblink.app.helper.ViewTools;
import com.adblink.app.helper.RouteMotion;

public class DeviceDetailActivity extends Activity {
  private ActivityDeviceDetailBinding activityDeviceDetailBinding;
  private boolean isNew;
  private Device device;
  private AdbMdnsScanner adbMdnsScanner;
  private Dialog activeDialog;
  private Bundle expanded = new Bundle();

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activityDeviceDetailBinding = ActivityDeviceDetailBinding.inflate(this.getLayoutInflater());
    setContentView(activityDeviceDetailBinding.getRoot());
    // 获取Device
    String uuid = getIntent().getStringExtra("uuid");
    isNew = uuid == null;
    if (savedInstanceState != null) {
      device = (Device) savedInstanceState.getSerializable("device");
      expanded = savedInstanceState.getBundle("expanded");
    } else if (isNew) device = new Device(UUID.randomUUID().toString(), Device.TYPE_NETWORK);
    else device = AppData.dbHelper.getByUUID(uuid);
    if (device == null) {
      finish();
      return;
    }
    boolean mirrorOptions = savedInstanceState == null && !isNew && "mirror".equals(getIntent().getStringExtra("mode"));
    if (mirrorOptions) expanded.putBoolean(String.valueOf(R.id.layout_option), true);
    drawUI();
    ActivityDeviceDetailBinding form = activityDeviceDetailBinding;
    int page = savedInstanceState == null ? (mirrorOptions ? 1 : 0) : savedInstanceState.getInt("page");
    RouteMotion.tabs(form.detailScroll, new View[]{form.tabProfile, form.tabOptions},
      new View[]{form.profilePage, form.optionsPage}, page);
    // 设置监听
    setListener();
    if (savedInstanceState == null && isNew) {
      String mode = getIntent().getStringExtra("mode");
      if ("qr".equals(mode)) pairWithQr();
      else if ("discover".equals(mode)) scanWirelessDevices();
    }
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putSerializable("device", device);
    state.putInt("page", activityDeviceDetailBinding.tabOptions.isSelected() ? 1 : 0);
    state.putBundle("expanded", expanded);
  }

  private void section(LinearLayout header, View contents) {
    String key = String.valueOf(header.getId());
    TextView title = (TextView) header.getChildAt(0);
    ImageView arrow = (ImageView) header.getChildAt(1);
    Runnable render = () -> {
      boolean visible = expanded.getBoolean(key);
      contents.setVisibility(visible ? View.VISIBLE : View.GONE);
      title.setTextColor(getResources().getColor(visible ? R.color.primary : R.color.onBackground));
      arrow.setColorFilter(getResources().getColor(visible ? R.color.primary : R.color.onBackgroundSecond));
      arrow.animate().cancel();
      if (arrow.isLaidOut()) arrow.animate().rotation(visible ? 90f : 0f).setDuration(150).start();
      else arrow.setRotation(visible ? 90f : 0f);
    };
    header.setOnClickListener(v -> {
      expanded.putBoolean(key, !expanded.getBoolean(key));
      render.run();
    });
    render.run();
  }

  // 绘制UI
  private static final String[] maxSizeList = new String[]{"2560", "1920", "1600", "1280", "1024", "800"};
  private static final String[] maxFpsList = new String[]{"90", "60", "40", "30", "20", "10"};
  private static final String[] maxVideoBitList = new String[]{"12", "8", "4", "2", "1"};

  private void drawUI() {
    // UUID
    activityDeviceDetailBinding.uuid.setOnClickListener(v -> {
      AppData.clipBoard.setPrimaryClip(ClipData.newPlainText(ClipDescription.MIMETYPE_TEXT_PLAIN, device.uuid));
      Toast.makeText(this, getString(R.string.toast_copy), Toast.LENGTH_SHORT).show();
    });
    // 预填写参数
    activityDeviceDetailBinding.detailTitle.setText(isNew ? R.string.main_empty_add : R.string.device_detail_title);
    activityDeviceDetailBinding.uuid.setVisibility(isNew ? View.GONE : View.VISIBLE);
    activityDeviceDetailBinding.name.setText(isNew ? "" : device.name);
    activityDeviceDetailBinding.address.setText(device.address);
    activityDeviceDetailBinding.startApp.setText(device.startApp);
    activityDeviceDetailBinding.adbPort.setText(String.valueOf(device.adbPort));
    activityDeviceDetailBinding.serverPort.setText(String.valueOf(device.serverPort));
    activityDeviceDetailBinding.customResolution.setVisibility(device.customResolutionOnConnect ? View.VISIBLE : View.GONE);
    activityDeviceDetailBinding.customResolutionWidth.setText(String.valueOf(device.customResolutionWidth));
    activityDeviceDetailBinding.customResolutionHeight.setText(String.valueOf(device.customResolutionHeight));
    activityDeviceDetailBinding.networkPanel.setVisibility(device.isNetworkDevice() ? View.VISIBLE : View.GONE);
    // 连接时操作
    section(activityDeviceDetailBinding.layoutOnConnect, activityDeviceDetailBinding.layoutOnConnectSub);
    activityDeviceDetailBinding.layoutOnConnectSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_custom_resolution_on_connect), getString(R.string.device_custom_resolution_on_connect_detail), device.customResolutionOnConnect, isChecked -> {
      device.customResolutionOnConnect = isChecked;
      activityDeviceDetailBinding.customResolution.setVisibility(isChecked ? View.VISIBLE : View.GONE);
    }).getRoot(), 0);
    activityDeviceDetailBinding.layoutOnConnectSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_wake_on_connect), getString(R.string.device_wake_on_connect_detail), device.wakeOnConnect, isChecked -> device.wakeOnConnect = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOnConnectSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_light_off_on_connect), getString(R.string.device_light_off_on_connect_detail), device.lightOffOnConnect, isChecked -> device.lightOffOnConnect = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOnConnectSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_show_nav_bar_on_connect), getString(R.string.device_show_nav_bar_on_connect_detail), device.showNavBarOnConnect, isChecked -> device.showNavBarOnConnect = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOnConnectSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_change_to_full_on_connect), getString(R.string.device_change_to_full_on_connect_detail), device.changeToFullOnConnect, isChecked -> device.changeToFullOnConnect = isChecked).getRoot());
    // 运行时操作
    section(activityDeviceDetailBinding.layoutOnRunning, activityDeviceDetailBinding.layoutOnRunningSub);
    activityDeviceDetailBinding.layoutOnRunningSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_listen_clip_on_running), getString(R.string.device_listen_clip_on_running_detail), device.listenClip, isChecked -> device.listenClip = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOnRunningSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_keep_wake_on_running), getString(R.string.device_keep_wake_on_running_detail), device.keepWakeOnRunning, isChecked -> device.keepWakeOnRunning = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOnRunningSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_change_resolution_on_running), getString(R.string.device_change_resolution_on_running_detail), device.changeResolutionOnRunning, isChecked -> device.changeResolutionOnRunning = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOnRunningSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_small_to_mini_on_running), getString(R.string.device_small_to_mini_on_running_detail), device.smallToMiniOnRunning, isChecked -> device.smallToMiniOnRunning = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOnRunningSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_full_to_mini_on_running), getString(R.string.device_full_to_mini_on_running_detail), device.fullToMiniOnRunning, isChecked -> device.fullToMiniOnRunning = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOnRunningSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_mini_timeout_on_running), getString(R.string.device_mini_timeout_on_running_detail), device.miniTimeoutOnRunning, isChecked -> device.miniTimeoutOnRunning = isChecked).getRoot());
    // 断开时操作
    section(activityDeviceDetailBinding.layoutOnClose, activityDeviceDetailBinding.layoutOnCloseSub);
    activityDeviceDetailBinding.layoutOnCloseSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_lock_on_close), getString(R.string.device_lock_on_close_detail), device.lockOnClose, isChecked -> device.lockOnClose = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOnCloseSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_light_on_close), getString(R.string.device_light_on_close_detail), device.lightOnClose, isChecked -> device.lightOnClose = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOnCloseSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_reconnect_on_close), getString(R.string.device_reconnect_on_close_detail), device.reconnectOnClose, isChecked -> device.reconnectOnClose = isChecked).getRoot());
    // 参数
    section(activityDeviceDetailBinding.layoutOption, activityDeviceDetailBinding.layoutOptionSub);
    ArrayAdapter<String> maxSizeAdapter = new ArrayAdapter<>(this, R.layout.item_spinner_item, maxSizeList);
    ArrayAdapter<String> maxFpsAdapter = new ArrayAdapter<>(this, R.layout.item_spinner_item, maxFpsList);
    ArrayAdapter<String> maxVideoBitAdapter = new ArrayAdapter<>(this, R.layout.item_spinner_item, maxVideoBitList);
    activityDeviceDetailBinding.layoutOptionSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_is_audio), getString(R.string.device_is_audio_detail), device.isAudio, isChecked -> device.isAudio = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOptionSub.addView(ViewTools.createSpinnerCard(this, getString(R.string.device_max_size), getString(R.string.device_max_size_detail), String.valueOf(device.maxSize), maxSizeAdapter, str -> device.maxSize = Integer.parseInt(str)).getRoot());
    activityDeviceDetailBinding.layoutOptionSub.addView(ViewTools.createSpinnerCard(this, getString(R.string.device_max_fps), getString(R.string.device_max_fps_detail), String.valueOf(device.maxFps), maxFpsAdapter, str -> device.maxFps = Integer.parseInt(str)).getRoot());
    activityDeviceDetailBinding.layoutOptionSub.addView(ViewTools.createSpinnerCard(this, getString(R.string.device_max_video_bit), getString(R.string.device_max_video_bit_detail), String.valueOf(device.maxVideoBit), maxVideoBitAdapter, str -> device.maxVideoBit = Integer.parseInt(str)).getRoot());
    activityDeviceDetailBinding.layoutOptionSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_use_h265), getString(R.string.device_use_h265_detail), device.useH265, isChecked -> device.useH265 = isChecked).getRoot());
    activityDeviceDetailBinding.layoutOptionSub.addView(ViewTools.createSwitchCard(this, getString(R.string.device_connect_on_start), getString(R.string.device_connect_on_start_detail), device.connectOnStart, isChecked -> device.connectOnStart = isChecked).getRoot());
  }

  // 设置监听
  private void setListener() {
    activityDeviceDetailBinding.backButton.setOnClickListener(v -> finish());
    activityDeviceDetailBinding.buttonScan.setOnClickListener(v -> scanAddress());
    activityDeviceDetailBinding.buttonPair.setOnClickListener(v -> pairDevice());
    activityDeviceDetailBinding.buttonPairQr.setOnClickListener(v -> pairWithQr());
    activityDeviceDetailBinding.buttonScanWireless.setOnClickListener(v -> scanWirelessDevices());
    activityDeviceDetailBinding.ok.setOnClickListener(v -> saveDevice());
  }

  private static String text(EditText field) {
    return field.getText().toString().trim();
  }

  private void error(EditText field, int message) {
    ActivityDeviceDetailBinding form = activityDeviceDetailBinding;
    boolean option = field == form.customResolutionWidth || field == form.customResolutionHeight;
    View tab = option ? form.tabOptions : form.tabProfile;
    if (!tab.isSelected()) tab.callOnClick();
    field.requestFocus();
    field.setError(getString(message));
  }

  private void saveDevice() {
    ActivityDeviceDetailBinding form = activityDeviceDetailBinding;
    String address = device.isLinkDevice() ? device.uuid : text(form.address);
    String name = text(form.name);
    if ("----".equals(name)) {
      error(form.name, R.string.toast_config);
      return;
    }
    if (device.isNetworkDevice()) {
      if (!DeviceInput.validHost(address)) {
        error(form.address, R.string.invalid_host);
        return;
      }
      int adb = DeviceInput.port(text(form.adbPort));
      int server = DeviceInput.port(text(form.serverPort));
      if (adb < 0 || server < 0) {
        error(adb < 0 ? form.adbPort : form.serverPort, R.string.invalid_port);
        return;
      }
      device.adbPort = adb;
      device.serverPort = server;
    }
    if (device.customResolutionOnConnect) {
      int width = DeviceInput.number(text(form.customResolutionWidth), 500, 8192);
      int height = DeviceInput.number(text(form.customResolutionHeight), 500, 8192);
      if (width < 0 || height < 0) {
        if (form.layoutOnConnectSub.getVisibility() == View.GONE) form.layoutOnConnect.performClick();
        error(width < 0 ? form.customResolutionWidth : form.customResolutionHeight, R.string.invalid_size);
        return;
      }
      device.customResolutionWidth = width;
      device.customResolutionHeight = height;
    }
    device.name = name.isEmpty() ? address : name;
    device.address = address;
    device.startApp = text(form.startApp);
    if (isNew) {
      for (Device existing : AppData.dbHelper.getAll()) {
        if (existing.isNetworkDevice() && !existing.isTempDevice() && device.adbPort == existing.adbPort
            && device.address.equalsIgnoreCase(existing.address)) {
          new android.app.AlertDialog.Builder(this)
            .setMessage(getString(R.string.duplicate_profile, existing.name))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.duplicate_existing, (d, which) -> {
              setResult(RESULT_OK);
              finish();
            }).show();
          return;
        }
      }
      AppData.dbHelper.insert(device);
    } else {
      Device previous = AppData.dbHelper.getByUUID(device.uuid);
      if (previous != null && (!address.equals(previous.address) || device.adbPort != previous.adbPort)) {
        Client.disconnect(previous);
        com.adblink.app.helper.DeviceShortcut.forget(this, previous.uuid);
        new com.adblink.app.helper.DeviceGroups(this).setRule(java.util.Collections.singletonList(previous), 0, false);
        com.adblink.app.client.tools.WirelessReconnect.forget(previous);
      }
      AppData.dbHelper.update(device);
    }
    setResult(RESULT_OK);
    sendBroadcast(new Intent(MyBroadcastReceiver.ACTION_UPDATE_DEVICE_LIST).setPackage(getPackageName()));
    finish();
  }

  // 无线调试配对
  private void pairDevice() {
    String address = String.valueOf(activityDeviceDetailBinding.address.getText()).trim();
    String pairingPortText = String.valueOf(activityDeviceDetailBinding.pairPort.getText()).trim();
    String pairingCode = String.valueOf(activityDeviceDetailBinding.pairCode.getText()).trim();
    int pairingPort = DeviceInput.port(pairingPortText);
    if (!DeviceInput.validHost(address)) {
      error(activityDeviceDetailBinding.address, R.string.invalid_host);
      return;
    }
    if (pairingPort < 0) {
      error(activityDeviceDetailBinding.pairPort, R.string.invalid_port);
      return;
    }
    if (!pairingCode.matches("[0-9]{6}")) {
      error(activityDeviceDetailBinding.pairCode, R.string.invalid_code);
      return;
    }
    if (adbMdnsScanner != null) adbMdnsScanner.stop();
    Pair<ItemLoadingBinding, Dialog> loading = ViewTools.createLoading(this);
    activeDialog = loading.second;
    loading.second.show();
    new Thread(() -> {
      try {
        String host = PublicTools.getIp(address);
        AdbWirelessPairer.pair(host, pairingPort, pairingCode);
        AppData.uiHandler.post(() -> {
          loading.second.cancel();
          if (isFinishing() || isDestroyed()) return;
          activityDeviceDetailBinding.pairCode.setText("");
          Toast.makeText(this, R.string.device_pair_qr_success, Toast.LENGTH_SHORT).show();
          discoverConnectPort(host, null, null);
        });
      } catch (Exception e) {
        PublicTools.logToast("Pairing", e.toString(), false);
        AppData.uiHandler.post(() -> {
          loading.second.cancel();
          Toast.makeText(this, getString(R.string.toast_pair_fail), Toast.LENGTH_SHORT).show();
        });
      }
    }).start();
  }

  // 二维码配对
  private void pairWithQr() {
    if (adbMdnsScanner != null) adbMdnsScanner.stop();
    final AdbQrPairingData qrData = AdbQrPairingData.generate();
    final DialogQrPairBinding qrView = DialogQrPairBinding.inflate(LayoutInflater.from(this));
    final Dialog dialog = ViewTools.createDialog(this, true, qrView.getRoot());
    qrView.qrStatus.setText(R.string.device_pair_qr_waiting);
    qrView.qrService.setText(getString(R.string.device_pair_qr_service, qrData.serviceName));
    qrView.qrPassword.setText(getString(R.string.device_pair_qr_password, qrData.password));
    dialog.setOnDismissListener(d -> {
      if (adbMdnsScanner != null) adbMdnsScanner.stop();
    });
    activeDialog = dialog;
    dialog.show();
    new Thread(() -> {
      try {
        final Bitmap bitmap = QrCodeGenerator.encodeToBitmap(qrData.payload, 512);
        AppData.uiHandler.post(() -> qrView.qrImage.setImageBitmap(bitmap));
      } catch (Exception e) {
        PublicTools.logToast("QrCode", e.toString(), false);
        AppData.uiHandler.post(() -> qrView.qrStatus.setText(R.string.device_pair_qr_fail));
      }
    }).start();
    final AdbMdnsScanner scanner = new AdbMdnsScanner(getApplicationContext());
    adbMdnsScanner = scanner;
    scanner.startPairing(qrData.serviceName, new AdbMdnsScanner.Listener() {
      @Override
      public void onServiceFound(String serviceName, String host, int port) {
        scanner.stop();
        qrView.qrStatus.setText(R.string.device_pair_qr_pairing);
        new Thread(() -> {
          try {
            AdbWirelessPairer.pair(host, port, qrData.password);
            AppData.uiHandler.post(() -> {
              if (!dialog.isShowing()) return;
              activityDeviceDetailBinding.address.setText(host);
              qrView.qrStatus.setText(R.string.device_pair_qr_success);
              discoverConnectPort(host, dialog, qrView);
            });
          } catch (Exception e) {
            PublicTools.logToast("Pairing", e.toString(), false);
            AppData.uiHandler.post(() -> qrView.qrStatus.setText(R.string.device_pair_qr_fail));
          }
        }).start();
      }

      @Override
      public void onTimeout() {
        qrView.qrStatus.setText(R.string.device_pair_qr_timeout);
      }

      @Override
      public void onError(String message) {
        PublicTools.logToast("mDNS", message, false);
        qrView.qrStatus.setText(R.string.device_pair_qr_fail);
      }
    }, 120000);
  }

  // 配对成功后查找无线调试连接端口
  private void discoverConnectPort(String host, Dialog dialog, DialogQrPairBinding qrView) {
    if (adbMdnsScanner != null) adbMdnsScanner.stop();
    final AdbMdnsScanner scanner = new AdbMdnsScanner(getApplicationContext());
    adbMdnsScanner = scanner;
    String originalAddress = text(activityDeviceDetailBinding.address);
    String originalPort = text(activityDeviceDetailBinding.adbPort);
    scanner.startConnect(new AdbMdnsScanner.Listener() {
      @Override
      public void onServiceFound(String serviceName, String foundHost, int port) {
        if (dialog != null && !dialog.isShowing()) {
          scanner.stop();
          return;
        }
        if (host.equals(foundHost)) {
          scanner.stop();
          if (dialog == null && (!text(activityDeviceDetailBinding.address).equals(originalAddress)
            || !text(activityDeviceDetailBinding.adbPort).equals(originalPort))) return;
          activityDeviceDetailBinding.adbPort.setText(String.valueOf(port));
          if (qrView != null) qrView.qrStatus.setText(R.string.device_pair_qr_port_filled);
          Toast.makeText(DeviceDetailActivity.this, R.string.device_pair_qr_port_filled, Toast.LENGTH_LONG).show();
        }
      }

      @Override
      public void onTimeout() {
        if (dialog != null && !dialog.isShowing()) return;
        if (qrView != null) qrView.qrStatus.setText(R.string.device_pair_qr_port_manual);
        Toast.makeText(DeviceDetailActivity.this, R.string.device_pair_qr_port_manual, Toast.LENGTH_LONG).show();
      }

      @Override
      public void onError(String message) {
        if (isFinishing() || isDestroyed()) return;
        PublicTools.logToast("mDNS", message, false);
        onTimeout();
      }
    }, 15000);
  }

  // 扫描无线调试设备
  private void scanWirelessDevices() {
    if (adbMdnsScanner != null) adbMdnsScanner.stop();
    Pair<ItemLoadingBinding, Dialog> loading = ViewTools.createLoading(this);
    activeDialog = loading.second;
    loading.second.show();
    final ArrayList<String> serviceNames = new ArrayList<>();
    final ArrayList<String> hosts = new ArrayList<>();
    final ArrayList<Integer> ports = new ArrayList<>();
    final ArrayList<String> endpointKeys = new ArrayList<>();
    final AdbMdnsScanner scanner = new AdbMdnsScanner(getApplicationContext());
    adbMdnsScanner = scanner;
    scanner.startConnect(new AdbMdnsScanner.Listener() {
      @Override
      public void onServiceFound(String serviceName, String host, int port) {
        String key = host + ":" + port;
        if (!endpointKeys.contains(key)) {
          endpointKeys.add(key);
          serviceNames.add(serviceName);
          hosts.add(host);
          ports.add(port);
        }
      }

      @Override
      public void onTimeout() {
        AppData.uiHandler.post(() -> {
          loading.second.cancel();
          if (isDestroyed() || isFinishing()) return;
          if (serviceNames.isEmpty()) {
            Toast.makeText(DeviceDetailActivity.this, R.string.device_scan_wireless_empty, Toast.LENGTH_LONG).show();
            return;
          }
          ItemScanAddressListBinding scanAddressListView = ItemScanAddressListBinding.inflate(LayoutInflater.from(DeviceDetailActivity.this));
          Dialog dialog = ViewTools.createDialog(DeviceDetailActivity.this, true, scanAddressListView.getRoot());
          for (int i = 0; i < serviceNames.size(); i++) {
            final String host = hosts.get(i);
            final int port = ports.get(i);
            ItemTextBinding text = ViewTools.createTextCard(DeviceDetailActivity.this, serviceNames.get(i) + "\n" + host + ":" + port, () -> {
              activityDeviceDetailBinding.address.setText(host);
              activityDeviceDetailBinding.adbPort.setText(String.valueOf(port));
              dialog.cancel();
            });
            scanAddressListView.list.addView(text.getRoot());
          }
          activeDialog = dialog;
          dialog.show();
        });
      }

      @Override
      public void onError(String message) {
        PublicTools.logToast("mDNS", message, false);
        AppData.uiHandler.post(() -> {
          loading.second.cancel();
          Toast.makeText(DeviceDetailActivity.this, R.string.device_scan_wireless_empty, Toast.LENGTH_LONG).show();
        });
      }
    }, 10000);
  }

  @Override
  protected void onDestroy() {
    if (adbMdnsScanner != null) adbMdnsScanner.stop();
    if (activeDialog != null) activeDialog.dismiss();
    super.onDestroy();
  }

  // 扫描局域网地址
  private void scanAddress() {
    if (adbMdnsScanner != null) adbMdnsScanner.stop();
    Pair<ItemLoadingBinding, Dialog> loading = ViewTools.createLoading(this);
    activeDialog = loading.second;
    loading.second.show();
    new Thread(() -> {
      ArrayList<String> scannedAddresses = PublicTools.scanAddress();
      AppData.uiHandler.post(() -> {
        loading.second.dismiss();
        if (isFinishing() || isDestroyed()) return;
        if (scannedAddresses.isEmpty()) {
          Toast.makeText(this, R.string.no_hosts, Toast.LENGTH_SHORT).show();
          return;
        }
        ItemScanAddressListBinding scanAddressListView = ItemScanAddressListBinding.inflate(LayoutInflater.from(this));
        Dialog dialog = ViewTools.createDialog(this, true, scanAddressListView.getRoot());
        for (String i : scannedAddresses) {
          ItemTextBinding text = ViewTools.createTextCard(this, i, () -> {
            activityDeviceDetailBinding.address.setText(i.split(" ", 2)[0]);
            activityDeviceDetailBinding.adbPort.setText(String.valueOf(com.adblink.app.client.tools.AdbTcp.PORT));
            dialog.cancel();
          });
          scanAddressListView.list.addView(text.getRoot());
        }
        activeDialog = dialog;
        dialog.show();
      });
    }).start();
  }
}
