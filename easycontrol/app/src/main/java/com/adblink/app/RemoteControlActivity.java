package com.adblink.app;

import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.databinding.ActivityRemoteControlBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.PublicTools;
import com.adblink.app.helper.ViewTools;

public class RemoteControlActivity extends DeviceManagerActivity {

  private ActivityRemoteControlBinding activityRemoteControlBinding;
  private final ExecutorService keys = Executors.newSingleThreadExecutor();
  private volatile int generation;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activityRemoteControlBinding = ActivityRemoteControlBinding.inflate(getLayoutInflater());
    setContentView(activityRemoteControlBinding.getRoot());

    if (!bindDevice(savedInstanceState)) return;

    activityRemoteControlBinding.remoteStatus.setText(R.string.remote_status_ready);
    activityRemoteControlBinding.backButton.setOnClickListener(v -> finish());
    activityRemoteControlBinding.buttonPower.setOnClickListener(v -> sendKey("KEYCODE_POWER"));
    activityRemoteControlBinding.buttonHome.setOnClickListener(v -> sendKey("KEYCODE_HOME"));
    activityRemoteControlBinding.buttonBack.setOnClickListener(v -> sendKey("KEYCODE_BACK"));
    activityRemoteControlBinding.buttonMenu.setOnClickListener(v -> sendKey("KEYCODE_MENU"));
    activityRemoteControlBinding.buttonDpadUp.setOnClickListener(v -> sendKey("KEYCODE_DPAD_UP"));
    activityRemoteControlBinding.buttonDpadDown.setOnClickListener(v -> sendKey("KEYCODE_DPAD_DOWN"));
    activityRemoteControlBinding.buttonDpadLeft.setOnClickListener(v -> sendKey("KEYCODE_DPAD_LEFT"));
    activityRemoteControlBinding.buttonDpadRight.setOnClickListener(v -> sendKey("KEYCODE_DPAD_RIGHT"));
    activityRemoteControlBinding.buttonDpadCenter.setOnClickListener(v -> sendKey("KEYCODE_DPAD_CENTER"));
    activityRemoteControlBinding.buttonRecent.setOnClickListener(v -> sendKey("KEYCODE_APP_SWITCH"));
    activityRemoteControlBinding.buttonVolumeUp.setOnClickListener(v -> sendKey("KEYCODE_VOLUME_UP"));
    activityRemoteControlBinding.buttonVolumeDown.setOnClickListener(v -> sendKey("KEYCODE_VOLUME_DOWN"));
    activityRemoteControlBinding.buttonMute.setOnClickListener(v -> sendKey("KEYCODE_VOLUME_MUTE"));
    activityRemoteControlBinding.buttonPlayPause.setOnClickListener(v -> sendKey("KEYCODE_MEDIA_PLAY_PAUSE"));
    activityRemoteControlBinding.buttonSleep.setOnClickListener(v -> sendKey("KEYCODE_SLEEP"));
    activityRemoteControlBinding.buttonWakeup.setOnClickListener(v -> sendKey("KEYCODE_WAKEUP"));
  }

  private void sendKey(String keyCode) {
    if (!active()) return;
    activityRemoteControlBinding.getRoot().performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    int current = generation;
    // Keep rapid directional taps in order. Never replay a queued key on a new session.
    keys.execute(() -> {
      if (current != generation) return;
      boolean sent = false;
      if (session == AdbTools.current(device)) {
        try {
          sent = AdbTools.runShellChecked(session, "input keyevent " + keyCode);
        } catch (Exception failure) {
          if (failure instanceof InterruptedException) return;
          PublicTools.logToast("Remote", failure.toString(), false);
        }
      }
      boolean success = sent;
      AppData.uiHandler.post(() -> {
        if (generation != current || !active()) return;
        activityRemoteControlBinding.remoteStatus.setText(success ? R.string.remote_sent : R.string.toast_remote_fail);
      });
    });
  }

  @Override protected void onStop() {
    generation++;
    super.onStop();
  }

  @Override protected void onDestroy() {
    keys.shutdownNow();
    super.onDestroy();
  }
}
