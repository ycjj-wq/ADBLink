package com.adblink.app.helper;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.util.Pair;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.Toast;
import android.widget.PopupMenu;

import com.adblink.app.AppManagerActivity;
import com.adblink.app.CameraActivity;
import com.adblink.app.DeviceDetailActivity;
import com.adblink.app.FileManagerActivity;
import com.adblink.app.LocationActivity;
import com.adblink.app.MicActivity;
import com.adblink.app.OnlineDownloadActivity;
import com.adblink.app.R;
import com.adblink.app.RemoteControlActivity;
import com.adblink.app.ScreenshotActivity;
import com.adblink.app.ShellActivity;
import com.adblink.app.SystemLogActivity;
import com.adblink.app.TelemetryActivity;
import com.adblink.app.adb.Adb;
import com.adblink.app.client.Client;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.client.tools.AdbTcp;
import com.adblink.app.client.tools.WirelessReconnect;
import com.adblink.app.databinding.ItemDevicesItemBinding;
import com.adblink.app.databinding.ItemLoadingBinding;
import com.adblink.app.databinding.ItemSetDeviceBinding;
import com.adblink.app.databinding.ViewDeviceToolsBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.entity.MyInterface;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

public class DeviceListAdapter extends BaseAdapter {

  private final Context context;
  private DeviceHistory history;
  private final DeviceGroups groups;
  private final ArrayList<DeviceHistory.Entry> visible = new ArrayList<>();
  private int filter;
  private String query = "";
  private boolean adding;
  private Runnable onUsbRequired;
  private Runnable onListChanged;
  private MyInterface.MyFunctionDevice onPushFile;
  private String requestedMenu;
  private Dialog menu;
  private Device menuDevice;
  private Adb menuConnection;
  private ViewDeviceToolsBinding console;
  private final SimpleDateFormat lastUsedFormat = new SimpleDateFormat("MM-dd  HH:mm", Locale.ROOT);

  public DeviceHistory history() {
    return history;
  }

  public void setOnUsbRequired(Runnable listener) {
    onUsbRequired = listener;
  }

  public void setOnPushFileListener(MyInterface.MyFunctionDevice listener) {
    onPushFile = listener;
  }

  public DeviceListAdapter(Context c) {
    context = c;
    groups = new DeviceGroups(c);
    queryDevices();
    rebuildRows();
  }

  public String menuId() {
    return menu != null && menu.isShowing() && menuDevice != null ? menuDevice.uuid : null;
  }

  public int menuPage() {
    if (console == null) return 0;
    return console.tabLink.isSelected() ? 2 : console.tabManage.isSelected() ? 1 : 0;
  }

  public void restoreMenu(String id, int page) {
    Device current = history.target(id);
    if (AdbTools.connected(current)) showTools(current, page);
  }

  public void dismissMenu() {
    requestedMenu = null;
    if (menu != null) menu.dismiss();
    menu = null;
    console = null;
    menuDevice = null;
    menuConnection = null;
  }

  public void connectionsChanged() {
    if (menuDevice != null && !menuIsCurrent()) dismissMenu();
    if (console != null) {
      bindTitle(console, history.target(menuDevice.uuid));
      updateSwitcher();
      updateMirrorAction();
    }
    rebuildRows();
    notifyDataSetChanged();
    if (onListChanged != null) onListChanged.run();
  }

  private boolean menuIsCurrent() {
    Device current = history.target(menuDevice.uuid);
    return current != null && menuConnection != null && menuConnection == AdbTools.current(current);
  }

  public void setOnListChanged(Runnable runnable) {
    onListChanged = runnable;
  }

  public int savedCount() {
    return history.saved.size();
  }

  public void filter(int mode, String search, boolean addMode) {
    filter = mode;
    query = search.trim().toLowerCase(Locale.ROOT);
    adding = addMode;
    requestedMenu = null;
    connectionsChanged();
  }

