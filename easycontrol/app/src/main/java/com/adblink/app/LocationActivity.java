package com.adblink.app;

import android.content.ClipData;
import android.content.ClipDescription;
import android.os.Bundle;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.databinding.ActivityLocationBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.PublicTools;
import com.adblink.app.helper.ViewTools;

public class LocationActivity extends DeviceManagerActivity {

  private static final int LOCATION_TIMEOUT_SECONDS = 12;

  private ActivityLocationBinding activityLocationBinding;
  private AdbTools.LocationInfo locationInfo;
  private Thread request;
  private final Runnable timeout = () -> {
    if (request != null) {
      request.interrupt();
      complete(locationInfo);
    }
  };

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activityLocationBinding = ActivityLocationBinding.inflate(getLayoutInflater());
    setContentView(activityLocationBinding.getRoot());

    if (!bindDevice(savedInstanceState)) return;

    activityLocationBinding.backButton.setOnClickListener(v -> finish());
    activityLocationBinding.buttonLocate.setOnClickListener(v -> locate());
    activityLocationBinding.buttonCopy.setOnClickListener(v -> copyCoordinates());
    activityLocationBinding.buttonMap.setOnClickListener(v -> openMap());
    setActionEnabled(false);
  }

  private void locate() {
    if (request != null || !active()) return;
    locationInfo = null;
    setActionEnabled(false);
    activityLocationBinding.buttonLocate.setEnabled(false);
    activityLocationBinding.buttonLocate.setAlpha(.5f);
    activityLocationBinding.locationStatus.setText(R.string.location_locating);
    activityLocationBinding.locationLatValue.setText("—");
    activityLocationBinding.locationLonValue.setText("—");
    activityLocationBinding.locationProviderValue.setText("—");
    activityLocationBinding.locationAccuracyValue.setText("—");
    activityLocationBinding.locationTimeValue.setText("—");
    request = new Thread(() -> {
      Thread owner = Thread.currentThread();
      try {
        AdbTools.LocationInfo result = AdbTools.getLocation(device, session, LOCATION_TIMEOUT_SECONDS, preview ->
          postResult(() -> {
            if (request != owner) return;
            showResult(preview);
            activityLocationBinding.locationStatus.setText("last_known".equals(preview.source)
              ? R.string.location_cached_searching : R.string.location_refining);
          }));
        postResult(() -> {
          if (request == owner) complete(result.success ? result : locationInfo);
        });
      } catch (Exception error) {
        postResult(() -> {
          if (request == owner) complete(locationInfo);
        });
      }
    }, "adb-location");
    AppData.uiHandler.postDelayed(timeout, (LOCATION_TIMEOUT_SECONDS + 6L) * 1000);
    request.start();
  }

  private void complete(AdbTools.LocationInfo result) {
    request = null;
    AppData.uiHandler.removeCallbacks(timeout);
    activityLocationBinding.buttonLocate.setEnabled(true);
    activityLocationBinding.buttonLocate.setAlpha(1f);
    showResult(result);
  }

  @Override protected void onDestroy() {
    AppData.uiHandler.removeCallbacks(timeout);
    if (request != null) request.interrupt();
    request = null;
    super.onDestroy();
  }

  private void showResult(AdbTools.LocationInfo info) {
    locationInfo = info;
    if (info == null || !info.success) {
      activityLocationBinding.locationStatus.setText(R.string.location_no_fix);
      Toast.makeText(this, R.string.location_no_fix, Toast.LENGTH_LONG).show();
      return;
    }
    int statusRes = R.string.location_ok;
    if ("last_known".equals(info.source)) {
      statusRes = R.string.location_cached;
    } else if (!info.locationEnabledBefore) {
      statusRes = R.string.location_enabled_auto;
    } else if (!info.gpsEnabledBefore) {
      statusRes = R.string.location_gps_enabled_auto;
    }
    activityLocationBinding.locationStatus.setText(statusRes);
    activityLocationBinding.locationLatValue.setText(String.format(Locale.US, "%.6f", info.latitude));
    activityLocationBinding.locationLonValue.setText(String.format(Locale.US, "%.6f", info.longitude));
    activityLocationBinding.locationProviderValue.setText(providerLabel("last_known".equals(info.source) ? "last_known" : info.provider));
    activityLocationBinding.locationAccuracyValue.setText(
      info.accuracy > 0 ? String.format(Locale.US, "±%.1f m", info.accuracy) : getString(R.string.location_unknown));
    activityLocationBinding.locationTimeValue.setText(
      info.timeMillis > 0 ? new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date(info.timeMillis))
        : getString(R.string.location_unknown));
    setActionEnabled(true);
  }

  private String providerLabel(String provider) {
    if (provider == null) return getString(R.string.location_unknown);
    if (provider.equals("gps")) return getString(R.string.location_provider_gps);
    if (provider.equals("network")) return getString(R.string.location_provider_network);
    if (provider.equals("passive")) return getString(R.string.location_provider_passive);
    if (provider.equals("fused")) return getString(R.string.location_fused);
    if (provider.equals("last_known")) return getString(R.string.location_provider_last_known);
    return provider;
  }

  private void setActionEnabled(boolean enabled) {
    activityLocationBinding.buttonCopy.setEnabled(enabled);
    activityLocationBinding.buttonMap.setEnabled(enabled);
    activityLocationBinding.buttonCopy.setAlpha(enabled ? 1f : 0.45f);
    activityLocationBinding.buttonMap.setAlpha(enabled ? 1f : 0.45f);
  }

  private void copyCoordinates() {
    if (locationInfo == null || !locationInfo.success) return;
    String text = String.format(Locale.US, "%.7f, %.7f", locationInfo.latitude, locationInfo.longitude);
    AppData.clipBoard.setPrimaryClip(ClipData.newPlainText(ClipDescription.MIMETYPE_TEXT_PLAIN, text));
    Toast.makeText(this, R.string.toast_copy, Toast.LENGTH_SHORT).show();
  }

  private void openMap() {
    if (locationInfo == null || !locationInfo.success) return;
    String url = "https://uri.amap.com/marker?position="
      + String.format(Locale.US, "%.7f,%.7f", locationInfo.longitude, locationInfo.latitude)
      + "&name=ADBLink";
    PublicTools.startUrl(this, url);
  }
}
