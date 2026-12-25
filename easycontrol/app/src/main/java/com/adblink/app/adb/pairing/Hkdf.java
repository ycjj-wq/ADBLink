package com.adblink.app.adb.pairing;

import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class Hkdf {

  private static final String HMAC_ALGORITHM = "HmacSHA256";

  private Hkdf() {
  }

  static byte[] derive(byte[] ikm, byte[] salt, byte[] info, int length) throws NoSuchAlgorithmException, InvalidKeyException {
    Mac mac = Mac.getInstance(HMAC_ALGORITHM);
    byte[] actualSalt = salt == null ? new byte[32] : salt;
    mac.init(new SecretKeySpec(actualSalt, HMAC_ALGORITHM));
    byte[] prk = mac.doFinal(ikm);

    byte[] result = new byte[length];
    byte[] previous = new byte[0];
    int offset = 0;
    byte counter = 1;
    while (offset < length) {
      mac.init(new SecretKeySpec(prk, HMAC_ALGORITHM));
      mac.update(previous);
      if (info != null) mac.update(info);
      mac.update(counter++);
      previous = mac.doFinal();
      int toCopy = Math.min(previous.length, length - offset);
      System.arraycopy(previous, 0, result, offset, toCopy);
      offset += toCopy;
    }
    return result;
  }

}
