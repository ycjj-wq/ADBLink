package com.adblink.app.adb;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

public class TcpChannel implements AdbChannel {
  private final Socket socket;
  private InputStream inputStream;
  private OutputStream outputStream;

  public TcpChannel(String host, int port) throws IOException {
    socket = new Socket();
    socket.connect(new InetSocketAddress(host, port), 5000);
    socket.setKeepAlive(true);
    inputStream = socket.getInputStream();
    outputStream = socket.getOutputStream();
  }

  String peerAddress() {
    return socket.getInetAddress().getHostAddress();
  }

  public void upgradeToTls(SSLContext sslContext) throws IOException {
    SSLSocket sslSocket = (SSLSocket) sslContext.getSocketFactory().createSocket(socket,
      socket.getInetAddress().getHostAddress(), socket.getPort(), true);
    sslSocket.startHandshake();
    inputStream = sslSocket.getInputStream();
    outputStream = sslSocket.getOutputStream();
  }

  @Override
  public void write(ByteBuffer data) throws IOException {
    outputStream.write(data.array());
  }

  @Override
  public void flush() throws IOException {
    outputStream.flush();
  }

  @Override
  public ByteBuffer read(int size) throws IOException {
    byte[] buffer = new byte[size];
    int bytesRead = 0;
    while (bytesRead < size) {
      int read = inputStream.read(buffer, bytesRead, size - bytesRead);
      // 对端关闭时不能按“半包”继续解析，否则会产生错乱消息并连带关闭整个 ADB 会话
      if (read == -1) throw new IOException("connection closed by peer");
      bytesRead += read;
    }
    return ByteBuffer.wrap(buffer);
  }

  @Override
  public void close() {
    try {
      outputStream.close();
      inputStream.close();
      socket.close();
    } catch (Exception ignored) {
    }
  }
}
