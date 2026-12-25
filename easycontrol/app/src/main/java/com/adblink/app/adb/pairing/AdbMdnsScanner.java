package com.adblink.app.adb.pairing;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Android 无线调试 mDNS 服务发现。
 *
 * - _adb-tls-pairing._tcp：二维码配对时被控端临时广播的配对服务
 * - _adb-tls-connect._tcp：无线调试开启后广播的 ADB 连接服务
 */
public final class AdbMdnsScanner {

  public static final String SERVICE_TYPE_PAIRING = "_adb-tls-pairing._tcp.";
  public static final String SERVICE_TYPE_CONNECT = "_adb-tls-connect._tcp.";

  public interface Listener {
    void onServiceFound(String serviceName, String host, int port);

    void onTimeout();

    void onError(String message);
  }

  private final NsdManager nsdManager;
  private final WifiManager wifiManager;
  private final Handler mainHandler = new Handler(Looper.getMainLooper());
  private final Set<String> seenServices = new HashSet<>();
  private final Set<String> resolvedServices = new HashSet<>();
  private final Set<Object> serviceInfoCallbacks = new CopyOnWriteArraySet<>();

  private MulticastLockGuard multicastLock;
  private NsdManager.DiscoveryListener discoveryListener;
  private Listener listener;
  private String serviceType;
  private String expectedServiceName;
  private boolean onlyExpected;
  private boolean stopped = true;

  private final Runnable timeoutRunnable = () -> {
    stop();
    Listener currentListener = listener;
    if (currentListener != null) currentListener.onTimeout();
  };

  public AdbMdnsScanner(Context context) {
    Context appContext = context.getApplicationContext();
    nsdManager = (NsdManager) appContext.getSystemService(Context.NSD_SERVICE);
    wifiManager = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
  }

  public void startPairing(String expectedServiceName, Listener listener, long timeoutMs) {
    start(SERVICE_TYPE_PAIRING, expectedServiceName, true, listener, timeoutMs);
  }

  public void startConnect(Listener listener, long timeoutMs) {
    start(SERVICE_TYPE_CONNECT, null, false, listener, timeoutMs);
  }

  public void stop() {
    stopped = true;
    mainHandler.removeCallbacks(timeoutRunnable);
    NsdManager.DiscoveryListener currentListener = discoveryListener;
    discoveryListener = null;
    if (currentListener != null && nsdManager != null) {
      try {
        nsdManager.stopServiceDiscovery(currentListener);
      } catch (IllegalArgumentException ignored) {
      }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && nsdManager != null) {
      for (Object callback : serviceInfoCallbacks) {
        try {
          nsdManager.unregisterServiceInfoCallback((NsdManager.ServiceInfoCallback) callback);
        } catch (Exception ignored) {
        }
      }
    }
    serviceInfoCallbacks.clear();
    releaseMulticastLock();
  }

