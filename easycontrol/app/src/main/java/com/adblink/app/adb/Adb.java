package com.adblink.app.adb;

import android.hardware.usb.UsbDevice;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.adblink.app.buffer.BufferStream;
import com.adblink.app.entity.MyInterface;

// 此部分代码摘抄借鉴了tananaev大佬的开源代码(https://github.com/tananaev/adblib)以及开源库dadb(https://github.com/mobile-dev-inc/dadb)
// 因为官方adb协议文档写的十分糟糕，因此此部分代码的实现参考了cstyan大佬所整理的文档，再次进行感谢：https://github.com/cstyan/adbDocumentation
public class Adb {
  public final String sessionId = java.util.UUID.randomUUID().toString();
  private volatile boolean isClosed = false;
  private Runnable closeListener;
  private static final java.util.concurrent.ScheduledExecutorService handshakes =
    java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
      Thread thread = new Thread(r, "adb-handshake-timeout");
      thread.setDaemon(true);
      return thread;
    });
  private final AdbChannel channel;
  private final AtomicInteger localIdPool = new AtomicInteger(1);
  private int MAX_DATA = AdbProtocol.CONNECT_MAXDATA;
  private final ConcurrentHashMap<Integer, BufferStream> connectionStreams = new ConcurrentHashMap<>(10);
  private final Set<Integer> opening = Collections.newSetFromMap(new ConcurrentHashMap<>());
  private final ConcurrentHashMap<Integer, BufferStream> openStreams = new ConcurrentHashMap<>(5);

  private final Thread handleInThread = new Thread(this::handleIn);

  public Adb(String address,int port, AdbKeyPair keyPair) throws Exception {
    channel = new TcpChannel(address, port);
    connect(keyPair);
  }

  public Adb(UsbDevice usbDevice, AdbKeyPair keyPair) throws Exception {
    if (usbDevice == null) throw new IOException("no usb connect");
    channel = new UsbChannel(usbDevice);
    connect(keyPair);
  }

  private void connect(AdbKeyPair keyPair) throws Exception {
    // Limit authorization waits without imposing a read timeout on idle sessions.
    java.util.concurrent.ScheduledFuture<?> timeout =
      handshakes.schedule(this::close, 20, java.util.concurrent.TimeUnit.SECONDS);
    try {
      handshake(keyPair);
      if (isClosed) throw new IOException("ADB authorization timed out");
      handleInThread.setPriority(Thread.MAX_PRIORITY);
      handleInThread.start();
    } catch (Exception failed) {
      close();
      throw failed;
    } finally {
      timeout.cancel(false);
    }
  }

  private void handshake(AdbKeyPair keyPair) throws Exception {
    // 连接ADB并认证
    channel.write(AdbProtocol.generateConnect());
    AdbProtocol.AdbMessage message = AdbProtocol.AdbMessage.parseAdbMessage(channel);
    // 无线调试连接端口会先要求 STLS 升级
    if (message.command == AdbProtocol.CMD_STLS) {
      if (!(channel instanceof TcpChannel)) throw new IOException("STLS仅支持TCP连接");
      channel.write(AdbProtocol.generateStls());
      ((TcpChannel) channel).upgradeToTls(AdbTlsSupport.createSslContext(keyPair));
      message = AdbProtocol.AdbMessage.parseAdbMessage(channel);
    }
    if (message.command == AdbProtocol.CMD_AUTH) {
      channel.write(AdbProtocol.generateAuth(AdbProtocol.AUTH_TYPE_SIGNATURE, keyPair.signPayload(message.payload)));
      message = AdbProtocol.AdbMessage.parseAdbMessage(channel);
      if (message.command == AdbProtocol.CMD_AUTH) {
        channel.write(AdbProtocol.generateAuth(AdbProtocol.AUTH_TYPE_RSA_PUBLIC, keyPair.publicKeyBytes));
        message = AdbProtocol.AdbMessage.parseAdbMessage(channel);
      }
    }
    if (message.command != AdbProtocol.CMD_CNXN) {
      throw new Exception("ADB连接失败");
    }
    if (message.arg1 <= 128) {
      throw new IOException("Invalid ADB packet size");
    }
    MAX_DATA = Math.min(message.arg1, AdbProtocol.CONNECT_MAXDATA);

  }

  private BufferStream open(String destination, boolean canMultipleSend) throws IOException, InterruptedException {
    int localId = localIdPool.getAndIncrement() * (canMultipleSend ? 1 : -1);
    opening.add(localId);
    writeToChannel(AdbProtocol.generateOpen(localId, destination));
    BufferStream stream;
    InterruptedException cancelled = null;
    synchronized (this) {
      // A fast peer may have already replied before the sender begins waiting.
      try {
        while (!isClosed && !openStreams.containsKey(localId)) wait();
      } catch (InterruptedException stopped) {
        cancelled = stopped;
      }
      stream = openStreams.remove(localId);
      opening.remove(localId);
    }
    if (cancelled != null) {
      if (stream != null) stream.close();
      throw cancelled;
    }
    if (stream == null) throw new IOException("ADB connection closed");
    return stream;
  }

  private synchronized void awaitClose(BufferStream stream) throws InterruptedException {
    while (!stream.isClosed() && !isClosed) wait();
  }

  public String peerAddress() {
    return channel instanceof TcpChannel ? ((TcpChannel) channel).peerAddress() : null;
  }

  public String restartTransport(boolean tcp) throws IOException, InterruptedException {
    BufferStream stream = open(tcp ? "tcpip:5555" : "usb:", false);
    try {
      awaitClose(stream);
      return StandardCharsets.UTF_8.decode(stream.readByteArrayBeforeClose()).toString().trim();
    } finally {
      stream.close();
    }
  }

  public void pushFile(InputStream file, String remotePath, MyInterface.MyFunctionInt handleProcess) throws Exception {
    try (InputStream input = file) {
      BufferStream stream = open("sync:", false);
      try {
        SyncUpload.send(stream, input, remotePath, handleProcess);
      } catch (Exception e) {
        stream.close();
        throw e;
      }
    }
  }

  // 从设备拉取文件（ADB sync 协议 RECV/DATA/DONE）
  public void pullFile(String remotePath, OutputStream outputStream) throws Exception {
    BufferStream bufferStream = open("sync:", false);
    try {
      byte[] pathBytes = remotePath.getBytes(StandardCharsets.UTF_8);
      bufferStream.write(AdbProtocol.generateSyncHeader("RECV", pathBytes.length));
      bufferStream.write(ByteBuffer.wrap(pathBytes));

      while (true) {
        ByteBuffer header = bufferStream.readByteArray(8).order(ByteOrder.LITTLE_ENDIAN);
        int id = header.getInt();
        int length = header.getInt();
        if (id == 0x41544144) { // DATA
          if (length < 0 || length > 65536) throw new IOException("Invalid sync data length");
          ByteBuffer data = bufferStream.readByteArray(length);
          byte[] bytes = new byte[length];
          data.get(bytes);
          outputStream.write(bytes);
        } else if (id == 0x454e4f44) { // DONE
          break;
        } else if (id == 0x4c494146) { // FAIL
          if (length < 0 || length > 65536) throw new IOException("Invalid sync error length");
          ByteBuffer message = bufferStream.readByteArray(length);
          byte[] bytes = new byte[length];
          message.get(bytes);
          throw new IOException("文件拉取失败：" + new String(bytes, StandardCharsets.UTF_8));
        } else {
          throw new IOException("文件拉取协议错误");
        }
      }

      if (!bufferStream.isClosed()) {
        try {
          bufferStream.write(AdbProtocol.generateSyncHeader("QUIT", 0));
        } catch (IOException ignored) {
        }
      }
      awaitClose(bufferStream);
    } catch (Exception e) {
      bufferStream.close();
      throw e;
    }
  }

  public String runAdbCmd(String cmd) throws Exception {
    BufferStream bufferStream = open("shell:" + cmd, true);
    try {
      awaitClose(bufferStream);
      return StandardCharsets.UTF_8.decode(bufferStream.readByteArrayBeforeClose()).toString();
    } finally {
      bufferStream.close();
    }
  }

  /** Raw bidirectional stdin/stdout, without terminal translation. */
  public BufferStream exec(String command) throws IOException, InterruptedException {
    return open("exec:" + command, true);
  }

  public BufferStream shellCommand(String command) throws IOException, InterruptedException {
    return open("shell:" + command, true);
  }

  public BufferStream getShell() throws IOException, InterruptedException {
    return open("shell:", true);
  }

  public BufferStream tcpForward(int port) throws IOException, InterruptedException {
    BufferStream bufferStream = open("tcp:" + port, true);
    if (bufferStream.isClosed()) throw new IOException("error forward");
    return bufferStream;
  }

  public BufferStream localSocketForward(String socketName) throws IOException, InterruptedException {
    BufferStream bufferStream = open("localabstract:" + socketName, true);
    if (bufferStream.isClosed()) throw new IOException("error forward");
    return bufferStream;
  }

  private void handleIn() {
    try {
      while (!Thread.interrupted()) {
        AdbProtocol.AdbMessage message = AdbProtocol.AdbMessage.parseAdbMessage(channel);
        BufferStream bufferStream = connectionStreams.get(message.arg1);
        boolean firstReply = bufferStream == null;
        // An interrupted OPEN may still start a long-lived command on the device.
        if (firstReply && !opening.contains(message.arg1)) {
          if (message.command == AdbProtocol.CMD_OKAY)
            writeToChannel(AdbProtocol.generateClose(message.arg1, message.arg0));
          continue;
        }
        // 新连接
        if (firstReply) bufferStream = createNewStream(message.arg1, message.arg0, message.arg1 > 0);
        switch (message.command) {
          case AdbProtocol.CMD_OKAY:
            bufferStream.setCanWrite(true);
            break;
          case AdbProtocol.CMD_WRTE:
            bufferStream.pushSource(message.payload);
            writeToChannel(AdbProtocol.generateOkay(message.arg1, message.arg0));
            break;
          case AdbProtocol.CMD_CLSE:
            bufferStream.close();
            break;
        }
        if (firstReply || message.command == AdbProtocol.CMD_CLSE) {
          boolean abandoned;
          synchronized (this) {
            // The caller can cancel while we process the first OKAY.
            abandoned = firstReply && !opening.contains(message.arg1);
            if (firstReply && !abandoned) openStreams.put(message.arg1, bufferStream);
            notifyAll();
          }
          if (abandoned) bufferStream.close();
        }
      }
    } catch (Exception ignored) {
      close();
    }
  }

  private void writeToChannel(ByteBuffer byteBuffer) {
    synchronized (channel) {
      try {
        channel.write(byteBuffer);
      } catch (Exception ignored) {
        close();
      }
    }
  }

  private BufferStream createNewStream(int localId, int remoteId, boolean canMultipleSend) throws Exception {
    return new BufferStream(false, canMultipleSend, new BufferStream.UnderlySocketFunction() {
      @Override
      public void connect(BufferStream bufferStream) {
        connectionStreams.put(localId, bufferStream);
      }

      @Override
      public void write(BufferStream bufferStream, ByteBuffer buffer) {
        while (buffer.hasRemaining()) {
          byte[] byteArray = new byte[Math.min(MAX_DATA - 128, buffer.remaining())];
          buffer.get(byteArray);
          writeToChannel(AdbProtocol.generateWrite(localId, remoteId, byteArray));
        }
      }

      @Override
      public void flush(BufferStream bufferStream) {
        writeToChannel(AdbProtocol.generateOkay(localId, remoteId));
      }

      @Override
      public void close(BufferStream bufferStream) {
        connectionStreams.remove(localId);
        writeToChannel(AdbProtocol.generateClose(localId, remoteId));
      }
    });
  }

  public boolean isClosed() {
    return isClosed;
  }

  public void onClosed(Runnable listener) {
    synchronized (this) {
      if (!isClosed) {
        closeListener = listener;
        return;
      }
    }
    listener.run();
  }

  public void close() {
    Runnable listener;
    synchronized (this) {
      if (isClosed) return;
      isClosed = true;
      listener = closeListener;
      closeListener = null;
      notifyAll();
    }
    if (listener != null) listener.run();
    handleInThread.interrupt();
    for (Object bufferStream : connectionStreams.values().toArray()) ((BufferStream) bufferStream).close();
    channel.close();
  }

}
