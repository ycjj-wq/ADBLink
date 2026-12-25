package com.adblink.app.adb.pairing;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 生成 TLS 配对握手使用的自签名 X.509 证书（用现有 ADB RSA 私钥签发）。
 */
public final class X509CertificateGenerator {

  private static final String RSA_OID = "1.2.840.113549.1.1.1";
  private static final String SHA256_WITH_RSA_OID = "1.2.840.113549.1.1.11";
  private static final String BASIC_CONSTRAINTS_OID = "2.5.29.19";
  private static final String COMMON_NAME_OID = "2.5.4.3";

  private X509CertificateGenerator() {
  }

  public static X509Certificate generate(PrivateKey privateKey, String commonName) throws Exception {
    if (!(privateKey instanceof RSAPrivateCrtKey)) {
      throw new IllegalArgumentException("ADB 配对要求 RSA 私钥");
    }
    RSAPrivateCrtKey rsaPrivateKey = (RSAPrivateCrtKey) privateKey;
    KeyFactory keyFactory = KeyFactory.getInstance("RSA");
    RSAPublicKey publicKey = (RSAPublicKey) keyFactory.generatePublic(
      new RSAPublicKeySpec(rsaPrivateKey.getModulus(), rsaPrivateKey.getPublicExponent()));

    long now = System.currentTimeMillis();
    Date notBefore = new Date(now - 60_000);
    Date notAfter = new Date(now + 365L * 24 * 60 * 60 * 1000);

    byte[] tbsCertificate = tbsCertificate(publicKey, commonName, notBefore, notAfter);
    Signature signature = Signature.getInstance("SHA256withRSA");
    signature.initSign(privateKey);
    signature.update(tbsCertificate);
    byte[] signed = signature.sign();

    byte[] certificate = derSequence(tbsCertificate, algorithmIdentifier(SHA256_WITH_RSA_OID), bitString(signed));
    CertificateFactory certificateFactory = CertificateFactory.getInstance("X.509");
    return (X509Certificate) certificateFactory.generateCertificate(new ByteArrayInputStream(certificate));
  }

  private static byte[] tbsCertificate(RSAPublicKey publicKey, String commonName, Date notBefore, Date notAfter) {
    byte[] version = tagged(0, derInteger(BigInteger.valueOf(2)), true);
    byte[] serialNumber = derInteger(new BigInteger(160, new SecureRandom()).abs());
    byte[] signature = algorithmIdentifier(SHA256_WITH_RSA_OID);
    byte[] issuer = name(commonName);
    byte[] validity = derSequence(utcTime(notBefore), utcTime(notAfter));
    byte[] subject = name(commonName);
    byte[] rsaPublicKey = derSequence(derInteger(publicKey.getModulus()), derInteger(publicKey.getPublicExponent()));
    byte[] subjectPublicKeyInfo = derSequence(algorithmIdentifier(RSA_OID), bitString(rsaPublicKey));
    byte[] extensions = tagged(3, derSequence(derSequence(derOid(BASIC_CONSTRAINTS_OID),
      derOctetString(derSequence()))), true);
    return derSequence(version, serialNumber, signature, issuer, validity, subject, subjectPublicKeyInfo, extensions);
  }

  private static byte[] name(String commonName) {
    byte[] attribute = derSequence(derOid(COMMON_NAME_OID), derUtf8String(commonName));
    return derSequence(derSet(attribute));
  }

  private static byte[] algorithmIdentifier(String oid) {
    return derSequence(derOid(oid), derNull());
  }

  private static byte[] utcTime(Date date) {
    SimpleDateFormat format = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US);
    format.setTimeZone(TimeZone.getTimeZone("UTC"));
    return der(0x17, format.format(date).getBytes(StandardCharsets.US_ASCII));
  }

  private static byte[] derSequence(byte[]... items) {
    return der(0x30, concat(items));
  }

  private static byte[] derSet(byte[]... items) {
    return der(0x31, concat(items));
  }

  private static byte[] derInteger(BigInteger value) {
    return der(0x02, value.toByteArray());
  }

  private static byte[] derNull() {
    return new byte[]{0x05, 0x00};
  }

  private static byte[] derOid(String oid) {
    String[] parts = oid.split("\\.");
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    int first = Integer.parseInt(parts[0]) * 40 + Integer.parseInt(parts[1]);
    output.write(first);
    for (int i = 2; i < parts.length; i++) writeBase128(output, Long.parseLong(parts[i]));
    return der(0x06, output.toByteArray());
  }

  private static void writeBase128(ByteArrayOutputStream output, long value) {
    if (value < 0x80) {
      output.write((int) value);
      return;
    }
    byte[] reversed = new byte[10];
    int length = 0;
    while (value > 0) {
      reversed[length++] = (byte) (value & 0x7f);
      value >>>= 7;
    }
    for (int i = length - 1; i >= 0; i--) {
      output.write((i == 0 ? 0 : 0x80) | reversed[i]);
    }
  }

  private static byte[] derUtf8String(String value) {
    return der(0x0c, value.getBytes(StandardCharsets.UTF_8));
  }

  private static byte[] bitString(byte[] data) {
    byte[] content = new byte[data.length + 1];
    content[0] = 0;
    System.arraycopy(data, 0, content, 1, data.length);
    return der(0x03, content);
  }

  private static byte[] derOctetString(byte[]... items) {
    return der(0x04, concat(items));
  }

  private static byte[] tagged(int tagNumber, byte[] content, boolean constructed) {
    int tag = 0x80 | tagNumber | (constructed ? 0x20 : 0);
    return der(tag, content);
  }

  private static byte[] der(int tag, byte[] content) {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    output.write(tag);
    writeLength(output, content.length);
    output.write(content, 0, content.length);
    return output.toByteArray();
  }

  private static void writeLength(ByteArrayOutputStream output, int length) {
    if (length < 0x80) {
      output.write(length);
      return;
    }
    int bytes = 0;
    int value = length;
    while (value > 0) {
      bytes++;
      value >>>= 8;
    }
    output.write(0x80 | bytes);
    for (int i = bytes - 1; i >= 0; i--) output.write((length >>> (i * 8)) & 0xff);
  }

  private static byte[] concat(byte[]... items) {
    int length = 0;
    for (byte[] item : items) length += item.length;
    byte[] result = new byte[length];
    int offset = 0;
    for (byte[] item : items) {
      System.arraycopy(item, 0, result, offset, item.length);
      offset += item.length;
    }
    return result;
  }

}
