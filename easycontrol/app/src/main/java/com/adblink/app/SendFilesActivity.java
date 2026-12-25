package com.adblink.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Toast;

import com.adblink.app.adb.Adb;
import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.client.tools.PackageOps;
import com.adblink.app.databinding.ActivitySendFilesBinding;
import com.adblink.app.databinding.ItemTransferBinding;
import com.adblink.app.databinding.ViewTransferHeaderBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.helper.DeviceBatch;
import com.adblink.app.helper.TransferQueue.State;
import com.adblink.app.helper.TransferQueue;
import com.adblink.app.helper.ViewTools;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Both the Android share sheet and our document pickers use this confirmation screen. */
public final class SendFilesActivity extends Activity {
  private ActivitySendFilesBinding ui;
  private Device target;
  private Adb session;
  private final List<Uri> uris = new ArrayList<>();
  private final List<String> names = new ArrayList<>();
  private enum Mode { SEND, INSTALL, SPLIT, DOWNLOAD }
  private Mode mode = Mode.SEND;
  private ViewTransferHeaderBinding header;
  private TransferQueue queue;
  private final List<String> remote = new ArrayList<>();
  private Uri tree;
  private String destination;
  private boolean locked;
  private boolean installOnly;
  private LocalApp localApp;
  private final Rows rows = new Rows();
  private volatile boolean stop;
  private boolean running;
  private boolean ready;

