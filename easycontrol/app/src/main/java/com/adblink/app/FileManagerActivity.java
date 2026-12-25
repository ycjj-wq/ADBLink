package com.adblink.app;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.util.Pair;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Toast;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;

import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.databinding.ActivityFileManagerBinding;
import com.adblink.app.databinding.DialogFileActionsBinding;
import com.adblink.app.databinding.DialogInputBinding;
import com.adblink.app.databinding.ItemFileBinding;
import com.adblink.app.databinding.ItemLoadingBinding;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.MyInterface;
import com.adblink.app.entity.RemoteFileEntry;
import com.adblink.app.helper.PublicTools;
import com.adblink.app.helper.ViewTools;

public class FileManagerActivity extends DeviceManagerActivity {

  private static final int REQUEST_SEND = 4;
  private static final int REQUEST_BATCH = 5;
  private static final int REQUEST_PULL_QUEUE = 6;
  private final java.util.LinkedHashSet<String> selected = new java.util.LinkedHashSet<>();
  private static final int REQUEST_UPLOAD = 1;
  private static final int REQUEST_DOWNLOAD = 2;
  private static final int REQUEST_DOWNLOAD_DIR = 3;

  private ActivityFileManagerBinding activityFileManagerBinding;
  private final ArrayList<RemoteFileEntry> files = new ArrayList<>();
  private final ArrayList<RemoteFileEntry> visible = new ArrayList<>();
  private int sortOrder;
  private boolean listed;
  private FileListAdapter fileListAdapter;
  private String currentPath = "/";
  private RemoteFileEntry selectedFile;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activityFileManagerBinding = ActivityFileManagerBinding.inflate(getLayoutInflater());
    setContentView(activityFileManagerBinding.getRoot());

    if (!bindDevice(savedInstanceState)) return;

