package com.adblink.app.helper;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.adblink.app.R;
import com.adblink.app.databinding.ViewDeviceToolsBinding;

import java.util.ArrayList;

final class FavoriteTools {
  private final ViewDeviceToolsBinding ui;
  private final String uuid;
  private final Context context;
  private final TextView[] tools;
  private final SharedPreferences preferences;

  FavoriteTools(ViewDeviceToolsBinding ui, String uuid) {
    this.ui = ui;
    this.uuid = uuid;
    context = ui.getRoot().getContext();
    preferences = context.getSharedPreferences("favorite_tools", Context.MODE_PRIVATE);
    tools = new TextView[]{ui.cardFileManager, ui.cardAppManager, ui.cardShell, ui.cardPushFile, ui.cardLog,
      ui.cardDownload, ui.cardRemote, ui.cardScreenshot, ui.cardCamera, ui.cardMic, ui.cardLocation, ui.cardTelemetry, ui.cardQr};
    ui.editPins.setOnClickListener(v -> edit());
    render();
  }

  private String key(TextView tool) {
    return context.getResources().getResourceEntryName(tool.getId());
  }

  private ArrayList<String> selection() {
    ArrayList<String> result = new ArrayList<>();
    for (String id : preferences.getString(uuid, "card_file_manager,card_app_manager,card_shell").split(",")) {
      for (TextView tool : tools) if (key(tool).equals(id) && !result.contains(id) && result.size() < 3) result.add(id);
    }
    return result;
  }

  private void render() {
    ui.pins.removeAllViews();
    for (String id : selection()) {
      for (TextView tool : tools) {
        if (!id.equals(key(tool))) continue;
        TextView pin = new TextView(context, null, 0, R.style.SecondaryAction);
        pin.setText(tool.getText());
        pin.setTextSize(13);
        Drawable icon = tool.getCompoundDrawablesRelative()[0];
        if (icon != null && icon.getConstantState() != null) {
          pin.setCompoundDrawablesRelativeWithIntrinsicBounds(null, icon.getConstantState().newDrawable(context.getResources()), null, null);
        }
        pin.setCompoundDrawablePadding(dp(6));
        pin.setPadding(dp(4), dp(12), dp(4), dp(12));
        pin.setOnClickListener(v -> tool.callOnClick());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
        if (ui.pins.getChildCount() != 0) params.setMarginStart(dp(8));
        ui.pins.addView(pin, params);
      }
    }
  }

  private int dp(int value) {
    return Math.round(value * context.getResources().getDisplayMetrics().density);
  }

  private void edit() {
    ArrayList<String> chosen = selection();
    CharSequence[] labels = new CharSequence[tools.length];
    boolean[] checked = new boolean[tools.length];
    for (int i = 0; i < tools.length; i++) {
      labels[i] = tools[i].getText();
      checked[i] = chosen.contains(key(tools[i]));
    }
    new AlertDialog.Builder(context).setTitle(R.string.quick_limit)
      .setMultiChoiceItems(labels, checked, (d, index, enabled) -> {
        String id = key(tools[index]);
        if (!enabled) chosen.remove(id);
        else if (chosen.size() < 3) chosen.add(id);
        else {
          ((AlertDialog)d).getListView().setItemChecked(index, false);
          Toast.makeText(context, R.string.quick_limit, Toast.LENGTH_SHORT).show();
        }
      }).setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(android.R.string.ok, (d, which) -> {
        if (!ui.getRoot().isAttachedToWindow()) return;
        preferences.edit().putString(uuid, android.text.TextUtils.join(",", chosen)).apply();
        render();
      }).show();
  }
}
