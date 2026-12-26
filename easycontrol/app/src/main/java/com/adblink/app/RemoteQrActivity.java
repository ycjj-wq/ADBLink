package com.adblink.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import com.adblink.app.adb.Adb;
import com.adblink.app.client.Client;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.client.tools.AdbTcp;
import com.adblink.app.client.view.FullActivity;
import com.adblink.app.helper.DeviceHistory;
import com.adblink.app.client.tools.ClientController;
import com.adblink.app.databinding.ActivityRemoteQrBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.ViewTools;
import com.adblink.app.qr.QrAlbum;
import com.adblink.app.qr.QrChannel;
import com.adblink.app.qr.QrPreview;
import com.adblink.app.qr.QrReader;
import com.adblink.protocol.QrProtocol;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class RemoteQrActivity extends DeviceManagerActivity {
  private static final int PHOTO = 1, SCAN = 2, SHARE = 3;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private ActivityRemoteQrBinding ui;
  private String playerId;
  private QrChannel operation;
  private Future<?> job;
  private QrPreview preview;
  private boolean sharing, sampling, resumed;
  private int pendingCamera;
  private AlertDialog problem;
  private final Runnable timeout = () -> stop(sharing && preview == null
      ? R.string.qr_connect_timeout : R.string.qr_timeout);

  public static void fromMirror(Context context, Device device, ClientController controller) {
    Adb adb = AdbTools.current(device);
    if (adb == null || Client.mirrorDevice(device.uuid, controller.playerId) == null) {
      Toast.makeText(context, R.string.mirror_unavailable, Toast.LENGTH_SHORT).show();
      return;
    }
    Intent intent = new Intent(context, RemoteQrActivity.class).putExtra("uuid", device.uuid)
        .putExtra("sessionId", adb.sessionId).putExtra("playerId", controller.playerId);
    if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    context.startActivity(intent);
  }

  @Override protected Device resolveDevice(String uuid) {
    playerId = getIntent().getStringExtra("playerId");
    return playerId == null ? super.resolveDevice(uuid) : Client.mirrorDevice(uuid, playerId);
  }

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    if (!bindDevice(state)) return;
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    ui = ActivityRemoteQrBinding.inflate(getLayoutInflater());
    setContentView(ui.getRoot());
    ui.backButton.setOnClickListener(v -> finish());
    String endpoint = device.isNetworkDevice() ? AdbTcp.endpoint(device.address, device.adbPort) : device.address;
    String name = DeviceHistory.displayName(device);
    ui.target.setText(name.equals(device.address) || device.isTempDevice() ? endpoint : getString(R.string.qr_target, name, endpoint));
    ui.target.getCompoundDrawablesRelative()[0].mutate().setTint(getResources().getColor(R.color.acid));
    if (playerId != null) ui.screen.setText(R.string.qr_mirror);
    ui.photo.setOnClickListener(v -> pick());
    ui.screen.setOnClickListener(v -> screen());
    ui.scan.setOnClickListener(v -> camera(SCAN));
    ui.stop.setOnClickListener(v -> stop(R.string.qr_stopped));
    ui.floatMirror.setOnClickListener(v -> {
      ClientController controller = Client.getClientController(device.uuid);
      if (controller != null && Client.mirrorDevice(device.uuid, controller.playerId) != null && FullActivity.canFloat()) {
        controller.handleAction("changeToSmall", null, 0);
        v.setVisibility(View.GONE);
      }
    });
    ui.stream.setOnClickListener(v -> confirm(R.string.qr_stream, getString(R.string.qr_confirm, ui.target.getText()),
        () -> camera(SHARE)));
    ui.copy.setOnClickListener(v -> copy());
    ui.send.setOnClickListener(v -> {
      String text = ui.result.getText().toString();
      task(R.string.qr_send_error, channel -> channel.clipboard(text) ? R.string.qr_sent : R.string.qr_send_error);
    });
    ui.push.setOnClickListener(v -> confirm(R.string.qr_push, getString(R.string.qr_push_confirm), () -> {
      String text = ui.result.getText().toString();
      task(R.string.qr_push_error, channel -> QrAlbum.push(device, session, text) ? R.string.qr_pushed : R.string.qr_index_error);
    }));
    ui.cleanup.setOnClickListener(v -> task(R.string.qr_cleanup_error,
        channel -> QrAlbum.clear(session) ? R.string.qr_cleaned : R.string.qr_cleanup_error));
  }

  private void confirm(int label, String message, Runnable action) {
    if (operation != null || !active()) return;
    new AlertDialog.Builder(this).setTitle(label).setMessage(message)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(label == R.string.qr_stream ? R.string.qr_connect : label, (dialog, which) -> action.run()).show();
  }

  private void copy() {
    ClipData data = ClipData.newPlainText(QrProtocol.CLIP_LABEL, ui.result.getText().toString());
    if (Build.VERSION.SDK_INT >= 24) {
      PersistableBundle extras = new PersistableBundle();
      extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
      data.getDescription().setExtras(extras);
    }
    AppData.clipBoard.setPrimaryClip(data);
    ui.status.setText(R.string.qr_copied);
  }

  private void pick() {
    if (operation != null || !active()) return;
    try {
      startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
          .setType("image/*"), PHOTO);
    } catch (RuntimeException unavailable) {
      ui.status.setText(R.string.qr_read_error);
    }
  }

  @Override protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != PHOTO || result != RESULT_OK || data == null || data.getData() == null || !active()) return;
    ui.result.setText("");
    begin(R.string.qr_busy, false);
    submit(R.string.qr_read_error, channel -> decoded(QrReader.photo(getContentResolver(), data.getData())));
  }

  private void screen() {
    if (operation != null || !active()) return;
    ui.result.setText("");
    begin(R.string.qr_busy, false);
    if (playerId == null) {
      submit(R.string.qr_read_error, channel -> decoded(channel.screen()));
      return;
    }
    // A single-app mirror can have its own display. Never fall back to the default screen.
    ClientController controller = Client.getClientController(device.uuid);
    if (controller == null || !playerId.equals(controller.playerId) || Client.mirrorDevice(device.uuid, playerId) == null) {
      stop(R.string.mirror_unavailable);
      return;
    }
    try {
      Bitmap frame = QrReader.mirror(controller.getTextureView(), controller.getVideoSize());
      submit(R.string.qr_read_error, channel -> decoded(QrReader.decodeScreen(frame)));
    } catch (RuntimeException failed) {
      stop(R.string.qr_read_error);
    }
  }

  private Runnable decoded(String text) {
    return () -> {
      if (text == null || text.isEmpty()) {
        stop(R.string.qr_missing);
      } else {
        ui.result.setText(text);
        stop(R.string.qr_found);
      }
    };
  }

  private void camera(int mode) {
    if (operation != null || !active()) return;
    if (!resumed) {
      pendingCamera = mode;
      return;
    }
    if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
      try {
        requestPermissions(new String[]{Manifest.permission.CAMERA}, mode);
      } catch (RuntimeException unavailable) {
        permissionDenied();
      }
      return;
    }
    boolean live = mode == SHARE;
    begin(live ? R.string.qr_checking : R.string.qr_scanning, true);
    sharing = live;
    if (!live) {
      preview();
      return;
    }
    submit(R.string.qr_connect_error, channel -> {
      int status = channel.camera();
      return () -> {
        switch (status) {
          case QrProtocol.READY:
            ui.status.setText(R.string.qr_opening);
            preview();
            break;
          case QrProtocol.TOO_OLD: stop(R.string.qr_too_old); break;
          case QrProtocol.REGISTRATION_FAILED: stop(R.string.qr_registration_error); break;
          case QrProtocol.UNSUPPORTED: stop(R.string.qr_unsupported); break;
          case QrProtocol.DENIED: stop(R.string.qr_denied); break;
          default: stop(R.string.qr_connect_error);
        }
      };
    });
  }

  @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(code, permissions, results);
    if (ui == null || (code != SCAN && code != SHARE)) return;
    if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED) {
      permissionDenied();
    } else {
      camera(code);
    }
  }

  private void permissionDenied() {
    pendingCamera = 0;
    ui.page.scrollTo(0, 0);
    ui.status.setText(R.string.qr_permission);
    if (!active()) return;
    problem = new AlertDialog.Builder(this).setTitle(R.string.qr_permission_title).setMessage(R.string.qr_permission)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.qr_settings, (dialog, which) -> {
          try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", getPackageName(), null)));
          } catch (RuntimeException unavailable) {
            Toast.makeText(this, R.string.qr_permission, Toast.LENGTH_LONG).show();
          }
        }).show();
  }

  private void showProblem(int message) {
    if (!resumed || !active()) return;
    AlertDialog.Builder dialog = new AlertDialog.Builder(this)
        .setTitle(R.string.qr_not_sharing).setMessage(message)
        .setNegativeButton(android.R.string.cancel, null)
        .setNeutralButton(R.string.qr_photo, (d, which) -> pick());
    if (message != R.string.qr_camera_error) {
      dialog.setPositiveButton(R.string.qr_scan, (d, which) -> camera(SCAN));
    }
    problem = dialog.show();
  }

  private void preview() {
    ui.stop.setText(R.string.qr_stop);
    if (sharing && FullActivity.canFloat() && Client.isMirroring(device.uuid)) {
      ui.floatMirror.setVisibility(View.VISIBLE);
    }
    ui.viewfinder.setVisibility(View.VISIBLE);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    preview = new QrPreview(ui.preview, getWindowManager().getDefaultDisplay().getRotation() * 90,
        this::sample, () -> stop(R.string.qr_camera_error));
    armTimeout(12000);
  }

  private void sample() {
    if (sampling || operation == null || !resumed || !active()) return;
    boolean live = sharing;
    Bitmap frame;
    try {
      frame = QrReader.snapshot(ui.preview, QrProtocol.MAX_SIDE);
    } catch (RuntimeException failed) {
      stop(R.string.qr_camera_error);
      return;
    }
    if (frame == null) return;
    if (!live) ui.connectionProgress.setVisibility(View.GONE);
    sampling = true;
    armTimeout(12000);
    submit(live ? R.string.qr_stream_error : R.string.qr_camera_error, channel -> {
      if (live) {
        try {
          int status = channel.frame(frame);
          if (status != QrProtocol.DELIVERED && status != QrProtocol.WAITING) throw new java.io.IOException();
          return () -> {
            ui.connectionProgress.setVisibility(View.GONE);
            int label = status == QrProtocol.DELIVERED ? R.string.qr_live : R.string.qr_waiting;
            if (!getString(label).contentEquals(ui.status.getText())) ui.status.setText(label);
            sampling = false;
          };
        } finally {
          frame.recycle();
        }
      }
      String text = QrReader.camera(frame);
      return text == null ? () -> sampling = false : decoded(text);
    });
  }

  private interface Task { int run(QrChannel channel) throws Exception; }
  private interface Work { Runnable run(QrChannel channel) throws Exception; }

  private void task(int error, Task task) {
    if (operation != null || !active()) return;
    begin(R.string.qr_busy, false);
    submit(error, channel -> {
      int status = task.run(channel);
      return () -> stop(status);
    });
  }

  private void submit(int error, Work work) {
    QrChannel token = operation;
    job = worker.submit(() -> {
      try {
        Runnable result = work.run(token);
        runOnUiThread(() -> { if (operation == token && active()) result.run(); });
      } catch (Exception failed) {
        int reason = failed instanceof QrReader.BlackScreenException ? R.string.qr_black_screen : error;
        runOnUiThread(() -> { if (operation == token && active()) stop(reason); });
      }
    });
  }

  private void begin(int status, boolean camera) {
    operation = new QrChannel(device, session);
    if (camera) ui.result.setText("");
    ui.page.scrollTo(0, 0);
    ui.status.setText(status);
    ui.connectionProgress.setVisibility(View.VISIBLE);
    ui.stop.setText(status == R.string.qr_checking ? android.R.string.cancel : R.string.qr_stop);
    ui.stop.setVisibility(camera ? View.VISIBLE : View.GONE);
    ui.sources.setVisibility(View.GONE);
    ui.resultCard.setVisibility(View.GONE);
    ui.cleanupCard.setVisibility(View.GONE);
    ui.experiment.setVisibility(View.GONE);
    armTimeout(25000);
  }

  private void armTimeout(long ms) {
    AppData.uiHandler.removeCallbacks(timeout);
    AppData.uiHandler.postDelayed(timeout, ms);
  }

  private void stop(int status) {
    boolean explain = sharing && status != R.string.qr_stopped;
    ui.connectionProgress.setVisibility(View.GONE);
    AppData.uiHandler.removeCallbacks(timeout);
    if (operation != null) operation.close();
    operation = null;
    if (job != null) job.cancel(true);
    job = null;
    if (preview != null) preview.close();
    preview = null;
    sampling = sharing = false;
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    ui.viewfinder.setVisibility(View.GONE);
    ui.floatMirror.setVisibility(View.GONE);
    ui.stop.setVisibility(View.GONE);
    ui.sources.setVisibility(View.VISIBLE);
    ui.resultCard.setVisibility(ui.result.length() > 0 ? View.VISIBLE : View.GONE);
    ui.experiment.setVisibility(View.VISIBLE);
    ui.status.setText(status);
    refreshCleanup();
    if (explain) showProblem(status);
  }

  private void refreshCleanup() {
    if (operation == null) ui.cleanupCard.setVisibility(QrAlbum.hasFiles(session) ? View.VISIBLE : View.GONE);
  }

  private final Runnable connectionCheck = new Runnable() {
    @Override public void run() {
      if (!resumed || !active()) return;
      if (playerId != null && Client.mirrorDevice(device.uuid, playerId) == null) {
        finish();
        return;
      }
      refreshCleanup();
      AppData.uiHandler.postDelayed(this, 1000);
    }
  };

  @Override protected void onResume() {
    super.onResume();
    if (ui == null || isFinishing()) return;
    resumed = true;
    connectionCheck.run();
    int requested = pendingCamera;
    pendingCamera = 0;
    if (requested != 0) camera(requested);
  }

  @Override protected void onPause() {
    resumed = false;
    AppData.uiHandler.removeCallbacks(connectionCheck);
    if (sharing || preview != null) stop(R.string.qr_stopped);
    super.onPause();
  }

  @Override protected void onDestroy() {
    if (problem != null) problem.dismiss();
    if (operation != null) stop(R.string.qr_stopped);
    worker.shutdownNow();
    super.onDestroy();
  }
}
