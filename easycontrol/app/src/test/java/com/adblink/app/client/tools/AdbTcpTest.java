package com.adblink.app.client.tools;

import com.adblink.app.entity.Device;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

public class AdbTcpTest {
  @Test public void wirelessAndEthernetOnly() {
    String info = "1: lo    inet 127.0.0.1/8\n2: rmnet0 inet 10.1.1.4/8\n"
      + "3: tun0 inet 10.10.1.1/24\n4: eth0@if3    inet 192.168.3.8/24\n";
    assertEquals("192.168.3.8", AdbTcp.lanAddress(info));
    assertEquals("192.168.3.9", AdbTcp.lanAddress(info + "5: wlan0    inet 192.168.3.9/24 scope global wlan0\r\n"));
    assertEquals("10.0.0.2", AdbTcp.lanAddress("wifi=10.0.0.2\r\n"));
    assertNull(AdbTcp.lanAddress("1: tun0 inet 10.0.0.1/24\nwifi=192.168.256.9"));
    assertNull(AdbTcp.lanAddress("wifi=127.0.0.1"));
  }

  @Test public void routeFallbackPrefersWifiOverStaleDhcp() {
    String info = "10.0.0.0/8 dev rmnet0 scope link src 10.1.1.2\n"
      + "192.168.3.0/24 dev wlan0 proto kernel scope link src 192.168.3.23\nwifi=192.168.3.99";
    assertEquals("192.168.3.23", AdbTcp.lanAddress(info));
  }

  @Test public void profilesStaySeparateAndDoNotDuplicateAutoStart() {
    Device usb = new Device("phone", Device.TYPE_LINK);
    usb.address = usb.uuid;
    usb.name = "Pixel";
    usb.maxFps = 30;
    usb.connectOnStart = true;
    Device tcp = AdbTcp.profile(usb, "192.168.1.8");
    assertNotEquals(usb.uuid, tcp.uuid);
    assertTrue(usb.isLinkDevice());
    assertTrue(tcp.isNetworkDevice());
    assertTrue(usb.connectOnStart);
    assertFalse(tcp.connectOnStart);
    assertEquals(30, tcp.maxFps);
    assertEquals(5555, tcp.adbPort);
    Device tls = tcp.clone("paired");
    tls.adbPort = 39123;
    assertSame(tcp, AdbTcp.existing(Arrays.asList(usb, tls, tcp), tcp.address));
    assertNull(AdbTcp.existing(Arrays.asList(usb, tls), tcp.address));
  }

  @Test public void copiedEndpointsUseBracketsForIpv6() {
    assertEquals("192.168.1.8:5555", AdbTcp.endpoint("192.168.1.8"));
    assertEquals("[fd00::1]:5555", AdbTcp.endpoint("fd00::1"));
    assertEquals("[fd00::1]:5555", AdbTcp.endpoint("[fd00::1]"));
  }
}
