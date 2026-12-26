package com.adblink.app;

import android.app.Activity;
import android.app.Dialog;
import android.os.Bundle;
import android.util.Pair;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import com.adblink.app.adb.Adb;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.databinding.ItemLoadingBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.ViewTools;

/** Keep each tool bound to the session that opened it, including after recreation. */
abstract class DeviceManagerActivity extends Activity {
  protected Device device;
  protected Adb session;
  private Dialog operation;
  private int loadId;
  private Runnable timeout;

  protected Device resolveDevice(String uuid) {
    return uuid == null ? null : AppData.dbHelper.getByUUID(uuid);
  }

  protected boolean bindDevice(Bundle saved) {
    String uuid = getIntent().getStringExtra("uuid");
    device = resolveDevice(uuid);
    session = AdbTools.current(device);
    String expected = getIntent().getStringExtra("sessionId");
    if (session == null || (expected != null && !session.sessionId.equals(expected))
        || (saved != null && !session.sessionId.equals(saved.getString("sessionId")))) {
      disconnected();
      return false;
    }
    return true;
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (session != null) state.putString("sessionId", session.sessionId);
  }

  @Override protected void onResume() {
    super.onResume();
    active();
  }

  private void disconnected() {
    Toast.makeText(this, R.string.adb_lost, Toast.LENGTH_SHORT).show();
    finish();
  }

  protected boolean active() {
    if (isFinishing() || isDestroyed()) return false;
    if (session != null && session == AdbTools.current(device)) return true;
    disconnected();
    return false;
  }

  // List refreshes can overlap a directory change or a system picker result.
  // Show progress inline, and let only the latest request update the list.
  protected int beginLoad(int error) {
    if (timeout != null) AppData.uiHandler.removeCallbacks(timeout);
    int id = ++loadId;
    showListState(R.string.loading_text, true);
    timeout = () -> failLoad(id, error);
    AppData.uiHandler.postDelayed(timeout, 20000);
    return id;
  }

  private void showListState(int text, boolean loading) {
    TextView empty = findViewById(R.id.empty);
    empty.setText(text);
    View refresh = findViewById(R.id.button_refresh);
    refresh.setEnabled(!loading);
    refresh.setAlpha(loading ? 0.4f : 1f);
  }

  protected boolean currentLoad(int id) {
    return id == loadId && active();
  }

  protected boolean finishLoad(int id, int text) {
    if (!currentLoad(id)) return false;
    AppData.uiHandler.removeCallbacks(timeout);
    timeout = null;
    showListState(text, false);
    return true;
  }

  protected void failLoad(int id, int error) {
    if (timeout == null || !finishLoad(id, error)) return;
    ++loadId;
    Toast.makeText(this, error, Toast.LENGTH_LONG).show();
  }

  protected Pair<ItemLoadingBinding, Dialog> operationDialog() {
    Pair<ItemLoadingBinding, Dialog> loading = ViewTools.createLoading(this);
    operation = loading.second;
    return loading;
  }

  protected void postResult(Runnable result) {
    AppData.uiHandler.post(() -> {
      if (active()) result.run();
    });
  }

  @Override protected void onDestroy() {
    ++loadId;
    if (timeout != null) AppData.uiHandler.removeCallbacks(timeout);
    if (operation != null) operation.dismiss();
    super.onDestroy();
  }
}