  static List<Uri> files(Intent intent) {
    LinkedHashSet<Uri> result = new LinkedHashSet<>();
    ClipData clip = intent.getClipData();
    if (clip != null) {
      for (int i = 0; i < clip.getItemCount(); i++) result.add(clip.getItemAt(i).getUri());
    }
    if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
      ArrayList<?> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
      if (list != null) for (Object value : list) if (value instanceof Uri) result.add((Uri)value);
    } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
      Object value = intent.getParcelableExtra(Intent.EXTRA_STREAM);
      if (value instanceof Uri) result.add((Uri)value);
    } else result.add(intent.getData());
    ArrayList<Uri> valid = new ArrayList<>();
    for (Uri uri : result) if (uri != null && "content".equals(uri.getScheme()) && uri.getAuthority() != null) valid.add(uri);
    return valid;
  }

  static void open(Activity owner, Intent data, Device target, Adb session, String directory, int request) {
    ArrayList<Uri> selected = new ArrayList<>(files(data));
    if (selected.isEmpty()) {
      Toast.makeText(owner, R.string.send_invalid, Toast.LENGTH_SHORT).show();
      return;
    }
    Intent next = new Intent(owner, SendFilesActivity.class).setAction(Intent.ACTION_SEND_MULTIPLE)
      .putParcelableArrayListExtra(Intent.EXTRA_STREAM, selected).putExtra("profile", target.uuid)
      .putExtra("session", session.sessionId);
    if (directory != null) next.putExtra("directory", directory);
    owner.startActivityForResult(next, request);
  }

  static void installLocal(Activity owner, LocalApp app, Device target, Adb session, int request) {
    owner.startActivityForResult(new Intent(owner, SendFilesActivity.class).setAction("installLocal")
      .putExtra("profile", target.uuid).putExtra("session", session.sessionId)
      .putExtra("pkg", app.packageName).putExtra("code", app.code).putExtra("updated", app.updated), request);
  }

  static void download(Activity owner, Device target, Adb session, Uri tree, ArrayList<String> paths, int request) {
    owner.startActivityForResult(new Intent(owner, SendFilesActivity.class).setAction("download")
      .putExtra("profile", target.uuid).putExtra("session", session.sessionId)
      .putExtra("tree", tree).putStringArrayListExtra("paths", paths), request);
  }

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    ui = ActivitySendFilesBinding.inflate(getLayoutInflater());
    setContentView(ui.getRoot());
    header = ViewTransferHeaderBinding.inflate(getLayoutInflater(), ui.queue, false);
    ui.queue.addHeaderView(header.getRoot(), null, false);
    ui.queue.setItemsCanFocus(true);
    ui.queue.setAdapter(rows);
    Intent intent = getIntent();
    boolean internal = getCallingActivity() != null && getPackageName().equals(getCallingActivity().getPackageName());
    boolean local = internal && "installLocal".equals(intent.getAction()) && !intent.hasExtra("directory");
    try {
      if (internal && "download".equals(intent.getAction())) {
        mode = Mode.DOWNLOAD;
        tree = intent.getParcelableExtra("tree");
        remote.addAll(intent.getStringArrayListExtra("paths"));
        if (tree == null || remote.isEmpty()) { fail(R.string.send_invalid); return; }
      } else if (Intent.ACTION_SEND.equals(intent.getAction()) || Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
        for (Uri uri : files(intent)) {
          if (internal || checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
              Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED) uris.add(uri);
        }
      }
    } catch (RuntimeException invalid) { fail(R.string.send_invalid); return; }
    if (!local && uris.isEmpty() && mode != Mode.DOWNLOAD) { fail(R.string.send_invalid); return; }
    ui.send.setFilterTouchesWhenObscured(true);
    installOnly = internal && mode != Mode.DOWNLOAD && !intent.hasExtra("directory");
    if (installOnly) mode = Mode.INSTALL;
    header.directory.setText(internal ? intent.getStringExtra("directory") : AdbTools.REMOTE_DOWNLOAD);
    header.summary.setText(R.string.loading_text);
    header.mode.setOnClickListener(v -> chooseMode());
    ui.send.setEnabled(false);
    ui.send.setAlpha(0.5f);
    ui.send.setOnClickListener(v -> confirm());
    ui.cancel.setOnClickListener(v -> onBackPressed());
    if (internal) {
      String uuid = intent.getStringExtra("profile");
      Device device = uuid == null ? null : AppData.dbHelper.getByUUID(uuid);
      Adb adb = AdbTools.current(device);
      if (adb == null || !adb.sessionId.equals(intent.getStringExtra("session"))) { fail(R.string.adb_lost); return; }
      select(device, adb);
    } else {
      header.target.setOnClickListener(v -> choose());
      choose();
      if (isFinishing()) return;
    }
    if (mode == Mode.DOWNLOAD) {
      for (String path : remote) names.add(path.substring(path.lastIndexOf('/') + 1));
      header.directory.setText(DocumentsContract.getTreeDocumentId(tree));
      header.directory.setEnabled(false);
      configure();
      return;
    }
    new Thread(() -> {
      if (local) {
        try {
          LocalApp app = LocalApp.resolve(getPackageManager(), intent.getStringExtra("pkg"),
            intent.getLongExtra("code", -1), intent.getLongExtra("updated", -1));
          String size = android.text.format.Formatter.formatFileSize(this, app.size());
          post(() -> {
            localApp = app;
            names.add(app.label + "\n" + app.packageName + "\n" + getString(R.string.local_version, app.version, app.count()) + " · " + size);
            configure();
          });
        } catch (Exception failed) {
          post(() -> fail("Local app changed".equals(failed.getMessage()) ? R.string.local_changed : R.string.queue_no_read));
        }
        return;
      }
      ArrayList<String> display = new ArrayList<>();
      for (Uri uri : uris) {
        if (stop) return;
        display.add(fileName(getContentResolver(), uri));
      }
      post(() -> {
        names.addAll(display);
        if (installOnly && !packages(false)) { fail(R.string.queue_not_apk); return; }
        configure();
      });
    }, "transfer-metadata").start();
  }

  private void post(Runnable action) {
    AppData.uiHandler.post(() -> {
      if (!isFinishing() && !isDestroyed()) action.run();
    });
  }

  private void fail(int message) {
    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    finish();
  }

  static String fileName(android.content.ContentResolver resolver, Uri uri) {
    try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (cursor != null && cursor.moveToFirst()) {
        String name = cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME));
        if (name != null && !name.trim().isEmpty() && AdbTools.validFileName(name)) return AdbTools.safeFileName(name);
      }
    } catch (RuntimeException ignored) {}
    String last = uri.getLastPathSegment();
    if (last == null) return "adblink_file";
    String fallback = last.substring(last.lastIndexOf('/') + 1);
    return AdbTools.validFileName(fallback) ? AdbTools.safeFileName(fallback) : "adblink_file";
  }

  private static String label(Device device) {
    return DeviceBatch.label(device);
  }

  private void choose() {
    List<Device> devices = new ArrayList<>();
    List<Adb> sessions = new ArrayList<>();
    List<String> labels = new ArrayList<>();
    for (Device device : AppData.dbHelper.getAll()) {
      if (device.isTempDevice()) continue;
      Adb current = AdbTools.current(device);
      if (current == null) continue;
      devices.add(device);
      sessions.add(current);
      labels.add(label(device));
    }
    if (devices.isEmpty()) { fail(R.string.send_empty); return; }
    new AlertDialog.Builder(this).setTitle(R.string.send_target).setItems(labels.toArray(new String[0]),
      (dialog, index) -> select(devices.get(index), sessions.get(index)))
      .setOnCancelListener(d -> { if (target == null) finish(); }).show();
  }

  private void select(Device device, Adb adb) {
    target = device;
    session = adb;
    header.target.setText(label(device));
    ui.send.setEnabled(ready);
    ui.send.setAlpha(ready ? 1f : 0.5f);
  }

  private boolean packages(boolean apkOnly) {
    for (String name : names) if (!PackageOps.isApk(name) && (apkOnly || !PackageOps.isArchive(name))) return false;
    return !names.isEmpty();
  }

  private void configure() {
    boolean sending = mode == Mode.SEND;
    boolean downloading = mode == Mode.DOWNLOAD;
    boolean canChoose = localApp == null && !downloading && packages(false) && (!installOnly || names.size() > 1 && packages(true));
    header.mode.setVisibility(canChoose ? View.VISIBLE : View.GONE);
    header.mode.setText(sending ? R.string.send_confirm : mode == Mode.SPLIT ? R.string.queue_split : R.string.queue_install);
    header.directory.setVisibility(sending || downloading ? View.VISIBLE : View.GONE);
    header.directoryLabel.setVisibility(header.directory.getVisibility());
    header.directoryLabel.setText(R.string.queue_folder);
    header.hint.setText(localApp != null ? R.string.local_hint : sending ? R.string.send_skip : downloading ? R.string.queue_download_hint
      : mode == Mode.SPLIT ? R.string.queue_split_help : R.string.queue_batch_help);
    ui.send.setText(sending ? R.string.send_confirm : downloading ? R.string.queue_pull : R.string.queue_install_button);
    header.summary.setText(localApp == null ? getString(R.string.send_count, names.size()) : getString(R.string.local_push));
    queue = new TransferQueue(mode == Mode.SPLIT ? java.util.Collections.singletonList(
      getString(R.string.queue_split_summary, names.size()) + "\n" + android.text.TextUtils.join("\n", names)) : names);
    ready = true;
    ui.send.setEnabled(session != null);
    ui.send.setAlpha(session == null ? .5f : 1f);
    rows.notifyDataSetChanged();
  }

  private void chooseMode() {
    if (locked || !ready || localApp != null || mode == Mode.DOWNLOAD) return;
    ArrayList<Mode> choices = new ArrayList<>();
    ArrayList<String> titles = new ArrayList<>();
    if (!installOnly) {
      choices.add(Mode.SEND);
      titles.add(getString(R.string.send_confirm));
    }
    choices.add(Mode.INSTALL);
    titles.add(getString(R.string.queue_install));
    if (names.size() > 1 && packages(true)) {
      choices.add(Mode.SPLIT);
      titles.add(getString(R.string.queue_split));
    }
    new AlertDialog.Builder(this).setTitle(R.string.queue_mode)
      .setSingleChoiceItems(titles.toArray(new String[0]), choices.indexOf(mode), (dialog, index) -> {
        mode = choices.get(index);
        configure();
        dialog.dismiss();
      }).show();
  }

  private void confirm() {
    if (!ready || running || session == null) return;
    if (mode == Mode.SEND || mode == Mode.DOWNLOAD) { startQueue(); return; }
    List<String> pending = new ArrayList<>();
    for (TransferQueue.Item item : queue.items)
      if (item.state == State.WAITING || item.state == State.FAILED) pending.add(item.name);
    AlertDialog dialog = new AlertDialog.Builder(this).setTitle(getString(R.string.queue_confirm_install, label(target)))
      .setMessage(header.hint.getText() + "\n\n" + android.text.TextUtils.join("\n", pending))
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(R.string.queue_install_button, (d, w) -> startQueue()).show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
  }

  private void startQueue() {
    if (running) return;
    if (AdbTools.current(target) != session) { fail(R.string.adb_lost); return; }
    if (mode == Mode.SEND && !locked) {
      String path = header.directory.getText().toString().trim();
      if (!path.startsWith("/") || path.contains("\n") || path.contains("\r") || path.indexOf('\0') >= 0) {
        header.directory.setError(getString(R.string.send_bad_path));
        return;
      }
      destination = path.endsWith("/") ? path : path + "/";
    }
    if (!queue.start()) return;
    running = locked = true;
    header.directory.clearFocus();
    header.directory.setEnabled(false);
    header.target.setEnabled(false);
    header.mode.setEnabled(false);
    ui.send.setVisibility(View.GONE);
    ui.cancel.setText(R.string.queue_stop);
    header.progress.setVisibility(View.VISIBLE);
    ui.queue.setSelection(0);
    rows.notifyDataSetChanged();
    new Thread(() -> {
      queue.run(new TransferQueue.Worker() {
        public boolean connected() { return !stop && AdbTools.current(target) == session; }
        public boolean execute(int index) throws Exception {
          if (mode == Mode.DOWNLOAD) {
            downloadOne(index);
          } else if (mode == Mode.SEND) {
            try (InputStream input = open(index)) {
              return AdbTools.sendFile(session, input, destination, names.get(index), SendFilesActivity.this::progress,
                () -> AdbTools.current(target) == session);
            }
          } else if (localApp != null) {
            new PackageOps(session, this::connected)
              .install(localApp.sources(getPackageManager()), false, SendFilesActivity.this::progress);
          } else {
            List<PackageOps.Source> sources = new ArrayList<>();
            int first = mode == Mode.SPLIT ? 0 : index;
            int last = mode == Mode.SPLIT ? uris.size() : index + 1;
            for (int i = first; i < last; i++) {
              int part = i;
              sources.add(() -> open(part));
            }
            new PackageOps(session, this::connected)
              .install(sources, PackageOps.isArchive(names.get(index)), SendFilesActivity.this::progress);
          }
          return true;
        }
        public void changed(int index) {
          boolean starting = queue.items.get(index).state == State.RUNNING;
          post(() -> {
            if (starting) {
              header.summary.setText(getString(R.string.queue_running, index + 1, queue.items.size()));
              header.progress.setIndeterminate(true);
            }
            rows.notifyDataSetChanged();
          });
        }
      });
      post(this::finished);
    }, "transfer-queue").start();
  }

  private InputStream open(int index) throws IOException {
    if (AdbTools.current(target) != session) throw new IOException("Session changed");
    try {
      InputStream input = getContentResolver().openInputStream(uris.get(index));
      if (input != null) return input;
    } catch (IOException | SecurityException error) {
      throw new IOException("Unreadable file", error);
    }
    throw new IOException("Unreadable file");
  }

  private void progress(int percent) {
    post(() -> {
      header.progress.setIndeterminate(percent == 100);
      header.progress.setProgress(percent);
    });
  }

  private void downloadOne(int index) throws Exception {
    if (stop || AdbTools.current(target) != session) throw new IOException("Session changed");
    Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
    Uri doc = DocumentsContract.createDocument(getContentResolver(), root, "application/octet-stream", names.get(index));
    if (doc == null) throw new IOException("Cannot create document");
    try (OutputStream out = getContentResolver().openOutputStream(doc)) {
      if (out == null) throw new IOException("Cannot open document");
      if (stop || AdbTools.current(target) != session) throw new IOException("Session changed");
      session.pullFile(remote.get(index), out);
    } catch (Exception error) {
      try { DocumentsContract.deleteDocument(getContentResolver(), doc); } catch (Exception ignored) {}
      throw error;
    }
  }

  private void finished() {
    running = false;
    int success = queue.count(State.DONE);
    int failed = queue.count(State.FAILED);
    int pending = queue.count(State.WAITING);
    if (success > 0) {
      Intent result = new Intent();
      if (mode == Mode.DOWNLOAD) {
        ArrayList<String> done = new ArrayList<>();
        for (int i = 0; i < remote.size(); i++) if (queue.items.get(i).state == State.DONE) done.add(remote.get(i));
        result.putStringArrayListExtra("done", done);
      }
      setResult(RESULT_OK, result);
    }
    header.summary.setText(getString(R.string.queue_done, success, queue.count(State.SKIPPED), failed, pending));
    header.progress.setVisibility(View.GONE);
    ui.cancel.setEnabled(true);
    ui.cancel.setText(R.string.send_exit);
    if (AdbTools.current(target) != session) header.hint.setText(R.string.adb_lost);
    else if (pending + failed > 0) {
      ui.send.setVisibility(View.VISIBLE);
      ui.send.setText(R.string.queue_retry);
    }
    rows.notifyDataSetChanged();
    ui.queue.setSelection(0);
  }

  private class Rows extends BaseAdapter {
    public int getCount() { return queue == null ? 0 : queue.items.size(); }
    public TransferQueue.Item getItem(int i) { return queue.items.get(i); }
    public long getItemId(int i) { return i; }
    @Override public boolean isEnabled(int position) { return false; }
    @Override public boolean areAllItemsEnabled() { return false; }
    public View getView(int i, View view, ViewGroup parent) {
      ItemTransferBinding row = view == null ? ItemTransferBinding.inflate(getLayoutInflater(), parent, false)
        : (ItemTransferBinding)view.getTag();
      row.getRoot().setTag(row);
      TransferQueue.Item item = getItem(i);
      row.name.setText(item.name);
      row.name.setMaxLines(mode == Mode.SPLIT || localApp != null ? Integer.MAX_VALUE : 3);
      row.icon.setImageResource(mode == Mode.SEND ? R.drawable.ic_upload : mode == Mode.DOWNLOAD ? R.drawable.ic_download : R.drawable.ic_apps);
      int status = R.string.queue_wait;
      int color = R.color.onBackgroundSecond;
      switch (item.state) {
        case RUNNING: status = R.string.queue_busy; color = R.color.primary; break;
        case SKIPPED: status = R.string.queue_skipped; break;
        case DONE: status = R.string.queue_success; color = R.color.teal; break;
        case FAILED: status = R.string.queue_failed; color = R.color.alert; break;
        default: break;
      }
      String message = getString(status);
      if (item.state == State.FAILED && item.reason != null) {
        if (item.reason.matches("INSTALL_[A-Z0-9_]+")) message += " · " + item.reason;
        else switch (item.reason) {
          case "Local app changed": message = getString(R.string.local_changed); break;
          case "Unsupported APK set":
          case "Missing base.apk": message = getString(R.string.queue_bad_set); break;
          case "APK set too large": message = getString(R.string.queue_too_large); break;
          case "Empty APK":
          case "Unreadable file": message = getString(R.string.queue_no_read); break;
          case "Cannot create document":
          case "Cannot open document":
          case "Cannot open destination": message = getString(R.string.queue_bad_dest); break;
          case "Package manager rejected operation": message = getString(R.string.queue_rejected); break;
          default: break;
        }
      }
      row.status.setText(message);
      row.status.setTextColor(getResources().getColor(color));
      return row.getRoot();
    }
  }

  @Override public void onBackPressed() {
    if (!running) { finish(); return; }
    queue.stop();
    ui.cancel.setEnabled(false);
    ui.cancel.setText(R.string.queue_stopping);
  }

  @Override protected void onDestroy() {
    stop = true;
    if (queue != null) queue.stop();
    super.onDestroy();
  }
}
