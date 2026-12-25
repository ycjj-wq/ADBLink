package com.adblink.app.client.tools;

import com.adblink.app.adb.Adb;
import com.adblink.app.adb.AdbProtocol;
import com.adblink.app.entity.Device;

import org.junit.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class AdbSessionsTest {
  private final AtomicInteger events = new AtomicInteger();
  private final AdbSessions sessions = new AdbSessions(events::incrementAndGet);

  private static Device profile(String uuid, int port) {
    Device device = new Device(uuid, Device.TYPE_NETWORK);
    device.name = "Android";
    device.address = "127.0.0.1";
    device.adbPort = port;
    return device;
  }

  private static final class Peer implements AutoCloseable {
    final ServerSocket server;
    final Socket socket;
    final Adb adb;

    Peer() throws Exception {
      server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
      server.setSoTimeout(2000);
      FutureTask<Adb> opening = new FutureTask<>(() -> new Adb("127.0.0.1", server.getLocalPort(), null));
      new Thread(opening).start();
      socket = server.accept();
      socket.getOutputStream().write(AdbProtocol.generateConnect().array());
      adb = opening.get(2, TimeUnit.SECONDS);
    }

    @Override public void close() throws Exception {
      adb.close();
      socket.close();
      server.close();
    }
  }

  @Test public void savedProfileAndUnauthorizedAttemptStayOffline() {
    Device device = profile("one", 5555);
    assertNull(sessions.current(device));
    assertThrows(IOException.class, () -> sessions.connect(device, () -> {
      assertTrue(sessions.connecting(device));
      assertNull(sessions.current(device));
      throw new IOException("authorization declined");
    }));
    assertFalse(sessions.connecting(device));
    assertNull(sessions.current(device));
    assertEquals(2, events.get());
  }

  @Test(timeout = 8000) public void peerClosingOnlyHidesItsOwnTools() throws Exception {
    Device a = profile("one", 5555);
    Device b = profile("two", 5556);
    try (Peer first = new Peer(); Peer second = new Peer()) {
      sessions.connect(a, () -> first.adb);
      sessions.connect(b, () -> second.adb);
      int before = events.get();
      first.socket.close();
      while (events.get() == before) Thread.sleep(5);
      assertNull(sessions.current(a));
      assertSame(second.adb, sessions.current(b));
      assertNull(sessions.current(profile("two", 5560)));
    }
  }

  @Test(timeout = 8000) public void sameEndpointDoesNotActivateAnUnselectedProfile() throws Exception {
    Device a = profile("one", 5555);
    Device b = profile("two", 5555);
    try (Peer first = new Peer()) {
      sessions.connect(a, () -> first.adb);
      assertNull(sessions.current(b));
      assertSame(first.adb, sessions.connect(b, () -> { throw new AssertionError("duplicate socket"); }));
      sessions.disconnect(a);
      assertNull(sessions.current(a));
      assertSame(first.adb, sessions.current(b));
      sessions.disconnect(b);
      assertNull(sessions.current(b));
    }
  }

  @Test(timeout = 8000) public void detachedWhileOpeningCannotReplaceNewSession() throws Exception {
    Device usb = new Device("serial", Device.TYPE_LINK);
    usb.address = usb.uuid;
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch resume = new CountDownLatch(1);
    try (Peer first = new Peer(); Peer second = new Peer()) {
      FutureTask<Adb> old = new FutureTask<>(() -> sessions.connect(usb, () -> {
        started.countDown();
        resume.await(2, TimeUnit.SECONDS);
        return first.adb;
      }));
      new Thread(old).start();
      assertTrue(started.await(2, TimeUnit.SECONDS));
      sessions.disconnect(usb);
      sessions.connect(usb, () -> second.adb);
      resume.countDown();
      assertThrows(ExecutionException.class, old::get);
      assertTrue(first.adb.isClosed());
      assertSame(second.adb, sessions.current(usb));
    }
  }
}
