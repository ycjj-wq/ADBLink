package com.adblink.app.client.view;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;

import java.nio.ByteBuffer;
import java.util.Objects;

import com.adblink.app.R;
import com.adblink.app.client.Client;
import com.adblink.app.client.tools.ClientController;
import com.adblink.app.client.tools.ControlPacket;
import com.adblink.app.databinding.ActivityFullBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.ViewTools;

public class FullActivity extends Activity implements SensorEventListener {
  private boolean isClose = false;
  private boolean resumed;
  private Device device;
  private ClientController clientController;
  private ActivityFullBinding activityFullBinding;
  private boolean autoRotate;
  private String pendingOverlay;
  private AlertDialog overlayDialog;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setFullScreen(this);
    activityFullBinding = ActivityFullBinding.inflate(this.getLayoutInflater());
    setContentView(activityFullBinding.getRoot());
    String uuid = getIntent().getStringExtra("uuid");
    device = Client.getDevice(uuid);
    clientController = Client.getClientController(uuid);
    if (device == null || clientController == null ||
        !clientController.playerId.equals(getIntent().getStringExtra("playerId"))) {
      clientController = null;
      finish();
      return;
    }
    clientController.setFullView(this);
    if (savedInstanceState != null) pendingOverlay = savedInstanceState.getString("pendingOverlay");
    // 初始化
    activityFullBinding.barView.setVisibility(View.GONE);
    setNavBarHide(device.showNavBarOnConnect);
    autoRotate = AppData.setting.getAutoRotate();
    updateRotationLabel();
    if (!Objects.equals(device.startApp, "")) {
      activityFullBinding.buttonHome.setVisibility(View.GONE);
      activityFullBinding.buttonSwitch.setVisibility(View.GONE);
    }
    // 按键监听
    setButtonListener();
    setKeyEvent();
    // 更新textureView
    restorePlayer();
  }

  public void restorePlayer() {
    clientController.attachTexture(activityFullBinding.textureViewLayout);
    activityFullBinding.textureViewLayout.post(this::updateMaxSize);
  }

  public static boolean canFloat() {
    try {
      return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(AppData.applicationContext);
    } catch (RuntimeException unsupported) {
      return false;
    }
  }

  public void requestOverlay(String action) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || isClose || isFinishing() || isDestroyed() || pendingOverlay != null
        || (overlayDialog != null && overlayDialog.isShowing())) return;
    activityFullBinding.barView.setVisibility(View.GONE);
    overlayDialog = new AlertDialog.Builder(this)
      .setTitle(R.string.overlay_title)
      .setMessage(getString(R.string.overlay_explain, getApplicationInfo().loadLabel(getPackageManager())))
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(R.string.main_float_permission_button, (dialog, which) -> {
        pendingOverlay = action;
        try {
          startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException unsupported) {
          try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
          } catch (RuntimeException unavailable) {
            pendingOverlay = null;
            Toast.makeText(this, R.string.main_float_permission, Toast.LENGTH_LONG).show();
          }
        }
      }).show();
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putString("pendingOverlay", pendingOverlay);
  }

  public boolean inForeground() {
    return resumed && !isClose && !isFinishing() && !isDestroyed();
  }

  @Override protected void onResume() {
    super.onResume();
    resumed = true;
    if (clientController == null || isClose) return;
    AppData.sensorManager.registerListener(this, AppData.sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER),
      SensorManager.SENSOR_DELAY_NORMAL);
    String action = pendingOverlay;
    pendingOverlay = null;
    if (action != null && canFloat()) clientController.handleAction(action, null, 0);
  }

  @Override protected void onPause() {
    resumed = false;
    if (clientController != null) AppData.sensorManager.unregisterListener(this);
    super.onPause();
  }

  @Override protected void onStop() {
    if (!isClose && !isFinishing() && !isChangingConfigurations() && clientController != null
        && pendingOverlay == null && canFloat()) {
      clientController.handleAction(device.fullToMiniOnRunning ? "changeToMini" : "changeToSmall",
        ByteBuffer.wrap("changeToFull".getBytes()), 0);
    }
    // Without an overlay there would be no visible recording indicator in the background.
    if (!isClose && !isChangingConfigurations() && clientController != null && !canFloat()) {
      clientController.recorder.stop();
    }
    super.onStop();
  }

  @Override protected void onDestroy() {
    if (overlayDialog != null) overlayDialog.dismiss();
    if (clientController != null) {
      activityFullBinding.textureViewLayout.removeView(clientController.getTextureView());
      clientController.clearFullView(this);
    }
    super.onDestroy();
  }

  @Override
  public void onMultiWindowModeChanged(boolean isInMultiWindowMode, Configuration newConfig) {
    activityFullBinding.textureViewLayout.post(this::updateMaxSize);
    super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig);
  }

  @Override
  public void onBackPressed() {
    if (activityFullBinding.barView.getVisibility() == View.VISIBLE) changeBarView();
    else if (clientController != null) clientController.handleAction("buttonBack", null, 0);
  }

  private void updateMaxSize() {
    if (clientController == null || device == null || isClose || isDestroyed()) return;
    int width = activityFullBinding.textureViewLayout.getMeasuredWidth();
    int height = activityFullBinding.textureViewLayout.getMeasuredHeight();
    if (width <= 0 || height <= 0) return;
    ByteBuffer byteBuffer = ByteBuffer.allocate(8);
    byteBuffer.putInt(width);
    byteBuffer.putInt(height);
    byteBuffer.flip();
    clientController.handleAction("updateMaxSize", byteBuffer, 0);
    if (!device.customResolutionOnConnect && device.changeResolutionOnRunning) clientController.handleAction("writeByteBuffer", ControlPacket.createResizeDisplay(width, height), 0);
  }

  public void hide() {
    if (device == null || clientController == null) return;
    isClose = true;
    if (clientController.getTextureView().getParent() == activityFullBinding.textureViewLayout) {
      activityFullBinding.textureViewLayout.removeView(clientController.getTextureView());
    }
    finish();
  }

  // 设置按钮监听
  private void setButtonListener() {
    activityFullBinding.buttonBack.setOnClickListener(v -> clientController.handleAction("buttonBack", null, 0));
    activityFullBinding.buttonHome.setOnClickListener(v -> clientController.handleAction("buttonHome", null, 0));
    activityFullBinding.buttonSwitch.setOnClickListener(v -> clientController.handleAction("buttonSwitch", null, 0));
    MirrorControls.bind(activityFullBinding.barView, activityFullBinding.navBar, device, clientController,
      () -> setNavBarHide(activityFullBinding.navBar.getVisibility() == View.GONE), activityFullBinding.buttonAutoRotate);
    activityFullBinding.buttonMore.setOnClickListener(v -> changeBarView());
    new FloatingButton(activityFullBinding.buttonMore);
    activityFullBinding.buttonAutoRotate.setOnClickListener(v -> {
      autoRotate = !autoRotate;
      AppData.setting.setAutoRotate(autoRotate);
      updateRotationLabel();
    });
  }

  private void updateRotationLabel() {
    activityFullBinding.buttonAutoRotate.setImageResource(autoRotate ? R.drawable.un_auto : R.drawable.auto);
    int label = autoRotate ? R.string.mirror_lock : R.string.mirror_auto;
    activityFullBinding.buttonAutoRotate.setContentDescription(getString(label));
    ((android.widget.TextView) activityFullBinding.barView.findViewById(R.id.control_auto)).setText(label);
  }

  // 导航栏隐藏
  private void setNavBarHide(boolean isShow) {
    activityFullBinding.navBar.setVisibility(isShow ? View.VISIBLE : View.GONE);
    activityFullBinding.textureViewLayout.post(this::updateMaxSize);
  }

  private void changeBarView() {
    if (activityFullBinding.barView.getVisibility() != View.VISIBLE) {
      // Keep the handle accessible even after dragging it halfway up either edge.
      View ball = activityFullBinding.buttonMore;
      View root = activityFullBinding.getRoot();
      android.widget.FrameLayout.LayoutParams params =
        (android.widget.FrameLayout.LayoutParams) activityFullBinding.barView.getLayoutParams();
      float dp = getResources().getDisplayMetrics().density;
      boolean right = ball.getX() + ball.getWidth() / 2f > root.getWidth() / 2f;
      boolean bottom = ball.getY() >= root.getHeight() - 56 * dp;
      int gap = Math.round((bottom ? 8 : 52) * dp);
      boolean start = right == (root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
      params.gravity = android.view.Gravity.BOTTOM | (start ? android.view.Gravity.START : android.view.Gravity.END);
      params.setMarginStart(start ? gap : 0);
      params.setMarginEnd(start ? 0 : gap);
      int available = root.getHeight() - params.topMargin - params.bottomMargin;
      if (available > 0) params.height = Math.min(Math.round(464 * dp), available);
      if (root.getWidth() > 0) params.width = Math.max(1, Math.min(Math.round(264 * dp), root.getWidth() - gap));
      activityFullBinding.barView.setLayoutParams(params);
    }
    MirrorControls.toggle(activityFullBinding.barView);
  }

  private int lastOrientation = -1;

  @Override
  public void onSensorChanged(SensorEvent sensorEvent) {
    if (!autoRotate || Sensor.TYPE_ACCELEROMETER != sensorEvent.sensor.getType()) return;
    float[] values = sensorEvent.values;
    float x = values[0];
    float y = values[1];
    int newOrientation = lastOrientation;

    if (x > -3 && x < 3 && y >= 4.5) newOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
    else if (y > -3 && y < 3 && x >= 4.5) newOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
    else if (y > -3 && y < 3 && x <= -4.5) newOrientation = ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
    else if (x > -3 && x < 3 && y <= -4.5) newOrientation = ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT;

    if (lastOrientation != newOrientation) {
      lastOrientation = newOrientation;
      setRequestedOrientation(newOrientation);
    }
  }

  @Override
  public void onAccuracyChanged(Sensor sensor, int i) {

  }

  // 设置键盘监听
  private void setKeyEvent() {
    activityFullBinding.editText.requestFocus();
    activityFullBinding.editText.setOnKeyListener((v, keyCode, event) -> {
      if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
        clientController.handleAction("writeByteBuffer", ControlPacket.createKeyEvent(event.getKeyCode(), event.getMetaState()), 0);
        return true;
      }
      return false;
    });
  }
}
