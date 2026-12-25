package com.adblink.app.adb.pairing;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Arrays;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * ADB 无线调试配对客户端，协议与 Android adbd 的 pairing_connection 一致。
 */
public final class PairingConnection implements Closeable {

  private static final String EXPORTED_KEY_LABEL = "adb-label\u0000";
  private static final int EXPORT_KEY_SIZE = 64;

  private static final int CONNECT_TIMEOUT_MILLIS = 10_000;
  private static final int READ_TIMEOUT_MILLIS = 15_000;

  private final String host;
  private final int port;
  private final byte[] password;
  private final byte[] peerInfo;
  private final PrivateKey privateKey;
  private final X509Certificate certificate;

  private DataInputStream inputStream;
  private DataOutputStream outputStream;
  private PairingAuth pairingAuth;
  private SSLSocket sslSocket;
  private boolean closed;

  public PairingConnection(String host, int port, byte[] password, PrivateKey privateKey,
                           X509Certificate certificate, byte[] adbPublicKeyWithName) {
    this.host = host;
    this.port = port;
    this.password = password;
    this.privateKey = privateKey;
    this.certificate = certificate;
    this.peerInfo = new byte[PeerInfo.MAX_PEER_INFO_SIZE];
    this.peerInfo[0] = PeerInfo.TYPE_ADB_RSA_PUB_KEY;
    if (adbPublicKeyWithName != null) {
      System.arraycopy(adbPublicKeyWithName, 0, peerInfo, 1,
        Math.min(adbPublicKeyWithName.length, PeerInfo.MAX_PEER_INFO_SIZE - 1));
    }
  }

  public void start() throws IOException {
    setupTlsConnection();
    exchangeSpake2Message();
    exchangePeerInfo();
  }

  private void setupTlsConnection() throws IOException {
    Socket socket = new Socket();
    try {
      socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MILLIS);
      socket.setTcpNoDelay(true);
      socket.setSoTimeout(READ_TIMEOUT_MILLIS);

      SSLContext sslContext;
      try {
        sslContext = PairingSslUtils.createSslContext(privateKey, certificate);
      } catch (GeneralSecurityException e) {
        throw new IOException("TLS 初始化失败", e);
      }
      SSLSocket ssl = (SSLSocket) sslContext.getSocketFactory().createSocket(socket, host, port, true);
      this.sslSocket = ssl;
      ssl.setSoTimeout(READ_TIMEOUT_MILLIS);
      ssl.startHandshake();

      inputStream = new DataInputStream(ssl.getInputStream());
      outputStream = new DataOutputStream(ssl.getOutputStream());

      // 防止 TLS 连接被中间人替换：把 TLS 导出的密钥材料拼接到配对码后面再参与 SPAKE2。
      byte[] keyMaterial = PairingSslUtils.exportKeyingMaterial(ssl, EXPORTED_KEY_LABEL, null, EXPORT_KEY_SIZE);
      byte[] combinedPassword = new byte[password.length + keyMaterial.length];
      System.arraycopy(password, 0, combinedPassword, 0, password.length);
      System.arraycopy(keyMaterial, 0, combinedPassword, password.length, keyMaterial.length);
      pairingAuth = PairingAuth.createAlice(combinedPassword);
      Arrays.fill(combinedPassword, (byte) 0);
      Arrays.fill(keyMaterial, (byte) 0);
      if (pairingAuth == null) throw new IOException("无法初始化 SPAKE2 配对");
    } catch (IOException | RuntimeException e) {
      try {
        socket.close();
      } catch (IOException ignored) {
      }
      throw e;
    }
  }

  private void exchangeSpake2Message() throws IOException {
    byte[] ourMessage = pairingAuth.getMessage();
    writeHeader(PairingPacketHeader.SPAKE2_MSG, ourMessage);

    PairingPacketHeader theirHeader = readHeader();
    if (theirHeader == null || theirHeader.type != PairingPacketHeader.SPAKE2_MSG) {
      throw new IOException("SPAKE2 消息类型错误");
    }
    byte[] theirMessage = new byte[theirHeader.payloadSize];
    inputStream.readFully(theirMessage);
    if (!pairingAuth.initCipher(theirMessage)) {
      throw new IOException("SPAKE2 协商失败（配对码可能不正确）");
    }
  }

  private void exchangePeerInfo() throws IOException {
    byte[] encryptedPeerInfo = pairingAuth.encrypt(peerInfo);
    if (encryptedPeerInfo == null) throw new IOException("配对信息加密失败");
    writeHeader(PairingPacketHeader.PEER_INFO, encryptedPeerInfo);

    PairingPacketHeader theirHeader = readHeader();
    if (theirHeader == null || theirHeader.type != PairingPacketHeader.PEER_INFO) {
      throw new IOException("配对响应类型错误");
    }
    byte[] encryptedResponse = new byte[theirHeader.payloadSize];
    inputStream.readFully(encryptedResponse);
    byte[] decryptedResponse = pairingAuth.decrypt(encryptedResponse);
    if (decryptedResponse == null || decryptedResponse.length != PeerInfo.MAX_PEER_INFO_SIZE) {
      throw new IOException("配对响应校验失败");
    }
  }

  private void writeHeader(byte type, byte[] payload) throws IOException {
    ByteBuffer buffer = ByteBuffer.allocate(PairingPacketHeader.SIZE).order(ByteOrder.BIG_ENDIAN);
    buffer.put(PairingPacketHeader.CURRENT_VERSION);
    buffer.put(type);
    buffer.putInt(payload.length);
    outputStream.write(buffer.array());
    outputStream.write(payload);
  }

  private PairingPacketHeader readHeader() throws IOException {
    byte[] bytes = new byte[PairingPacketHeader.SIZE];
    inputStream.readFully(bytes);
    ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
    byte version = buffer.get();
    byte type = buffer.get();
    int payloadSize = buffer.getInt();
    if (version != PairingPacketHeader.CURRENT_VERSION) throw new IOException("配对协议版本不兼容");
    if (type != PairingPacketHeader.SPAKE2_MSG && type != PairingPacketHeader.PEER_INFO) {
      throw new IOException("未知的配对消息类型");
    }
    if (payloadSize <= 0 || payloadSize > PairingPacketHeader.MAX_PAYLOAD_SIZE) {
      throw new IOException("配对消息长度异常");
    }
    return new PairingPacketHeader(type, payloadSize);
  }

  @Override
  public void close() {
    if (closed) return;
    closed = true;
    try {
      if (inputStream != null) inputStream.close();
    } catch (IOException ignored) {
    }
    try {
      if (outputStream != null) outputStream.close();
    } catch (IOException ignored) {
    }
    try {
      if (sslSocket != null) sslSocket.close();
    } catch (IOException ignored) {
    }
    if (pairingAuth != null) pairingAuth.destroy();
    Arrays.fill(password, (byte) 0);
  }

  private static final class PeerInfo {
    static final int MAX_PEER_INFO_SIZE = 1 << 13;
    static final byte TYPE_ADB_RSA_PUB_KEY = 0;
  }

  private static final class PairingPacketHeader {
    static final byte CURRENT_VERSION = 1;
    static final int SIZE = 6;
    static final int MAX_PAYLOAD_SIZE = 2 * PeerInfo.MAX_PEER_INFO_SIZE;
    static final byte SPAKE2_MSG = 0;
    static final byte PEER_INFO = 1;

    final byte type;
    final int payloadSize;

    PairingPacketHeader(byte type, int payloadSize) {
      this.type = type;
      this.payloadSize = payloadSize;
    }
  }

}
