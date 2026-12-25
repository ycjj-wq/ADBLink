package com.adblink.app.adb;

import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;

import com.adblink.app.adb.pairing.PairingSslUtils;
import com.adblink.app.adb.pairing.X509CertificateGenerator;

/**
 * ADB TLS（无线调试连接端口使用的 STLS）公共入口。
 */
public final class AdbTlsSupport {

  private AdbTlsSupport() {
  }

  public static SSLContext createSslContext(AdbKeyPair keyPair) throws Exception {
    X509Certificate certificate = X509CertificateGenerator.generate(keyPair.getPrivateKey(), "ADBLink");
    return PairingSslUtils.createSslContext(keyPair.getPrivateKey(), certificate);
  }

}
