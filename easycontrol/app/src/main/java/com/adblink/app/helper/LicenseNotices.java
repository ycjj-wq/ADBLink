package com.adblink.app.helper;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.AssetManager;
import android.widget.TextView;
import android.widget.Toast;

import com.adblink.app.R;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Set;
import java.util.TreeSet;

public final class LicenseNotices {
  private LicenseNotices() {}

  static Set<String> components(AssetManager assets) throws IOException {
    Set<String> components = new TreeSet<>();
    String[] entries = assets.list("notices/third_party");
    if (entries != null) {
      for (String entry : entries) {
        // Asset providers can return a directory name or a relative file path.
        int slash = entry.indexOf('/');
        components.add(slash < 0 ? entry : entry.substring(0, slash));
      }
    }
    return components;
  }

  public static void show(Activity host) {
    AssetManager assets = host.getAssets();
    ArrayList<String> labels = new ArrayList<>();
    ArrayList<String> paths = new ArrayList<>();
    labels.add(host.getString(R.string.notice_sources));
    labels.add(host.getString(R.string.notice_license) + " · GPLv3");
    paths.add("THIRD_PARTY.md");
    paths.add("LICENSE");
    try {
      for (String component : components(assets)) {
        labels.add(component);
        paths.add("third_party/" + component + "/LICENSE");
      }
    } catch (IOException failure) {
      Toast.makeText(host, R.string.notice_error, Toast.LENGTH_SHORT).show();
    }
    new AlertDialog.Builder(host).setTitle(R.string.set_about_license)
      .setItems(labels.toArray(new String[0]), (dialog, index) -> {
        try {
          String contents = read(assets, paths.get(index));
          AlertDialog notice = new AlertDialog.Builder(host).setTitle(labels.get(index))
            .setMessage(contents).setPositiveButton(android.R.string.ok, null).show();
          TextView body = notice.findViewById(android.R.id.message);
          if (body != null) {
            body.setTextSize(14);
            body.setTextIsSelectable(true);
          }
        } catch (IOException failure) {
          Toast.makeText(host, R.string.notice_error, Toast.LENGTH_LONG).show();
        }
      }).show();
  }

  static String read(AssetManager assets, String path) throws IOException {
    StringBuilder text = new StringBuilder();
    try (BufferedReader in = new BufferedReader(new InputStreamReader(
        assets.open("notices/" + path), StandardCharsets.UTF_8))) {
      String line;
      while ((line = in.readLine()) != null) {
        if (path.endsWith(".md")) {
          if (line.startsWith("| ---") || line.startsWith("| 项目")) continue;
          if (line.startsWith("| ")) {
            String[] fields = line.split("[|]");
            if (fields.length == 5) {
              text.append(fields[1].trim()).append(" · ").append(fields[3].trim()).append('\n')
                .append(fields[2].trim()).append('\n').append(fields[4].trim()).append("\n\n");
              continue;
            }
          }
          line = line.replaceFirst("^(#+|>) ", "").replaceAll("\\[([^]]+)\\]\\([^)]+\\)", "$1");
        }
        text.append(line).append('\n');
      }
    }
    return text.toString();
  }
}
