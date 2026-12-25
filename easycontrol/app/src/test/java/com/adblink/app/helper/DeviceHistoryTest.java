package com.adblink.app.helper;

import com.adblink.app.entity.Device;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class DeviceHistoryTest {
  private final Device wifi = new Device("phone", Device.TYPE_NETWORK);
  private final Device tablet = new Device("tablet", Device.TYPE_NETWORK);
  private final Device usb = new Device("serial", Device.TYPE_LINK);
  private final List<Device> profiles = Arrays.asList(wifi, tablet, usb);
  private final Map<String, Object> times = new HashMap<>();

  public DeviceHistoryTest() {
    wifi.name = tablet.name = "Android";
    usb.address = usb.uuid;
    usb.connectOnStart = true;
  }

  private DeviceHistory snapshot(boolean attached, boolean recentFirst) {
    Set<String> serials = attached ? Collections.singleton(usb.uuid) : Collections.emptySet();
    return new DeviceHistory(profiles, times, serials, recentFirst);
  }

  @Test public void disconnectedUsbRemainsInHistoryButIsNotAToolOrAutostartTarget() {
    times.put(usb.uuid, 500L);
    DeviceHistory history = snapshot(false, true);
    assertEquals(3, history.saved.size());
    assertSame(usb, history.saved.get(0).device);
    assertFalse(history.saved.get(0).available);
    assertNull(history.target(usb.uuid));
    assertEquals(Arrays.asList(wifi, tablet), history.targets);
  }

  @Test public void reattachingUsbRestoresSameProfileAndTimestampWithoutDuplicates() {
    times.put(usb.uuid, 300L);
    DeviceHistory attached = snapshot(true, true);
    assertSame(usb, attached.target(usb.uuid));
    assertNull(snapshot(false, true).target(usb.uuid));
    DeviceHistory restored = snapshot(true, true);
    assertEquals(3, restored.saved.size());
    assertSame(usb, restored.target(usb.uuid));
    assertEquals(300L, restored.saved.get(0).lastUsed);
  }

  @Test public void moreRecentWirelessConnectionOutranksUsb() {
    times.put(usb.uuid, 300L);
    times.put(tablet.uuid, 500L);
    DeviceHistory history = snapshot(true, true);
    assertEquals(Arrays.asList(tablet, usb, wifi), history.targets);
    assertSame(tablet, history.saved.get(0).device);
  }

  @Test public void newSnapshotReordersWithoutChangingTheSelectedIdentity() {
    times.put(tablet.uuid, 200L);
    DeviceHistory before = snapshot(false, true);
    times.put(wifi.uuid, 400L);
    DeviceHistory after = snapshot(false, true);
    assertSame(tablet, before.targets.get(0));
    assertSame(wifi, after.targets.get(0));
    assertSame(tablet, after.target(tablet.uuid));
    assertEquals(0L, before.saved.get(1).lastUsed);
  }

  @Test public void disabledSortKeepsSaveOrderAndLastUsedValues() {
    times.put(usb.uuid, 500L);
    times.put(tablet.uuid, 300L);
    DeviceHistory history = snapshot(true, false);
    assertEquals(profiles, history.targets);
    assertEquals(500L, history.saved.get(2).lastUsed);
  }

  @Test public void staleTimestampsDoNotResurrectDeletedDevicesOrTransferToSameName() {
    times.put(wifi.uuid, 400L);
    DeviceHistory history = new DeviceHistory(Collections.singletonList(tablet), times, Collections.emptySet(), true);
    assertNull(history.target(wifi.uuid));
    assertEquals(1, history.saved.size());
    assertEquals(0L, history.saved.get(0).lastUsed);
  }

  @Test public void generatedNetworkNamesShowAddressWithoutChangingSavedName() {
    wifi.name = wifi.uuid;
    wifi.address = "192.168.1.10";
    assertEquals(wifi.address, snapshot(false, true).label(wifi));
    assertEquals(wifi.uuid, wifi.name);
  }

  @Test public void duplicateNamesShowTheEndpointAndDistinctPorts() {
    wifi.address = tablet.address = "192.168.1.10";
    tablet.adbPort = 43210;
    DeviceHistory history = snapshot(true, true);
    assertEquals("Android · 192.168.1.10 · 5555", history.label(wifi));
    assertEquals("Android · 192.168.1.10 · 43210", history.label(tablet));
    assertEquals(usb.name, history.label(usb));
  }

  @Test public void labelTracksRenamesAndUnpluggedUsbWithoutChangingIdentity() {
    usb.name = tablet.name;
    DeviceHistory history = snapshot(false, true);
    assertEquals("Android · USB · serial", history.label(usb));
    times.put(usb.uuid, 123L);
    usb.name = "My phone";
    DeviceHistory renamed = snapshot(true, true);
    assertEquals("My phone", renamed.label(usb));
    assertEquals(123L, renamed.saved.get(0).lastUsed);
    assertSame(usb, renamed.target("serial"));
  }

  @Test public void temporaryAppSessionIsNotAPersistentDevice() {
    Device temp = wifi.clone("separate-window");
    temp.name = "----";
    times.put(temp.uuid, 999L);
    DeviceHistory history = new DeviceHistory(Collections.singletonList(temp), times, Collections.emptySet(), true);
    assertTrue(history.saved.isEmpty());
    assertTrue(history.targets.isEmpty());
  }

  @Test public void tiedAndInvalidTimesKeepStableOrder() {
    times.put(wifi.uuid, 123L);
    times.put(tablet.uuid, 123L);
    times.put(usb.uuid, "unknown");
    DeviceHistory history = snapshot(true, true);
    assertEquals(profiles, history.targets);
    assertEquals(0L, history.saved.get(2).lastUsed);
  }
}
