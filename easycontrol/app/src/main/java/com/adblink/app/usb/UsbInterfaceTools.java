package com.adblink.app.usb;

import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbInterface;

/**
 * Android USB 调试/Fastboot 接口识别（迁移自 skyadb 的 AndroidUsbInterface）。
 */
public final class UsbInterfaceTools {

  private static final int CLASS_VENDOR_SPECIFIC = 0xFF;
  private static final int SUBCLASS_ANDROID = 0x42;
  private static final int PROTOCOL_ADB = 0x01;
  private static final int PROTOCOL_FASTBOOT = 0x03;

  private UsbInterfaceTools() {
  }

  public static boolean isAdbDevice(UsbDevice device) {
    return findInterface(device, PROTOCOL_ADB) != null;
  }

  public static boolean isFastbootDevice(UsbDevice device) {
    return findInterface(device, PROTOCOL_FASTBOOT) != null;
  }

  public static UsbInterface findAdbInterface(UsbDevice device) {
    return findInterface(device, PROTOCOL_ADB);
  }

  public static UsbInterface findFastbootInterface(UsbDevice device) {
    return findInterface(device, PROTOCOL_FASTBOOT);
  }

  private static UsbInterface findInterface(UsbDevice device, int protocol) {
    if (device == null) return null;
    for (int i = 0; i < device.getInterfaceCount(); i++) {
      UsbInterface usbInterface = device.getInterface(i);
      if (usbInterface.getInterfaceClass() == CLASS_VENDOR_SPECIFIC &&
        usbInterface.getInterfaceSubclass() == SUBCLASS_ANDROID &&
        usbInterface.getInterfaceProtocol() == protocol) {
        return usbInterface;
      }
    }
    return null;
  }
}
