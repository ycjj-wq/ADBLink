package com.adblink.app.helper;

import android.app.AlertDialog;
import android.app.Application;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;

import com.adblink.app.AppManagerActivity;
import com.adblink.app.CameraActivity;
import com.adblink.app.LocationActivity;
import com.adblink.app.MicActivity;
import com.adblink.app.OnlineDownloadActivity;
import com.adblink.app.RemoteControlActivity;
import com.adblink.app.ScreenshotActivity;
import com.adblink.app.RemoteQrActivity;
import com.adblink.protocol.QrProtocol;
import com.adblink.app.client.tools.ClientStream;
import com.adblink.app.MultiDeviceActivity;
import com.adblink.app.GridActivity;
import java.util.List;
import com.adblink.app.DeviceDetailActivity;
import com.adblink.app.FileManagerActivity;
import com.adblink.app.entity.AppInfo;
import com.adblink.app.entity.RemoteFileEntry;
import com.adblink.app.MainActivity;
import com.adblink.app.SystemLogActivity;
import com.adblink.app.TelemetryActivity;
import com.adblink.app.ShellActivity;
import com.adblink.app.PerformanceActivity;
import com.adblink.app.SendFilesActivity;
import com.adblink.app.R;
import com.adblink.app.adb.AdbProtocol;
import com.adblink.app.adb.pairing.AdbMdnsScanner;
import com.adblink.app.client.tools.WirelessReconnect;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.entity.Setting;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.android.controller.ActivityController;

