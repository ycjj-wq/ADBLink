package com.adblink.app.helper;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;

import java.nio.ByteBuffer;
import java.util.Map;

import com.adblink.app.BuildConfig;
import com.adblink.app.usb.UsbInterfaceTools;
import com.adblink.app.client.Client;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;

public class MyBroadcastReceiver extends BroadcastReceiver {

  public static final String ACTION_UPDATE_USB = BuildConfig.APPLICATION_ID + ".UPDATE_USB";
  private static final String ACTION_USB_PERMISSION = BuildConfig.APPLICATION_ID + ".USB_PERMISSION";
  public static final String ACTION_UPDATE_DEVICE_LIST = BuildConfig.APPLICATION_ID + ".UPDATE_DEVICE_LIST";
  public static final String ACTION_CONTROL = BuildConfig.APPLICATION_ID + ".CONTROL";
  private static final String ACTION_SCREEN_OFF = "android.intent.action.SCREEN_OFF";

  private DeviceListAdapter deviceListAdapter;

  // 注册广播
  @SuppressLint("UnspecifiedRegisterReceiverFlag")
  public void register(Context context) {
    IntentFilter filter = new IntentFilter();
    filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
    filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
    filter.addAction(ACTION_USB_PERMISSION);
    filter.addAction(ACTION_UPDATE_USB);
    filter.addAction(ACTION_UPDATE_DEVICE_LIST);
    filter.addAction(ACTION_CONTROL);
    filter.addAction(ACTION_SCREEN_OFF);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) context.registerReceiver(this, filter, Context.RECEIVER_EXPORTED);
    else context.registerReceiver(this, filter);
  }

  public void unRegister(Context context) {
    context.unregisterReceiver(this);
  }

  @Override
  public void onReceive(Context context, Intent intent) {
    String action = intent.getAction();
    if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) AppData.uiHandler.postDelayed(() -> onConnectUsb(context, intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)), 1000);
    else if (ACTION_UPDATE_USB.equals(action) || ACTION_USB_PERMISSION.equals(action) || UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) updateUSB();
    else if (ACTION_SCREEN_OFF.equals(action)) Client.closeAll();
    else if (ACTION_UPDATE_DEVICE_LIST.equals(action)) deviceListAdapter.update();
    else if (ACTION_CONTROL.equals(action) && AppData.setting.getExternalControl()) handleControl(intent);
  }


  public void setDeviceListAdapter(DeviceListAdapter deviceListAdapter) {
    this.deviceListAdapter = deviceListAdapter;
  }

  private void handleControl(Intent intent) {
    String action = intent.getStringExtra("action");
    String uuid = intent.getStringExtra("uuid");
    if (action == null || uuid == null) return;
    if (action.equals("runShell")) {
      String cmd = intent.getStringExtra("cmd");
      if (cmd == null) return;
      Client.sendAction(uuid, action, ByteBuffer.wrap(cmd.getBytes()), 0);
      return;
    }
    // Only public automation commands may cross the app boundary.
    switch (action) {
      case "start": case "close": case "changeToSmall": case "changeToMini": case "changeToFull":
      case "buttonPower": case "buttonWake": case "buttonLock": case "buttonLight": case "buttonLightOff":
      case "buttonBack": case "buttonHome": case "buttonSwitch": case "buttonRotate":
        Client.sendAction(uuid, action, null, 0);
    }
  }

  public boolean requestAttachedUsb(Context context) {
    if (AppData.usbManager == null) return false;
    for (UsbDevice device : AppData.usbManager.getDeviceList().values()) {
      if (UsbInterfaceTools.isAdbDevice(device) && !AppData.usbManager.hasPermission(device)) {
        onConnectUsb(context, device);
        return true;
      }
    }
    return false;
  }

  // 请求USB设备权限
  @SuppressLint({"MutableImplicitPendingIntent", "UnspecifiedImmutableFlag"})
  private void onConnectUsb(Context context, UsbDevice usbDevice) {
    if (!UsbInterfaceTools.isAdbDevice(usbDevice) || AppData.usbManager == null) return;
    if (AppData.usbManager.hasPermission(usbDevice)) {
      updateUSB();
    } else {
      Intent usbPermissionIntent = new Intent(ACTION_USB_PERMISSION);
      usbPermissionIntent.setPackage(AppData.applicationContext.getPackageName());
      PendingIntent permissionIntent = PendingIntent.getBroadcast(context, 1, usbPermissionIntent, Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0);
      AppData.usbManager.requestPermission(usbDevice, permissionIntent);
    }
  }

  public synchronized void updateUSB() {
    if (AppData.usbManager == null) {
      removeDetached(java.util.Collections.emptySet());
      deviceListAdapter.update();
      return;
    }
    java.util.HashSet<String> attached = new java.util.HashSet<>();
    for (Map.Entry<String, UsbDevice> entry : AppData.usbManager.getDeviceList().entrySet()) {
      UsbDevice usbDevice = entry.getValue();
      if (!UsbInterfaceTools.isAdbDevice(usbDevice)) continue;
      if (AppData.usbManager.hasPermission(usbDevice)) {
        // 有线设备使用序列号作为唯一标识符
        String uuid;
        try {
          uuid = usbDevice.getSerialNumber();
        } catch (SecurityException unavailable) {
          continue;
        }
        if (uuid == null || uuid.isEmpty()) continue;
        // 若没有该设备，则新建设备
        Device device = AppData.dbHelper.getByUUID(uuid);
        if (device == null) {
          device = new Device(uuid, Device.TYPE_LINK);
          device.address = uuid;
          AppData.dbHelper.insert(device);
        }
        attached.add(uuid);
        if (AdbTools.usbDevicesList.put(uuid, usbDevice) == null) DeviceRules.trigger(device, DeviceRules.USB);
      }
    }
    removeDetached(attached);
    deviceListAdapter.update();
  }

  private void removeDetached(java.util.Set<String> attached) {
    for (String serial : AdbTools.usbDevicesList.keySet()) {
      if (attached.contains(serial)) continue;
      AdbTools.usbDevicesList.remove(serial);
      Device device = AppData.dbHelper.getByUUID(serial);
      if (device != null && device.isLinkDevice()) Client.disconnect(device);
    }
  }
}
