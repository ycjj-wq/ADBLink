package com.adblink.app;

import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import com.adblink.app.client.tools.AdbTools;
import com.adblink.app.databinding.ActivityOnlineDownloadBinding;
import com.adblink.app.helper.PublicTools;
import com.adblink.app.helper.ViewTools;

public class OnlineDownloadActivity extends DeviceManagerActivity {

  private volatile boolean cancelled;
  private ActivityOnlineDownloadBinding activityOnlineDownloadBinding;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activityOnlineDownloadBinding = ActivityOnlineDownloadBinding.inflate(getLayoutInflater());
    setContentView(activityOnlineDownloadBinding.getRoot());

    if (!bindDevice(savedInstanceState)) return;

    activityOnlineDownloadBinding.backButton.setOnClickListener(v -> finish());
    activityOnlineDownloadBinding.buttonDownload.setOnClickListener(v -> startDownload());
  }

  private void startDownload() {
    if (!active()) return;
    String urlText = String.valueOf(activityOnlineDownloadBinding.downloadUrl.getText()).trim();
    String remotePath = String.valueOf(activityOnlineDownloadBinding.downloadRemotePath.getText()).trim();
    Uri url = Uri.parse(urlText);
    if (!("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()))
        || url.getHost() == null || url.getHost().isEmpty()) {
      activityOnlineDownloadBinding.downloadUrl.setError(getString(R.string.toast_download_url_invalid));
      return;
    }
    if (remotePath.isEmpty()) remotePath = getString(R.string.download_folder);
    int slash = remotePath.lastIndexOf('/');
    String directory = remotePath.substring(0, slash + 1);
    String fileName = remotePath.endsWith("/") ? getFileName(url) : remotePath.substring(slash + 1);
    if (!remotePath.startsWith("/") || remotePath.contains("\n") || remotePath.contains("\r")
        || remotePath.indexOf('\0') >= 0 || !AdbTools.validFileName(fileName)) {
      activityOnlineDownloadBinding.downloadRemotePath.setError(getString(R.string.send_bad_path));
      return;
    }
    activityOnlineDownloadBinding.downloadStatus.setText(R.string.download_ing);
    setEditing(false);
    new Thread(() -> {
      File tempFile = null;
      try {
        tempFile = File.createTempFile("adblink_download_", ".tmp", getCacheDir());
        downloadToFile(urlText, tempFile);
        postResult(() -> activityOnlineDownloadBinding.downloadStatus.setText(R.string.download_pushing));
        try (FileInputStream input = new FileInputStream(tempFile)) {
          boolean sent = AdbTools.sendFile(session, input, directory, fileName, this::progress, this::connected);
          postResult(() -> complete(sent ? R.string.toast_success : R.string.queue_skipped));
        }
      } catch (Exception e) {
        PublicTools.logToast("Download", e.toString(), false);
        postResult(() -> complete(R.string.toast_download_fail));
      } finally {
        if (tempFile != null) tempFile.delete();
      }
    }).start();
  }

  private void setEditing(boolean enabled) {
    activityOnlineDownloadBinding.buttonDownload.setEnabled(enabled);
    activityOnlineDownloadBinding.buttonDownload.setAlpha(enabled ? 1f : .5f);
    activityOnlineDownloadBinding.downloadUrl.setEnabled(enabled);
    activityOnlineDownloadBinding.downloadRemotePath.setEnabled(enabled);
  }

  private void progress(int percent) {
    postResult(() -> activityOnlineDownloadBinding.downloadStatus.setText(
      java.text.NumberFormat.getPercentInstance().format(percent / 100.0)));
  }

  private boolean connected() {
    return !cancelled && session == AdbTools.current(device);
  }

  @Override protected void onDestroy() {
    cancelled = true;
    super.onDestroy();
  }

  private void complete(int message) {
    setEditing(true);
    activityOnlineDownloadBinding.downloadStatus.setText(message);
    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
  }

  private void downloadToFile(String urlText, File target) throws Exception {
    HttpURLConnection connection = (HttpURLConnection) new URL(urlText).openConnection();
    connection.setConnectTimeout(15000);
    connection.setReadTimeout(30000);
    connection.setInstanceFollowRedirects(true);
    connection.setRequestProperty("Accept-Encoding", "identity");
    try (InputStream inputStream = connection.getInputStream();
         OutputStream outputStream = new FileOutputStream(target)) {
      if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("Incomplete response");
      String length = connection.getHeaderField("Content-Length");
      long total = length == null ? -1 : Long.parseLong(length);
      long downloaded = 0;
      byte[] buffer = new byte[8192];
      int lastPercent = -1;
      int len;
      while ((len = inputStream.read(buffer)) > 0) {
        if (!connected()) throw new IOException("Connection changed");
        outputStream.write(buffer, 0, len);
        downloaded += len;
        if (total > 0) {
          final int percent = (int) (downloaded * 100 / total);
          if (percent == lastPercent) continue;
          lastPercent = percent;
          progress(percent);
        }
      }
      if (total >= 0 && downloaded != total) throw new IOException("Truncated download");
    } finally {
      connection.disconnect();
    }
  }

  private static String getFileName(Uri url) {
    String path = url.getPath();
    if (path == null || path.endsWith("/")) return "download.bin";
    return AdbTools.safeFileName(url.getLastPathSegment());
  }
}
