package com.adblink.app.adb.pairing;

import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;

import com.adblink.app.adb.AdbKeyPair;
import com.adblink.app.entity.AppData;

/**
 * 无线调试“配对码配对”入口：配好后即可用本应用直接连接无线调试显示的 ADB 端口。
 */
public class AdbWirelessPairer {

  private AdbWirelessPairer() {
  }

  public static void pair(String host, int pairingPort, String pairingCode) throws Exception {
    if (pairingPort <= 0 || pairingPort > 65535) throw new IllegalArgumentException("配对端口无效");
    if (pairingCode == null || pairingCode.trim().length() < 6 || pairingCode.trim().length() > 64) {
      throw new IllegalArgumentException("配对码长度无效");
    }
    AdbKeyPair keyPair = AppData.keyPair;
    if (keyPair == null) throw new IllegalStateException("ADB 密钥不存在");

    X509Certificate certificate = X509CertificateGenerator.generate(keyPair.getPrivateKey(), "ADBLink");
    try (PairingConnection connection = new PairingConnection(host, pairingPort,
      pairingCode.trim().getBytes(StandardCharsets.UTF_8), keyPair.getPrivateKey(), certificate,
      keyPair.publicKeyBytes)) {
      connection.start();
    }
  }

}
