package com.adblink.app.usb;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;

import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 轻量 Fastboot USB 通道：发送 ASCII 命令并读取 INFO/OKAY/FAIL/DATA 响应。
 * 协议参考 AOSP fastboot 与 skyadb 使用的 fastboot-java。
 */
public final class FastbootChannel implements Closeable {

  private final UsbDeviceConnection connection;
  private final UsbInterface usbInterface;
  private final UsbEndpoint endpointIn;
  private final UsbEndpoint endpointOut;
  private final int timeoutMillis;

  public FastbootChannel(UsbDeviceConnection connection, UsbInterface usbInterface, int timeoutMillis) throws IOException {
    this.connection = connection;
    this.usbInterface = usbInterface;
    this.timeoutMillis = timeoutMillis;
    if (!connection.claimInterface(usbInterface, true)) {
      throw new IOException("无法占用 Fastboot USB 接口");
    }
    UsbEndpoint input = null;
    UsbEndpoint output = null;
    for (int i = 0; i < usbInterface.getEndpointCount(); i++) {
      UsbEndpoint endpoint = usbInterface.getEndpoint(i);
      if (endpoint.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
      if (endpoint.getDirection() == UsbConstants.USB_DIR_IN) input = endpoint;
      else output = endpoint;
    }
    if (input == null || output == null) {
      connection.releaseInterface(usbInterface);
      throw new IOException("未找到 Fastboot 批量端点");
    }
    endpointIn = input;
    endpointOut = output;
  }

  public String sendCommand(String command) throws IOException {
    byte[] commandBytes = command.getBytes(StandardCharsets.US_ASCII);
    if (commandBytes.length == 0 || commandBytes.length > 64) {
      throw new IOException("Fastboot 命令长度无效");
    }
    int written = connection.bulkTransfer(endpointOut, commandBytes, commandBytes.length, timeoutMillis);
    if (written != commandBytes.length) {
      throw new IOException("Fastboot 命令发送失败");
    }

    StringBuilder output = new StringBuilder();
    byte[] buffer = new byte[512];
    while (true) {
      int length = connection.bulkTransfer(endpointIn, buffer, buffer.length, timeoutMillis);
      if (length < 4) throw new IOException("Fastboot 响应超时");
      String status = new String(buffer, 0, 4, StandardCharsets.US_ASCII);
      String data = new String(buffer, 4, length - 4, StandardCharsets.US_ASCII).trim();
      if ("INFO".equals(status)) {
        output.append(data).append('\n');
      } else if ("OKAY".equals(status) || "FAIL".equals(status)) {
        output.append(status);
        if (!data.isEmpty()) output.append(' ').append(data);
        return output.toString().trim();
      } else if ("DATA".equals(status)) {
        output.append("DATA ").append(data).append('\n');
      } else {
        throw new IOException("Fastboot 未知响应：" + status);
      }
    }
  }

  @Override
  public void close() {
    try {
      connection.releaseInterface(usbInterface);
    } catch (Exception ignored) {
    }
  }
}