  private void rebuildRows() {
    visible.clear();
    if (adding) return;
    for (DeviceHistory.Entry entry : history.saved) {
      Device device = entry.device;
      if (filter == 1 && (!entry.available || !AdbTools.connected(device))) continue;
      if (filter == 2 && !device.isLinkDevice()) continue;
      String search = groups.group(device.uuid) + " " + DeviceHistory.displayName(device) + " " + device.address
        + (device.isNetworkDevice() ? ":" + device.adbPort : " USB");
      if (query.isEmpty() || search.toLowerCase(Locale.ROOT).contains(query)) visible.add(entry);
    }
    java.util.Collections.sort(visible, (a, b) -> Boolean.compare(groups.pinned(b.device.uuid), groups.pinned(a.device.uuid)));
  }

  @Override
  public int getCount() {
    return visible.size();
  }

  @Override
  public Device getItem(int i) {
    return visible.get(i).device;
  }

  @Override
  public long getItemId(int i) {
    return i;
  }

  @Override
  public View getView(int i, View view, ViewGroup viewGroup) {
    if (view == null) {
      ItemDevicesItemBinding devicesItemBinding = ItemDevicesItemBinding.inflate(LayoutInflater.from(context), viewGroup, false);
      view = devicesItemBinding.getRoot();
      view.setTag(devicesItemBinding);
    }
    DeviceHistory.Entry entry = visible.get(i);
    Device device = entry.device;
    ItemDevicesItemBinding row = (ItemDevicesItemBinding) view.getTag();
    row.deviceIcon.setImageResource(device.isNetworkDevice() ? R.drawable.ic_wireless : R.drawable.ic_usb);
    row.deviceIcon.setContentDescription(context.getString(device.isNetworkDevice()
      ? R.string.main_device_type_network : R.string.main_device_type_link));
    String name = DeviceHistory.displayName(device);
    row.deviceName.setText(name);
    String group = groups.group(device.uuid);
    String prefix = groups.pinned(device.uuid) ? context.getString(R.string.multi_pinned) : "";
    String tag = prefix + (!prefix.isEmpty() && !group.isEmpty() ? " · " : "") + group;
    row.deviceGroup.setVisibility(tag.isEmpty() ? View.GONE : View.VISIBLE);
    row.deviceGroup.setText(tag);
    row.deviceAddress.setText(device.isNetworkDevice()
      ? (name.equals(device.address) ? context.getString(R.string.saved_network, device.adbPort) : AdbTcp.endpoint(device.address, device.adbPort))
      : context.getString(R.string.usb_attached, device.address));
    row.deviceLastUsed.setVisibility(entry.lastUsed > 0 ? View.VISIBLE : View.GONE);
    row.deviceLastUsed.setText(entry.lastUsed > 0
      ? context.getString(R.string.device_last_used, lastUsedFormat.format(new Date(entry.lastUsed))) : null);
    boolean online = entry.available && AdbTools.connected(device);
    boolean busy = entry.available && !online && AdbTools.connecting(device);
    int color = context.getResources().getColor(online ? R.color.teal : busy ? R.color.primary : R.color.onBackgroundSecond);
    row.deviceIcon.setColorFilter(color);
    row.deviceCard.setBackgroundResource(online ? R.drawable.device_online : R.drawable.background_list_item_ripple);
    row.connectionStatus.setTextColor(color);
    row.connectionStatus.setText(online ? R.string.adb_online : busy ? R.string.adb_busy
      : entry.available ? R.string.adb_offline : R.string.usb_pending);
    row.connectionStatus.setCompoundDrawablesRelativeWithIntrinsicBounds(
      online ? R.drawable.dot_connected : busy ? R.drawable.dot_busy : R.drawable.dot_idle, 0, 0, 0);
    row.connectionAction.setVisibility(busy ? View.GONE : View.VISIBLE);
    row.connectionAction.setText(online ? R.string.tools_title : entry.available ? R.string.adb_connect : R.string.usb_reconnect);
    row.progress.setVisibility(busy ? View.VISIBLE : View.GONE);
    row.connectionAction.setBackgroundResource(online ? R.drawable.primary_action : R.drawable.secondary_action);
    row.connectionAction.setTextColor(context.getResources().getColor(online ? R.color.onPrimary : R.color.primary));
    View.OnClickListener open = v -> {
      if (online) withConnected(device, this::showTools);
      else connect(device);
    };
    row.connectionAction.setOnClickListener(open);
    row.deviceMore.setOnClickListener(v -> onLongClickCard(device));
    row.deviceCard.setOnClickListener(open);
    row.deviceCard.setOnLongClickListener(v -> {
      onLongClickCard(device);
      return true;
    });
    return view;
  }