  private void start(String type, String expectedName, boolean onlyMatch, Listener newListener, long timeoutMs) {
    stop();
    seenServices.clear();
    resolvedServices.clear();
    serviceType = type;
    expectedServiceName = expectedName;
    onlyExpected = onlyMatch;
    listener = newListener;
    stopped = false;

    acquireMulticastLock();
    discoveryListener = new NsdManager.DiscoveryListener() {
      @Override
      public void onDiscoveryStarted(String serviceTypeName) {
      }

      @Override
      public void onServiceFound(NsdServiceInfo serviceInfo) {
        handleServiceFound(serviceInfo);
      }

      @Override
      public void onServiceLost(NsdServiceInfo serviceInfo) {
      }

      @Override
      public void onDiscoveryStopped(String serviceTypeName) {
      }

      @Override
      public void onStartDiscoveryFailed(String serviceTypeName, int errorCode) {
        postError("mDNS 服务发现启动失败：" + errorCode);
      }

      @Override
      public void onStopDiscoveryFailed(String serviceTypeName, int errorCode) {
      }
    };

    try {
      nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener);
      mainHandler.postDelayed(timeoutRunnable, timeoutMs);
    } catch (Exception e) {
      postError("mDNS 服务发现异常：" + e);
    }
  }

  private void handleServiceFound(NsdServiceInfo serviceInfo) {
    if (stopped || listener == null) return;
    String serviceName = serviceInfo.getServiceName();
    if (serviceName == null || serviceName.isEmpty()) return;
    if (onlyExpected && !Objects.equals(serviceName, expectedServiceName)) return;
    if (!seenServices.add(serviceName)) return;

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      registerServiceInfoCallback(serviceInfo);
    } else {
      resolveLegacy(serviceInfo);
    }
  }

  @SuppressLint("NewApi")
  private void registerServiceInfoCallback(NsdServiceInfo serviceInfo) {
    final NsdManager.ServiceInfoCallback callback = new NsdManager.ServiceInfoCallback() {
      @Override
      public void onServiceInfoCallbackRegistrationFailed(int errorCode) {
        serviceInfoCallbacks.remove(this);
        resolveLegacy(serviceInfo);
      }

      @Override
      public void onServiceUpdated(NsdServiceInfo updatedServiceInfo) {
        handleResolved(updatedServiceInfo);
      }

      @Override
      public void onServiceLost() {
      }

      @Override
      public void onServiceInfoCallbackUnregistered() {
      }
    };
    serviceInfoCallbacks.add(callback);
    try {
      nsdManager.registerServiceInfoCallback(serviceInfo, command -> command.run(), callback);
    } catch (Exception ignored) {
      serviceInfoCallbacks.remove(callback);
      resolveLegacy(serviceInfo);
    }
  }

  private void resolveLegacy(final NsdServiceInfo serviceInfo) {
    try {
      nsdManager.resolveService(serviceInfo, new NsdManager.ResolveListener() {
        @Override
        public void onResolveFailed(NsdServiceInfo info, int errorCode) {
          // 服务刚消失或 resolve 冲突时忽略，等待后续 mDNS 通告
        }

        @Override
        public void onServiceResolved(NsdServiceInfo resolvedInfo) {
          handleResolved(resolvedInfo);
        }
      });
    } catch (Exception ignored) {
      // resolve 冲突/服务消失时忽略，等待后续 mDNS 通告
    }
  }

  private void handleResolved(NsdServiceInfo resolvedInfo) {
    if (stopped) return;
    String serviceName = resolvedInfo.getServiceName();
    if (serviceName == null || serviceName.isEmpty()) return;
    String host = null;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      if (resolvedInfo.getHostAddresses() != null && !resolvedInfo.getHostAddresses().isEmpty()) {
        host = resolvedInfo.getHostAddresses().get(0).getHostAddress();
      }
    }
    if (host == null && resolvedInfo.getHost() != null) {
      host = resolvedInfo.getHost().getHostAddress();
    }
    int port = resolvedInfo.getPort();
    if (host == null || host.isEmpty() || port <= 0) return;
    String key = serviceName + "|" + host + "|" + port;
    if (!resolvedServices.add(key)) return;
    final String finalHost = host;
    mainHandler.post(() -> {
      if (!stopped && listener != null) {
        listener.onServiceFound(serviceName, finalHost, port);
      }
    });
  }

  private void postError(String message) {
    Listener errorListener = listener;
    stop();
    mainHandler.post(() -> {
      if (errorListener != null) errorListener.onError(message);
    });
  }

  private void acquireMulticastLock() {
    try {
      if (wifiManager != null) {
        WifiManager.MulticastLock lock = wifiManager.createMulticastLock("adblink_adb_mdns");
        lock.setReferenceCounted(false);
        lock.acquire();
        multicastLock = new MulticastLockGuard(lock);
      }
    } catch (Exception ignored) {
      // 部分 ROM 不允许组播锁时，NsdManager 仍可尽力发现
    }
  }

  private void releaseMulticastLock() {
    if (multicastLock != null) {
      multicastLock.release();
      multicastLock = null;
    }
  }

  private static final class MulticastLockGuard {
    private final WifiManager.MulticastLock lock;

    MulticastLockGuard(WifiManager.MulticastLock lock) {
      this.lock = lock;
    }

    void release() {
      try {
        if (lock.isHeld()) lock.release();
      } catch (Exception ignored) {
      }
    }
  }
}
