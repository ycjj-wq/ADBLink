package com.adblink.app.adb.pairing;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import io.github.muntashirakon.crypto.spake2.Spake2Context;
import io.github.muntashirakon.crypto.spake2.Spake2Role;

/**
 * 配对认证：SPAKE2 + HKDF-SHA256 + AES-128-GCM。
 * 协议常量与流程参考 AOSP pairing_auth 以及 libadb-android 的 PairingAuthCtx。
 */
final class PairingAuth {

  private static final byte[] CLIENT_NAME = "adb pair client\u0000".getBytes(StandardCharsets.UTF_8);
  private static final byte[] SERVER_NAME = "adb pair server\u0000".getBytes(StandardCharsets.UTF_8);
  private static final byte[] INFO = "adb pairing_auth aes-128-gcm key".getBytes(StandardCharsets.UTF_8);

  private static final int HKDF_KEY_LENGTH = 128 / 8;
  private static final int GCM_IV_LENGTH = 12;
  private static final int GCM_TAG_BITS = 128;

  private final Spake2Context spake2Context;
  private final byte[] message;
  private final byte[] secretKey = new byte[HKDF_KEY_LENGTH];
  private long encryptionIv;
  private long decryptionIv;
  private boolean destroyed;

  static PairingAuth createAlice(byte[] password) {
    Spake2Context context = new Spake2Context(Spake2Role.Alice, CLIENT_NAME, SERVER_NAME);
    try {
      return new PairingAuth(context, password);
    } catch (IllegalArgumentException | IllegalStateException e) {
      return null;
    }
  }

  private PairingAuth(Spake2Context spake2Context, byte[] password) {
    this.spake2Context = spake2Context;
    this.message = spake2Context.generateMessage(password);
  }

  byte[] getMessage() {
    return message;
  }

  boolean initCipher(byte[] theirMessage) {
    if (destroyed) return false;
    byte[] keyMaterial = null;
    try {
      keyMaterial = spake2Context.processMessage(theirMessage);
      if (keyMaterial == null) return false;
      byte[] key = Hkdf.derive(keyMaterial, null, INFO, secretKey.length);
      System.arraycopy(key, 0, secretKey, 0, secretKey.length);
      Arrays.fill(key, (byte) 0);
      Arrays.fill(keyMaterial, (byte) 0);
      return true;
    } catch (Exception e) {
      if (keyMaterial != null) Arrays.fill(keyMaterial, (byte) 0);
      return false;
    }
  }

  byte[] encrypt(byte[] in) {
    return encryptDecrypt(true, in, createIv(encryptionIv++));
  }

  byte[] decrypt(byte[] in) {
    return encryptDecrypt(false, in, createIv(decryptionIv++));
  }

  void destroy() {
    if (destroyed) return;
    destroyed = true;
    Arrays.fill(secretKey, (byte) 0);
    spake2Context.destroy();
  }

  private byte[] encryptDecrypt(boolean forEncryption, byte[] in, byte[] iv) {
    if (destroyed) return null;
    try {
      Cipher cipher = PairingSslUtils.createGcmCipher();
      cipher.init(forEncryption ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
        new SecretKeySpec(secretKey, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
      return cipher.doFinal(in);
    } catch (Exception e) {
      return null;
    }
  }

  private static byte[] createIv(long counter) {
    return ByteBuffer.allocate(GCM_IV_LENGTH).order(ByteOrder.LITTLE_ENDIAN).putLong(counter).array();
  }

}