  private void connect(Device device) {
    Device target = history.target(device.uuid);
    if (target == null) {
      if (device.isLinkDevice()) onUsbRequired.run();
      return;
    }
    if (AdbTools.connected(target) || AdbTools.connecting(target)) return;
    requestedMenu = target.uuid;
    new Thread(() -> {
      try {
        Adb connection = AdbTools.connectADB(target);
        AppData.uiHandler.post(() -> {
          Device current = AppData.dbHelper.getByUUID(target.uuid);
          if (AdbTools.current(current) != connection) return;
          RecentDevices.record(AppData.applicationContext, current);
          if (target.uuid.equals(requestedMenu) && context == AppData.mainActivity && AppData.mainActivity.hasWindowFocus()) {
            showTools(current);
          }
        });
      } catch (Exception failed) {
        AppData.uiHandler.post(() -> {
          if (target.uuid.equals(requestedMenu)) requestedMenu = null;
          if (AppData.mainActivity != null && !AdbTools.connected(target)) {
            Toast.makeText(AppData.mainActivity, WirelessReconnect.enabled(target)
              ? context.getString(R.string.smart_changed) : context.getString(R.string.adb_failure, DeviceHistory.displayName(target)), Toast.LENGTH_LONG).show();
          }
        });
      }
    }, "adb-connect").start();
  }

  private void confirmDisconnect(Device device) {
    if (Client.getDevice(device.uuid) == null) {
      Client.disconnect(device);
      return;
    }
    Adb selected = menuConnection;
    new AlertDialog.Builder(context)
      .setMessage(context.getString(R.string.adb_confirm, history.label(device)))
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(R.string.adb_disconnect, (d, which) -> {
        if (selected != null && selected == AdbTools.current(device)) Client.disconnect(device);
        else Toast.makeText(context, R.string.adb_lost, Toast.LENGTH_SHORT).show();
      }).show();
  }

  private void updateSwitcher() {
    for (Device candidate : history.targets) {
      if (!candidate.uuid.equals(menuDevice.uuid) && AdbTools.connected(candidate)) {
        console.swapDevice.setVisibility(View.VISIBLE);
        return;
      }
    }
    console.swapDevice.setVisibility(View.GONE);
  }

  private void switchTarget(View anchor) {
    Dialog owner = menu;
    PopupMenu popup = new PopupMenu(context, anchor);
    for (Device candidate : history.targets) {
      Adb session = AdbTools.current(candidate);
      if (session == null || candidate.uuid.equals(menuDevice.uuid)) continue;
      popup.getMenu().add(history.label(candidate)).setOnMenuItemClickListener(item -> {
        Device target = history.target(candidate.uuid);
        if (owner == menu && menuIsCurrent() && session == AdbTools.current(target)) showTools(target, menuPage());
        else Toast.makeText(context, R.string.adb_lost, Toast.LENGTH_SHORT).show();
        return true;
      });
    }
    if (popup.getMenu().size() > 0) popup.show();
  }

  private void showTools(Device device) {
    showTools(device, 0);
  }

