package com.pulseai.browser;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Bookmarks, history, open tabs and settings, kept on the phone only. */
final class Store {
    static final class Page {
        final String title, url;
        Page(String title, String url) { this.title = title; this.url = url; }
    }

    private final SharedPreferences prefs;

    Store(Context c) { prefs = c.getSharedPreferences("pulse", Context.MODE_PRIVATE); }

    List<Page> list(String key) {
        List<Page> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Page(o.optString("t"), o.getString("u")));
            }
        } catch (JSONException ignored) {
            // Damaged data: start again with what was readable.
        }
        return out;
    }

    void save(String key, List<Page> pages) {
        JSONArray a = new JSONArray();
        try {
            for (Page p : pages) a.put(new JSONObject().put("t", p.title).put("u", p.url));
        } catch (JSONException e) {
            throw new AssertionError(e);
        }
        prefs.edit().putString(key, a.toString()).apply();
    }

    /** Puts the page at the top, without duplicates. */
    void add(String key, Page page, int max) {
        List<Page> pages = list(key);
        pages.removeIf(p -> p.url.equals(page.url));
        pages.add(0, page);
        save(key, pages.size() > max ? pages.subList(0, max) : pages);
    }

    int get(String key) { return prefs.getInt(key, 0); }

    void set(String key, int value) { prefs.edit().putInt(key, value).apply(); }
}
