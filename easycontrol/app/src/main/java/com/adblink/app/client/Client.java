package com.adblink.app.client;

import android.app.Activity;
import android.app.Dialog;
import android.util.Pair;
import android.widget.Toast;

import com.adblink.app.R;
import com.adblink.app.adb.Adb;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.client.tools.ClientController;
import com.adblink.app.client.tools.ClientPlayer;
import com.adblink.app.client.tools.ClientStream;
import com.adblink.app.client.tools.ControlPacket;
import com.adblink.app.databinding.ItemLoadingBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.PublicTools;
import com.adblink.app.helper.RecentDevices;
import com.adblink.app.helper.ViewTools;

import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentHashMap;

public class Client {
  private static final ConcurrentHashMap<String, Client> allClient = new ConcurrentHashMap<>();
  private static final java.util.Set<String> connecting = new java.util.HashSet<>();

  // 组件
  private ClientStream clientStream = null;
  private ClientController clientController = null;
  private ClientPlayer clientPlayer = null;
  private Device device;

  private Client(Device device, Activity owner, Adb expected, Runnable failed) {
    this.device = device;
    Pair<ItemLoadingBinding, Dialog> loading = ViewTools.createLoading(owner);
    loading.second.show();
    // 连接
    clientStream = new ClientStream(device, expected, connected -> AppData.uiHandler.post(() -> {
      connecting.remove(device.uuid);
      if (!connected || !clientStream.uses(AdbTools.current(device))
          || (expected != null && (owner.isDestroyed() || owner.isFinishing() || !owner.getWindow().getDecorView().isShown()))) {
        if (connected) clientStream.close();
        if (failed != null) failed.run();
      } else {
        if (!device.isTempDevice() && AppData.dbHelper.getByUUID(device.uuid) != null) {
          RecentDevices.record(AppData.applicationContext, device);
        }
        // 控制器、播放器
        clientController = new ClientController(device, clientStream, () -> clientPlayer = new ClientPlayer(device.uuid, clientStream));
        allClient.put(device.uuid, this);
        refreshConsole();
        // 临时设备
        boolean isTempDevice = device.isTempDevice();
        // 启动界面
        if (expected != null) {
          if (!clientController.present()) {
            close(null);
            if (!owner.isDestroyed()) loading.second.dismiss();
            failed.run();
            return;
          }
        } else {
          clientController.handleAction(device.changeToFullOnConnect ? "changeToFull" : "changeToSmall", null, 0);
        }
        // 单应用投屏
        if (!device.startApp.isEmpty()) clientController.handleAction("writeByteBuffer", ControlPacket.createStartApp(device.startApp), 0);
        // 运行启动时操作
        if (device.customResolutionOnConnect && device.startApp.isEmpty()) clientController.handleAction("writeByteBuffer", ControlPacket.createResizeDisplay(device.customResolutionWidth, device.customResolutionHeight), 0);
        if (!isTempDevice && device.wakeOnConnect) clientController.handleAction("buttonWake", null, 0);
        if (!isTempDevice && device.lightOffOnConnect) clientController.handleAction("buttonLightOff", null, 2000);
      }
      if (!owner.isDestroyed() && loading.second.isShowing()) loading.second.cancel();
    }));
  }

  public static void openFromGrid(Activity owner, Device device, Adb expected, Runnable failed) {
    if (expected == null || AdbTools.current(device) != expected || connecting.contains(device.uuid)) {
      failed.run();
      return;
    }
    Client current = allClient.get(device.uuid);
    if (current != null) {
      if (!current.clientStream.uses(expected) || current.clientStream.isDisconnected() || !current.clientController.present()) failed.run();
      return;
    }
    connecting.add(device.uuid);
    new Client(device, owner, expected, failed);
  }

  // Called by the list on the UI thread. A stopped stream can outlive its player.
  public static void openFromHistory(Device device) {
    Client current = allClient.get(device.uuid);
    if (current != null) {
      if (!current.clientStream.isDisconnected()) {
        Toast.makeText(AppData.applicationContext, R.string.mirror_already_active, Toast.LENGTH_SHORT).show();
        return;
      }
      current.close(null);
    }
    startDevice(device);
  }

