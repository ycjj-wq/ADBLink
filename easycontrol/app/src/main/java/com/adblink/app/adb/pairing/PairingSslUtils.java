package com.adblink.app.adb.pairing;

import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.Provider;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;

import javax.crypto.Cipher;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;

import org.conscrypt.Conscrypt;
import org.conscrypt.OpenSSLProvider;

/**
 * TLS 工具：自签证书客户端、TLS 1.3、导出密钥材料与 AES-GCM。
 * 参考 libadb-android 的 SslUtils / PairingConnectionCtx。
 */
public final class PairingSslUtils {

  private static volatile Provider conscryptProvider;

  private PairingSslUtils() {
  }

  public static SSLContext createSslContext(PrivateKey privateKey, X509Certificate certificate) throws NoSuchAlgorithmException, KeyManagementException {
    SSLContext sslContext = SSLContext.getInstance("TLSv1.3", getConscryptProvider());
    sslContext.init(new KeyManager[]{createKeyManager(privateKey, certificate)}, new X509TrustManager[]{createTrustManager()}, new SecureRandom());
    return sslContext;
  }

  static byte[] exportKeyingMaterial(SSLSocket sslSocket, String label, byte[] context, int length) throws SSLException {
    return Conscrypt.exportKeyingMaterial(sslSocket, label, context, length);
  }

  static Cipher createGcmCipher() throws Exception {
    return Cipher.getInstance("AES/GCM/NoPadding", getConscryptProvider());
  }

  private static Provider getConscryptProvider() {
    if (conscryptProvider == null) conscryptProvider = new OpenSSLProvider();
    return conscryptProvider;
  }

  private static KeyManager createKeyManager(PrivateKey privateKey, X509Certificate certificate) {
    return new X509ExtendedKeyManager() {
      private final String alias = "adblink";

      @Override
      public String[] getClientAliases(String keyType, Principal[] issuers) {
        return null;
      }

      @Override
      public String chooseClientAlias(String[] keyTypes, Principal[] issuers, java.net.Socket socket) {
        for (String keyType : keyTypes) if ("RSA".equals(keyType)) return alias;
        return null;
      }

      @Override
      public String[] getServerAliases(String keyType, Principal[] issuers) {
        return null;
      }

      @Override
      public String chooseServerAlias(String keyType, Principal[] issuers, java.net.Socket socket) {
        return null;
      }

      @Override
      public X509Certificate[] getCertificateChain(String alias) {
        return this.alias.equals(alias) ? new X509Certificate[]{certificate} : null;
      }

      @Override
      public PrivateKey getPrivateKey(String alias) {
        return this.alias.equals(alias) ? privateKey : null;
      }
    };
  }

  private static X509TrustManager createTrustManager() {
    return new X509TrustManager() {
      @Override
      public void checkClientTrusted(X509Certificate[] chain, String authType) {
      }

      @Override
      public void checkServerTrusted(X509Certificate[] chain, String authType) {
      }

      @Override
      public X509Certificate[] getAcceptedIssuers() {
        return new X509Certificate[0];
      }
    };
  }

}
