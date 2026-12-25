package com.adblink.app.client.tools;

import com.adblink.app.adb.Adb;
import com.adblink.app.entity.Device;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/** One transport per endpoint, but only profiles that joined it can use its tools. */
final class AdbSessions {
  private static final class Session {
    final Set<String> profiles = new HashSet<>();
    final FutureTask<Adb> opening;
    Adb adb;

    Session(Callable<Adb> factory) {
      opening = new FutureTask<>(factory);
    }
  }

  private final Map<String, Session> sessions = new HashMap<>();
  private final Runnable changed;

  AdbSessions(Runnable changed) {
    this.changed = changed;
  }

  static String endpoint(Device device) {
    return device.isLinkDevice() ? "usb/" + device.address : "tcp/" + device.address + "/" + device.adbPort;
  }

  synchronized Adb current(Device device) {
    Session session = sessions.get(endpoint(device));
    if (session == null || session.adb == null || session.adb.isClosed()) return null;
    return session.profiles.contains(device.uuid) || device.isTempDevice() ? session.adb : null;
  }

  synchronized boolean connecting(Device device) {
    Session session = sessions.get(endpoint(device));
    return session != null && session.adb == null && session.profiles.contains(device.uuid);
  }

  Adb connect(Device device, Callable<Adb> factory) throws Exception {
    String key = endpoint(device);
    Session session;
    synchronized (this) {
      Adb existing = current(device);
      if (existing != null) return existing;
      if (device.isTempDevice()) throw new IOException("Parent ADB session closed");
      session = sessions.get(key);
      if (session == null || (session.adb != null && session.adb.isClosed())) {
        session = new Session(factory);
        sessions.put(key, session);
      }
      session.profiles.add(device.uuid);
    }
    changed.run();
    // Concurrent launches share the handshake without blocking UI state queries.
    session.opening.run();
    Adb adb;
    try {
      adb = session.opening.get();
    } catch (ExecutionException failed) {
      remove(key, session);
      throw new IOException("ADB connection failed", failed.getCause());
    }
    boolean abandoned;
    boolean joined;
    synchronized (this) {
      abandoned = sessions.get(key) != session;
      joined = !abandoned && session.profiles.contains(device.uuid);
      if (!abandoned && session.adb == null) {
        session.adb = adb;
        Session owner = session;
        adb.onClosed(() -> remove(key, owner));
      }
    }
    if (abandoned) adb.close();
    changed.run();
    if (!joined || adb.isClosed()) throw new IOException("ADB session closed");
    return adb;
  }

  private void remove(String key, Session owner) {
    synchronized (this) {
      if (sessions.get(key) != owner) return;
      sessions.remove(key);
    }
    changed.run();
  }

  // Never open a replacement connection between the identity check and the handoff.
  boolean attachVerified(Device probe, Adb verified, Device saved) {
    synchronized (this) {
      if (verified == null || current(probe) != verified || !endpoint(probe).equals(endpoint(saved))) return false;
      sessions.get(endpoint(probe)).profiles.add(saved.uuid);
    }
    changed.run();
    return true;
  }

  void disconnect(Device device) {
    Adb closing = null;
    synchronized (this) {
      String key = endpoint(device);
      Session session = sessions.get(key);
      if (session == null || !session.profiles.remove(device.uuid)) return;
      if (session.profiles.isEmpty()) {
        sessions.remove(key);
        closing = session.adb;
      }
    }
    changed.run();
    if (closing != null) new Thread(closing::close, "adb-disconnect").start();
  }
}
