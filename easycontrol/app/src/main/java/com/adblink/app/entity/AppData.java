package com.adblink.app.entity;

import android.annotation.SuppressLint;
import android.content.ClipboardManager;
import android.content.Context;
import android.hardware.SensorManager;
import android.hardware.usb.UsbManager;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.util.Log;
import android.view.WindowManager;

import com.adblink.app.MainActivity;
import com.adblink.app.adb.AdbKeyPair;
import com.adblink.app.helper.DbHelper;
import com.adblink.app.helper.DiagnosticLogger;
import com.adblink.app.helper.PublicTools;

public class AppData extends android.app.Application {
  @SuppressLint("StaticFieldLeak")
  public static Context applicationContext;
  public static MainActivity mainActivity;
  public static Handler uiHandler;

  // 数据库工具库
  public static DbHelper dbHelper;

  // 密钥文件
  public static AdbKeyPair keyPair;

  // 系统服务
  public static ClipboardManager clipBoard;
  public static WifiManager wifiManager;
  public static UsbManager usbManager;
  public static WindowManager windowManager;
  public static SensorManager sensorManager;

  // 设置值
  public static Setting setting;

  @Override
  public void onCreate() {
    super.onCreate();
    applicationContext = this;
    uiHandler = new Handler(getMainLooper());
    dbHelper = new DbHelper(applicationContext);
    clipBoard = (ClipboardManager) applicationContext.getSystemService(Context.CLIPBOARD_SERVICE);
    wifiManager = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    usbManager = (UsbManager) applicationContext.getSystemService(Context.USB_SERVICE);
    windowManager = (WindowManager) applicationContext.getSystemService(Context.WINDOW_SERVICE);
    sensorManager = (SensorManager) applicationContext.getSystemService(Context.SENSOR_SERVICE);
    setting = new Setting(applicationContext.getSharedPreferences("setting", Context.MODE_PRIVATE));
    // 读取密钥
    keyPair = PublicTools.readAdbKeyPair();
    // 全局崩溃记录：写诊断日志与本地文件，方便定位问题
    Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
      String stack = Log.getStackTraceString(throwable);
      Log.e("ADBLink", "Uncaught crash", throwable);
      try {
        DiagnosticLogger.record("CRASH", stack);
      } finally {
        if (previous != null) previous.uncaughtException(thread, throwable);
      }
    });
  }

}
