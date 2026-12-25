package com.adblink.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import com.adblink.app.entity.AppData;
import com.adblink.app.helper.MyBroadcastReceiver;
import com.adblink.app.helper.PublicTools;

public class UsbActivity extends Activity {

  @Override
  public void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (AppData.mainActivity == null) startActivity(new Intent(this, MainActivity.class));
    else {
      Intent intent = new Intent();
      intent.setAction(MyBroadcastReceiver.ACTION_UPDATE_USB);
      sendBroadcast(intent.setPackage(getPackageName()));
    }
    finish();
  }
}
