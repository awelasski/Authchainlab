package org.authchain.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

/** Stores only fictional, generated scenario outcomes; never account credentials. */
public final class HistoryStore {
    private static final String PREFS = "lab_history_v1";
    private static final String KEY = "runs";
    private static final int MAX = 100;
    private final SharedPreferences prefs;

    public HistoryStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public synchronized JSONArray list() {
        try { return new JSONArray(prefs.getString(KEY, "[]")); }
        catch (JSONException e) { return new JSONArray(); }
    }

    public synchronized void append(JSONObject run) throws JSONException {
        JSONArray old = list();
        JSONArray next = new JSONArray();
        next.put(run);
        for (int i = 0; i < old.length() && i < MAX - 1; i++) {
            next.put(old.getJSONObject(i));
        }
        prefs.edit().putString(KEY, next.toString()).apply();
    }

    public synchronized void clear() { prefs.edit().remove(KEY).apply(); }
}