import java.io.DataInputStream;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(application = Application.class, sdk = 28, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
public class DeviceMenuTest {
  private final ArrayList<Device> devices = new ArrayList<>();

  @Before public void setup() {
    Context context = RuntimeEnvironment.getApplication();
    AppData.applicationContext = context;
    AppData.clipBoard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
    AppData.uiHandler = new Handler(Looper.getMainLooper());
    AppData.setting = new Setting(context.getSharedPreferences("setting", Context.MODE_PRIVATE));
    AppData.dbHelper = new DbHelper(context) {
      @Override public void insert(Device device) { devices.add(device); }
      @Override public void update(Device device) {
        for (int i = 0; i < devices.size(); i++) if (devices.get(i).uuid.equals(device.uuid)) devices.set(i, device);
      }
      @Override public ArrayList<Device> getAll() { return devices; }
      @Override public Device getByUUID(String uuid) {
        for (Device device : devices) if (device.uuid.equals(uuid)) return device;
        return null;
      }
    };
  }

  @Test public void addDeviceValidatesBothTabsAndSavesOnceAfterRotation() {
    try (ActivityController<DeviceDetailActivity> controller = Robolectric.buildActivity(DeviceDetailActivity.class).setup()) {
      DeviceDetailActivity activity = controller.get();
      activity.findViewById(R.id.tab_options).performClick();
      activity.findViewById(R.id.ok).performClick();
      assertTrue(activity.findViewById(R.id.tab_profile).isSelected());
      assertNotNull(((TextView)activity.findViewById(R.id.address)).getError());
      ((TextView)activity.findViewById(R.id.address)).setText("192.168.1.23");
      activity.findViewById(R.id.tab_options).performClick();
      activity.findViewById(R.id.layout_on_connect).performClick();
      activity.findViewById(R.id.layout_on_connect_sub).findViewById(R.id.item_switch).performClick();
      ((TextView)activity.findViewById(R.id.custom_resolution_width)).setText("123");
      activity.findViewById(R.id.layout_on_connect).performClick();
      activity.findViewById(R.id.tab_profile).performClick();
      activity.findViewById(R.id.ok).performClick();
      assertTrue(devices.isEmpty());
      assertTrue(activity.findViewById(R.id.tab_options).isSelected());
      assertNotNull(((TextView)activity.findViewById(R.id.custom_resolution_width)).getError());
      ((TextView)activity.findViewById(R.id.custom_resolution_width)).setText("1280");
      activity = controller.recreate().get();
      assertTrue(activity.findViewById(R.id.tab_options).isSelected());
      activity.findViewById(R.id.ok).performClick();
      assertTrue(activity.isFinishing());
      assertEquals(1, devices.size());
      Device saved = devices.get(0);
      assertEquals("192.168.1.23", saved.name);
      assertEquals(5555, saved.adbPort);
      assertTrue(saved.customResolutionOnConnect);
      assertEquals(1280, saved.customResolutionWidth);
      assertTrue(saved.wakeOnConnect);
      assertFalse(saved.lightOffOnConnect);
    }
  }

  @Test public void automationHeadersToggleWithoutPressOverlay() {
    try (ActivityController<DeviceDetailActivity> controller = Robolectric.buildActivity(DeviceDetailActivity.class).setup()) {
      DeviceDetailActivity activity = controller.get();
      assertNull(activity.findViewById(R.id.item_switch).getBackground());
      assertNull(activity.findViewById(R.id.item_spinner).getBackground());
      assertEquals(View.VISIBLE, activity.findViewById(R.id.profile_page).getVisibility());
      activity.findViewById(R.id.tab_options).performClick();
      assertEquals(View.VISIBLE, activity.findViewById(R.id.options_page).getVisibility());
      int[][] sections = {{R.id.layout_option, R.id.layout_option_sub},
        {R.id.layout_on_connect, R.id.layout_on_connect_sub},
        {R.id.layout_on_running, R.id.layout_on_running_sub},
        {R.id.layout_on_close, R.id.layout_on_close_sub}};
      for (int[] section : sections) {
        View header = activity.findViewById(section[0]);
        View panel = activity.findViewById(section[1]);
        assertNull(header.getBackground());
        header.performClick();
        assertEquals(View.VISIBLE, panel.getVisibility());
        header.performClick();
        assertEquals(View.GONE, panel.getVisibility());
      }
    }
  }

  @Test public void projectionShortcutShowsTheSavedProfilesOptions() {
    Device device = profile(5555);
    device.startApp = "example.video";
    android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), DeviceDetailActivity.class)
      .putExtra("mode", "mirror").putExtra("uuid", device.uuid);
    try (ActivityController<DeviceDetailActivity> controller = Robolectric.buildActivity(DeviceDetailActivity.class, intent).setup()) {
      DeviceDetailActivity activity = controller.get();
      assertEquals(View.VISIBLE, activity.findViewById(R.id.layout_option_sub).getVisibility());
      assertEquals(device.startApp, ((TextView) activity.findViewById(R.id.start_app)).getText().toString());
      activity.findViewById(R.id.layout_on_connect).performClick();
      assertEquals(View.VISIBLE, activity.findViewById(R.id.layout_on_connect_sub).getVisibility());
    }
  }

  private void option(int position) {
    AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
    ListView list = dialog.getListView();
    assertTrue(list.performItemClick(null, position, position));
    shadowOf(Looper.getMainLooper()).idle();
  }

  @Test public void groupAndPinAffectOnlyOneProfileAndHistorySearch() {
    Device a = profile(5555), b = profile(5556);
    try (ActivityController<MultiDeviceActivity> screen = Robolectric.buildActivity(MultiDeviceActivity.class).setup()) {
      MultiDeviceActivity activity = screen.get();
      ListView list = activity.findViewById(R.id.profiles);
      assertEquals(2, list.getCount());
      assertFalse(activity.findViewById(R.id.manage).isEnabled());
      list.performItemClick(null, 1, 1);
      activity.findViewById(R.id.manage).performClick();
      option(1);
      assertEquals(b.uuid, ((Device)list.getItemAtPosition(0)).uuid);
      activity.findViewById(R.id.manage).performClick();
      option(0);
      option(0);
      Dialog editor = ShadowDialog.getLatestDialog();
      ((TextView)editor.findViewById(R.id.input_text)).setText("  客厅  ");
      editor.findViewById(R.id.button_input_confirm).performClick();
      assertEquals(1, list.getCount());
      assertFalse(activity.findViewById(R.id.batch).isEnabled());
      DeviceGroups groups = new DeviceGroups(activity);
      assertEquals("客厅", groups.group(b.uuid));
      assertEquals("", groups.group(a.uuid));
      assertTrue(groups.pinned(b.uuid));
      activity.findViewById(R.id.pick_all).performClick();
      activity.findViewById(R.id.manage).performClick();
      option(3);
      option(1);
      ((AlertDialog)ShadowDialog.getLatestDialog()).getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      shadowOf(Looper.getMainLooper()).idle();
      assertEquals(DeviceRules.WAKE, groups.rules(b.uuid));
      assertEquals(0, groups.rules(a.uuid));
      activity.findViewById(R.id.group_filter).performClick();
      option(0);
      assertEquals(2, list.getCount());
      assertFalse(activity.findViewById(R.id.batch).isEnabled());
      DeviceListAdapter history = new DeviceListAdapter(activity);
      assertEquals(b.uuid, history.getItem(0).uuid);
      history.filter(0, "客厅", false);
      assertEquals(1, history.getCount());
      assertEquals(b.uuid, history.getItem(0).uuid);
      groups.forget(b.uuid);
      assertEquals("", groups.group(b.uuid));
      assertFalse(groups.pinned(b.uuid));
      assertEquals(0, groups.rules(b.uuid));
    }
  }

  @Test public void batchConfirmsPinnedSessionsAndSkipsOfflineDevices() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      profile(5555);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, a);
           ActivityController<MultiDeviceActivity> screen = Robolectric.buildActivity(MultiDeviceActivity.class).setup()) {
        MultiDeviceActivity activity = screen.get();
        activity.findViewById(R.id.pick_all).performClick();
        activity.findViewById(R.id.grid).performClick();
        assertNull(shadowOf(activity).getNextStartedActivity());
        activity.findViewById(R.id.batch).performClick();
        option(DeviceBatch.Action.HOME.ordinal());
        ((AlertDialog)ShadowDialog.getLatestDialog()).getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        serve(peer, "shell:input keyevent 3; echo __RC:$?", "__RC:0\n");
        TextView summary = activity.findViewById(R.id.summary);
        waitFor(() -> summary.getText().toString().equals(activity.getString(R.string.multi_report, 1, 0, 1)));
        assertTrue(AdbTools.connected(a));
        activity.findViewById(R.id.batch).performClick();
        option(DeviceBatch.Action.LOCK.ordinal());
        AlertDialog confirm = (AlertDialog)ShadowDialog.getLatestDialog();
        AdbTools.disconnect(a);
        confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        waitFor(() -> summary.getText().toString().equals(activity.getString(R.string.multi_report, 0, 0, 2)));
      }
    }
  }

  @Test public void sharedSessionDoesNotReceiveDuplicateKeyEventsOrGridStreams() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      Device b = a.clone("other");
      devices.add(b);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, a);
           ActivityController<MultiDeviceActivity> screen = Robolectric.buildActivity(MultiDeviceActivity.class).setup()) {
        assertSame(AdbTools.current(a), AdbTools.connectADB(b));
        MultiDeviceActivity activity = screen.get();
        activity.findViewById(R.id.pick_all).performClick();
        activity.findViewById(R.id.grid).performClick();
        assertNull(shadowOf(activity).getNextStartedActivity());
        DeviceBatch batch = new DeviceBatch();
        List<Integer> statuses = new ArrayList<>();
        batch.submit(DeviceBatch.Action.VOLUME_UP, new DeviceBatch.Target(a), (t, status) -> statuses.add(status));
        batch.submit(DeviceBatch.Action.VOLUME_UP, new DeviceBatch.Target(b), (t, status) -> statuses.add(status));
        serve(peer, "shell:input keyevent 24; echo __RC:$?", "__RC:0\n");
        waitFor(() -> statuses.size() == 2);
        assertTrue(statuses.contains(R.string.multi_duplicate));
        assertTrue(statuses.contains(R.string.multi_done));
        AdbTools.disconnect(b);
        assertTrue(AdbTools.connected(a));
      }
    }
  }

  @Test public void startupRuleConnectsAndRunsOnlyOptedInKeys() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      DeviceGroups groups = new DeviceGroups(RuntimeEnvironment.getApplication());
      groups.setRule(devices, DeviceRules.START, true);
      groups.setRule(devices, DeviceRules.WAKE, true);
      groups.setRule(devices, DeviceRules.HOME, true);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
        shadowOf(Looper.getMainLooper()).idleFor(2100, java.util.concurrent.TimeUnit.MILLISECONDS);
        try (Socket peer = server.accept()) {
          peer.getOutputStream().write(AdbProtocol.generateConnect().array());
          serve(peer, "shell:input keyevent 224; echo __RC:$?", "__RC:0\n");
          serve(peer, "shell:input keyevent 3; echo __RC:$?", "__RC:0\n");
          waitFor(() -> RecentDevices.snapshot(controller.get()).containsKey(a.uuid));
          assertSame(AdbTools.current(a), AdbTools.connectADB(a));
          assertFalse(com.adblink.app.client.Client.isMirroring(a.uuid));
          groups.setRule(devices, 0, true);
          assertEquals(0, groups.rules(a.uuid));
        }
      }
    }
  }

  private static final String TC_USERS = "shell:pm list users && echo __USERS__; am get-current-user";
  private static final String TC_PEOPLE = "Users:\n  UserInfo{0:Owner:c13} running\n  UserInfo{11:Work:30} running\n__USERS__\n11";
  private static final String TC_EXIT = " || echo PM_FAILED_EXIT=$?";
  private static final String TC_APP = "com.mobiletools.systemhelper";
  private static final String TC_DUMP = "shell:dumpsys package " + TC_APP + " && echo __TC_END__";
  private static final String TC_LIVE = "Packages:\n  Package [" + TC_APP + "] (abc):\n"
    + "    appId=10234\n    flags=[ SYSTEM HAS_CODE ]\n    versionCode=54 minSdk=28\n    versionName=5.4\n"
    + "    codePath=/product/app/SystemHelper\n    requested permissions:\n      android.permission.READ_PHONE_STATE\n"
    + "    User 0: installed=false enabled=0\n    User 11: installed=true hidden=false enabled=0\n";

  private static void telemetryReport(Socket peer, int user, String dump) throws Exception {
    serve(peer, TC_USERS, TC_PEOPLE);
    serve(peer, "shell:pm list packages -u --user " + user + " && echo __PACKAGES__",
      "package:android\npackage:" + TC_APP + "\n__PACKAGES__");
    serve(peer, TC_DUMP, dump + "__TC_END__");
  }

  private static void acceptDialog() {
    ((AlertDialog)ShadowDialog.getLatestDialog()).getButton(DialogInterface.BUTTON_POSITIVE).performClick();
    shadowOf(Looper.getMainLooper()).idle();
  }

  @Test public void telemetryShowsPermissionsVerifiesDisableAndSwitchesUser() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, a)) {
        Dialog tools = ShadowDialog.getLatestDialog();
        tools.findViewById(R.id.tab_manage).performClick();
        tools.findViewById(R.id.card_telemetry).performClick();
        android.content.Intent intent = shadowOf(controller.get()).getNextStartedActivity();
        assertEquals(TelemetryActivity.class.getName(), intent.getComponent().getClassName());
        assertEquals(AdbTools.current(a).sessionId, intent.getStringExtra("sessionId"));
        try (ActivityController<TelemetryActivity> screen = Robolectric.buildActivity(TelemetryActivity.class, intent).setup()) {
          TelemetryActivity page = screen.get();
          android.widget.LinearLayout rows = page.findViewById(R.id.packages);
          telemetryReport(peer, 11, TC_LIVE);
          waitFor(() -> rows.getChildCount() == 1);
          assertEquals(page.getString(R.string.tc_state_on), ((TextView)rows.findViewById(R.id.status)).getText());
          rows.getChildAt(0).performClick();
          AlertDialog details = (AlertDialog)ShadowDialog.getLatestDialog();
          assertTrue(((TextView)details.findViewById(android.R.id.message)).getText().toString().contains("android.permission.READ_PHONE_STATE"));
          acceptDialog();
          AlertDialog confirm = (AlertDialog)ShadowDialog.getLatestDialog();
          String message = ((TextView)confirm.findViewById(android.R.id.message)).getText().toString();
          assertTrue(message.contains(TC_APP));
          assertTrue(message.contains("Work · #11"));
          assertTrue(message.contains(String.valueOf(a.adbPort)));
          acceptDialog();
          serve(peer, TC_USERS, TC_PEOPLE);
          serve(peer, TC_DUMP, TC_LIVE + "__TC_END__");
          serve(peer, "shell:pm disable-user --user 11 " + TC_APP + TC_EXIT, "new state: disabled-user");
          String off = TC_LIVE.replace("hidden=false enabled=0", "hidden=false enabled=3");
          serve(peer, TC_DUMP, off + "__TC_END__");
          waitFor(() -> ShadowDialog.getLatestDialog() != confirm);
          telemetryReport(peer, 11, off);
          waitFor(() -> rows.getChildCount() == 1);
          assertEquals(page.getString(R.string.tc_state_off), ((TextView)rows.findViewById(R.id.status)).getText());
          acceptDialog();
          page.findViewById(R.id.space).performClick();
          option(0);
          telemetryReport(peer, 0, off);
          waitFor(() -> rows.getChildCount() == 1);
          assertEquals(page.getString(R.string.tc_state_removed), ((TextView)rows.findViewById(R.id.status)).getText());
        }
      }
    }
  }

  @Test public void telemetryCardUninstallsAndRestoresOnlyAfterConfirmation() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), TelemetryActivity.class)
        .putExtra("uuid", a.uuid);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, a);
           ActivityController<TelemetryActivity> screen = Robolectric.buildActivity(TelemetryActivity.class, intent).setup()) {
        TelemetryActivity page = screen.get();
        android.widget.LinearLayout rows = page.findViewById(R.id.packages);
        telemetryReport(peer, 11, TC_LIVE);
        waitFor(() -> rows.getChildCount() == 1);
        TextView disable = rows.findViewById(R.id.primary_action);
        assertEquals(page.getString(R.string.tc_disable), disable.getText());
        disable.performClick();
        AlertDialog confirm = (AlertDialog)ShadowDialog.getLatestDialog();
        confirm.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        String removed = TC_LIVE.replace("installed=true", "installed=false");
        for (boolean remove : new boolean[]{true, false}) {
          if (!remove) {
            assertEquals(page.getString(R.string.tc_restore), ((TextView)rows.findViewById(R.id.recovery_action)).getText());
            assertEquals(View.VISIBLE, rows.findViewById(R.id.remove_package).getVisibility());
          }
          rows.findViewById(remove ? R.id.remove_package : R.id.recovery_action).performClick();
          AlertDialog prompt = (AlertDialog) ShadowDialog.getLatestDialog();
          String text = ((TextView)prompt.findViewById(android.R.id.message)).getText().toString();
          assertTrue(text.contains("Work · #11") && text.contains(TC_APP));
          assertTrue(text.contains(page.getString(remove ? R.string.tc_remove_risk : R.string.tc_restore_note)));
          acceptDialog();
          serve(peer, TC_USERS, TC_PEOPLE);
          serve(peer, TC_DUMP, (remove ? TC_LIVE : removed) + "__TC_END__");
          serve(peer, "shell:pm " + (remove ? "uninstall" : "install-existing") + " --user 11 " + TC_APP + TC_EXIT, "Success");
          String after = remove ? removed : TC_LIVE;
          serve(peer, TC_DUMP, after + "__TC_END__");
          waitFor(() -> ShadowDialog.getLatestDialog() != prompt);
          telemetryReport(peer, 11, after);
          waitFor(() -> rows.getChildCount() == 1);
          acceptDialog();
        }
        page.findViewById(R.id.button_refresh).performClick();
        telemetryReport(peer, 11, TC_LIVE.replace("hidden=false", "hidden=true"));
        waitFor(() -> rows.getChildCount() == 1);
        assertEquals(View.VISIBLE, rows.findViewById(R.id.row_actions).getVisibility());
        assertEquals(View.VISIBLE, rows.findViewById(R.id.state_note).getVisibility());
      }
    }
  }

  @Test public void telemetryRegServiceAttemptsBothActionsAndDisplaysSystemRefusal() throws Exception {
    String pkg = "com.motorola.regservice";
    String dump = TC_LIVE.replace(TC_APP, pkg).replace("hidden=false", "hidden=true") + "__TC_END__";
    String read = TC_DUMP.replace(TC_APP, pkg);
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), TelemetryActivity.class)
        .putExtra("uuid", a.uuid);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, a);
           ActivityController<TelemetryActivity> screen = Robolectric.buildActivity(TelemetryActivity.class, intent).setup()) {
        TelemetryActivity page = screen.get();
        android.widget.LinearLayout rows = page.findViewById(R.id.packages);
        for (int i = 0; i <= 2; i++) {
          serve(peer, TC_USERS, TC_PEOPLE);
          serve(peer, "shell:pm list packages -u --user 11 && echo __PACKAGES__", "package:android\npackage:" + pkg + "\n__PACKAGES__");
          serve(peer, read, dump);
          waitFor(() -> rows.getChildCount() == 1);
          if (i == 2) break;
          assertEquals(View.VISIBLE, page.findViewById(R.id.actions).getVisibility());
          assertTrue(rows.findViewById(R.id.remove_package).isShown());
          assertTrue(rows.findViewById(R.id.primary_action).isShown());
          if (i == 0) rows.findViewById(R.id.primary_action).performClick();
          else {
            rows.getChildAt(0).performClick();
            AlertDialog details = (AlertDialog)ShadowDialog.getLatestDialog();
            assertEquals(page.getString(R.string.tc_disable), details.getButton(DialogInterface.BUTTON_POSITIVE).getText().toString());
            details.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
            shadowOf(Looper.getMainLooper()).idle();
          }
          Dialog confirm = ShadowDialog.getLatestDialog();
          acceptDialog();
          serve(peer, TC_USERS, TC_PEOPLE);
          serve(peer, read, dump);
          String denial = i == 0 ? "SecurityException: blocked by policy" : "Failure [DELETE_FAILED_USER_RESTRICTED]";
          serve(peer, "shell:pm " + (i == 0 ? "disable-user" : "uninstall") + " --user 11 " + pkg + TC_EXIT, denial);
          waitFor(() -> ShadowDialog.getLatestDialog() != confirm);
          String report = ((TextView) ShadowDialog.getLatestDialog().findViewById(android.R.id.message)).getText().toString();
          assertTrue(report.contains(page.getString(R.string.tc_rejected)));
          assertTrue(report.contains(denial));
          acceptDialog();
        }
      }
    }
  }

  @Test public void telemetryBatchStartsUncheckedAndRejectsDisconnectBeforeUninstall() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), TelemetryActivity.class)
        .putExtra("uuid", a.uuid);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, a);
           ActivityController<TelemetryActivity> screen = Robolectric.buildActivity(TelemetryActivity.class, intent).setup()) {
        TelemetryActivity page = screen.get();
        telemetryReport(peer, 11, TC_LIVE);
        waitFor(() -> page.findViewById(R.id.actions).getVisibility() == View.VISIBLE);
        page.findViewById(R.id.actions).performClick();
        option(1);
        AlertDialog choices = (AlertDialog)ShadowDialog.getLatestDialog();
        assertFalse(choices.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled());
        option(0);
        assertTrue(choices.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled());
        acceptDialog();
        AlertDialog confirm = (AlertDialog)ShadowDialog.getLatestDialog();
        String note = ((TextView)confirm.findViewById(android.R.id.message)).getText().toString();
        assertTrue(note.contains(page.getString(R.string.tc_remove_risk)));
        assertTrue(note.contains(TC_APP));
        AdbTools.disconnect(a);
        acceptDialog();
        assertTrue(page.isFinishing());
      }
    }
  }

  @Test public void telemetryAcrossDevicesIsReadOnlyAndPinsTheDrillDown() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      profile(30001);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, a);
           ActivityController<MultiDeviceActivity> screen = Robolectric.buildActivity(MultiDeviceActivity.class).setup()) {
        MultiDeviceActivity page = screen.get();
        page.findViewById(R.id.pick_all).performClick();
        page.findViewById(R.id.batch).performClick();
        option(DeviceBatch.Action.TELEMETRY.ordinal());
        acceptDialog();
        telemetryReport(peer, 11, TC_LIVE);
        waitFor(() -> page.findViewById(R.id.batch).isEnabled());
        ListView list = page.findViewById(R.id.profiles);
        View row = list.getAdapter().getView(0, null, list);
        TextView result = row.findViewById(R.id.result);
        assertEquals(page.getString(R.string.tc_multi_count, 11, 1, 1), result.getText());
        result.performClick();
        android.content.Intent intent = shadowOf(page).getNextStartedActivityForResult().intent;
        assertEquals(TelemetryActivity.class.getName(), intent.getComponent().getClassName());
        assertEquals(AdbTools.current(a).sessionId, intent.getStringExtra("sessionId"));
        assertEquals(11, intent.getIntExtra("space", -1));
        list.getAdapter().getView(1, row, list);
        assertFalse(result.isClickable());
        assertEquals(page.getString(R.string.multi_offline), result.getText());
      }
    }
  }

  @Test public void gridIntentPinsBothSessionsAcrossRotationAndRejectsDisconnect() throws Exception {
    try (ServerSocket left = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
         ServerSocket right = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      left.setSoTimeout(5000);
      right.setSoTimeout(5000);
      Device a = profile(left.getLocalPort());
      Device b = profile(right.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket first = connectFirst(controller, left, a);
           ActivityController<MultiDeviceActivity> screen = Robolectric.buildActivity(MultiDeviceActivity.class).setup()) {
        MultiDeviceActivity activity = screen.get();
        activity.findViewById(R.id.pick_all).performClick();
        activity.findViewById(R.id.batch).performClick();
        option(DeviceBatch.Action.CONNECT.ordinal());
        ((AlertDialog)ShadowDialog.getLatestDialog()).getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        try (Socket second = right.accept()) {
          second.getOutputStream().write(AdbProtocol.generateConnect().array());
          waitFor(() -> AdbTools.connected(b) && activity.findViewById(R.id.batch).isEnabled());
          activity.findViewById(R.id.grid).performClick();
          android.content.Intent intent = shadowOf(activity).getNextStartedActivity();
          assertEquals(GridActivity.class.getName(), intent.getComponent().getClassName());
          assertEquals(AdbTools.current(b).sessionId, intent.getStringExtra("session/" + b.uuid));
          try (ActivityController<GridActivity> grid = Robolectric.buildActivity(GridActivity.class, intent).setup()) {
            GridActivity page = grid.get();
            android.widget.GridLayout tiles = page.findViewById(R.id.tiles);
            assertEquals(2, tiles.getChildCount());
            assertEquals(1, tiles.getColumnCount());
            android.content.res.Configuration config = new android.content.res.Configuration(page.getResources().getConfiguration());
            config.orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            page.onConfigurationChanged(config);
            assertEquals(2, tiles.getColumnCount());
            assertEquals(1, tiles.getRowCount());
            tiles.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
              View.MeasureSpec.makeMeasureSpec(280, View.MeasureSpec.EXACTLY));
            tiles.layout(0, 0, 640, 280);
            assertTrue(tiles.getChildAt(0).getWidth() >= 300);
            assertTrue(tiles.getChildAt(1).getHeight() >= 250);
            tiles.getChildAt(1).performClick();
            AlertDialog confirm = (AlertDialog)ShadowDialog.getLatestDialog();
            AdbTools.disconnect(b);
            confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(AdbTools.connected(a));
            assertFalse(AdbTools.connected(b));
          }
          try (ActivityController<GridActivity> grid = Robolectric.buildActivity(GridActivity.class, intent).setup()) {
            assertTrue(grid.get().isFinishing());
          }
        }
      }
    }
  }

  @Test public void filePickerConfirmsExistingDestinationAndNeverInstallsOnReplacement() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, a);
           ActivityController<MultiDeviceActivity> screen = Robolectric.buildActivity(MultiDeviceActivity.class).setup()) {
        MultiDeviceActivity activity = screen.get();
        activity.findViewById(R.id.pick_all).performClick();
        android.net.Uri uri = android.net.Uri.parse("content://documents/sample.apk");
        shadowOf(activity.getContentResolver()).registerInputStreamSupplier(uri,
          () -> new java.io.ByteArrayInputStream(new byte[]{1, 2, 3}));
        for (DeviceBatch.Action action : new DeviceBatch.Action[]{DeviceBatch.Action.SEND, DeviceBatch.Action.INSTALL}) {
          activity.findViewById(R.id.batch).performClick();
          option(action.ordinal());
          android.content.Intent pick = shadowOf(activity).getNextStartedActivityForResult().intent;
          assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, pick.getAction());
          if (action == DeviceBatch.Action.INSTALL) AdbTools.disconnect(a);
          Dialog before = ShadowDialog.getLatestDialog();
          shadowOf(activity).receiveResult(pick, android.app.Activity.RESULT_OK, new android.content.Intent().setData(uri));
          waitFor(() -> ShadowDialog.getLatestDialog() != before && ShadowDialog.getLatestDialog().isShowing());
          AlertDialog confirm = (AlertDialog)ShadowDialog.getLatestDialog();
          String text = ((TextView)confirm.findViewById(android.R.id.message)).getText().toString();
          assertTrue(text.contains("sample.apk"));
          assertTrue(text.contains(String.valueOf(a.adbPort)));
          confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
          shadowOf(Looper.getMainLooper()).idle();
          if (action == DeviceBatch.Action.SEND) serve(peer, "shell:", "exists\n");
          waitFor(() -> activity.findViewById(R.id.batch).isEnabled());
          ListView list = activity.findViewById(R.id.profiles);
          View row = list.getAdapter().getView(0, null, list);
          int expected = action == DeviceBatch.Action.SEND ? R.string.queue_skipped : R.string.multi_changed;
          assertEquals(activity.getString(expected), ((TextView)row.findViewById(R.id.result)).getText().toString());
        }
      }
    }
  }

  @Test public void gridPreviewStopClosesOnlyItsOwnChannels() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, a)) {
        android.graphics.SurfaceTexture texture = new android.graphics.SurfaceTexture(0);
        java.util.concurrent.atomic.AtomicBoolean failed = new java.util.concurrent.atomic.AtomicBoolean();
        com.adblink.app.client.tools.GridStream stream = new com.adblink.app.client.tools.GridStream(a,
          AdbTools.current(a), new android.view.Surface(texture), new com.adblink.app.client.tools.GridStream.Listener() {
            public void size(int w, int h) {}
            public void failed() { failed.set(true); }
          });
        stream.start();
        try {
          String jar = com.adblink.app.client.tools.ClientStream.getServerName();
          serve(peer, "shell:ls " + jar + " 2>/dev/null", jar + "\n");
          int channel = readRequest(peer, "shell:");
          peer.getOutputStream().write(AdbProtocol.generateOkay(1, channel).array());
          DataInputStream input = new DataInputStream(peer.getInputStream());
          ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
          String command;
          while (true) {
            input.readFully(header.array());
            byte[] payload = new byte[header.getInt(12)];
            input.readFully(payload);
            if (header.getInt(0) == AdbProtocol.CMD_WRTE && header.getInt(4) == channel) {
              command = new String(payload, StandardCharsets.UTF_8);
              break;
            }
          }
          assertTrue(command.contains(" control=false "));
          int id = Integer.parseInt(command.split(" scid=")[1].split(" ")[0], 16);
          int video = readRequest(peer, String.format(java.util.Locale.ROOT, "localabstract:scrcpy_%08x", id));
          peer.getOutputStream().write(AdbProtocol.generateOkay(2, video).array());
          stream.close();
          Thread worker = org.robolectric.util.ReflectionHelpers.getField(stream, "worker");
          worker.join(2000);
          assertFalse(worker.isAlive());
          shadowOf(Looper.getMainLooper()).idle();
          assertFalse(failed.get());
          assertTrue(AdbTools.connected(a));
        } finally {
          stream.close();
          texture.release();
        }
      }
    }
  }

  private Device profile(int port) {
    Device device = new Device("phone-" + port, Device.TYPE_NETWORK);
    device.name = "Android";
    device.address = "127.0.0.1";
    device.adbPort = port;
    devices.add(device);
    return device;
  }

  @Test public void searchAndFiltersPreserveOfflineHistoryAndExitOnBack() {
    profile(5555);
    Device match = profile(37123);
    Device usb = new Device("usb-key", Device.TYPE_LINK);
    usb.address = "USB001";
    devices.add(usb);
    try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity activity = controller.get();
      ListView list = activity.findViewById(R.id.devices_list);
      View header = list.getAdapter().getView(0, null, list);
      assertEquals(4, list.getCount());
      header.findViewById(R.id.show_usb).performClick();
      assertEquals(2, list.getCount());
      assertEquals(usb.uuid, ((Device)list.getItemAtPosition(1)).uuid);
      header.findViewById(R.id.show_online).performClick();
      assertEquals(1, list.getCount());
      assertEquals(View.VISIBLE, header.findViewById(R.id.no_matches).getVisibility());
      header.findViewById(R.id.show_all).performClick();
      activity.findViewById(R.id.find).performClick();
      ((TextView) activity.findViewById(R.id.search)).setText(" 37123 ");
      assertEquals(2, list.getCount());
      assertEquals(match.uuid, ((Device)list.getItemAtPosition(1)).uuid);
      activity.onBackPressed();
      assertEquals(4, list.getCount());
      header.findViewById(R.id.add_saved).performClick();
      assertEquals(1, list.getCount());
      assertEquals(View.VISIBLE, header.findViewById(R.id.connect_hero).getVisibility());
      activity.onBackPressed();
      assertEquals(4, list.getCount());
      assertFalse(activity.isFinishing());
      header.findViewById(R.id.add_saved).performClick();
      header.findViewById(R.id.quick_usb).performClick();
      assertTrue(header.findViewById(R.id.show_usb).isSelected());
      assertEquals(2, list.getCount());
      ShadowDialog.getLatestDialog().dismiss();
    }
  }

  @Test public void emptySearchCanRestoreAllDevicesInOneTap() {
    profile(5555);
    try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity activity = controller.get();
      ListView list = activity.findViewById(R.id.devices_list);
      View header = list.getAdapter().getView(0, null, list);
      header.findViewById(R.id.show_online).performClick();
      TextView hint = header.findViewById(R.id.no_matches);
      assertEquals(activity.getString(R.string.no_online_devices), hint.getText());
      activity.findViewById(R.id.find).performClick();
      ((TextView) activity.findViewById(R.id.search)).setText("no match");
      assertEquals(activity.getString(R.string.no_matches), hint.getText());
      header.findViewById(R.id.reset_filter).performClick();
      assertTrue(header.findViewById(R.id.show_all).isSelected());
      assertEquals(View.GONE, header.findViewById(R.id.empty_filter).getVisibility());
      assertEquals(View.GONE, activity.findViewById(R.id.search_bar).getVisibility());
      assertEquals(2, list.getCount());
    }
  }

  private static Dialog switchDevice(Dialog menu, Device expected) {
    assertEquals(View.VISIBLE, menu.findViewById(R.id.swap_device).getVisibility());
    menu.findViewById(R.id.swap_device).performClick();
    android.widget.PopupMenu popup = org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu();
    assertEquals(1, popup.getMenu().size());
    assertTrue(popup.getMenu().performIdentifierAction(popup.getMenu().getItem(0).getItemId(), 0));
    shadowOf(Looper.getMainLooper()).idle();
    Dialog next = ShadowDialog.getLatestDialog();
    assertFalse(menu.isShowing());
    assertTrue(next.isShowing());
    assertTrue(next.findViewById(R.id.tab_manage).isSelected());
    TextView address = next.findViewById(R.id.menu_address);
    assertTrue(address.getText().toString().contains(String.valueOf(expected.adbPort)));
    return next;
  }

  private static void waitForConnection(Device device, boolean online) throws Exception {
    for (int i = 0; i < 300; i++) {
      shadowOf(Looper.getMainLooper()).idle();
      Dialog dialog = ShadowDialog.getLatestDialog();
      if (AdbTools.connected(device) == online && dialog != null && dialog.isShowing() == online) return;
      Thread.sleep(10);
    }
    fail("Connection and menu did not both reach state " + online);
  }

  private static int readRequest(Socket peer, String service) throws Exception {
    return readRequest(peer, service, null);
  }

  private static int readRequest(Socket peer, String service, StringBuilder capture) throws Exception {
    peer.setSoTimeout(5000);
    DataInputStream input = new DataInputStream(peer.getInputStream());
    ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
    while (true) {
      input.readFully(header.array());
      byte[] payload = new byte[header.getInt(12)];
      input.readFully(payload);
      if (header.getInt(0) != AdbProtocol.CMD_OPEN) continue;
      String request = new String(payload, StandardCharsets.UTF_8).trim();
      if (capture != null) capture.append(request);
      if (service.equals("shell:") || service.startsWith("shell:rm -f ") || service.startsWith("shell:pm install-write ")) assertTrue(request, request.startsWith(service));
      else assertEquals(service, request);
      return header.getInt(4);
    }
  }

  private static void serve(Socket peer, String service, String response) throws Exception {
    int id = readRequest(peer, service);
    if (response != null) reply(peer, id, response);
  }

  private static void reply(Socket peer, int id, String response) throws Exception {
    peer.getOutputStream().write(AdbProtocol.generateOkay(1, id).array());
    peer.getOutputStream().write(AdbProtocol.generateWrite(1, id, response.getBytes(StandardCharsets.UTF_8)).array());
    peer.getOutputStream().write(AdbProtocol.generateClose(1, id).array());
  }

  private static Dialog resultAfter(Dialog progress) throws Exception {
    for (int i = 0; i < 400; i++) {
      shadowOf(Looper.getMainLooper()).idle();
      Dialog result = ShadowDialog.getLatestDialog();
      if (!progress.isShowing() && result != progress && result != null && result.isShowing()) return result;
      Thread.sleep(10);
    }
    throw new AssertionError("Missing transport result");
  }

  @Test public void restartWithoutReplyConnectsThenOffersCopyAndUsb() throws Exception {
    changeTransport(false, false);
  }

  @Test public void alreadyListeningReusesSavedProfileWithoutRestart() throws Exception {
    changeTransport(true, false);
  }

  @Test public void differentDeviceAt5555IsNotSaved() throws Exception {
    changeTransport(false, true);
  }

  private void changeTransport(boolean existing, boolean mismatch) throws Exception {
    AppData.setting.setRecentFirst(false);
    try (ServerSocket target = new ServerSocket()) {
      target.setReuseAddress(true);
      try {
        target.bind(new InetSocketAddress("127.0.0.1", 5555));
      } catch (BindException inUse) {
        // Hosts running adbd may already own the IPv4 port. Never contact that service.
        try {
          target.bind(new InetSocketAddress("::1", 5555));
        } catch (java.io.IOException unavailable) {
          org.junit.Assume.assumeNoException(unavailable);
        }
      }
      String host = target.getInetAddress().getHostAddress();
      try (ServerSocket original = new ServerSocket(0, 1, target.getInetAddress())) {
        original.setSoTimeout(5000);
        target.setSoTimeout(5000);
        Device source = profile(original.getLocalPort());
        source.address = host;
        Device saved = existing ? profile(5555) : null;
        if (existing) {
          saved.name = "Desk";
          saved.address = host;
        }
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
             Socket peer = connectFirst(controller, original, source)) {
          ShadowDialog.getLatestDialog().findViewById(R.id.tab_link).performClick();
          ShadowDialog.getLatestDialog().findViewById(R.id.button_start_wireless).performClick();
          Dialog progress = ShadowDialog.getLatestDialog();
          serve(peer, "shell:", "identity=bootA\nport=" + (existing ? 5555 : 0) + "\n");
          if (!existing) {
            serve(peer, "tcpip:5555", null);
            peer.close();
          }
          try (Socket tcp = target.accept()) {
            tcp.getOutputStream().write(AdbProtocol.generateConnect().array());
            serve(tcp, "shell:", mismatch ? "identity=bootB\n" : "identity=bootA\n");
            Dialog menu = resultAfter(progress);
            if (mismatch) {
              assertEquals(1, devices.size());
              assertEquals(controller.get().getString(R.string.tcp_wrong_device),
                ((TextView)menu.findViewById(android.R.id.message)).getText().toString());
              return;
            }
            assertEquals(2, devices.size());
            Device remote = devices.get(1);
            assertEquals(5555, remote.adbPort);
            assertTrue(AdbTools.connected(remote));
            assertEquals(existing, AdbTools.connected(source));
            if (existing) {
              assertSame(saved, remote);
              assertEquals("Desk", remote.name);
            }
            menu.findViewById(R.id.button_start_wireless).performClick();
            assertEquals((host.contains(":") ? "[" + host + "]" : host) + ":5555", AppData.clipBoard.getPrimaryClip().getItemAt(0).getText().toString());
            menu.findViewById(R.id.button_stop_wireless).performClick();
            AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
            confirm.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(menu.isShowing());
            assertTrue(menu.findViewById(R.id.tab_link).isSelected());
            assertTrue(AdbTools.connected(remote));
            menu.findViewById(R.id.button_stop_wireless).performClick();
            confirm = (AlertDialog) ShadowDialog.getLatestDialog();
            confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            Dialog stopping = ShadowDialog.getLatestDialog();
            serve(tcp, "usb:", "restarting in USB mode\n");
            assertEquals(controller.get().getString(R.string.tcp_stopping),
              ((TextView)resultAfter(stopping).findViewById(android.R.id.message)).getText().toString());
          }
        }
      }
    }
  }

  private static Socket connectFirst(ActivityController<MainActivity> controller, ServerSocket server, Device device) throws Exception {
    controller.windowFocusChanged(true);
    ListView list = controller.get().findViewById(R.id.devices_list);
    list.getAdapter().getView(1, null, list).findViewById(R.id.connection_action).performClick();
    Socket peer = server.accept();
    peer.getOutputStream().write(AdbProtocol.generateConnect().array());
    waitForConnection(device, true);
    return peer;
  }

  @Test public void diagnosticsBoundOldFilesAndClearCrashHistoryOnlyAfterConfirmation() throws Exception {
    java.io.File root = AppData.applicationContext.getFilesDir();
    java.io.File old = new java.io.File(root, "diagnostic_log.txt");
    java.io.File crash = new java.io.File(root, "crash_log.txt");
    try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(old, "rw")) { file.setLength(1024 * 1024); }
    assertTrue(crash.createNewFile());
    DiagnosticLogger.record("A", "first\nsecond");
    DiagnosticLogger.record("B", "latest");
    assertTrue(old.length() <= 512 * 1024);
    assertEquals(2, DiagnosticLogger.getLogs().size());
    assertTrue(DiagnosticLogger.getLogs().get(0).endsWith("latest"));
    assertTrue(DiagnosticLogger.getLogs().get(1).endsWith("first\nsecond"));
    try (ActivityController<com.adblink.app.DiagnosticLogActivity> screen =
        Robolectric.buildActivity(com.adblink.app.DiagnosticLogActivity.class).setup()) {
      View clear = screen.get().findViewById(R.id.button_clear);
      clear.performClick();
      ((AlertDialog)ShadowDialog.getLatestDialog()).getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
      shadowOf(Looper.getMainLooper()).idle();
      assertTrue(old.exists() && crash.exists());
      clear.performClick();
      ((AlertDialog)ShadowDialog.getLatestDialog()).getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      shadowOf(Looper.getMainLooper()).idle();
      assertFalse(old.exists() || crash.exists());
      assertFalse(screen.get().findViewById(R.id.button_export).isEnabled());
      assertFalse(screen.get().findViewById(R.id.button_copy).isEnabled());
    }
  }

  @Test public void toolsRejectLaunchFromSupersededSession() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source)) {
        for (Class<? extends android.app.Activity> type : java.util.Arrays.asList(
            CameraActivity.class, MicActivity.class, LocationActivity.class, ScreenshotActivity.class,
            RemoteControlActivity.class, OnlineDownloadActivity.class, FileManagerActivity.class, AppManagerActivity.class,
            TelemetryActivity.class, PerformanceActivity.class, ShellActivity.class, SystemLogActivity.class)) {
          android.content.Intent intent = new android.content.Intent(controller.get(), type)
            .putExtra("uuid", source.uuid).putExtra("sessionId", "old-session");
          try (ActivityController<?> screen = Robolectric.buildActivity(type, intent).create()) {
            assertTrue(type.getSimpleName(), screen.get().isFinishing());
          }
        }
        assertTrue(AdbTools.connected(source));
      }
    }
  }

  @Test public void remoteControlRefusesKeysAfterReconnect() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<RemoteControlActivity> screen = Robolectric.buildActivity(RemoteControlActivity.class,
             new android.content.Intent(controller.get(), RemoteControlActivity.class).putExtra("uuid", source.uuid)
               .putExtra("sessionId", AdbTools.current(source).sessionId)).setup()) {
        View home = screen.get().findViewById(R.id.button_home);
        home.performClick();
        serve(peer, "shell:input keyevent KEYCODE_HOME; echo __RC:$?", "__RC:0\n");
        TextView status = screen.get().findViewById(R.id.remote_status);
        waitFor(() -> screen.get().getString(R.string.remote_sent).contentEquals(status.getText()));
        AdbTools.disconnect(source);
        java.util.concurrent.FutureTask<?> reconnect = new java.util.concurrent.FutureTask<>(() -> AdbTools.connectADB(source));
        new Thread(reconnect).start();
        try (Socket replacement = server.accept()) {
          replacement.setSoTimeout(3000);
          new DataInputStream(replacement.getInputStream()).readFully(new byte[AdbProtocol.generateConnect().remaining()]);
          replacement.getOutputStream().write(AdbProtocol.generateConnect().array());
          reconnect.get(3, java.util.concurrent.TimeUnit.SECONDS);
          home.performClick();
          assertTrue(screen.get().isFinishing());
          assertEquals(0, replacement.getInputStream().available());
        }
      }
    }
  }

  @Test public void onlineDownloadSkipsDuplicatesAndRejectsPartialResponses() throws Exception {
    InetAddress loopback = InetAddress.getByName("127.0.0.1");
    try (ServerSocket server = new ServerSocket(0, 1, loopback); ServerSocket web = new ServerSocket(0, 2, loopback)) {
      server.setSoTimeout(5000);
      web.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<OnlineDownloadActivity> screen = Robolectric.buildActivity(OnlineDownloadActivity.class,
             new android.content.Intent(controller.get(), OnlineDownloadActivity.class).putExtra("uuid", source.uuid)).setup()) {
        OnlineDownloadActivity activity = screen.get();
        TextView url = activity.findViewById(R.id.download_url);
        TextView path = activity.findViewById(R.id.download_remote_path);
        TextView status = activity.findViewById(R.id.download_status);
        View submit = activity.findViewById(R.id.button_download);
        url.setText("http://127.0.0.1:" + web.getLocalPort() + "/test%20data.txt?v=1#data");
        path.setText("relative");
        submit.performClick();
        assertNotNull(path.getError());
        path.setText("/test/");
        for (int length : new int[]{8, 3}) {
          submit.performClick();
          assertFalse(submit.isEnabled());
          assertFalse(path.isEnabled());
          try (Socket http = web.accept()) {
            http.setSoTimeout(3000);
            java.io.BufferedReader headers = new java.io.BufferedReader(new java.io.InputStreamReader(http.getInputStream()));
            while (!headers.readLine().isEmpty()) {}
            http.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: " + length
              + "\r\nConnection: close\r\n\r\nabc").getBytes(StandardCharsets.US_ASCII));
          }
          if (length == 3) serve(peer, "shell:mkdir -p '/test/' && { if [ -e '/test/test data.txt' ] || [ -L '/test/test data.txt' ]; then echo exists; else echo ready; fi; }", "exists\n");
          waitFor(submit::isEnabled);
          assertEquals(activity.getString(length == 3 ? R.string.queue_skipped : R.string.toast_download_fail), status.getText().toString());
          assertTrue(path.isEnabled());
        }
      }
    }
  }

  @Test public void renameDoesNotReplaceFilesOrMoveIntoExistingDirectories() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source)) {
        assertFalse(AdbTools.renamePath(AdbTools.current(source), "/old", "../new"));
        java.util.concurrent.FutureTask<Boolean> move = new java.util.concurrent.FutureTask<>(
          () -> AdbTools.renamePath(AdbTools.current(source), "/old", "new"));
        new Thread(move).start();
        serve(peer, "shell:[ ! -e '/new' ] && [ ! -L '/new' ] && mv -n '/old' '/new' && [ ! -e '/old' ] && [ ! -L '/old' ]; echo __RC:$?", "__RC:1\n");
        assertFalse(move.get(3, java.util.concurrent.TimeUnit.SECONDS));
      }
    }
  }

  @Test public void qrScreenUsesPinnedSessionDecodesLocallyAndDoesNotLaunchLinks() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source)) {
        Dialog tools = ShadowDialog.getLatestDialog();
        tools.findViewById(R.id.card_qr).performClick();
        android.content.Intent opened = shadowOf(controller.get()).getNextStartedActivity();
        assertEquals(RemoteQrActivity.class.getName(), opened.getComponent().getClassName());
        assertEquals(AdbTools.current(source).sessionId, opened.getStringExtra("sessionId"));
        try (ActivityController<RemoteQrActivity> qr = Robolectric.buildActivity(RemoteQrActivity.class, opened).setup()) {
          RemoteQrActivity page = qr.get();
          page.findViewById(R.id.screen).performClick();
          int id = readRequest(peer, "exec:screencap -p");
          String text = "https://example.org/scan?a=1&b=2";
          android.graphics.Bitmap image = com.adblink.app.adb.pairing.QrCodeGenerator.encodeToBitmap(text, 320, 4);
          java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
          assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, png));
          image.recycle();
          peer.getOutputStream().write(AdbProtocol.generateOkay(1, id).array());
          byte[] bytes = png.toByteArray();
          for (int start = 0; start < bytes.length; start += 512) {
            byte[] chunk = java.util.Arrays.copyOfRange(bytes, start, Math.min(bytes.length, start + 512));
            peer.getOutputStream().write(AdbProtocol.generateWrite(1, id, chunk).array());
          }
          peer.getOutputStream().write(AdbProtocol.generateClose(1, id).array());
          waitFor(() -> page.findViewById(R.id.sources).getVisibility() == View.VISIBLE);
          TextView result = page.findViewById(R.id.result);
          assertEquals(text, result.getText().toString());
          assertNull(shadowOf(page).getNextStartedActivity());
          page.findViewById(R.id.copy).performClick();
          assertEquals(text, AppData.clipBoard.getPrimaryClip().getItemAt(0).getText().toString());
          assertEquals(com.adblink.protocol.QrProtocol.CLIP_LABEL, AppData.clipBoard.getPrimaryClipDescription().getLabel());
          page.findViewById(R.id.push).performClick();
          AlertDialog prompt = (AlertDialog) ShadowDialog.getLatestDialog();
          prompt.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
          shadowOf(Looper.getMainLooper()).idle();
          assertFalse(com.adblink.app.qr.QrAlbum.hasFiles(AdbTools.current(source)));
          page.findViewById(R.id.screen).performClick();
          int late = readRequest(peer, "exec:screencap -p");
          shadowOf(Looper.getMainLooper()).idleFor(26, java.util.concurrent.TimeUnit.SECONDS);
          reply(peer, late, "late");
          assertEquals("", result.getText().toString());
          assertEquals(View.GONE, page.findViewById(R.id.result_card).getVisibility());
          assertTrue(AdbTools.connected(source));
        }
      }
    }
  }

  @Test public void qrPermissionDenialAllowsGalleryAndDisconnectClosesTool() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<RemoteQrActivity> qr = Robolectric.buildActivity(RemoteQrActivity.class,
             new android.content.Intent(controller.get(), RemoteQrActivity.class).putExtra("uuid", source.uuid)).setup()) {
        RemoteQrActivity page = qr.get();
        page.findViewById(R.id.stream).performClick();
        AlertDialog confirm = (AlertDialog)ShadowDialog.getLatestDialog();
        assertTrue(confirm.isShowing());
        confirm.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(View.GONE, page.findViewById(R.id.viewfinder).getVisibility());
        page.onRequestPermissionsResult(2, new String[]{android.Manifest.permission.CAMERA},
            new int[]{android.content.pm.PackageManager.PERMISSION_DENIED});
        assertEquals(page.getString(R.string.qr_permission), ((TextView)page.findViewById(R.id.status)).getText().toString());
        page.findViewById(R.id.photo).performClick();
        android.content.Intent picker = shadowOf(page).getNextStartedActivity();
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, picker.getAction());
        assertEquals("image/*", picker.getType());
        AdbTools.disconnect(source);
        shadowOf(Looper.getMainLooper()).idleFor(1100, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertTrue(page.isFinishing());
      }
    }
  }

  private static void acceptUpload(Socket peer) throws Exception {
    int sync = readRequest(peer, "sync:");
    peer.getOutputStream().write(AdbProtocol.generateOkay(1, sync).array());
    DataInputStream input = new DataInputStream(peer.getInputStream());
    ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
    while (true) {
      input.readFully(header.array());
      byte[] data = new byte[header.getInt(12)];
      input.readFully(data);
      if (header.getInt(0) != AdbProtocol.CMD_WRTE || header.getInt(4) != sync) continue;
      peer.getOutputStream().write(AdbProtocol.generateOkay(1, sync).array());
      if (data.length != 8) continue;
      String command = new String(data, 0, 4, StandardCharsets.US_ASCII);
      if ("QUIT".equals(command)) break;
      if ("DONE".equals(command)) {
        byte[] ack = AdbProtocol.generateSyncHeader("OKAY", 0).array();
        peer.getOutputStream().write(AdbProtocol.generateWrite(1, sync, ack).array());
      }
    }
    peer.getOutputStream().write(AdbProtocol.generateClose(1, sync).array());
  }

  @Test public void qrVirtualCameraDenialStopsBeforePreviewAndLeavesSessionUsable() throws Exception {
    virtualCamera(QrProtocol.DENIED, R.string.qr_denied);
  }

  @Test public void qrLeavingForegroundSendsStopOnTheOriginalStream() throws Exception {
    virtualCamera(QrProtocol.READY, R.string.qr_stopped);
  }

  @Test public void qrMissingServiceExplainsTheFailureAndOffersLocalScanning() throws Exception {
    virtualCamera(QrProtocol.UNSUPPORTED, R.string.qr_unsupported);
  }

  @Test public void qrOldDeviceExplainsTheMinimumAndroidVersion() throws Exception {
    virtualCamera(QrProtocol.TOO_OLD, R.string.qr_too_old);
  }

  @Test public void qrRegistrationRefusalDoesNotShowCameraPreview() throws Exception {
    virtualCamera(QrProtocol.REGISTRATION_FAILED, R.string.qr_registration_error);
  }

  private void virtualCamera(int status, int expected) throws Exception {
    boolean ready = status == QrProtocol.READY;
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.CAMERA);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<RemoteQrActivity> qr = Robolectric.buildActivity(RemoteQrActivity.class,
             new android.content.Intent(controller.get(), RemoteQrActivity.class).putExtra("uuid", source.uuid)).setup()) {
        RemoteQrActivity page = qr.get();
        page.findViewById(R.id.stream).performClick();
        ((AlertDialog)ShadowDialog.getLatestDialog()).getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        acceptUpload(peer);
        serve(peer, "shell:", "ok\n");
        int channel = readRequest(peer, "exec:exec app_process -Djava.class.path=" + ClientStream.getServerName()
            + " / com.genymobile.scrcpy.QrTool camera");
        peer.getOutputStream().write(AdbProtocol.generateOkay(1, channel).array());
        assertEquals(View.VISIBLE, page.findViewById(R.id.connection_progress).getVisibility());
        assertEquals(View.VISIBLE, page.findViewById(R.id.stop).getVisibility());
        assertEquals(page.getString(R.string.qr_checking), ((TextView)page.findViewById(R.id.status)).getText().toString());
        peer.getOutputStream().write(AdbProtocol.generateWrite(1, channel, ByteBuffer.allocate(4).putInt(status).array()).array());
        if (ready) {
          waitFor(() -> page.findViewById(R.id.viewfinder).getVisibility() == View.VISIBLE);
          qr.pause();
          assertArrayEquals(new byte[4], readQrPacket(peer, channel));
        }
        peer.getOutputStream().write(AdbProtocol.generateClose(1, channel).array());
        waitFor(() -> page.findViewById(R.id.sources).getVisibility() == View.VISIBLE);
        assertEquals(page.getString(expected), ((TextView)page.findViewById(R.id.status)).getText().toString());
        assertEquals(View.GONE, page.findViewById(R.id.connection_progress).getVisibility());
        if (!ready) {
          AlertDialog problem = (AlertDialog)ShadowDialog.getLatestDialog();
          assertTrue(problem.isShowing());
          assertEquals(page.getString(expected), ((TextView)problem.findViewById(android.R.id.message)).getText().toString());
          assertEquals(page.getString(R.string.qr_scan), problem.getButton(DialogInterface.BUTTON_POSITIVE).getText().toString());
          problem.dismiss();
        }
        assertEquals(View.GONE, page.findViewById(R.id.viewfinder).getVisibility());
        assertEquals(View.GONE, page.findViewById(R.id.stop).getVisibility());
        assertTrue(AdbTools.connected(source));
      }
    }
  }

  private static byte[] readQrPacket(Socket peer, int channel) throws Exception {
    DataInputStream input = new DataInputStream(peer.getInputStream());
    ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
    while (true) {
      input.readFully(header.array());
      byte[] data = new byte[header.getInt(12)];
      input.readFully(data);
      if (header.getInt(0) == AdbProtocol.CMD_WRTE && header.getInt(4) == channel) {
        peer.getOutputStream().write(AdbProtocol.generateOkay(1, channel).array());
        return data;
      }
    }
  }

  private static void qrStatus(Socket peer, int id, int status) throws Exception {
    peer.getOutputStream().write(AdbProtocol.generateWrite(1, id, ByteBuffer.allocate(4).putInt(status).array()).array());
  }

  @Test public void qrWaitsForCameraConsumerBeforeSendingJpeg() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           com.adblink.app.qr.QrChannel camera = new com.adblink.app.qr.QrChannel(source, AdbTools.current(source))) {
        java.util.concurrent.FutureTask<Integer> open = new java.util.concurrent.FutureTask<>(camera::camera);
        new Thread(open).start();
        acceptUpload(peer);
        serve(peer, "shell:", "ok\n");
        int channel = readRequest(peer, "exec:exec app_process -Djava.class.path=" + ClientStream.getServerName()
            + " / com.genymobile.scrcpy.QrTool camera");
        peer.getOutputStream().write(AdbProtocol.generateOkay(1, channel).array());
        qrStatus(peer, channel, QrProtocol.READY);
        assertEquals(QrProtocol.READY, (int) open.get(3, java.util.concurrent.TimeUnit.SECONDS));
        android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(64, 48, android.graphics.Bitmap.Config.ARGB_8888);
        for (boolean selected : new boolean[]{false, true}) {
          java.util.concurrent.FutureTask<Integer> frame = new java.util.concurrent.FutureTask<>(() -> camera.frame(image));
          new Thread(frame).start();
          assertArrayEquals(ByteBuffer.allocate(4).putInt(QrProtocol.CHECK_STREAM).array(), readQrPacket(peer, channel));
          if (selected) {
            qrStatus(peer, channel, QrProtocol.READY);
            ByteBuffer packet = ByteBuffer.wrap(readQrPacket(peer, channel));
            assertEquals(packet.remaining() - 4, packet.getInt());
            assertEquals(0xffd8, packet.getShort() & 65535);
          }
          int result = selected ? QrProtocol.DELIVERED : QrProtocol.WAITING;
          qrStatus(peer, channel, result);
          assertEquals(result, (int) frame.get(3, java.util.concurrent.TimeUnit.SECONDS));
        }
        image.recycle();
        peer.getOutputStream().write(AdbProtocol.generateClose(1, channel).array());
      }
    }
  }

  @Test public void qrAlbumExpiresOnlyGeneratedPathOnTheOriginalSession() throws Exception {
    expireQr(false);
  }

  @Test public void qrAlbumKeepsManualCleanupAfterAnAutomaticRemovalFailure() throws Exception {
    expireQr(true);
  }

  private void expireQr(boolean failOnce) throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source)) {
        com.adblink.app.adb.Adb adb = AdbTools.current(source);
        java.util.concurrent.FutureTask<Boolean> push = new java.util.concurrent.FutureTask<>(
            () -> com.adblink.app.qr.QrAlbum.push(source, adb, "sample ' $(echo test)"));
        new Thread(push).start();
        StringBuilder check = new StringBuilder();
        reply(peer, readRequest(peer, "shell:", check), "ready\n");
        assertFalse(check.toString().contains("sample"));
        java.util.regex.Matcher name = java.util.regex.Pattern.compile("QR-[0-9a-f-]{36}[.]png").matcher(check);
        assertTrue(name.find());
        String file = name.group();
        acceptUpload(peer);
        serve(peer, "shell:", "__RC:0\n");
        String index = "shell:am broadcast --user current -a android.intent.action.MEDIA_SCANNER_SCAN_FILE"
            + " -d file://$(readlink -f /sdcard)/Pictures/ADBLink/" + file + "; echo __RC:$?";
        serve(peer, index, "__RC:0\n");
        assertTrue(push.get(3, java.util.concurrent.TimeUnit.SECONDS));
        assertTrue(com.adblink.app.qr.QrAlbum.hasFiles(adb));
        shadowOf(Looper.getMainLooper()).idleFor(181, java.util.concurrent.TimeUnit.SECONDS);
        StringBuilder removal = new StringBuilder();
        reply(peer, readRequest(peer, "shell:", removal), failOnce ? "__RC:1\n" : "__RC:0\n");
        assertEquals("shell:rm -f /sdcard/Pictures/ADBLink/" + file + "; echo __RC:$?", removal.toString());
        if (failOnce) {
          waitFor(() -> AppData.applicationContext.getString(R.string.qr_retry_cleanup)
              .equals(org.robolectric.shadows.ShadowToast.getTextOfLatestToast()));
          assertTrue(com.adblink.app.qr.QrAlbum.hasFiles(adb));
          java.util.concurrent.FutureTask<Boolean> retry = new java.util.concurrent.FutureTask<>(
              () -> com.adblink.app.qr.QrAlbum.clear(adb));
          new Thread(retry).start();
          StringBuilder manual = new StringBuilder();
          reply(peer, readRequest(peer, "shell:", manual), "__RC:0\n");
          assertEquals(removal.toString(), manual.toString());
          serve(peer, index, "__RC:0\n");
          assertTrue(retry.get(3, java.util.concurrent.TimeUnit.SECONDS));
        } else serve(peer, index, "__RC:0\n");
        waitFor(() -> !com.adblink.app.qr.QrAlbum.hasFiles(adb));
      }
    }
  }

  @Test public void screenshotTimeoutDismissesProgressAndRejectsLateReply() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<ScreenshotActivity> screen = Robolectric.buildActivity(ScreenshotActivity.class,
             new android.content.Intent(controller.get(), ScreenshotActivity.class).putExtra("uuid", source.uuid)).setup()) {
        ScreenshotActivity page = screen.get();
        page.findViewById(R.id.button_capture).performClick();
        int request = readRequest(peer, "shell:");
        Dialog loading = ShadowDialog.getLatestDialog();
        assertTrue(loading.isShowing());
        shadowOf(Looper.getMainLooper()).idleFor(31, java.util.concurrent.TimeUnit.SECONDS);
        assertFalse(loading.isShowing());
        reply(peer, request, "__RC:1\n");
        page.findViewById(R.id.button_capture).performClick();
        serve(peer, "shell:", "__RC:1\n");
        waitFor(() -> !ShadowDialog.getLatestDialog().isShowing());
        assertTrue(AdbTools.connected(source));
        assertFalse(page.findViewById(R.id.button_save).isEnabled());
      }
    }
  }

  @Test public void fileBrowserIgnoresLateResultsAndRefusesStaleDelete() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), FileManagerActivity.class)
        .putExtra("uuid", source.uuid);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<FileManagerActivity> screen = Robolectric.buildActivity(FileManagerActivity.class, intent).setup()) {
        FileManagerActivity activity = screen.get();
        ListView files = activity.findViewById(R.id.file_list);
        serve(peer, "shell:", "d\tDownload\t0\n__FINDLIST_END__\n");
        waitForRows(files, 1);
        files.getAdapter().getView(0, null, files).performClick();
        assertEquals("/Download", ((TextView)activity.findViewById(R.id.current_path)).getText().toString());
        assertFalse(activity.findViewById(R.id.button_refresh).isEnabled());
        int late = readRequest(peer, "shell:");
        activity.onBackPressed();
        assertEquals("/", ((TextView)activity.findViewById(R.id.current_path)).getText().toString());
        serve(peer, "shell:", "f\t report.txt \t34\nf\t../invalid\t12\n__FINDLIST_END__\n");
        waitForRows(files, 1);
        reply(peer, late, "f\told\t123\n__FINDLIST_END__\n");
        assertEquals("/ report.txt ", ((RemoteFileEntry)files.getItemAtPosition(0)).path);
        View row = files.getAdapter().getView(0, null, files);
        assertEquals(" report.txt ", ((TextView)row.findViewById(R.id.file_name)).getText().toString());
        assertTrue(activity.findViewById(R.id.button_refresh).isEnabled());
        activity.findViewById(R.id.button_new_folder).performClick();
        Dialog input = ShadowDialog.getLatestDialog();
        TextView name = input.findViewById(R.id.input_text);
        name.setText("../other");
        input.findViewById(R.id.button_input_confirm).performClick();
        assertNotNull(name.getError());
        assertTrue(input.isShowing());
        input.dismiss();
        files.getAdapter().getView(0, null, files).performClick();
        ShadowDialog.getLatestDialog().findViewById(R.id.button_file_delete).performClick();
        AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
        AdbTools.disconnect(source);
        java.util.concurrent.FutureTask<?> reconnect = new java.util.concurrent.FutureTask<>(() -> AdbTools.connectADB(source));
        new Thread(reconnect).start();
        try (Socket replacement = server.accept()) {
          replacement.setSoTimeout(3000);
          byte[] handshake = new byte[AdbProtocol.generateConnect().remaining()];
          new DataInputStream(replacement.getInputStream()).readFully(handshake);
          assertArrayEquals(AdbProtocol.generateConnect().array(), handshake);
          replacement.getOutputStream().write(AdbProtocol.generateConnect().array());
          reconnect.get(3, java.util.concurrent.TimeUnit.SECONDS);
          assertTrue(AdbTools.connected(source));
          confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
          shadowOf(Looper.getMainLooper()).idle();
          assertTrue(activity.isFinishing());
          assertEquals(0, replacement.getInputStream().available());
        }
      }
    }
  }

  @Test public void applicationFilterCombinesSearchAndCategoryAndRejectsOfflineUninstall() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), AppManagerActivity.class)
        .putExtra("uuid", source.uuid);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<AppManagerActivity> screen = Robolectric.buildActivity(AppManagerActivity.class, intent).setup()) {
        AppManagerActivity activity = screen.get();
        ListView apps = activity.findViewById(R.id.app_list);
        serve(peer, "shell:", "__SEC3__\npackage:test.one\npackage:test.two\n__SECS__\npackage:test.os\n__SECD__\npackage:test.two\n__SECEND__\n");
        String serverName = ClientStream.getServerName();
        serve(peer, "shell:ls " + serverName + " 2>/dev/null", serverName + "\n");
        int labelStream = readRequest(peer, "shell:exec app_process -Djava.class.path=" + serverName + " / com.genymobile.scrcpy.AppLabelTool");
        peer.getOutputStream().write(AdbProtocol.generateOkay(1, labelStream).array());
        peer.getOutputStream().write(AdbProtocol.generateWrite(1, labelStream,
          "EASYLABEL\ttest.os\t系统服务\n".getBytes(StandardCharsets.UTF_8)).array());
        waitForRows(apps, 3);
        TextView query = activity.findViewById(R.id.search);
        query.setText("系统服务");
        waitForRows(apps, 1);
        View labeled = apps.getAdapter().getView(0, null, apps);
        assertEquals("系统服务", ((TextView)labeled.findViewById(R.id.app_label)).getText().toString());
        assertEquals("test.os", ((TextView)labeled.findViewById(R.id.app_package)).getText().toString());
        peer.getOutputStream().write(AdbProtocol.generateWrite(1, labelStream,
          "EASYLABEL\ttest.one\tFirst\nEASYLABEL\ttest.two\tSecond\n".getBytes(StandardCharsets.UTF_8)).array());
        peer.getOutputStream().write(AdbProtocol.generateClose(1, labelStream).array());
        query.setText("Second");
        waitForRows(apps, 1);
        query.setText("");
        activity.findViewById(R.id.filter_user).performClick();
        assertEquals(2, apps.getCount());
        activity.findViewById(R.id.filter_stopped).performClick();
        assertEquals(1, apps.getCount());
        assertEquals("test.two", ((AppInfo)apps.getItemAtPosition(0)).packageName);
        View disabled = apps.getAdapter().getView(0, null, apps);
        TextView status = disabled.findViewById(R.id.app_status);
        int disabledColor = status.getCurrentTextColor();
        TextView search = activity.findViewById(R.id.search);
        View clear = activity.findViewById(R.id.clear_search);
        search.setText("test.os");
        assertEquals(View.VISIBLE, clear.getVisibility());
        assertEquals(0, apps.getCount());
        clear.performClick();
        assertEquals(View.GONE, clear.getVisibility());
        assertTrue(activity.findViewById(R.id.filter_stopped).isSelected());
        assertEquals(1, apps.getCount());
        search.setText("test.os");
        activity.findViewById(R.id.back_button).performClick();
        assertFalse(activity.isFinishing());
        assertEquals(0, search.length());
        search.setText("test.os");
        assertEquals(0, apps.getCount());
        activity.findViewById(R.id.filter_system).performClick();
        assertEquals(1, apps.getCount());
        View enabled = apps.getAdapter().getView(0, disabled, apps);
        assertNotEquals(disabledColor, status.getCurrentTextColor());
        enabled.performClick();
        Dialog actions = ShadowDialog.getLatestDialog();
        actions.findViewById(R.id.details_toggle).performClick();
        serve(peer, "shell:", " versionName=2.2.0\n versionCode=20200 targetSdk=34\napk_size=3\napk_size=7\n");
        waitFor(() -> ((TextView)actions.findViewById(R.id.details)).getText().toString().contains("2.2.0"));
        assertEquals(activity.getString(R.string.app_export_set), ((TextView)actions.findViewById(R.id.button_app_export)).getText());
        actions.findViewById(R.id.button_app_uninstall).performClick();
        AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
        AdbTools.disconnect(source);
        confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(activity.isFinishing());
      }
    }
  }

  @Test public void commandHistoryIsTransientAndFavoritesAreScopedToOneProfile() {
    Context context = RuntimeEnvironment.getApplication();
    CommandBook book = new CommandBook(context, "A");
    for (int i = 0; i < 53; i++) book.sent("echo " + i);
    book.sent("echo 51");
    assertEquals(50, book.commands(false).length);
    assertEquals("echo 51", book.commands(false)[0]);
    assertTrue(book.save("echo hello"));
    assertTrue(book.save("echo hello"));
    assertEquals(0, new CommandBook(context, "B").commands(true).length);
    assertEquals(0, new CommandBook(context, "A").commands(false).length);
    assertArrayEquals(new String[]{"echo hello"}, new CommandBook(context, "A").commands(true));
    book.remove("echo hello");
    assertEquals(0, new CommandBook(context, "A").commands(true).length);
    book.save("pwd");
    CommandBook.forget(context, "A");
    assertEquals(0, new CommandBook(context, "A").commands(true).length);
  }

  private static String readInput(Socket peer, int channel) throws Exception {
    DataInputStream input = new DataInputStream(peer.getInputStream());
    ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
    while (true) {
      input.readFully(header.array());
      byte[] payload = new byte[header.getInt(12)];
      input.readFully(payload);
      if (header.getInt(0) == AdbProtocol.CMD_WRTE && header.getInt(4) == channel)
        return new String(payload, StandardCharsets.UTF_8);
    }
  }

  @Test public void shellDecodesSplitUtf8RecallsWithoutExecutionAndInterrupts() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), ShellActivity.class)
        .putExtra("uuid", source.uuid);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<ShellActivity> screen = Robolectric.buildActivity(ShellActivity.class, intent).setup()) {
        ShellActivity activity = screen.get();
        int shell = readRequest(peer, "shell:");
        peer.getOutputStream().write(AdbProtocol.generateOkay(1, shell).array());
        byte[] bytes = "测试".getBytes(StandardCharsets.UTF_8);
        peer.getOutputStream().write(AdbProtocol.generateWrite(1, shell, java.util.Arrays.copyOf(bytes, 2)).array());
        peer.getOutputStream().write(AdbProtocol.generateWrite(1, shell, java.util.Arrays.copyOfRange(bytes, 2, bytes.length)).array());
        TextView output = activity.findViewById(R.id.shell_output);
        waitFor(() -> output.getText().toString().contains("测试"));
        TextView input = activity.findViewById(R.id.shell_input);
        input.setText("pwd");
        activity.findViewById(R.id.button_send).performClick();
        // A second tap can happen before the writer thread runs.
        activity.findViewById(R.id.history).performClick();
        option(0);
        assertEquals("pwd\n", readInput(peer, shell));
        assertEquals("pwd", input.getText().toString());
        activity.findViewById(R.id.interrupt).performClick();
        assertEquals("\003", readInput(peer, shell));
        peer.getOutputStream().write(AdbProtocol.generateClose(1, shell).array());
        waitFor(() -> activity.findViewById(R.id.reopen).getVisibility() == View.VISIBLE);
        assertTrue(AdbTools.connected(source));
      }
    }
  }

  @Test public void logFiltersFollowLiveRowsAndPauseWithoutDroppingTheTransport() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), SystemLogActivity.class)
        .putExtra("uuid", source.uuid);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<SystemLogActivity> screen = Robolectric.buildActivity(SystemLogActivity.class, intent).setup()) {
        SystemLogActivity activity = screen.get();
        int id = readRequest(peer, "shell:logcat -v threadtime -T 500");
        peer.getOutputStream().write(AdbProtocol.generateOkay(1, id).array());
        String line = "12-25 10:13:34.629  123  456 W Link: sample\n";
        peer.getOutputStream().write(AdbProtocol.generateWrite(1, id, (line + line.replace("123", "1234")).getBytes(StandardCharsets.UTF_8)).array());
        ListView list = activity.findViewById(R.id.log_view);
        waitForRows(list, 2);
        activity.findViewById(R.id.filter).performClick();
        AlertDialog form = (AlertDialog)ShadowDialog.getLatestDialog();
        ((TextView)form.findViewById(R.id.pid)).setText("123");
        ((TextView)form.findViewById(R.id.query)).setText("SAM");
        ((android.widget.Spinner)form.findViewById(R.id.severity)).setSelection(2);
        form.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        waitForRows(list, 1);
        assertEquals("123", ((SystemLogEntry)list.getItemAtPosition(0)).pid);
        assertEquals(View.VISIBLE, activity.findViewById(R.id.active_filter).getVisibility());
        peer.getOutputStream().write(AdbProtocol.generateWrite(1, id, (line + line.replace(" W ", " D ")).getBytes(StandardCharsets.UTF_8)).array());
        waitFor(() -> {
          shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(175));
          return list.getCount() == 2;
        });
        activity.findViewById(R.id.button_auto).performClick();
        activity.findViewById(R.id.active_filter).performClick();
        waitForRows(list, 4);
        assertTrue(AdbTools.connected(source));
      }
    }
  }

  @Test public void performanceRestartsTrendAfterPidChangeAndPinsLogTarget() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), PerformanceActivity.class)
        .putExtra("uuid", source.uuid).putExtra("package", "test.one").putExtra("label", "Test");
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<PerformanceActivity> screen = Robolectric.buildActivity(PerformanceActivity.class, intent).setup()) {
        PerformanceActivity activity = screen.get();
        MemoryChart chart = activity.findViewById(R.id.trend);
        TextView status = activity.findViewById(R.id.sample_status);
        String report = "** MEMINFO in pid 23 [test.one] **\n TOTAL PSS: 2048\n__CPU__\n 4% 23/test.one: user\n__GFX__\n__END__";
        String command = "shell:" + com.adblink.app.client.tools.ProcessStats.command("test.one");
        serve(peer, command, report);
        waitFor(() -> chart.count() == 1);
        assertEquals("4%", ((TextView)activity.findViewById(R.id.stat_cpu)).getText());
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3));
        serve(peer, command, report.replace("2048", "3072"));
        waitFor(() -> chart.count() == 2);
        assertEquals(3072, chart.max());
        activity.findViewById(R.id.sample_auto).performClick();
        activity.findViewById(R.id.button_refresh).performClick();
        serve(peer, command, report.replace("23", "42"));
        waitFor(() -> status.getText().toString().contains("PID 42"));
        assertEquals(1, chart.count());
        activity.findViewById(R.id.process_log).performClick();
        android.content.Intent logs = shadowOf(activity).getNextStartedActivity();
        assertEquals("42", logs.getStringExtra("pid"));
        assertEquals(AdbTools.current(source).sessionId, logs.getStringExtra("sessionId"));
        AdbTools.disconnect(source);
        activity.findViewById(R.id.button_refresh).performClick();
        assertTrue(activity.isFinishing());
      }
    }
  }

  @Test public void exportingFilteredLogsFreezesOnlyMatchingRowsAtPickerLaunch() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), SystemLogActivity.class)
        .putExtra("uuid", source.uuid).putExtra("pid", "123");
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<SystemLogActivity> screen = Robolectric.buildActivity(SystemLogActivity.class, intent).setup()) {
        SystemLogActivity activity = screen.get();
        String line = "12-25 10:13:34.629  123  456 W Link: 样例\n";
        serve(peer, "shell:logcat -v threadtime -T 500", line + line.replace("123", "1234"));
        ListView logs = activity.findViewById(R.id.log_view);
        waitForRows(logs, 1);
        activity.findViewById(R.id.export).performClick();
        android.content.Intent create = shadowOf(activity).getNextStartedActivityForResult().intent;
        assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT, create.getAction());
        activity.findViewById(R.id.active_filter).performClick();
        assertEquals(2, logs.getCount());
        android.net.Uri uri = android.net.Uri.parse("content://documents/out.txt");
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        shadowOf(activity.getContentResolver()).registerOutputStreamSupplier(uri, () -> output);
        shadowOf(activity).receiveResult(create, android.app.Activity.RESULT_OK, new android.content.Intent().setData(uri));
        waitFor(() -> output.size() > 0);
        assertEquals(line, output.toString("UTF-8"));
      }
    }
  }

  @Test public void idleShellStopsWhenOnlyItsProfileLeavesASharedConnection() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      Device b = a.clone("shared");
      devices.add(b);
      android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), ShellActivity.class)
        .putExtra("uuid", a.uuid);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, a);
           ActivityController<ShellActivity> screen = Robolectric.buildActivity(ShellActivity.class, intent).setup()) {
        assertSame(AdbTools.current(a), AdbTools.connectADB(b));
        int id = readRequest(peer, "shell:");
        peer.getOutputStream().write(AdbProtocol.generateOkay(1, id).array());
        waitFor(() -> screen.get().findViewById(R.id.button_send).isEnabled());
        AdbTools.disconnect(a);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
        waitFor(() -> screen.get().isFinishing());
        assertTrue(AdbTools.connected(b));
        AdbTools.disconnect(b);
      }
    }
  }

  @Test public void logRowsCanBeCopiedClearedAndReloaded() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      android.content.Intent intent = new android.content.Intent(RuntimeEnvironment.getApplication(), SystemLogActivity.class)
        .putExtra("uuid", source.uuid);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<SystemLogActivity> screen = Robolectric.buildActivity(SystemLogActivity.class, intent).setup()) {
        String line = "12-25 10:13:34.629  4896  4896 W adbd    : opening: /dev/usb-ffs/adb/ep0";
        serve(peer, "shell:logcat -v threadtime -T 500", "--------- beginning of main\n" + line + "\n");
        SystemLogActivity activity = screen.get();
        ListView logs = activity.findViewById(R.id.log_view);
        waitForRows(logs, 2);
        View row = logs.getAdapter().getView(1, null, logs);
        assertEquals("adbd", ((TextView)row.findViewById(R.id.source)).getText().toString());
        assertEquals("W", ((TextView)row.findViewById(R.id.level)).getText().toString());
        assertEquals("opening: /dev/usb-ffs/adb/ep0", ((TextView)row.findViewById(R.id.message)).getText().toString());
        logs.performItemClick(row, 1, 1);
        AlertDialog detail = (AlertDialog) ShadowDialog.getLatestDialog();
        detail.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(line, AppData.clipBoard.getPrimaryClip().getItemAt(0).getText().toString());
        logs.getAdapter().getView(0, row, logs);
        assertEquals(View.GONE, row.findViewById(R.id.header).getVisibility());
        activity.findViewById(R.id.button_clear).performClick();
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4));
        assertEquals(0, logs.getCount());
        assertFalse(((android.widget.Switch)activity.findViewById(R.id.button_auto)).isChecked());
        activity.findViewById(R.id.button_refresh).performClick();
        serve(peer, "shell:logcat -v threadtime -d -t 500", line + "\n");
        waitForRows(logs, 1);
      }
    }
  }

  private static void waitForRows(ListView logs, int count) throws Exception {
    for (int i = 0; i < 250; i++) {
      shadowOf(Looper.getMainLooper()).idle();
      if (logs.getCount() == count) return;
      Thread.sleep(10);
    }
    assertEquals(count, logs.getCount());
  }

  @Test public void twoSameNameDevicesKeepSeparateMenusAndTargets() throws Exception {
    AppData.setting.setRecentFirst(false);
    InetAddress loopback = InetAddress.getByName("127.0.0.1");
    try (ServerSocket left = new ServerSocket(0, 1, loopback);
         ServerSocket right = new ServerSocket(0, 1, loopback)) {
      left.setSoTimeout(3000);
      right.setSoTimeout(3000);
      Device first = profile(left.getLocalPort());
      Device second = profile(right.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
        controller.windowFocusChanged(true);
        MainActivity activity = controller.get();
        ListView list = activity.findViewById(R.id.devices_list);
        View row = list.getAdapter().getView(1, null, list);
        row.findViewById(R.id.connection_action).performClick();
        try (Socket peer = left.accept()) {
          peer.getOutputStream().write(AdbProtocol.generateConnect().array());
          waitForConnection(first, true);
          Dialog firstMenu = ShadowDialog.getLatestDialog();
          firstMenu.findViewById(R.id.menu_close).performClick();
          shadowOf(Looper.getMainLooper()).idle();
          assertFalse(firstMenu.isShowing());
          assertTrue(AdbTools.connected(first));

          list.getAdapter().getView(2, row, list);
          row.findViewById(R.id.connection_action).performClick();
          try (Socket otherPeer = right.accept()) {
            otherPeer.getOutputStream().write(AdbProtocol.generateConnect().array());
            waitForConnection(second, true);
            Dialog secondMenu = ShadowDialog.getLatestDialog();
            TextView address = secondMenu.findViewById(R.id.menu_address);
            assertTrue(address.getText().toString().contains(String.valueOf(second.adbPort)));
            assertTrue(AdbTools.connected(first));
            secondMenu.findViewById(R.id.tab_manage).performClick();
            secondMenu = switchDevice(switchDevice(secondMenu, first), second);
            AdbTools.disconnect(first);
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(AdbTools.connected(first));
            assertTrue(AdbTools.connected(second));
            assertTrue(secondMenu.isShowing());
            assertEquals(View.GONE, secondMenu.findViewById(R.id.swap_device).getVisibility());
            secondMenu.findViewById(R.id.tab_manage).performClick();
            secondMenu.findViewById(R.id.card_file_manager).performClick();
            assertEquals(second.uuid, shadowOf(activity).getNextStartedActivity().getStringExtra("uuid"));
          }
        }
        waitForConnection(second, false);
      }
    }
  }

  @Test public void menuFollowsItsOwnConnectionWhenListRowsAreReused() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(3000);
      Device offline = profile(1);
      Device online = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
        controller.windowFocusChanged(true);
        MainActivity activity = controller.get();
        ListView list = activity.findViewById(R.id.devices_list);
        View row = list.getAdapter().getView(2, null, list);
        TextView action = row.findViewById(R.id.connection_action);
        assertEquals(activity.getString(R.string.adb_connect), action.getText());
        assertNull(activity.findViewById(R.id.card_shell));
        action.performClick();
        try (Socket peer = server.accept()) {
          assertFalse(AdbTools.connected(online));
          peer.getOutputStream().write(AdbProtocol.generateConnect().array());
          waitForConnection(online, true);
          Dialog menu = ShadowDialog.getLatestDialog();
          assertNotNull(menu);
          assertTrue(menu.isShowing());
          TextView endpoint = menu.findViewById(R.id.menu_address);
          assertTrue(endpoint.getText().toString().contains(String.valueOf(online.adbPort)));
          menu.findViewById(R.id.mirror_settings).performClick();
          android.content.Intent options = shadowOf(activity).getNextStartedActivity();
          assertEquals(online.uuid, options.getStringExtra("uuid"));
          assertEquals("mirror", options.getStringExtra("mode"));
          assertTrue(menu.isShowing());
          menu.findViewById(R.id.tab_manage).performClick();
          assertEquals(View.GONE, menu.findViewById(R.id.control_page).getVisibility());
          assertEquals(View.VISIBLE, menu.findViewById(R.id.manage_page).getVisibility());
          menu.findViewById(R.id.card_shell).performClick();
          assertEquals(online.uuid, shadowOf(activity).getNextStartedActivity().getStringExtra("uuid"));
          assertTrue(menu.isShowing());
          assertTrue(menu.findViewById(R.id.tab_manage).isSelected());
          // Most recent connection is first, after the single list header.
          assertEquals(online.uuid, ((Device) list.getAdapter().getItem(1)).uuid);
          list.getAdapter().getView(1, row, list);
          assertEquals(activity.getString(R.string.tools_title), action.getText());
          int activeColor = ((TextView)row.findViewById(R.id.connection_status)).getCurrentTextColor();
          list.getAdapter().getView(2, row, list);
          assertEquals(activity.getString(R.string.adb_connect), action.getText());
          assertNotEquals(activeColor, ((TextView)row.findViewById(R.id.connection_status)).getCurrentTextColor());
          assertFalse(AdbTools.connected(offline));
          list.getAdapter().getView(1, row, list);
          action.performClick();
          assertTrue(ShadowDialog.getLatestDialog().isShowing());
        }
        waitForConnection(online, false);
        assertFalse(ShadowDialog.getLatestDialog().isShowing());
        list.getAdapter().getView(1, row, list);
        assertEquals(activity.getString(R.string.adb_connect), action.getText());
      }
    }
  }

  @Test public void shortcutNeedsItsOwnSavedKeyAndExpiresWhenRemoved() {
    Context c = RuntimeEnvironment.getApplication();
    android.content.Intent intent = new android.content.Intent(com.adblink.app.BuildConfig.APPLICATION_ID + ".MIRROR_SHORTCUT")
      .putExtra("profile", "phone").putExtra("shortcutKey", "wrong");
    c.getSharedPreferences("device_shortcuts", Context.MODE_PRIVATE).edit().putString("phone", "valid").commit();
    assertNull(DeviceShortcut.resolve(c, intent));
    intent.putExtra("shortcutKey", "valid");
    assertEquals("phone", DeviceShortcut.resolve(c, intent));
    DeviceShortcut.forget(c, "phone");
    assertNull(DeviceShortcut.resolve(c, intent));
  }

  @Test public void liveStatusTracksExpansionAndStopsRefreshingWhenCollapsed() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      source.name = source.address;
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source)) {
        Dialog menu = ShadowDialog.getLatestDialog();
        TextView address = menu.findViewById(R.id.menu_address);
        assertFalse(address.getText().toString().contains(source.address));
        assertTrue(address.getText().toString().contains(String.valueOf(source.adbPort)));
        TextView toggle = menu.findViewById(R.id.live_toggle);
        View details = menu.findViewById(R.id.live_info);
        assertFalse(toggle.isSelected());
        assertEquals(View.GONE, details.getVisibility());
        Object root = org.robolectric.util.ReflectionHelpers.callInstanceMethod(toggle, "getViewRootImpl");
        org.robolectric.shadows.ShadowViewRootImpl window = org.robolectric.shadow.api.Shadow.extract(root);
        window.callWindowFocusChanged(true);
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(toggle.hasWindowFocus());
        toggle.performClick();
        assertTrue(toggle.isSelected());
        assertEquals(View.VISIBLE, details.getVisibility());
        assertEquals(menu.getContext().getString(R.string.live_collapse), toggle.getContentDescription());
        assertNotNull(toggle.getCompoundDrawablesRelative()[2]);
        serve(peer, "shell:echo ok", "ok\n");
        serve(peer, "shell:dumpsys battery; cat /proc/meminfo; df -k /data", "level: 91\ntemperature: 320\n");
        TextView battery = details.findViewById(R.id.metric_value);
        waitFor(() -> "91%".contentEquals(battery.getText()));
        toggle.performClick();
        assertEquals(View.GONE, details.getVisibility());
        assertFalse(toggle.isSelected());
        assertEquals(menu.getContext().getString(R.string.live_expand), toggle.getContentDescription());
        shadowOf(Looper.getMainLooper()).idleFor(7, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(View.GONE, details.getVisibility());
        toggle.performClick();
        assertEquals(View.VISIBLE, menu.findViewById(R.id.live_message).getVisibility());
        serve(peer, "shell:echo ok", "ok\n");
        serve(peer, "shell:dumpsys battery; cat /proc/meminfo; df -k /data", "level: 82\n");
        waitFor(() -> "82%".contentEquals(battery.getText()));
        toggle.performClick();
      }
    }
  }

  @Test public void liveStatusToleratesMissingFieldsAndParsesAndroidUnits() {
    String[] data = LiveStatus.parse("  level: 93\n  temperature: 329\nMemTotal: 4194304 kB\nMemAvailable: 3145728 kB\n"
      + "/dev/block/dm-5 67108864 33554432 33554432 50% /data\n");
    assertEquals("93%", data[0]);
    assertTrue(data[1].contains("32"));
    assertTrue(data[2].startsWith("1"));
    assertTrue(data[3].startsWith("32"));
    assertArrayEquals(new String[]{"—","—","—","—"}, LiveStatus.parse("Permission denied"));
  }

  @Test public void savingSameAddressKeepsExistingProfile() {
    Device old = profile(5555);
    try (ActivityController<DeviceDetailActivity> controller = Robolectric.buildActivity(DeviceDetailActivity.class).setup()) {
      DeviceDetailActivity activity = controller.get();
      ((TextView)activity.findViewById(R.id.address)).setText(old.address);
      activity.findViewById(R.id.ok).performClick();
      assertFalse(activity.isFinishing());
      ((AlertDialog)ShadowDialog.getLatestDialog()).getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      shadowOf(Looper.getMainLooper()).idle();
      assertTrue(activity.isFinishing());
      assertEquals(1, devices.size());
      assertSame(old, devices.get(0));
    }
  }

  @Test public void selectedDownloadsAndPinnedToolUseTheirOwnDevice() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source)) {
        Dialog dialog = ShadowDialog.getLatestDialog();
        android.view.ViewGroup pins = dialog.findViewById(R.id.pins);
        assertEquals(3, pins.getChildCount());
        pins.getChildAt(0).performClick();
        android.content.Intent intent = shadowOf(controller.get()).getNextStartedActivity();
        assertEquals(source.uuid, intent.getStringExtra("uuid"));
        assertEquals(FileManagerActivity.class.getName(), intent.getComponent().getClassName());
        try (ActivityController<FileManagerActivity> screen = Robolectric.buildActivity(FileManagerActivity.class, intent).setup()) {
          serve(peer, "shell:", "d\tDownload\t0\nf\ta\t12\nf\tb\t100\n__FINDLIST_END__\n");
          FileManagerActivity activity = screen.get();
          ListView files = activity.findViewById(R.id.file_list);
          waitForRows(files, 3);
          assertFalse(files.isVerticalScrollBarEnabled());
          assertEquals(activity.getString(R.string.file_items, 3), ((TextView)activity.findViewById(R.id.file_count)).getText());
          View row = files.getAdapter().getView(0, null, files);
          assertEquals(activity.getString(R.string.file_manager_folder), ((TextView)row.findViewById(R.id.file_detail)).getText());
          assertTrue(files.getAdapter().getView(1, row, files).performLongClick());
          assertTrue(files.getAdapter().getView(1, row, files).isActivated());
          assertFalse(files.getAdapter().getView(0, row, files).isActivated());
          assertEquals(View.GONE, row.findViewById(R.id.checked).getVisibility());
          activity.onBackPressed();
          assertFalse(files.getAdapter().getView(1, row, files).isActivated());
          assertEquals(View.VISIBLE, row.findViewById(R.id.button_manage).getVisibility());
          activity.findViewById(R.id.file_sort).performClick();
          ListView choices = ((AlertDialog)ShadowDialog.getLatestDialog()).getListView();
          choices.performItemClick(null, 2, 2);
          assertEquals("Download", ((RemoteFileEntry)files.getItemAtPosition(0)).name);
          assertEquals("b", ((RemoteFileEntry)files.getItemAtPosition(1)).name);
          ((TextView)activity.findViewById(R.id.file_search)).setText("B");
          assertEquals(1, files.getCount());
          assertTrue(files.getAdapter().getView(0, null, files).performLongClick());
          activity.findViewById(R.id.select_all).performClick();
          assertTrue(((TextView)activity.findViewById(R.id.download_selection)).getText().toString().contains("1"));
          activity.onBackPressed();
          activity.onBackPressed();
          assertEquals(3, files.getCount());
          assertTrue(files.getAdapter().getView(1, null, files).performLongClick());
          activity.findViewById(R.id.select_all).performClick();
          assertTrue(((TextView)activity.findViewById(R.id.download_selection)).getText().toString().contains("2"));
          activity.onBackPressed();
          assertEquals(View.GONE, activity.findViewById(R.id.selection).getVisibility());
          assertFalse(activity.isFinishing());
          activity.findViewById(R.id.button_upload).performClick();
          assertTrue(shadowOf(activity).getNextStartedActivity().getBooleanExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE,false));
        }
      }
    }
  }

  @Test public void downloadQueueShowsSelectedPathsAndKeepsLocalFolderReadOnly() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source)) {
        Application app = RuntimeEnvironment.getApplication();
        android.content.Intent intent = new android.content.Intent(app, SendFilesActivity.class)
          .setAction("download").putExtra("profile", source.uuid)
          .putExtra("session", AdbTools.current(source).sessionId)
          .putExtra("tree", android.net.Uri.parse("content://documents/tree/primary%3ADownload"))
          .putStringArrayListExtra("paths", new ArrayList<>(java.util.Arrays.asList("/a", "/b.apk")));
        try (ActivityController<SendFilesActivity> screen = Robolectric.buildActivity(SendFilesActivity.class, intent)) {
          SendFilesActivity activity = screen.get();
          shadowOf(activity).setCallingActivity(new android.content.ComponentName(app, FileManagerActivity.class));
          screen.setup();
          ListView queue = activity.findViewById(R.id.queue);
          assertEquals(3, queue.getCount());
          View header = queue.getAdapter().getView(0, null, queue);
          assertFalse(header.findViewById(R.id.directory).isEnabled());
          assertEquals(View.GONE, header.findViewById(R.id.mode).getVisibility());
          assertEquals("b.apk", ((TransferQueue.Item)queue.getItemAtPosition(2)).name);
          assertEquals(activity.getString(R.string.queue_pull), ((TextView)activity.findViewById(R.id.send)).getText());
          activity.onBackPressed();
          assertTrue(activity.isFinishing());
        }
      }
    }
  }

  private static android.content.pm.PackageInfo localPackage(Application app, boolean split) throws Exception {
    android.content.pm.PackageInfo info = new android.content.pm.PackageInfo();
    info.packageName = "example.local.music";
    info.versionName = "1.5";
    info.lastUpdateTime = 500;
    info.applicationInfo = new android.content.pm.ApplicationInfo();
    info.applicationInfo.packageName = info.packageName;
    info.applicationInfo.nonLocalizedLabel = "我的音乐";
    java.io.File base = new java.io.File(app.getCacheDir(), "base.apk");
    java.nio.file.Files.write(base.toPath(), new byte[]{1, 2, 3});
    info.applicationInfo.sourceDir = base.getAbsolutePath();
    if (split) {
      java.io.File part = new java.io.File(app.getCacheDir(), "split_zh.apk");
      java.nio.file.Files.write(part.toPath(), new byte[]{4, 5});
      info.applicationInfo.splitSourceDirs = new String[]{part.getAbsolutePath()};
    }
    shadowOf(app.getPackageManager()).installPackage(info);
    return info;
  }

  @Test public void localAppPickerInstallsBaseAndSplitInOneSession() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      Application app = RuntimeEnvironment.getApplication();
      android.content.pm.PackageInfo pkg = localPackage(app, true);
      android.content.Intent intent = new android.content.Intent(app, AppManagerActivity.class).putExtra("uuid", source.uuid);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source);
           ActivityController<AppManagerActivity> manager = Robolectric.buildActivity(AppManagerActivity.class, intent).setup()) {
        serve(peer, "shell:", "__SEC3__\n__SECS__\n__SECD__\n__SECEND__\n");
        manager.get().findViewById(R.id.button_install).performClick();
        option(0);
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, shadowOf(manager.get()).getNextStartedActivity().getAction());
        manager.get().findViewById(R.id.button_install).performClick();
        option(1);
        android.content.Intent select = shadowOf(manager.get()).getNextStartedActivity();
        assertEquals(AdbTools.current(source).sessionId, select.getStringExtra("sessionId"));
        try (ActivityController<AppManagerActivity> picker = Robolectric.buildActivity(AppManagerActivity.class, select).setup()) {
          AppManagerActivity page = picker.get();
          assertEquals(View.GONE, page.findViewById(R.id.button_install).getVisibility());
          assertTrue(page.findViewById(R.id.filter_user).isSelected());
          ListView apps = page.findViewById(R.id.app_list);
          ((TextView)page.findViewById(R.id.search)).setText("音乐");
          waitForRows(apps, 1);
          View row = apps.getAdapter().getView(0, null, apps);
          assertEquals(pkg.packageName, ((TextView)row.findViewById(R.id.app_package)).getText().toString());
          row.performClick();
          android.content.Intent send = shadowOf(page).getNextStartedActivity();
          assertEquals(pkg.packageName, send.getStringExtra("pkg"));
          assertNull(send.getData());
          try (ActivityController<SendFilesActivity> screen = Robolectric.buildActivity(SendFilesActivity.class, send)) {
            SendFilesActivity activity = screen.get();
            shadowOf(activity).setCallingActivity(new android.content.ComponentName(app, AppManagerActivity.class));
            screen.setup();
            ListView queue = activity.findViewById(R.id.queue);
            waitForRows(queue, 2);
            TransferQueue.Item item = (TransferQueue.Item)queue.getItemAtPosition(1);
            assertTrue(item.name.contains(pkg.packageName) && item.name.contains("1.5"));
            activity.findViewById(R.id.send).performClick();
            acceptDialog();
            serve(peer, "shell:pm install-create -r -t", "Success: created install session [42]");
            for (int i = 0; i < 2; i++) {
              int sync = readRequest(peer, "sync:");
              peer.getOutputStream().write(AdbProtocol.generateOkay(1, sync).array());
              byte[] ack = AdbProtocol.generateSyncHeader("OKAY", 0).array();
              peer.getOutputStream().write(AdbProtocol.generateWrite(1, sync, ack).array());
              serve(peer, "shell:pm install-write -S " + (3 - i) + " 42 part" + i + ".apk - < /data/local/tmp/adblink_", "Success");
              serve(peer, "shell:rm -f ", "");
            }
            serve(peer, "shell:pm install-commit 42", "Success");
            waitFor(() -> item.state == TransferQueue.State.DONE);
          }
        }
      }
    }
  }

  @Test public void localInstallRejectsExternalCallerAndStaleSelection() throws Exception {
    Application app = RuntimeEnvironment.getApplication();
    android.content.pm.PackageInfo pkg = localPackage(app, false);
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source)) {
        android.content.Intent send = new android.content.Intent(app, SendFilesActivity.class).setAction("installLocal")
          .putExtra("profile", source.uuid).putExtra("session", AdbTools.current(source).sessionId)
          .putExtra("pkg", pkg.packageName).putExtra("updated", pkg.lastUpdateTime).putExtra("code", 0L);
        try (ActivityController<SendFilesActivity> screen = Robolectric.buildActivity(SendFilesActivity.class, send).setup()) {
          assertTrue(screen.get().isFinishing());
        }
        try (ActivityController<SendFilesActivity> screen = Robolectric.buildActivity(SendFilesActivity.class, send)) {
          SendFilesActivity activity = screen.get();
          shadowOf(activity).setCallingActivity(new android.content.ComponentName(app, AppManagerActivity.class));
          screen.setup();
          ListView queue = activity.findViewById(R.id.queue);
          waitForRows(queue, 2);
          TransferQueue.Item item = (TransferQueue.Item)queue.getItemAtPosition(1);
          activity.findViewById(R.id.send).performClick();
          pkg.lastUpdateTime++;
          shadowOf(app.getPackageManager()).installPackage(pkg);
          acceptDialog();
          waitFor(() -> item.state == TransferQueue.State.FAILED);
          assertEquals("Local app changed", item.reason);
        }
      }
    }
  }

  @Test public void queuePreviewCanGroupApksAndRejectsDisconnectBeforeInstall() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source)) {
        Application app = RuntimeEnvironment.getApplication();
        ArrayList<android.net.Uri> uris = new ArrayList<>();
        uris.add(android.net.Uri.parse("content://documents/base.apk"));
        uris.add(android.net.Uri.parse("content://documents/split.apk"));
        android.content.Intent intent = new android.content.Intent(app, SendFilesActivity.class)
          .setAction(android.content.Intent.ACTION_SEND_MULTIPLE).putExtra("profile", source.uuid)
          .putExtra("session", AdbTools.current(source).sessionId)
          .putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris);
        try (ActivityController<SendFilesActivity> screen = Robolectric.buildActivity(SendFilesActivity.class, intent)) {
          SendFilesActivity activity = screen.get();
          shadowOf(activity).setCallingActivity(new android.content.ComponentName(app, AppManagerActivity.class));
          screen.setup();
          ListView queue = activity.findViewById(R.id.queue);
          waitForRows(queue, 3);
          queue.getAdapter().getView(0, null, queue).findViewById(R.id.mode).performClick();
          ListView modes = ((AlertDialog)ShadowDialog.getLatestDialog()).getListView();
          assertEquals(2, modes.getCount());
          modes.performItemClick(null, 1, 1);
          assertEquals(2, queue.getCount());
          activity.findViewById(R.id.send).performClick();
          AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
          AdbTools.disconnect(source);
          confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
          shadowOf(Looper.getMainLooper()).idle();
          assertTrue(activity.isFinishing());
        }
      }
    }
  }

  @Implements(value = AdbMdnsScanner.class, isInAndroidSdk = false)
  public static class Discovery {
    static int port;
    static boolean found;
    @Implementation protected void __constructor__(Context context) {}
    @Implementation protected void startConnect(AdbMdnsScanner.Listener listener, long timeout) {
      listener.onServiceFound("remembered-service", "127.0.0.1", port);
      found = true;
    }
    @Implementation protected void stop() {}
  }

  private static void waitFor(java.util.function.BooleanSupplier ready) throws Exception {
    for (int i = 0; i < 300; i++) {
      shadowOf(Looper.getMainLooper()).idle();
      if (ready.getAsBoolean()) return;
      Thread.sleep(10);
    }
    fail("Timed out waiting for wireless discovery");
  }

  @Test @Config(shadows = Discovery.class, instrumentedPackages = "com.adblink.app.adb.pairing")
  public void wirelessReconnectVerifiesIdentityBeforeUpdatingPort() throws Exception {
    InetAddress loopback = InetAddress.getByName("127.0.0.1");
    try (ServerSocket old = new ServerSocket(0, 1, loopback); ServerSocket next = new ServerSocket(0, 1, loopback)) {
      old.setSoTimeout(3500);
      next.setSoTimeout(3500);
      Device source = profile(old.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, old, source)) {
        Discovery.port = old.getLocalPort();
        Discovery.found = false;
        WirelessReconnect.remember(source, AdbTools.current(source), () -> {});
        waitFor(() -> Discovery.found);
        serve(peer, "shell:settings get secure android_id", "abcde12345\n");
        waitFor(() -> WirelessReconnect.enabled(source));
        AdbTools.disconnect(source);
        waitForConnection(source, false);
        Discovery.port = next.getLocalPort();
        for (boolean same : new boolean[]{false, true}) {
          Discovery.found = false;
          java.util.concurrent.FutureTask<?> connect = new java.util.concurrent.FutureTask<>(() -> AdbTools.connectADB(source));
          new Thread(connect).start();
          waitFor(() -> Discovery.found);
          try (Socket candidate = next.accept()) {
            candidate.getOutputStream().write(AdbProtocol.generateConnect().array());
            serve(candidate, "shell:settings get secure android_id", same ? "abcde12345\n" : "00000aaa\n");
            waitFor(connect::isDone);
            if (same) {
              assertSame(connect.get(), AdbTools.current(source));
              assertEquals(next.getLocalPort(), source.adbPort);
            } else {
              assertThrows(java.util.concurrent.ExecutionException.class, () -> connect.get());
              assertFalse(AdbTools.connected(source));
              assertEquals(old.getLocalPort(), source.adbPort);
            }
            assertEquals(1, devices.size());
          }
        }
        WirelessReconnect.forget(source);
        assertFalse(WirelessReconnect.enabled(source));
      }
    }
  }

  @Test public void disconnectedProfileCannotPublishUploadOnSharedSession() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(5000);
      Device a = profile(server.getLocalPort());
      Device b = a.clone("shared");
      devices.add(b);
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, a)) {
        assertSame(AdbTools.current(a), AdbTools.connectADB(b));
        android.net.Uri uri = android.net.Uri.parse("content://documents/sample.txt");
        shadowOf(controller.get().getContentResolver()).registerInputStreamSupplier(uri,
          () -> new java.io.ByteArrayInputStream(new byte[]{1, 2, 3}));
        List<Integer> statuses = new ArrayList<>();
        new DeviceBatch(uri, "sample.txt").submit(DeviceBatch.Action.SEND, new DeviceBatch.Target(b),
          (t, status) -> statuses.add(status));
        serve(peer, "shell:", "ready\n");
        int sync = readRequest(peer, "sync:");
        peer.getOutputStream().write(AdbProtocol.generateOkay(1, sync).array());
        AdbTools.disconnect(b);
        byte[] ack = AdbProtocol.generateSyncHeader("OKAY", 0).array();
        peer.getOutputStream().write(AdbProtocol.generateWrite(1, sync, ack).array());
        // After the sync acknowledgement only cleanup may run on the surviving transport.
        serve(peer, "shell:rm -f ", "");
        waitFor(() -> !statuses.isEmpty());
        assertEquals((Integer)R.string.multi_changed, statuses.get(0));
        assertTrue(AdbTools.connected(a));
      }
    }
  }

  @Test public void existingUploadDestinationIsSkippedBeforeSync() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(3500);
      Device source = profile(server.getLocalPort());
      try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
           Socket peer = connectFirst(controller, server, source)) {
        java.io.ByteArrayInputStream file = new java.io.ByteArrayInputStream(new byte[]{1,2,3});
        java.util.concurrent.FutureTask<Boolean> transfer = new java.util.concurrent.FutureTask<>(() ->
          AdbTools.sendFile(AdbTools.current(source), file, "/sdcard/Download/", "existing file.txt", null, () -> true));
        new Thread(transfer).start();
        serve(peer, "shell:", "exists\n");
        assertFalse(transfer.get(3, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(3, file.available());
        assertThrows(java.io.IOException.class, () -> AdbTools.sendFile(AdbTools.current(source), file, "/", "../bad", null, () -> true));
      }
    }
  }
}