  private void showTools(Device device, int page) {
    dismissMenu();
    menuConnection = AdbTools.current(device);
    if (menuConnection == null) return;
    menuDevice = device;
    ViewDeviceToolsBinding tools = ViewDeviceToolsBinding.inflate(LayoutInflater.from(context));
    console = tools;
    Dialog dialog = new Dialog(context, R.style.AppTheme);
    menu = dialog;
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
    dialog.setContentView(tools.getRoot());
    RouteMotion.tabs(tools.toolScroll,
      new View[]{tools.tabControl, tools.tabManage, tools.tabLink},
      new View[]{tools.controlPage, tools.managePage, tools.linkPage}, page);
    updateSwitcher();
    tools.swapDevice.setOnClickListener(this::switchTarget);
    bindActivity(tools.profile, device, DeviceDetailActivity.class);
    dialog.setOnDismissListener(d -> {
      if (menu == dialog) {
        menu = null;
        menuDevice = null;
        menuConnection = null;
        console = null;
      }
    });
    Window window = dialog.getWindow();
    window.setWindowAnimations(R.style.RouteWindow);
    ViewTools.setStatusAndNavBar(window);
    bindTitle(tools, device);
    tools.menuClose.setOnClickListener(v -> dialog.dismiss());
    updateMirrorAction();
    bindActivity(tools.mirrorSettings, device, new Intent(context, DeviceDetailActivity.class).putExtra("mode", "mirror"));
    bindAction(tools.disconnect, device, this::confirmDisconnect);
    bindAction(tools.cardPushFile, device, onPushFile);
    bindAction(tools.cardRecover, device, this::reset);
    Adb selected = menuConnection;
    if (device.isNetworkDevice() && device.adbPort == AdbTcp.PORT) {
      String address = AdbTcp.endpoint(device.address);
      tools.tcpTitle.setText(address);
      tools.tcpHint.setText(R.string.tcp_active_hint);
      tools.buttonStartWireless.setText(R.string.tcp_copy);
      tools.buttonStartWireless.setOnClickListener(v -> copyEndpoint(address));
      tools.buttonStopWireless.setVisibility(View.VISIBLE);
      bindAction(tools.buttonStopWireless, device, target -> changeTransport(target, selected, false));
    } else {
      bindAction(tools.buttonStartWireless, device, target -> changeTransport(target, selected, true));
    }
    bindActivity(tools.cardFileManager, device, FileManagerActivity.class);
    bindActivity(tools.cardShell, device, ShellActivity.class);
    bindActivity(tools.cardAppManager, device, AppManagerActivity.class);
    bindActivity(tools.cardTelemetry, device, TelemetryActivity.class);
    bindActivity(tools.cardDownload, device, OnlineDownloadActivity.class);
    bindActivity(tools.cardLog, device, SystemLogActivity.class);
    bindActivity(tools.cardRemote, device, RemoteControlActivity.class);
    bindActivity(tools.cardScreenshot, device, ScreenshotActivity.class);
    bindActivity(tools.cardQr, device, com.adblink.app.RemoteQrActivity.class);
    bindActivity(tools.cardCamera, device, CameraActivity.class);
    bindActivity(tools.cardMic, device, MicActivity.class);
    bindActivity(tools.cardLocation, device, LocationActivity.class);
    new LiveStatus(tools, device, selected);
    new FavoriteTools(tools, device.uuid);
    if (device.isNetworkDevice() && device.adbPort != AdbTcp.PORT) {
      tools.smartReconnect.setVisibility(View.VISIBLE);
      bindSmart(tools.smartReconnect, device);
    }
    dialog.show();
    window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
  }

  private void bindTitle(ViewDeviceToolsBinding tools, Device device) {
    String name = DeviceHistory.displayName(device);
    tools.menuName.setText(name);
    boolean showAddress = !device.address.equals(name);
    String endpoint;
    if (device.isNetworkDevice()) {
      endpoint = showAddress ? AdbTcp.endpoint(device.address, device.adbPort)
        : context.getString(R.string.endpoint_port, device.adbPort);
    } else {
      endpoint = showAddress ? context.getString(R.string.usb_attached, device.address) : context.getString(R.string.filter_usb);
    }
    tools.menuAddress.setText(context.getString(R.string.online_endpoint, context.getString(R.string.adb_online), endpoint));
  }

