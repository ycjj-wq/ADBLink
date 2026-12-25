package com.adblink.app.client.view;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.adblink.app.R;
import com.adblink.app.client.tools.ClientController;
import com.adblink.app.client.tools.StreamQuality;
import com.adblink.app.databinding.ViewMirrorControlsBinding;

final class QualityMenu {
  private static final int[] NAMES = {R.string.quality_default, R.string.quality_low, R.string.quality_fast,
    R.string.quality_normal, R.string.quality_high, R.string.quality_custom};
  private final Context context;
  private final ViewGroup panel;
  private final ViewMirrorControlsBinding ui;
  private final ClientController controller;
  private final StreamQuality quality;
  private final LinearLayout custom;
  private final Runnable[] reload = new Runnable[3];

  QualityMenu(ViewGroup panel, ViewMirrorControlsBinding ui, ClientController controller) {
    this.panel = panel;
    this.ui = ui;
    this.controller = controller;
    context = panel.getContext();
    quality = controller.quality;
    ui.controlQuality.setOnClickListener(v -> {
      // The other window may have changed these values while this one was detached.
      for (Runnable restore : reload) restore.run();
      customVisible(false);
      ui.switchChoices.setVisibility(View.GONE);
      boolean open = ui.qualityChoices.getVisibility() != View.VISIBLE;
      ui.qualityChoices.setVisibility(open ? View.VISIBLE : View.GONE);
      if (open) ui.mirrorScroll.restoreScroll(ui.windowPage.getTop() + ui.controlQuality.getTop());
    });
    choice(context.getString(R.string.quality_auto), v -> select(3, true));
    TextView description = new TextView(context, null, 0, R.style.Caption);
    description.setText(R.string.quality_auto_note);
    int pad = Math.round(10 * context.getResources().getDisplayMetrics().density);
    description.setPadding(pad, 0, pad, pad);
    ui.qualityChoices.addView(description);
    for (int i = 0; i < StreamQuality.CUSTOM; i++) {
      int index = i;
      int[] preset = quality.get(i);
      choice(context.getString(R.string.quality_detail, context.getString(NAMES[i]), preset[0], preset[1], preset[2]),
        v -> select(index, false));
    }
    custom = new LinearLayout(context);
    custom.setOrientation(LinearLayout.VERTICAL);
    custom.setPadding(pad, 0, pad, pad);
    customVisible(false);
    choice(context.getString(R.string.quality_custom), v -> {
      boolean show = custom.getVisibility() != View.VISIBLE;
      customVisible(show);
      if (show) ui.mirrorScroll.restoreScroll(ui.windowPage.getTop() + ui.qualityChoices.getTop() + v.getTop());
    });
    ui.qualityChoices.addView(custom);
    int[] draft = quality.get(StreamQuality.CUSTOM);
    slider(draft, 0, R.string.quality_size, 480, 4096, 16);
    slider(draft, 1, R.string.quality_rate, 1, 120, 1);
    slider(draft, 2, R.string.quality_bit, 1, 50, 1);
    TextView use = new TextView(context, null, 0, R.style.PrimaryAction);
    use.setText(R.string.quality_use);
    use.setOnClickListener(v -> {
      if (!controller.recorder.active()) quality.setCustom(draft[0], draft[1], draft[2]);
      select(StreamQuality.CUSTOM, false);
    });
    custom.addView(use, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    render();
  }

  private void customVisible(boolean visible) {
    custom.setVisibility(visible ? View.VISIBLE : View.GONE);
  }

  private void choice(String text, View.OnClickListener action) {
    TextView choice = new TextView(context, null, 0, R.style.MirrorControl);
    choice.setText(text);
    choice.setOnClickListener(action);
    ui.qualityChoices.addView(choice, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
  }

  private void slider(int[] draft, int i, int label, int min, int max, int step) {
    TextView text = new TextView(context, null, 0, R.style.Caption);
    SeekBar bar = new SeekBar(context);
    bar.setMax((max - min) / step);
    reload[i] = () -> bar.setProgress(Math.round((quality.get(StreamQuality.CUSTOM)[i] - min) / (float) step));
    reload[i].run();
    Runnable render = () -> {
      draft[i] = min + bar.getProgress() * step;
      text.setText(context.getString(label, draft[i]));
      bar.setContentDescription(text.getText());
    };
    bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onProgressChanged(SeekBar s, int progress, boolean user) { render.run(); }
      public void onStartTrackingTouch(SeekBar s) {}
      public void onStopTrackingTouch(SeekBar s) {}
    });
    render.run();
    custom.addView(text);
    custom.addView(bar, ViewGroup.LayoutParams.MATCH_PARENT, Math.round(48 * context.getResources().getDisplayMetrics().density));
  }

  private void select(int index, boolean auto) {
    if (!controller.applyQuality(index, auto)) {
      Toast.makeText(context, R.string.quality_stop, Toast.LENGTH_SHORT).show();
      return;
    }
    render();
    ui.qualityChoices.setVisibility(View.GONE);
    panel.setVisibility(View.GONE);
  }

  void render() {
    String name = context.getString(NAMES[quality.index()]);
    if (quality.adaptive()) name = context.getString(R.string.quality_auto_level, name);
    ui.controlQuality.setText(context.getString(R.string.quality, name));
  }
}
