package com.adblink.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.TextView;
import android.os.Bundle;
import android.widget.Toast;

import com.adblink.app.databinding.ActivitySetBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.PublicTools;
import com.adblink.app.helper.ViewTools;
import com.adblink.app.helper.LicenseNotices;

public class SetActivity extends Activity {
  private ActivitySetBinding activitySetBinding;
  private TextView overlayPermission;

  @Override
  protected void onResume() {
    super.onResume();
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      overlayPermission.setText(Settings.canDrawOverlays(this) ? R.string.overlay_enabled : R.string.overlay_disabled);
    }
  }

  @Override
  public void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activitySetBinding = ActivitySetBinding.inflate(this.getLayoutInflater());
    setContentView(activitySetBinding.getRoot());
    // 设置页面
    drawUi();
    setButtonListener();
  }

  // 设置默认值
  private void drawUi() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      overlayPermission = ViewTools.createTextCard(this, "", () -> {
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
        try {
          startActivity(intent);
        } catch (android.content.ActivityNotFoundException e) {
          Toast.makeText(this, R.string.main_float_permission, Toast.LENGTH_LONG).show();
        }
      }).text;
      activitySetBinding.setOther.addView(overlayPermission);
    }
    activitySetBinding.setOther.addView(ViewTools.createSwitchCard(this, getString(R.string.set_other_recent_first), getString(R.string.set_other_recent_first_detail), AppData.setting.getRecentFirst(), isChecked -> AppData.setting.setRecentFirst(isChecked)).getRoot(), 0);
    activitySetBinding.setOther.addView(ViewTools.createSwitchCard(this, getString(R.string.external_control),
      getString(R.string.external_control_detail), AppData.setting.getExternalControl(), AppData.setting::setExternalControl).getRoot());
    activitySetBinding.setOther.addView(ViewTools.createTextCard(this, getString(R.string.set_other_ip), () -> startActivity(new Intent(this, IpActivity.class))).getRoot());
    activitySetBinding.setOther.addView(ViewTools.createTextCard(this, getString(R.string.set_other_custom_key), () -> startActivity(new Intent(this, AdbKeyActivity.class))).getRoot());
    activitySetBinding.setOther.addView(ViewTools.createTextCard(this, getString(R.string.set_other_reset_key), () -> {
      new AlertDialog.Builder(this).setMessage(R.string.reset_key_warning)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.set_other_reset_key, (dialog, which) -> {
          AppData.keyPair = PublicTools.reGenerateAdbKeyPair();
          Toast.makeText(this, AppData.keyPair == null ? R.string.toast_fail : R.string.toast_success, Toast.LENGTH_SHORT).show();
        }).show();
    }).getRoot());
    activitySetBinding.setOther.addView(ViewTools.createTextCard(this, getString(R.string.set_other_locale), () -> {
      AppData.setting.setLocale(AppData.setting.getLocale().equals("en") ? "zh" : "en");
      recreate();
    }).getRoot());
    // 关于
    activitySetBinding.setAbout.addView(ViewTools.createTextCard(this, getString(R.string.set_about_website), () -> PublicTools.startUrl(this, "https://github.com/ycjj-wq/ADBLink")).getRoot());
    activitySetBinding.setAbout.addView(ViewTools.createTextCard(this, getString(R.string.set_about_license), () -> LicenseNotices.show(this)).getRoot());
    activitySetBinding.setAbout.addView(ViewTools.createTextCard(this, getString(R.string.set_about_version, BuildConfig.VERSION_NAME), () -> PublicTools.startUrl(this, "https://github.com/ycjj-wq/ADBLink/releases/latest")).getRoot());
  }

  // 设置按钮监听
  private void setButtonListener() {
    activitySetBinding.cardDiagnostics.setOnClickListener(v -> startActivity(new Intent(this, DiagnosticLogActivity.class)));
    activitySetBinding.cardFastboot.setOnClickListener(v -> startActivity(new Intent(this, FastbootActivity.class)));
    activitySetBinding.backButton.setOnClickListener(v -> finish());
  }
}