  private void bindSmart(android.widget.TextView button, Device device) {
    Runnable render = () -> {
      button.setEnabled(true);
      button.setText(WirelessReconnect.enabled(device) ? R.string.smart_disable : R.string.smart_enable);
    };
    render.run();
    button.setOnClickListener(v -> {
      if (WirelessReconnect.enabled(device)) {
        WirelessReconnect.forget(device);
        render.run();
        Toast.makeText(context, R.string.smart_off, Toast.LENGTH_SHORT).show();
        return;
      }
      Adb session = AdbTools.current(device);
      if (session == null) return;
      new AlertDialog.Builder(context).setTitle(R.string.smart_enable).setMessage(R.string.smart_description)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(android.R.string.ok, (d, w) -> {
          if (!button.isAttachedToWindow() || AdbTools.current(device) != session) return;
          button.setEnabled(false);
          button.setText(R.string.loading_text);
          WirelessReconnect.remember(device, session, render);
        }).show();
    });
  }

  private void updateMirrorAction() {
    boolean active = Client.isMirroring(menuDevice.uuid);
    console.cardMirror.setText(active ? R.string.stop_mirror : R.string.mirror_action);
    bindAction(console.cardMirror, menuDevice, target -> {
      if (active) Client.sendAction(target.uuid, "close", null, 0);
      else Client.openFromHistory(target);
    });
  }

  private void bindAction(View button, Device device, MyInterface.MyFunctionDevice action) {
    // Stay on the same console section when returning from a tool or cancelling a dialog.
    Dialog owner = menu;
    button.setOnClickListener(v -> {
      if (menu != owner || !owner.isShowing()) return;
      if (menuIsCurrent()) withConnected(device, action);
      else {
        dismissMenu();
        Toast.makeText(context, R.string.adb_lost, Toast.LENGTH_SHORT).show();
      }
    });
  }

  private void bindActivity(View button, Device device, Class<?> activity) {
    bindActivity(button, device, new Intent(context, activity));
  }

  private void bindActivity(View button, Device device, Intent intent) {
    bindAction(button, device, target -> context.startActivity(intent.putExtra("uuid", target.uuid).putExtra("sessionId", menuConnection.sessionId)));
  }

  private void withConnected(Device device, MyInterface.MyFunctionDevice action) {
    Device target = history.target(device.uuid);
    if (AdbTools.connected(target)) action.run(target);
    else {
      connectionsChanged();
      Toast.makeText(context, R.string.adb_lost, Toast.LENGTH_SHORT).show();
    }
  }

