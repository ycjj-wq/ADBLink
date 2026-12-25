package com.adblink.app.adb.pairing;

import java.security.SecureRandom;

/**
 * 主机端生成的无线调试二维码配对数据。
 *
 * 格式与 Android Studio / AOSP 一致：
 * WIFI:T:ADB;S:<service-name>;P:<pairing-code>;;
 * 其中 S 是被控端扫码后通过 mDNS 广播的临时服务实例名，P 是一次性配对密码。
 */
public final class AdbQrPairingData {

  private static final String SERVICE_PREFIX = "studio-";
  private static final int SERVICE_SUFFIX_LENGTH = 10;
  private static final int PASSWORD_LENGTH = 12;
  private static final String CHAR_SET =
    "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!@#$%^&*()-+*/<>{}";

  public final String serviceName;
  public final String password;
  public final String payload;

  private AdbQrPairingData(String serviceName, String password) {
    this.serviceName = serviceName;
    this.password = password;
    this.payload = "WIFI:T:ADB;S:" + serviceName + ";P:" + password + ";;";
  }

  public static AdbQrPairingData generate() {
    SecureRandom random = new SecureRandom();
    return new AdbQrPairingData(
      SERVICE_PREFIX + randomString(random, SERVICE_SUFFIX_LENGTH),
      randomString(random, PASSWORD_LENGTH)
    );
  }

  private static String randomString(SecureRandom random, int length) {
    StringBuilder builder = new StringBuilder(length);
    for (int i = 0; i < length; i++) {
      builder.append(CHAR_SET.charAt(random.nextInt(CHAR_SET.length())));
    }
    return builder.toString();
  }
}