  public static void startDevice(Device device) {
    if (device == null) return;
    AppData.uiHandler.post(() -> {
      if (AppData.mainActivity == null || AppData.mainActivity.isFinishing()) return;
      if (device.isLinkDevice() && !AdbTools.usbDevicesList.containsKey(device.address)) return;
      if (allClient.containsKey(device.uuid) || !connecting.add(device.uuid)) return;
      new Client(device, AppData.mainActivity, null, null);
    });
  }

  public static boolean isMirroring(String uuid) {
    Client client = allClient.get(uuid);
    return client != null && !client.clientStream.isDisconnected();
  }

  public static java.util.List<Device> otherDisplays(String uuid) {
    java.util.List<Device> others = new java.util.ArrayList<>();
    for (Client client : allClient.values()) {
      if (!client.device.uuid.equals(uuid) && !client.clientStream.isDisconnected()) others.add(client.device);
    }
    java.util.Collections.sort(others, (a, b) -> a.name.compareToIgnoreCase(b.name));
    return others;
  }

  public static Device getDevice(String uuid) {
    Client client = uuid == null ? null : allClient.get(uuid);
    if (client == null) return null;
    return client.device;
  }

  public static Device mirrorDevice(String uuid, String playerId) {
    Client client = uuid == null ? null : allClient.get(uuid);
    if (client == null || client.clientController == null || !client.clientController.playerId.equals(playerId)
        || !client.clientStream.uses(AdbTools.current(client.device)) || client.clientStream.isDisconnected()) return null;
    return client.device;
  }

  public static ClientController getClientController(String uuid) {
    Client client = uuid == null ? null : allClient.get(uuid);
    if (client == null) return null;
    return client.clientController;
  }

  public static void disconnect(Device device) {
    AdbTools.disconnect(device);
    Client client = allClient.get(device.uuid);
    if (client != null) client.close(null);
  }

  public static void closeAll() {
    for (Client client : allClient.values()) client.close(null);
  }

  public static void sendAction(String uuid, String action, ByteBuffer byteBuffer, int delay) {
    if (action == null || uuid == null) return;
    if (action.equals("start")) {
      startDevice(AppData.dbHelper.getByUUID(uuid));
    } else {
      Client client = allClient.get(uuid);
      if (client == null) return;
      if (action.equals("close")) {
        client.close(byteBuffer);
      } else {
        if (client.clientController == null) return;
        client.clientController.handleAction(action, byteBuffer, delay);
      }
    }
  }

  private static void refreshConsole() {
    AppData.uiHandler.post(() -> {
      if (AppData.mainActivity != null) AppData.mainActivity.refreshConnections();
    });
  }

  private void close(ByteBuffer byteBuffer) {
    if (!allClient.remove(device.uuid, this)) return;
    refreshConsole();
    // 临时设备
    boolean isTempDevice = device.isTempDevice();
    // 更新数据库
    if (!isTempDevice) AppData.dbHelper.updateWindowPosition(device);
    // 运行断开时操作
    if (!isTempDevice && AdbTools.connected(device) && !clientStream.isDisconnected()) {
      // power_off_on_close runs on the server even when the channel has already closed.
      if (!device.lockOnClose && device.lightOnClose) clientController.handleAction("buttonLight", null, 0);
    }
    // 关闭组件
    if (clientPlayer != null) clientPlayer.close();
    if (clientController != null) clientController.close();
    else if (clientStream != null) clientStream.close();
    // 如果设置了自动重连
    if (byteBuffer != null) {
      PublicTools.logToast("Client", new String(byteBuffer.array()), true);
      if (device.reconnectOnClose) {
        Device current = isTempDevice ? device : AppData.dbHelper.getByUUID(device.uuid);
        if (current != null && current.reconnectOnClose) startDevice(current);
      }
    }
  }

}
