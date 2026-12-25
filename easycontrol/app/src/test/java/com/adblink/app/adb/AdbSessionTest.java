package com.adblink.app.adb;

import org.junit.Test;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

// A local protocol peer. No USB hardware, Android runtime or external network needed.
public class AdbSessionTest {
  private static int receive(DataInputStream input, int command) throws IOException {
    byte[] bytes = new byte[AdbProtocol.ADB_HEADER_LENGTH];
    input.readFully(bytes);
    ByteBuffer header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    assertEquals(command, header.getInt());
    input.readFully(new byte[header.getInt(12)]);
    return header.getInt(4);
  }

  @Test public void packetLengthMustFitAdvertisedReceiveBuffer() throws Exception {
    assertEquals(0, AdbProtocol.checkedLength(0));
    int max = AdbProtocol.CONNECT_MAXDATA;
    assertEquals(max, AdbProtocol.checkedLength(max));
    assertThrows(IOException.class, () -> AdbProtocol.checkedLength(-1));
    assertThrows(IOException.class, () -> AdbProtocol.checkedLength(max + 1));
  }

  @Test(timeout = 10000)
  public void immediateRepliesAndRefusedStreamDoNotBlockNextOpen() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      FutureTask<Void> peer = new FutureTask<>(() -> {
        try (Socket socket = server.accept()) {
          socket.setSoTimeout(3000);
          socket.setTcpNoDelay(true);
          DataInputStream input = new DataInputStream(socket.getInputStream());
          receive(input, AdbProtocol.CMD_CNXN);
          socket.getOutputStream().write(AdbProtocol.generateConnect().array());
          int refused = receive(input, AdbProtocol.CMD_OPEN);
          socket.getOutputStream().write(AdbProtocol.generateClose(0, refused).array());
          receive(input, AdbProtocol.CMD_CLSE);
          for (int i = 0; i < 20; i++) {
            int id = receive(input, AdbProtocol.CMD_OPEN);
            byte[] data = ("结果" + i).getBytes(StandardCharsets.UTF_8);
            socket.getOutputStream().write(AdbProtocol.generateOkay(1, id).array());
            socket.getOutputStream().write(AdbProtocol.generateWrite(1, id, data).array());
            socket.getOutputStream().write(AdbProtocol.generateClose(1, id).array());
            receive(input, AdbProtocol.CMD_OKAY);
            receive(input, AdbProtocol.CMD_CLSE);
          }
        }
        return null;
      });
      new Thread(peer).start();
      Adb adb = new Adb("127.0.0.1", server.getLocalPort(), null);
      try {
        assertThrows(IOException.class, () -> adb.localSocketForward("unavailable"));
        for (int i = 0; i < 20; i++) assertEquals("结果" + i, adb.runAdbCmd("echo 结果" + i));
        peer.get(3, TimeUnit.SECONDS);
      } finally {
        adb.close();
      }
    }
  }

  @Test(timeout = 10000)
  public void cancelledOpenClosesLatePeerWithoutClosingTransport() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      FutureTask<Adb> connection = new FutureTask<>(() -> new Adb("127.0.0.1", server.getLocalPort(), null));
      new Thread(connection).start();
      try (Socket socket = server.accept()) {
        socket.setSoTimeout(3000);
        DataInputStream input = new DataInputStream(socket.getInputStream());
        receive(input, AdbProtocol.CMD_CNXN);
        socket.getOutputStream().write(AdbProtocol.generateConnect().array());
        Adb adb = connection.get(3, TimeUnit.SECONDS);
        try {
          FutureTask<Boolean> command = new FutureTask<>(() -> {
            try { adb.shellCommand("logcat"); return false; }
            catch (InterruptedException stopped) { return true; }
          });
          Thread reader = new Thread(command);
          reader.start();
          int id = receive(input, AdbProtocol.CMD_OPEN);
          reader.interrupt();
          assertTrue(command.get(3, TimeUnit.SECONDS));
          socket.getOutputStream().write(AdbProtocol.generateOkay(1, id).array());
          assertEquals(id, receive(input, AdbProtocol.CMD_CLSE));
          assertFalse(adb.isClosed());
        } finally { adb.close(); }
      }
    }
  }
}
