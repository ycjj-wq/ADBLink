package com.adblink.app;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;

import com.adblink.app.client.tools.ConsoleStream;
import com.adblink.app.databinding.ActivityShellBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.helper.CommandBook;
import com.adblink.app.helper.DeviceBatch;
import com.adblink.app.helper.ViewTools;

public class ShellActivity extends DeviceManagerActivity {
  private ActivityShellBinding ui;
  private CommandBook book;
  private ConsoleStream console;
  private final Runnable timeout = () -> {
    if (console != null && !ui.buttonSend.isEnabled()) {
      console.close();
      ended();
    }
  };

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    ui = ActivityShellBinding.inflate(getLayoutInflater());
    setContentView(ui.getRoot());
    if (!bindDevice(state)) return;
    book = new CommandBook(this, device.uuid);
    ui.shellTarget.setText(DeviceBatch.label(device));
    ui.backButton.setOnClickListener(v -> finish());
    ui.clearConsole.setOnClickListener(v -> ui.shellOutput.setText(""));
    ui.history.setOnClickListener(v -> choose(false));
    ui.savedCommands.setOnClickListener(v -> choose(true));
    ui.reopen.setOnClickListener(v -> connect());
    ui.interrupt.setOnClickListener(v -> {
      if (active() && (console == null || !console.send("\003"))) toast(R.string.shell_failed);
    });
    ui.buttonSend.setOnClickListener(v -> send());
    ui.shellInput.setOnEditorActionListener((v, action, event) -> {
      if (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) send();
        return true;
      }
      if (action == EditorInfo.IME_ACTION_SEND) { send(); return true; }
      return false;
    });
    connect();
  }

  private void choose(boolean saved) {
    String[] entries = book.commands(saved);
    AlertDialog.Builder picker = new AlertDialog.Builder(this).setTitle(R.string.shell_pick)
      .setNegativeButton(android.R.string.cancel, null);
    if (entries.length > 0) picker.setItems(entries, (dialog, i) -> {
      ui.shellInput.setText(entries[i]);
      ui.shellInput.setSelection(ui.shellInput.length());
      ui.shellInput.requestFocus();
    });
    if (saved) {
      picker.setPositiveButton(R.string.shell_star, (dialog, i) -> save());
      if (entries.length > 0) picker.setNeutralButton(R.string.shell_remove, (d, w) ->
        new AlertDialog.Builder(this).setTitle(R.string.shell_remove).setItems(entries, (dialog, i) -> {
          book.remove(entries[i]);
          choose(true);
        }).show());
    } else {
      if (entries.length == 0) { toast(R.string.shell_empty_history); return; }
      picker.setNeutralButton(R.string.shell_clear_history, (dialog, i) -> book.clearHistory());
    }
    picker.show();
  }

  private void save() {
    String command = ui.shellInput.getText().toString();
    if (command.trim().isEmpty()) { toast(R.string.shell_no_command); return; }
    new AlertDialog.Builder(this).setTitle(R.string.shell_star)
      .setMessage(getString(R.string.shell_save_note) + "\n\n" + command)
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(android.R.string.ok, (d, w) -> {
        if (active()) toast(book.save(command) ? R.string.shell_saved_ok : R.string.shell_too_long);
      }).show();
  }

  private void toast(int id) { Toast.makeText(this, id, Toast.LENGTH_SHORT).show(); }

  private void connect() {
    if (!active() || console != null) return;
    ui.reopen.setVisibility(View.GONE);
    ready(false);
    ui.shellOutput.setText(R.string.shell_connecting);
    console = new ConsoleStream(device, session, "", new ConsoleStream.Listener() {
      public void opened() {
        AppData.uiHandler.removeCallbacks(timeout);
        ready(true);
        ui.shellOutput.setText(R.string.shell_connected);
        ui.shellOutput.append("\n");
      }
      public void output(String text, boolean cut) { append(text.replace("\r", ""), cut); }
      public void ended() { ShellActivity.this.ended(); }
    });
    AppData.uiHandler.postDelayed(timeout, 12000);
    console.start();
  }

  private void ready(boolean on) {
    ui.buttonSend.setEnabled(on);
    ui.buttonSend.setAlpha(on ? 1f : .45f);
    ui.interrupt.setVisibility(on ? View.VISIBLE : View.GONE);
  }

  private void ended() {
    AppData.uiHandler.removeCallbacks(timeout);
    console = null;
    if (!active()) return;
    append("\n" + getString(ui.buttonSend.isEnabled() ? R.string.shell_closed : R.string.shell_failed), false);
    ready(false);
    ui.reopen.setVisibility(View.VISIBLE);
  }

  private void send() {
    if (!active()) return;
    String command = ui.shellInput.getText().toString();
    if (command.trim().isEmpty()) return;
    if (console == null || !console.send(command + "\n")) {
      toast(R.string.shell_failed);
      return;
    }
    // History reflects accepted input, even while the remote shell is still busy.
    book.sent(command);
    ui.shellInput.setText("");
  }

  private void append(String text, boolean cut) {
    boolean follow = !ui.shellScroll.canScrollVertically(1);
    int length = ui.shellOutput.length() + text.length();
    if (cut || length > 65536) {
      String combined = cut ? text : ui.shellOutput.getText().toString() + text;
      int start = Math.max(0, combined.length() - 49152);
      if (start > 0 && Character.isLowSurrogate(combined.charAt(start))) start++;
      ui.shellOutput.setText(R.string.shell_cut);
      ui.shellOutput.append("\n");
      ui.shellOutput.append(combined.substring(start));
    } else ui.shellOutput.append(text);
    if (follow) ui.shellScroll.post(() -> ui.shellScroll.scrollTo(0, ui.shellOutput.getHeight()));
  }

  @Override protected void onDestroy() {
    AppData.uiHandler.removeCallbacks(timeout);
    if (console != null) console.close();
    super.onDestroy();
  }
}
