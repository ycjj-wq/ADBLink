package com.adblink.app;

import android.app.Activity;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Pair;
import android.widget.Toast;

import java.util.Map;

import com.adblink.app.databinding.ActivityFastbootBinding;
import com.adblink.app.databinding.ItemLoadingBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.PublicTools;
import com.adblink.app.helper.ViewTools;
import com.adblink.app.usb.FastbootChannel;
import com.adblink.app.usb.UsbInterfaceTools;

public class FastbootActivity extends Activity {

  private static final String ACTION_FASTBOOT_PERMISSION = BuildConfig.APPLICATION_ID + ".FASTBOOT_PERMISSION";

  private ActivityFastbootBinding activityFastbootBinding;
  private FastbootChannel fastbootChannel;
  private UsbDeviceConnection usbConnection;
  private BroadcastReceiver permissionReceiver;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activityFastbootBinding = ActivityFastbootBinding.inflate(getLayoutInflater());
    setContentView(activityFastbootBinding.getRoot());

    activityFastbootBinding.backButton.setOnClickListener(v -> finish());
    activityFastbootBinding.buttonRefresh.setOnClickListener(v -> refresh());
    activityFastbootBinding.buttonSend.setOnClickListener(v -> sendCommand());
    refresh();
  }

  private void refresh() {
    disconnect();
    UsbDevice fastbootDevice = findFastbootDevice();
    if (fastbootDevice == null) {
      activityFastbootBinding.fastbootStatus.setText(R.string.fastboot_not_found);
      return;
    }
    if (AppData.usbManager == null || !AppData.usbManager.hasPermission(fastbootDevice)) {
      requestPermission(fastbootDevice);
    } else {
      connect(fastbootDevice);
    }
  }

  private UsbDevice findFastbootDevice() {
    if (AppData.usbManager == null) return null;
    for (Map.Entry<String, UsbDevice> entry : AppData.usbManager.getDeviceList().entrySet()) {
      if (UsbInterfaceTools.isFastbootDevice(entry.getValue())) return entry.getValue();
    }
    return null;
  }

  private void requestPermission(final UsbDevice device) {
    activityFastbootBinding.fastbootStatus.setText(R.string.fastboot_permission_denied);
    unregisterPermissionReceiver();
    Intent permissionIntent = new Intent(ACTION_FASTBOOT_PERMISSION);
    permissionIntent.setPackage(getPackageName());
    PendingIntent pendingIntent = PendingIntent.getBroadcast(this, 2, permissionIntent,
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0);
    permissionReceiver = new BroadcastReceiver() {
      @Override
      public void onReceive(Context context, Intent intent) {
        boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
          && AppData.usbManager != null && AppData.usbManager.hasPermission(device);
        unregisterPermissionReceiver();
        if (granted) connect(device);
        else activityFastbootBinding.fastbootStatus.setText(R.string.fastboot_permission_denied);
      }
    };
    IntentFilter filter = new IntentFilter(ACTION_FASTBOOT_PERMISSION);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      registerReceiver(permissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
    } else {
      registerLegacyPermissionReceiver(filter);
    }
    AppData.usbManager.requestPermission(device, pendingIntent);
  }

  // API 21–32 lack RECEIVER_NOT_EXPORTED. Require the app signature on these versions.
  @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
  private void registerLegacyPermissionReceiver(IntentFilter filter) {
    registerReceiver(permissionReceiver, filter, getPackageName() + ".permission.INTERNAL", null);
  }

  private void connect(final UsbDevice device) {
    Pair<ItemLoadingBinding, Dialog> loading = ViewTools.createLoading(this);
    loading.second.show();
    activityFastbootBinding.fastbootStatus.setText(R.string.fastboot_connecting);
    new Thread(() -> {
      UsbDeviceConnection connection = null;
      FastbootChannel channel = null;
      try {
        if (AppData.usbManager == null) throw new Exception("usb manager null");
        connection = AppData.usbManager.openDevice(device);
        if (connection == null) throw new Exception("无法打开 USB 设备");
        UsbInterface usbInterface = UsbInterfaceTools.findFastbootInterface(device);
        if (usbInterface == null) throw new Exception("未找到 Fastboot 接口");
        channel = new FastbootChannel(connection, usbInterface, 5000);
        String response = channel.sendCommand("getvar:product");
        if (response.startsWith("FAIL")) {
          throw new Exception("Fastboot 探测失败：" + response);
        }
        final FastbootChannel finalChannel = channel;
        final UsbDeviceConnection finalConnection = connection;
        AppData.uiHandler.post(() -> {
          loading.second.cancel();
          fastbootChannel = finalChannel;
          usbConnection = finalConnection;
          activityFastbootBinding.fastbootStatus.setText(R.string.fastboot_connected);
          appendOutput("getvar:product -> " + response);
        });
      } catch (Exception e) {
        try {
          if (channel != null) channel.close();
        } catch (Exception ignored) {
        }
        try {
          if (connection != null) connection.close();
        } catch (Exception ignored) {
        }
        PublicTools.logToast("Fastboot", e.toString(), false);
        AppData.uiHandler.post(() -> {
          loading.second.cancel();
          activityFastbootBinding.fastbootStatus.setText(R.string.toast_fastboot_fail);
          Toast.makeText(this, R.string.toast_fastboot_fail, Toast.LENGTH_LONG).show();
        });
      }
    }).start();
  }

  private void sendCommand() {
    String command = String.valueOf(activityFastbootBinding.fastbootCommand.getText()).trim();
    if (command.isEmpty()) return;
    final FastbootChannel channel = fastbootChannel;
    if (channel == null) {
      Toast.makeText(this, R.string.toast_fastboot_fail, Toast.LENGTH_SHORT).show();
      return;
    }
    new Thread(() -> {
      try {
        final String response = channel.sendCommand(command);
        AppData.uiHandler.post(() -> appendOutput(command + " -> " + response));
      } catch (Exception e) {
        PublicTools.logToast("Fastboot", e.toString(), false);
        AppData.uiHandler.post(() -> {
          activityFastbootBinding.fastbootStatus.setText(R.string.toast_fastboot_fail);
          Toast.makeText(this, R.string.toast_fastboot_fail, Toast.LENGTH_SHORT).show();
        });
      }
    }).start();
  }

  private void appendOutput(String text) {
    activityFastbootBinding.fastbootOutput.append(text);
    activityFastbootBinding.fastbootOutput.append("\n");
  }

  private void disconnect() {
    try {
      if (fastbootChannel != null) fastbootChannel.close();
    } catch (Exception ignored) {
    }
    fastbootChannel = null;
    try {
      if (usbConnection != null) usbConnection.close();
    } catch (Exception ignored) {
    }
    usbConnection = null;
  }

  private void unregisterPermissionReceiver() {
    if (permissionReceiver != null) {
      try {
        unregisterReceiver(permissionReceiver);
      } catch (Exception ignored) {
      }
      permissionReceiver = null;
    }
  }

  @Override
  protected void onDestroy() {
    disconnect();
    unregisterPermissionReceiver();
    super.onDestroy();
  }
}