    if (savedInstanceState != null && savedInstanceState.containsKey("downloadPath")) {
      selectedFile = new RemoteFileEntry(savedInstanceState.getString("downloadName"),
        savedInstanceState.getString("downloadPath"), savedInstanceState.getBoolean("downloadFolder"),
        savedInstanceState.getLong("downloadSize"));
    }
    if (savedInstanceState != null && savedInstanceState.containsKey("selection"))
      selected.addAll(savedInstanceState.getStringArrayList("selection"));
    if (savedInstanceState != null) sortOrder = savedInstanceState.getInt("sortOrder");
    fileListAdapter = new FileListAdapter();
    activityFileManagerBinding.fileList.setAdapter(fileListAdapter);
    activityFileManagerBinding.fileList.setEmptyView(activityFileManagerBinding.empty);
    setListener();
    navigateTo(savedInstanceState == null ? "/" : savedInstanceState.getString("path", "/"));
    renderSelection();
  }

  private void setListener() {
    activityFileManagerBinding.fileSearch.addTextChangedListener(new android.text.TextWatcher() {
      public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
      public void onTextChanged(CharSequence s, int start, int before, int count) {}
      public void afterTextChanged(android.text.Editable s) { filterFiles(); }
    });
    activityFileManagerBinding.fileSort.setOnClickListener(v -> {
      String[] options = {getString(R.string.file_sort_asc), getString(R.string.file_sort_desc),
        getString(R.string.file_sort_large), getString(R.string.file_sort_small)};
      new AlertDialog.Builder(this).setTitle(R.string.file_sort)
        .setSingleChoiceItems(options, sortOrder, (dialog, index) -> {
          sortOrder = index;
          sortFiles();
          dialog.dismiss();
        }).show();
    });
    activityFileManagerBinding.backButton.setOnClickListener(v -> {
      if (selected.isEmpty()) finish();
      else clearSelection();
    });
    activityFileManagerBinding.cancelSelection.setOnClickListener(v -> clearSelection());
    activityFileManagerBinding.selectAll.setOnClickListener(v -> {
      for (RemoteFileEntry entry : visible) if (!entry.isDirectory) selected.add(entry.path);
      renderSelection();
    });
    activityFileManagerBinding.downloadSelection.setOnClickListener(v ->
      startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQUEST_BATCH));
    activityFileManagerBinding.currentPath.setOnClickListener(v -> { if (selected.isEmpty()) chooseDirectory(); });
    activityFileManagerBinding.buttonUp.setOnClickListener(v -> goUp());
    activityFileManagerBinding.buttonRefresh.setOnClickListener(v -> loadFiles());
    activityFileManagerBinding.buttonNewFolder.setOnClickListener(v -> showInputDialog(getString(R.string.file_manager_new_folder_title), "", this::makeDirectory));
    activityFileManagerBinding.buttonUpload.setOnClickListener(v -> chooseUpload());
  }

  private void sortFiles() {
    int direction = sortOrder == 0 || sortOrder == 3 ? R.string.file_sort_up : R.string.file_sort_down;
    activityFileManagerBinding.fileSort.setText(getString(direction,
      getString(sortOrder < 2 ? R.string.file_sort_name : R.string.file_sort_size)));
    Collections.sort(files, (a, b) -> {
      if (a.isDirectory != b.isDirectory) return a.isDirectory ? -1 : 1;
      if (sortOrder >= 2 && !a.isDirectory && a.sizeBytes != b.sizeBytes)
        return sortOrder == 2 ? Long.compare(b.sizeBytes, a.sizeBytes) : Long.compare(a.sizeBytes, b.sizeBytes);
      return sortOrder == 1 ? b.name.compareToIgnoreCase(a.name) : a.name.compareToIgnoreCase(b.name);
    });
    filterFiles();
  }

  private void filterFiles() {
    String query = activityFileManagerBinding.fileSearch.getText().toString().toLowerCase(Locale.ROOT);
    visible.clear();
    for (RemoteFileEntry entry : files)
      if (query.isEmpty() || entry.name.toLowerCase(Locale.ROOT).contains(query)) visible.add(entry);
    activityFileManagerBinding.fileCount.setText(listed ? getString(R.string.file_items, visible.size()) : "");
    if (listed) activityFileManagerBinding.empty.setText(query.isEmpty() ? R.string.file_manager_empty : R.string.file_empty_search);
    fileListAdapter.notifyDataSetChanged();
    activityFileManagerBinding.fileList.setSelection(0);
  }

  private void loadFiles() {
    if (!active()) return;
    final int id = beginLoad(R.string.toast_file_manager_fail);
    final String requestedPath = currentPath;
    new Thread(() -> {
      try {
        final ArrayList<RemoteFileEntry> list = AdbTools.listFiles(session, requestedPath);
        AppData.uiHandler.post(() -> {
          if (!finishLoad(id, R.string.file_manager_empty)) return;
          files.clear();
          files.addAll(list);
          listed = true;
          if (!selected.isEmpty()) {
            java.util.HashSet<String> available = new java.util.HashSet<>();
            for (RemoteFileEntry entry : files) if (!entry.isDirectory) available.add(entry.path);
            selected.retainAll(available);
            renderSelection();
          }
          sortFiles();
        });
      } catch (Exception e) {
        PublicTools.logToast("FileManager", e.toString(), false);
        AppData.uiHandler.post(() -> failLoad(id, R.string.toast_file_manager_fail));
      }
    }).start();
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putInt("sortOrder", sortOrder);
    state.putString("path", currentPath);
    state.putStringArrayList("selection", new ArrayList<>(selected));
    if (selectedFile != null) {
      state.putString("downloadName", selectedFile.name);
      state.putString("downloadPath", selectedFile.path);
      state.putBoolean("downloadFolder", selectedFile.isDirectory);
      state.putLong("downloadSize", selectedFile.sizeBytes);
    }
  }

  @Override public void onBackPressed() {
    if (!selected.isEmpty()) clearSelection();
    else if (activityFileManagerBinding.fileSearch.length() > 0) activityFileManagerBinding.fileSearch.setText("");
    else if ("/".equals(currentPath)) super.onBackPressed();
    else goUp();
  }

  private void chooseDirectory() {
    ArrayList<String> paths = new ArrayList<>();
    ArrayList<String> names = new ArrayList<>();
    Collections.addAll(paths, "/", "/sdcard", "/sdcard/Download");
    Collections.addAll(names, getString(R.string.jump_root), getString(R.string.jump_storage),
      getString(R.string.jump_downloads));
    for (int i = currentPath.indexOf('/', 1); i > 0; i = currentPath.indexOf('/', i + 1)) {
      String path = currentPath.substring(0, i);
      if (!paths.contains(path)) {
        paths.add(path);
        names.add(path);
      }
    }
    new AlertDialog.Builder(this).setTitle(R.string.jump_directory)
      .setItems(names.toArray(new String[0]), (d, index) -> navigateTo(paths.get(index))).show();
  }

  private void goUp() {
    if (currentPath.equals("/")) return;
    String parent = currentPath.substring(0, currentPath.lastIndexOf('/'));
    navigateTo(parent.isEmpty() ? "/" : parent);
  }

  private void updateParentAction() {
    View up = activityFileManagerBinding.buttonUp;
    up.setEnabled(selected.isEmpty() && !"/".equals(currentPath));
    up.setAlpha(up.isEnabled() ? 1f : .35f);
  }

  private void navigateTo(String path) {
    currentPath = path;
    activityFileManagerBinding.currentPath.setText(currentPath);
    updateParentAction();
    listed = false;
    files.clear();
    activityFileManagerBinding.fileSearch.setText("");
    sortFiles();
    loadFiles();
  }

  private void makeDirectory(String name) {
    if (name == null || name.trim().isEmpty()) return;
    final String path = currentPath.equals("/") ? "/" + name.trim() : currentPath + "/" + name.trim();
    runFileOperation(() -> AdbTools.makeDirectory(session, path));
  }

  private void showFileActions(RemoteFileEntry file) {
    if (!active()) return;
    selectedFile = file;
    DialogFileActionsBinding actionView = DialogFileActionsBinding.inflate(LayoutInflater.from(this));
    actionView.fileActionTitle.setText(file.name);
    actionView.buttonFileDownload.setVisibility(View.VISIBLE);
    actionView.buttonFileDownload.setText(file.isDirectory ? R.string.file_manager_download_folder : R.string.file_manager_download);
    Dialog dialog = ViewTools.createDialog(this, true, actionView.getRoot());

    actionView.buttonFileDownload.setOnClickListener(v -> {
      dialog.cancel();
      chooseDownload(file);
    });
    actionView.buttonFileRename.setOnClickListener(v -> {
      dialog.cancel();
      showInputDialog(getString(R.string.file_manager_rename_title), file.name, newName -> renameFile(file, newName));
    });
    actionView.buttonFileDelete.setOnClickListener(v -> {
      dialog.cancel();
      confirmDelete(file);
    });
    dialog.show();
  }

  private void renameFile(RemoteFileEntry file, String newName) {
    if (newName == null || newName.trim().isEmpty() || newName.equals(file.name)) return;
    for (RemoteFileEntry entry : files) {
      if (entry.name.equals(newName.trim())) {
        Toast.makeText(this, R.string.queue_skipped, Toast.LENGTH_SHORT).show();
        return;
      }
    }
    runFileOperation(() -> AdbTools.renamePath(session, file.path, newName.trim()));
  }

  private void confirmDelete(final RemoteFileEntry file) {
    new AlertDialog.Builder(this)
      .setMessage(getString(R.string.file_manager_delete_message) + "\n\n" + file.path)
      .setPositiveButton(R.string.file_manager_confirm, (dialog, which) -> runFileOperation(() -> AdbTools.deletePath(session, file.path, file.isDirectory)))
      .setNegativeButton(android.R.string.cancel, null)
      .show();
  }

  private void runFileOperation(final FileOperation operation) {
    if (!active()) return;
    Pair<ItemLoadingBinding, Dialog> loading = operationDialog();
    loading.second.show();
    new Thread(() -> {
      try {
        checkSession();
        final boolean success = operation.run();
        postResult(() -> {
          loading.second.cancel();
          Toast.makeText(this, success ? R.string.toast_success : R.string.toast_file_manager_fail, Toast.LENGTH_SHORT).show();
          if (success) loadFiles();
        });
      } catch (Exception e) {
        PublicTools.logToast("FileManager", e.toString(), false);
        postResult(() -> {
          loading.second.cancel();
          Toast.makeText(this, R.string.toast_file_manager_fail, Toast.LENGTH_SHORT).show();
        });
      }
    }).start();
  }

  private void showInputDialog(String title, String initial, MyInterface.MyFunctionString onConfirm) {
    DialogInputBinding inputView = DialogInputBinding.inflate(LayoutInflater.from(this));
    inputView.inputTitle.setText(title);
    inputView.inputText.setText(initial);
    Dialog dialog = ViewTools.createDialog(this, true, inputView.getRoot());
    inputView.buttonInputConfirm.setOnClickListener(v -> {
      String name = String.valueOf(inputView.inputText.getText()).trim();
      if (!AdbTools.validFileName(name)) {
        inputView.inputText.setError(getString(R.string.file_name_invalid));
        return;
      }
      dialog.cancel();
      onConfirm.run(name);
    });
    dialog.show();
  }

  private void chooseUpload() {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.setType("*/*");
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
    startActivityForResult(intent, REQUEST_UPLOAD);
  }

  private void chooseDownload(RemoteFileEntry file) {
    selectedFile = file;
    if (file.isDirectory) {
      Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
      startActivityForResult(intent, REQUEST_DOWNLOAD_DIR);
      return;
    }
    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
    intent.setType("*/*");
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.putExtra(Intent.EXTRA_TITLE, file.name);
    startActivityForResult(intent, REQUEST_DOWNLOAD);
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (!active()) return;
    if (requestCode == REQUEST_PULL_QUEUE) {
      if (resultCode == RESULT_OK && data != null && data.hasExtra("done")) {
        selected.removeAll(data.getStringArrayListExtra("done"));
        renderSelection();
      }
      return;
    }
    if (requestCode == REQUEST_SEND) {
      if (resultCode == RESULT_OK) loadFiles();
      return;
    }
    RemoteFileEntry download = selectedFile;
    selectedFile = null;
    if (resultCode != RESULT_OK || data == null) return;
    if (requestCode == REQUEST_UPLOAD) {
      SendFilesActivity.open(this, data, device, session, currentPath, REQUEST_SEND);
      return;
    }
    Uri uri = data.getData();
    if (uri == null) return;
    if (requestCode == REQUEST_BATCH && !selected.isEmpty()) {
      SendFilesActivity.download(this, device, session, uri, new ArrayList<>(selected), REQUEST_PULL_QUEUE);
    } else if (requestCode == REQUEST_DOWNLOAD && download != null) {
      downloadFile(download, uri);
    } else if (requestCode == REQUEST_DOWNLOAD_DIR && download != null) {
      downloadFolder(download, uri);
    }
  }

  private void clearSelection() {
    selected.clear();
    renderSelection();
  }

  private void renderSelection() {
    ActivityFileManagerBinding ui = activityFileManagerBinding;
    boolean browsing = selected.isEmpty();
    ui.fileSearch.setEnabled(browsing);
    ui.currentPath.setEnabled(browsing);
    updateParentAction();
    ui.selection.setVisibility(browsing ? View.GONE : View.VISIBLE);
    ui.downloadSelection.setText(getString(R.string.select_count, selected.size()));
    ui.buttonNewFolder.setVisibility(browsing ? View.VISIBLE : View.GONE);
    ui.buttonUpload.setVisibility(browsing ? View.VISIBLE : View.GONE);
    ui.buttonRefresh.setVisibility(browsing ? View.VISIBLE : View.GONE);
    ui.selectionHint.setVisibility(browsing ? View.VISIBLE : View.GONE);
    fileListAdapter.notifyDataSetChanged();
  }

  private void toggleSelection(String path) {
    if (!selected.add(path)) selected.remove(path);
    renderSelection();
  }

  private void downloadFile(RemoteFileEntry file, Uri uri) {
    Pair<ItemLoadingBinding, Dialog> loading = operationDialog();
    loading.first.text.setText(R.string.file_manager_download_ing);
    loading.second.show();
    new Thread(() -> {
      try {
        try (OutputStream outputStream = getContentResolver().openOutputStream(uri)) {
          if (outputStream == null) throw new java.io.IOException("无法创建输出文件");
          checkSession();
          session.pullFile(file.path, outputStream);
        }
        postResult(() -> {
          loading.second.cancel();
          Toast.makeText(this, R.string.toast_success, Toast.LENGTH_SHORT).show();
        });
      } catch (Exception e) {
        PublicTools.logToast("FileManager", e.toString(), false);
        postResult(() -> {
          loading.second.cancel();
          Toast.makeText(this, R.string.toast_file_manager_fail, Toast.LENGTH_LONG).show();
        });
      }
    }).start();
  }

  // 下载整个文件夹：递归收集被控端文件，逐个保存到用户选择的本地目录
  private void downloadFolder(RemoteFileEntry folder, Uri treeUri) {
    Pair<ItemLoadingBinding, Dialog> loading = operationDialog();
    loading.first.text.setText(R.string.file_manager_download_folder_ing);
    loading.second.show();
    new Thread(() -> {
      try {
        final ArrayList<RemoteFileEntry> fileList = new ArrayList<>();
        collectRemoteFiles(folder.path, fileList);
        if (fileList.isEmpty()) {
          postResult(() -> {
            loading.second.cancel();
            Toast.makeText(this, R.string.file_manager_download_folder_empty, Toast.LENGTH_SHORT).show();
          });
          return;
        }
        checkSession();
        Uri rootDoc = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri));
        Uri rootDir = DocumentsContract.createDocument(getContentResolver(), rootDoc, DocumentsContract.Document.MIME_TYPE_DIR, folder.name);
        if (rootDir == null) throw new IOException("无法创建文件夹");
        final Map<String, Uri> dirCache = new HashMap<>();
        dirCache.put(folder.path, rootDir);
        for (int i = 0; i < fileList.size(); i++) {
          checkSession();
          final RemoteFileEntry file = fileList.get(i);
          final int index = i;
          Uri parentDir = ensureParentDirs(rootDir, dirCache, folder.path, file.path);
          Uri fileDoc = DocumentsContract.createDocument(getContentResolver(), parentDir, "application/octet-stream", file.name);
          if (fileDoc == null) throw new IOException("无法创建文件 " + file.name);
          try (OutputStream outputStream = getContentResolver().openOutputStream(fileDoc)) {
            if (outputStream == null) throw new IOException("无法写入文件 " + file.name);
            CountingOutputStream countingStream = new CountingOutputStream(outputStream, file.sizeBytes, pct -> {
              postResult(() -> {
                String text = getString(R.string.folder_progress, index + 1, fileList.size());
                if (pct >= 0) text += " (" + pct + "%)";
                loading.first.text.setText(text);
              });
            });
            checkSession();
            session.pullFile(file.path, countingStream);
          } catch (Exception failed) {
            // Only remove the incomplete document we created, never a user-selected URI.
            try { DocumentsContract.deleteDocument(getContentResolver(), fileDoc); } catch (Exception ignored) {}
            throw failed;
          }
          final int doneCount = i + 1;
          postResult(() ->
            loading.first.text.setText(getString(R.string.folder_progress, doneCount, fileList.size())));
        }
        postResult(() -> {
          loading.second.cancel();
          Toast.makeText(this, R.string.toast_success, Toast.LENGTH_SHORT).show();
        });
      } catch (Exception e) {
        PublicTools.logToast("FileManager", e.toString(), false);
        postResult(() -> {
          loading.second.cancel();
          Toast.makeText(this, R.string.toast_file_manager_fail, Toast.LENGTH_LONG).show();
        });
      }
    }).start();
  }

  private void checkSession() throws IOException {
    if (isDestroyed() || isFinishing() || AdbTools.current(device) != session) throw new IOException("Session changed");
  }

  private void collectRemoteFiles(String remoteDir, ArrayList<RemoteFileEntry> out) throws Exception {
    java.util.ArrayDeque<String> remaining = new java.util.ArrayDeque<>();
    remaining.add(remoteDir);
    while (!remaining.isEmpty()) {
      checkSession();
      for (RemoteFileEntry entry : AdbTools.listFiles(session, remaining.removeFirst())) {
        if (entry.isDirectory) remaining.addLast(entry.path);
        else out.add(entry);
      }
    }
  }

  // 在本地目录中按远程相对路径逐级创建子目录
  private Uri ensureParentDirs(Uri rootDir, Map<String, Uri> dirCache, String remoteRoot, String remoteFilePath) throws Exception {
    String root = remoteRoot.endsWith("/") ? remoteRoot.substring(0, remoteRoot.length() - 1) : remoteRoot;
    String parent = remoteFilePath.substring(0, remoteFilePath.lastIndexOf('/'));
    String rel = parent.equals(root) ? "" : parent.substring(root.length());
    if (rel.isEmpty()) return rootDir;
    Uri current = rootDir;
    String currentRemote = root;
    for (String segment : rel.split("/")) {
      if (segment.isEmpty()) continue;
      currentRemote = currentRemote + "/" + segment;
      Uri child = dirCache.get(currentRemote);
      if (child == null) {
        child = DocumentsContract.createDocument(getContentResolver(), current, DocumentsContract.Document.MIME_TYPE_DIR, segment);
        if (child == null) throw new IOException("无法创建目录 " + segment);
        dirCache.put(currentRemote, child);
      }
      current = child;
    }
    return current;
  }

  // 带进度的输出流包装
  private static class CountingOutputStream extends FilterOutputStream {
    private long written;
    private int lastPct = -1;
    private final long total;
    private final MyInterface.MyFunctionInt onProgress;

    CountingOutputStream(OutputStream out, long total, MyInterface.MyFunctionInt onProgress) {
      super(out);
      this.total = total;
      this.onProgress = onProgress;
    }

    @Override
    public void write(int b) throws IOException {
      out.write(b);
      tick(1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
      out.write(b, off, len);
      tick(len);
    }

    private void tick(int n) {
      written += n;
      if (total <= 0) return;
      int pct = (int) (written * 100 / total);
      if (pct != lastPct) {
        lastPct = pct;
        onProgress.run(pct);
      }
    }
  }

  private String formatSize(RemoteFileEntry file) {
    if (file.isDirectory) return getString(R.string.file_manager_folder);
    long size = file.sizeBytes;
    if (size < 1024) return size + " B";
    if (size < 1024 * 1024) return String.format(java.util.Locale.ROOT, "%.1f KB", size / 1024.0);
    if (size < 1024L * 1024 * 1024) return String.format(java.util.Locale.ROOT, "%.1f MB", size / (1024.0 * 1024));
    return String.format(java.util.Locale.ROOT, "%.1f GB", size / (1024.0 * 1024 * 1024));
  }

  private interface FileOperation {
    boolean run() throws Exception;
  }

  private static final java.util.regex.Pattern SHORT_EXTENSION = java.util.regex.Pattern.compile("[A-Z0-9]{1,8}");

  private enum FileKind {
    DIRECTORY(R.drawable.ic_folder, R.color.orange, R.color.peach),
    IMAGE(R.drawable.ic_file_photo, R.color.fileBlue, R.color.fileBlueSoft),
    VIDEO(R.drawable.ic_file_video, R.color.filePurple, R.color.filePurpleSoft),
    AUDIO(R.drawable.ic_file_audio, R.color.alert, R.color.dangerSoft),
    ARCHIVE(R.drawable.ic_file_archive, R.color.orange, R.color.peach),
    APK(R.drawable.ic_file_apk, R.color.primary, R.color.secondary),
    DOCUMENT(R.drawable.ic_file, R.color.onBackgroundSecond, R.color.inputBackground);

    final int icon, tint, background;
    FileKind(int icon, int tint, int background) {
      this.icon = icon;
      this.tint = tint;
      this.background = background;
    }

    static FileKind of(RemoteFileEntry file, String ext) {
      if (file.isDirectory) return DIRECTORY;
      switch (ext) {
        case "PNG": case "JPG": case "JPEG": case "GIF": case "WEBP": case "HEIC": case "AVIF": case "BMP": return IMAGE;
        case "MP4": case "M4V": case "MOV": case "MKV": case "WEBM": case "AVI": case "3GP": return VIDEO;
        case "MP3": case "M4A": case "AAC": case "FLAC": case "WAV": case "OGG": case "OPUS": return AUDIO;
        case "ZIP": case "7Z": case "RAR": case "TAR": case "GZ": case "XZ": case "BZ2": return ARCHIVE;
        case "APK": case "APKS": case "XAPK": case "AAB": return APK;
        default: return DOCUMENT;
      }
    }
  }

  private class FileListAdapter extends BaseAdapter {
    private final LayoutInflater inflater = LayoutInflater.from(FileManagerActivity.this);

    @Override
    public int getCount() {
      return visible.size();
    }

    @Override
    public RemoteFileEntry getItem(int position) {
      return visible.get(position);
    }

    @Override
    public long getItemId(int position) {
      return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
      ItemFileBinding itemBinding;
      if (convertView == null) {
        itemBinding = ItemFileBinding.inflate(inflater, parent, false);
        convertView = itemBinding.getRoot();
        convertView.setTag(itemBinding);
      } else {
        itemBinding = (ItemFileBinding) convertView.getTag();
      }
      final RemoteFileEntry file = getItem(position);
      int dot = file.name.lastIndexOf('.');
      String ext = dot > 0 && !file.isDirectory ? file.name.substring(dot + 1).toUpperCase(Locale.ROOT) : "";
      FileKind kind = FileKind.of(file, ext);
      itemBinding.fileIcon.setImageResource(kind.icon);
      itemBinding.fileIcon.setColorFilter(getResources().getColor(kind.tint));
      itemBinding.fileIcon.setBackgroundTintList(ColorStateList.valueOf(getResources().getColor(kind.background)));
      itemBinding.fileName.setText(file.name);
      itemBinding.fileDetail.setText(SHORT_EXTENSION.matcher(ext).matches()
        ? getString(R.string.file_type_size, ext, formatSize(file)) : formatSize(file));
      itemBinding.buttonManage.setContentDescription(getString(R.string.file_manage_label, getString(R.string.file_manager_manage), file.name));
      itemBinding.getRoot().setActivated(selected.contains(file.path));
      itemBinding.getRoot().setOnLongClickListener(v -> {
        if (file.isDirectory) return false;
        toggleSelection(file.path);
        return true;
      });
      itemBinding.buttonManage.setVisibility(selected.isEmpty() ? View.VISIBLE : View.GONE);
      itemBinding.checked.setVisibility(!file.isDirectory && !selected.isEmpty() ? View.VISIBLE : View.GONE);
      itemBinding.checked.setChecked(selected.contains(file.path));
      itemBinding.getRoot().setAlpha(!selected.isEmpty() && file.isDirectory ? 0.4f : 1f);
      itemBinding.getRoot().setOnClickListener(v -> {
        if (!selected.isEmpty()) {
          if (!file.isDirectory) toggleSelection(file.path);
        } else if (file.isDirectory) navigateTo(file.path);
        else showFileActions(file);
      });
      itemBinding.buttonManage.setOnClickListener(v -> showFileActions(file));
      return convertView;
    }
  }
}
