package com.adblink.app.client.view;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.adblink.app.R;
import com.adblink.app.client.tools.ClientController;
import com.adblink.app.databinding.ViewMirrorControlsBinding;
import com.adblink.app.entity.Device;

import java.util.ArrayList;
import java.util.List;

/** A saved order per device. A floating window cannot host an Activity dialog, so edit inline. */
final class MirrorShortcuts {
  private enum Item {
    BACK(R.drawable.caret_left, R.string.remote_back, "buttonBack"),
    HOME(R.drawable.o, R.string.remote_home, "buttonHome"),
    RECENT(R.drawable.square, R.string.remote_recent, "buttonSwitch"),
    CAPTURE(R.drawable.ic_capture, R.id.control_snapshot),
    RECORD(R.drawable.ic_camera, R.id.control_record),
    PAD(R.drawable.ic_pointer, R.id.control_pad),
    STATS(R.drawable.ic_stats, R.id.control_stats),
    UP(R.drawable.plus, R.id.control_up),
    DOWN(R.drawable.minus, R.id.control_down),
    DIM(R.drawable.ic_dark, R.id.control_light_off),
    LIGHT(R.drawable.ic_sun, R.id.control_light),
    ROTATE(R.drawable.un_auto, R.id.control_rotate),
    WINDOW(R.drawable.window_restore, R.id.control_mode),
    SWITCH(R.drawable.ic_swap, R.id.control_switch),
    END(R.drawable.ic_dismiss, R.id.control_close);

    final int icon, id;
    final String action;
    Item(int icon, int id) { this(icon, id, null); }
    Item(int icon, int id, String action) { this.icon = icon; this.id = id; this.action = action; }
  }

  private final ViewGroup panel;
  private final ViewMirrorControlsBinding ui;
  private final ClientController controller;
  private final Context context;
  private final SharedPreferences preferences;
  private final String key;
  private final boolean app;
  private final List<Item> saved = new ArrayList<>(), draft = new ArrayList<>();

  MirrorShortcuts(ViewGroup panel, ViewMirrorControlsBinding ui, Device device, ClientController controller) {
    this.panel = panel;
    this.ui = ui;
    this.controller = controller;
    context = panel.getContext();
    app = !device.startApp.isEmpty();
    key = device.isTempDevice() ? "single-app" : "device/" + device.uuid;
    preferences = context.getSharedPreferences("mirror_shortcuts", Context.MODE_PRIVATE);
    ui.controlEdit.setOnClickListener(v -> {
      draft.clear();
      draft.addAll(saved);
      edit();
      ui.shortcutEditor.setVisibility(View.VISIBLE);
      ui.mirrorScroll.restoreScroll(0);
    });
    load();
    ui.shortcuts.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
      public void onViewAttachedToWindow(View v) {
        v.post(() -> { if (v.isAttachedToWindow()) load(); });
      }
      public void onViewDetachedFromWindow(View v) {}
    });
  }

  private boolean allowed(Item item) { return !app || (item != Item.HOME && item != Item.RECENT); }

  private void load() {
    saved.clear();
    String defaults = app ? "BACK,CAPTURE,RECORD,PAD" : "BACK,HOME,RECENT,CAPTURE";
    for (String token : preferences.getString(key, defaults).split(",")) {
      try {
        Item item = Item.valueOf(token);
        if (allowed(item) && !saved.contains(item) && saved.size() < 4) saved.add(item);
      } catch (IllegalArgumentException obsolete) { /* Removed in a different version. */ }
    }
    if (saved.isEmpty()) saved.add(Item.BACK);
    ui.shortcuts.removeAllViews();
    for (Item item : saved) {
      ImageView icon = new ImageView(context);
      int inset = dp(12);
      icon.setPadding(inset, inset, inset, inset);
      icon.setImageResource(item == Item.WINDOW && panel.getRootView().findViewById(R.id.button_more) == null
        ? R.drawable.expand : item.icon);
      icon.setColorFilter(context.getResources().getColor(item == Item.END ? R.color.alert : R.color.primary));
      icon.setBackgroundResource(item == Item.END ? R.drawable.danger_action : R.drawable.secondary_action);
      icon.setOnClickListener(v -> {
        if (controller == null) return;
        if (item.action != null) {
          controller.handleAction(item.action, null, 0);
          panel.setVisibility(View.GONE);
        } else {
          panel.findViewById(R.id.tab_window).performClick();
          panel.findViewById(item.id).performClick();
        }
      });
      LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1);
      if (ui.shortcuts.getChildCount() > 0) params.setMarginStart(dp(4));
      ui.shortcuts.addView(icon, params);
    }
    refresh();
  }

  void refresh() {
    for (int i = 0; i < saved.size(); i++) ui.shortcuts.getChildAt(i).setContentDescription(title(saved.get(i)));
  }

  private CharSequence title(Item item) {
    return item.action != null ? context.getString(item.id) : ((TextView) panel.findViewById(item.id)).getText();
  }

  private int dp(int value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

  private void edit() {
    LinearLayout editor = ui.shortcutEditor;
    editor.removeAllViews();
    TextView tip = new TextView(context, null, 0, R.style.Caption);
    tip.setText(R.string.mirror_shortcut_help);
    tip.setPadding(dp(8), dp(8), dp(8), dp(8));
    editor.addView(tip);
    TextView save = new TextView(context, null, 0, R.style.PrimaryAction);
    save.setText(R.string.mirror_shortcut_save);
    save.setEnabled(!draft.isEmpty());
    save.setAlpha(save.isEnabled() ? 1f : .45f);
    save.setOnClickListener(v -> {
      preferences.edit().putString(key, android.text.TextUtils.join(",", draft)).apply();
      editor.setVisibility(View.GONE);
      load();
      ui.mirrorScroll.restoreScroll(0);
    });
    editor.addView(save, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    for (Item item : Item.values()) {
      if (!allowed(item)) continue;
      TextView choice = new TextView(context, null, 0, R.style.MirrorControl);
      int index = draft.indexOf(item);
      choice.setText(index < 0 ? title(item) : context.getString(R.string.mirror_shortcut_number, index + 1, title(item)));
      if (index >= 0) choice.setTextColor(context.getResources().getColor(R.color.primary));
      choice.setOnClickListener(v -> {
        if (!draft.remove(item)) {
          if (draft.size() == 4) {
            Toast.makeText(context, R.string.mirror_shortcut_limit, Toast.LENGTH_SHORT).show();
            return;
          }
          draft.add(item);
        }
        edit();
      });
      editor.addView(choice, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
    TextView cancel = new TextView(context, null, 0, R.style.SecondaryAction);
    cancel.setText(android.R.string.cancel);
    cancel.setOnClickListener(v -> {
      editor.setVisibility(View.GONE);
      ui.mirrorScroll.restoreScroll(0);
    });
    editor.addView(cancel, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
  }
}
