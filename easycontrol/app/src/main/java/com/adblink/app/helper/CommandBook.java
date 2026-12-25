package com.adblink.app.helper;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/** Only an explicit save writes command text to disk. */
public final class CommandBook {
  private static final String STORE = "shell_favorites";
  private final SharedPreferences preferences;
  private final String id;
  private final List<String> favorites = new ArrayList<>();
  private final List<String> history = new ArrayList<>();

  public CommandBook(Context context, String uuid) {
    id = uuid;
    preferences = context.getSharedPreferences(STORE, Context.MODE_PRIVATE);
    try {
      JSONArray saved = new JSONArray(preferences.getString(id, "[]"));
      for (int i = 0; i < saved.length(); i++) favorites.add(saved.getString(i));
    } catch (JSONException invalid) { favorites.clear(); }
  }

  public static void forget(Context context, String id) {
    context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(id).apply();
  }

  public String[] commands(boolean saved) { return (saved ? favorites : history).toArray(new String[0]); }

  public void sent(String command) {
    history.remove(command);
    history.add(0, command);
    if (history.size() > 50) history.remove(history.size() - 1);
  }

  public void clearHistory() { history.clear(); }

  public boolean save(String command) {
    if (command.trim().isEmpty() || command.length() > 2048 || (favorites.size() >= 30 && !favorites.contains(command))) return false;
    favorites.remove(command);
    favorites.add(0, command);
    persist();
    return true;
  }

  public void remove(String command) {
    favorites.remove(command);
    persist();
  }

  private void persist() { preferences.edit().putString(id, new JSONArray(favorites).toString()).apply(); }
}