  // 卡片长按事件
  private void onLongClickCard(Device device) {
    ItemSetDeviceBinding itemSetDeviceBinding = ItemSetDeviceBinding.inflate(LayoutInflater.from(context));
    Dialog dialog = ViewTools.createDialog(context, true, itemSetDeviceBinding.getRoot());
    itemSetDeviceBinding.menuDevice.setText(history.label(device));
    boolean available = history.target(device.uuid) != null;
    dismissMenu();
    menu = dialog;
    dialog.setOnDismissListener(d -> {
      if (menu == dialog) {
        menu = null;
        menuDevice = null;
      }
    });
    itemSetDeviceBinding.buttonDelete.setVisibility(device.isLinkDevice() && available ? View.GONE : View.VISIBLE);
    if (android.os.Build.VERSION.SDK_INT < 26) itemSetDeviceBinding.buttonShortcut.setVisibility(View.GONE);
    itemSetDeviceBinding.buttonShortcut.setOnClickListener(v -> {
      dialog.dismiss();
      DeviceShortcut.pin(context, device, history.label(device));
    });
    if (WirelessReconnect.enabled(device)) {
      itemSetDeviceBinding.smartReconnect.setVisibility(View.VISIBLE);
      bindSmart(itemSetDeviceBinding.smartReconnect, device);
    }
    itemSetDeviceBinding.buttonChange.setOnClickListener(v -> {
      dialog.cancel();
      Intent intent = new Intent(context, DeviceDetailActivity.class);
      intent.putExtra("uuid", device.uuid);
      context.startActivity(intent);
    });
    itemSetDeviceBinding.buttonDelete.setOnClickListener(v -> {
      dialog.dismiss();
      new AlertDialog.Builder(context)
        .setMessage(context.getString(R.string.remove_device, history.label(device)))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.set_device_button_delete, (d, which) -> {
          if (device.isLinkDevice() && history.target(device.uuid) != null) {
            Toast.makeText(context, R.string.usb_unplug_before_remove, Toast.LENGTH_SHORT).show();
            return;
          }
          Client.disconnect(device);
          WirelessReconnect.forget(device);
          DeviceShortcut.forget(context, device.uuid);
          context.getSharedPreferences("favorite_tools", Context.MODE_PRIVATE).edit().remove(device.uuid).apply();
          groups.forget(device.uuid);
          CommandBook.forget(context, device.uuid);
          context.getSharedPreferences("mirror_shortcuts", Context.MODE_PRIVATE).edit().remove("device/" + device.uuid).apply();
          AppData.dbHelper.delete(device);
          RecentDevices.forget(context, device.uuid);
          update();
        }).show();
    });
    dialog.show();
  }

  private void queryDevices() {
    history = new DeviceHistory(AppData.dbHelper.getAll(), RecentDevices.snapshot(context),
      AdbTools.usbDevicesList.keySet(), AppData.setting.getRecentFirst());
  }

  private void copyEndpoint(String address) {
    AppData.clipBoard.setPrimaryClip(ClipData.newPlainText("ADB", address));
    Toast.makeText(context, R.string.toast_copy, Toast.LENGTH_SHORT).show();
  }

  private void changeTransport(Device device, Adb selected, boolean enable) {
    if (enable && !Client.isMirroring(device.uuid)) {
      runTransportChange(device, selected, true);
      return;
    }
    AlertDialog confirm = new AlertDialog.Builder(context)
      .setTitle(enable ? R.string.set_device_button_start_wireless : R.string.tcp_disable)
      .setMessage(context.getString(enable ? R.string.tcp_confirm_mirror : R.string.tcp_confirm_stop, history.label(device)))
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(android.R.string.ok, (d, which) -> runTransportChange(device, selected, enable))
      .create();
    confirm.show();
  }

  private void runTransportChange(Device device, Adb selected, boolean enable) {
    if (selected == null || selected != AdbTools.current(device)) {
      Toast.makeText(context, R.string.adb_lost, Toast.LENGTH_SHORT).show();
      return;
    }
    dismissMenu();
    Pair<ItemLoadingBinding, Dialog> loading = ViewTools.createLoading(context);
    loading.first.text.setText(enable ? R.string.tcp_enabling : R.string.tcp_disabling);
    Dialog progress = loading.second;
    // The source is expected to go offline during the change. Do not bind progress to it.
    menu = progress;
    progress.setCancelable(true);
    progress.show();
    AdbTcp.start(device, selected, enable, (message, address, connected) -> {
      boolean visible = context == AppData.mainActivity && !AppData.mainActivity.isFinishing()
        && !AppData.mainActivity.isDestroyed() && menu == progress && progress.isShowing();
      if (progress.isShowing()) progress.dismiss();
      if (menu == progress) menu = null;
      String text = context.getString(message, address);
      if (visible && connected == null) {
        AlertDialog.Builder result = new AlertDialog.Builder(context)
          .setTitle(R.string.tcp_title).setMessage(text).setPositiveButton(android.R.string.ok, null);
        if (!address.isEmpty() && message != R.string.tcp_wrong_device) {
          result.setNeutralButton(R.string.tcp_copy, (d, which) -> copyEndpoint(address));
        }
        menu = result.show();
        return;
      }
      Toast.makeText(AppData.applicationContext, text, Toast.LENGTH_LONG).show();
      if (visible) {
        update();
        if (AdbTools.connected(connected)) showTools(connected, 2);
      }
    });
  }

  private void reset(Device device) {
    Pair<ItemLoadingBinding, Dialog> loading = ViewTools.createLoading(context);
    loading.second.show();
    AdbTools.runOnceCmd(device, "wm size reset", result -> AppData.uiHandler.post(() -> {
      loading.second.cancel();
      Toast.makeText(context, context.getString(result ? R.string.toast_success : R.string.toast_fail), Toast.LENGTH_SHORT).show();
    }));
  }

  public void update() {
    queryDevices();
    connectionsChanged();
  }

}
