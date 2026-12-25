package com.adblink.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.Configuration;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.os.Bundle;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.GridLayout;
import android.widget.Toast;

import com.adblink.app.client.Client;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.client.tools.GridStream;
import com.adblink.app.databinding.ActivityGridBinding;
import com.adblink.app.databinding.ItemGridBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.DeviceBatch;
import com.adblink.app.helper.DeviceHistory;
import com.adblink.app.helper.ViewTools;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class GridActivity extends Activity {
  private ActivityGridBinding ui;
  private final List<Tile> tiles = new ArrayList<>();
  private boolean started, opening;
  private final Runnable monitor = new Runnable() {
    @Override public void run() {
      if (!started) return;
      for (Tile tile : tiles) if (!tile.current()) tile.lost();
      AppData.uiHandler.postDelayed(this, 1000);
    }
  };

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    ui = ActivityGridBinding.inflate(getLayoutInflater());
    setContentView(ui.getRoot());
    ui.backButton.setOnClickListener(v -> finish());
    ArrayList<String> ids = getIntent().getStringArrayListExtra("devices");
    Set<String> seen = new HashSet<>();
    if (ids == null || ids.isEmpty() || ids.size() > 4) { invalid(); return; }
    for (String id : ids) {
      Device device = AppData.dbHelper.getByUUID(id);
      if (device == null || device.isTempDevice()) { invalid(); return; }
      DeviceBatch.Target target = new DeviceBatch.Target(device);
      if (target.session == null || !target.session.sessionId.equals(getIntent().getStringExtra("session/" + id))
          || !seen.add(target.session.sessionId)) { invalid(); return; }
      tiles.add(new Tile(target));
    }
    arrange(getResources().getConfiguration());
  }

  private void invalid() {
    Toast.makeText(this, R.string.multi_grid_unavailable, Toast.LENGTH_SHORT).show();
    finish();
  }

  private void arrange(Configuration config) {
    int count = tiles.size();
    if (count == 0) return;
    int columns = count == 1 || (count == 2 && config.orientation != Configuration.ORIENTATION_LANDSCAPE) ? 1 : 2;
    int rows = (count + columns - 1) / columns;
    // Keep TextureViews attached on rotation. Temporarily allow any row or column index.
    ui.tiles.setRowCount(GridLayout.UNDEFINED);
    ui.tiles.setColumnCount(GridLayout.UNDEFINED);
    int gap = Math.round(3 * getResources().getDisplayMetrics().density);
    for (int i = 0; i < count; i++) {
      View view = tiles.get(i).card.getRoot();
      GridLayout.LayoutParams params = new GridLayout.LayoutParams(
        GridLayout.spec(i / columns, GridLayout.FILL, 1f), GridLayout.spec(i % columns, GridLayout.FILL, 1f));
      params.width = params.height = 0;
      params.setMargins(gap, gap, gap, gap);
      if (view.getParent() == null) ui.tiles.addView(view, params);
      else view.setLayoutParams(params);
    }
    ui.tiles.setColumnCount(columns);
    ui.tiles.setRowCount(rows);
  }

  @Override public void onConfigurationChanged(Configuration config) {
    super.onConfigurationChanged(config);
    arrange(config);
  }

  @Override protected void onStart() {
    super.onStart();
    if (isFinishing()) return;
    started = true;
    opening = false;
    for (Tile tile : tiles) tile.start();
    monitor.run();
  }

  @Override protected void onStop() {
    started = false;
    AppData.uiHandler.removeCallbacks(monitor);
    for (Tile tile : tiles) tile.stop();
    super.onStop();
  }

  private void open(DeviceBatch.Target target) {
    if (opening || !started || !target.unchanged()) {
      Toast.makeText(this, R.string.adb_lost, Toast.LENGTH_SHORT).show();
      return;
    }
    opening = true;
    for (Tile tile : tiles) tile.stop();
    Client.openFromGrid(this, target.device, target.session, () -> {
      if (isDestroyed() || isFinishing()) return;
      opening = false;
      Toast.makeText(this, R.string.mirror_unavailable, Toast.LENGTH_SHORT).show();
      if (started) for (Tile tile : tiles) tile.start();
    });
  }

  private final class Tile implements TextureView.SurfaceTextureListener, GridStream.Listener {
    final ItemGridBinding card = ItemGridBinding.inflate(getLayoutInflater(), ui.tiles, false);
    final DeviceBatch.Target target;
    GridStream stream;
    int width, height;
    boolean failed;

    Tile(DeviceBatch.Target target) {
      this.target = target;
      Device device = target.device;
      card.name.setText(DeviceHistory.displayName(device));
      String endpoint = device.isNetworkDevice() ? device.address + ":" + device.adbPort : "USB · " + device.address;
      card.address.setText(endpoint);
      card.video.setOpaque(false);
      card.video.setSurfaceTextureListener(this);
      card.getRoot().setOnClickListener(v -> {
        if (opening || !current()) return;
        if (failed) { start(); return; }
        new AlertDialog.Builder(GridActivity.this).setTitle(R.string.multi_grid_open)
          .setMessage(DeviceBatch.label(device) + "\n\n" + getString(R.string.multi_grid_control))
          .setNegativeButton(android.R.string.cancel, null)
          .setPositiveButton(android.R.string.ok, (d, w) -> open(target)).show();
      });
    }

    boolean current() { return AdbTools.current(target.device) == target.session; }

    void state(int label, int dot) {
      card.name.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, 0, 0, 0);
      if (label != 0) card.state.setText(label);
      card.state.setVisibility(label == 0 ? View.GONE : View.VISIBLE);
    }

    void start() {
      if (!started || opening || stream != null) return;
      if (!current()) { lost(); return; }
      SurfaceTexture texture = card.video.getSurfaceTexture();
      if (texture == null) return;
      failed = false;
      width = height = 0;
      state(R.string.multi_grid_wait, R.drawable.dot_busy);
      stream = new GridStream(target.device, target.session, new Surface(texture), this);
      stream.start();
    }

    void stop() {
      if (stream != null) stream.close();
      stream = null;
      state(R.string.multi_grid_wait, R.drawable.dot_busy);
    }

    void lost() {
      stop();
      state(R.string.adb_lost, R.drawable.dot_idle);
    }

    @Override public void failed() {
      stop();
      failed = true;
      state(current() ? R.string.multi_grid_failed : R.string.adb_lost, R.drawable.dot_idle);
    }

    @Override public void size(int w, int h) {
      width = w;
      height = h;
      fit();
    }

    private void fit() {
      int w = card.video.getWidth(), h = card.video.getHeight();
      if (width == 0 || height == 0 || w == 0 || h == 0) return;
      float scale = Math.min((float) w / width, (float) h / height);
      Matrix transform = new Matrix();
      transform.setScale(width * scale / w, height * scale / h, w / 2f, h / 2f);
      card.video.setTransform(transform);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) { start(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { fit(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { stop(); return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {
      if (stream == null || width == 0 || card.state.getVisibility() == View.GONE) return;
      stream.firstFrame();
      state(0, R.drawable.dot_connected);
    }
  }
}
