package com.liskovsoft.smartyoutubetv2.common.offline;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Electric Eel (Oma & Opa): the History, kept on the TV only (no account needed): each video opened, the latest first, with its title,
 * channel and picture. The History page shows it (see BrowsePresenter).
 * <p>
 * It survives deleting the app: it's also written (with the plays) to files outside the app, in a few places, as Android lets an app
 * that's installed anew read some of them and not others ({@link #FILES}); with the app's own data empty, it's read back from there.
 */
public final class LocalHistory {
    private static final String TAG = "LocalHistory";
    private static final int MAX = 500;
    private static final Object LOCK = new Object();
    private static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static volatile boolean sRestored;
    private static volatile boolean sWriteQueued;
    /** for the download dialog: how the reading and the writing outside went */
    public static volatile String sReadNote = "noch nicht";
    public static volatile String sWriteNote = "noch nicht";

    /** the name of the History's file beside the saved videos (no saved video, see VideoBackups) */
    public static final String OUTSIDE_NAME = "ElectricEel-Verlauf.mp4";

    /** at the app's start (and after the permission to read videos): the History outside merged in, the titles back */
    public static void init(Context context) {
        mergeOutside(context.getApplicationContext());
        fixTitles(context);                 // lines still without a title: from YouTube
    }

    /**
     * The files outside read (once they can be: with the permission to read videos, which a new install asks for first) and merged
     * with the app's own History, the latest of each video first. Until then nothing is written outside: a History started anew must
     * not replace the one kept there.
     */
    private static void mergeOutside(Context context) {
        if (sRestored) return;
        if (!OutsideStore.canRead(context)) {
            android.util.Log.i(TAG, "outside: not yet (no permission to read pictures)");
            sReadNote = "wartet auf die Erlaubnis für Fotos";
            return;
        }
        java.util.Map<String, JSONObject> byId = new java.util.HashMap<>();
        JSONObject plays = new JSONObject();
        JSONObject titles = new JSONObject();
        StringBuilder tried = new StringBuilder();
        OutsideStore.sFailed = false;
        JSONObject o = OutsideStore.read(tried);
        boolean failed = OutsideStore.sFailed && o == null;
        String home = null;
        JSONObject removed = removed(context);
        long clearedAt = prefs(context).getLong("cleared_at", 0);
        if (o != null) {
            try {
                JSONObject rOut = o.optJSONObject("removed");
                if (rOut != null) {
                    java.util.Iterator<String> ks = rOut.keys();
                    while (ks.hasNext()) {
                        String k = ks.next();
                        removed.put(k, Math.max(removed.optLong(k, 0), rOut.optLong(k, 0)));
                    }
                }
                clearedAt = Math.max(clearedAt, o.optLong("cleared_at", 0));
                prefs(context).edit().putString("removed", trim(removed).toString()).putLong("cleared_at", clearedAt).apply();
                JSONArray list = o.optJSONArray("list");
                if (list != null) {
                    for (int i = 0; i < list.length(); i++) {
                        JSONObject e = list.optJSONObject(i);
                        if (e == null || TextUtils.isEmpty(e.optString("id")) || wasDeleted(e, removed, clearedAt)) continue;
                        byId.put(e.optString("id"), e);
                    }
                }
                mergeInto(plays, o.optJSONObject("plays"), true);
                mergeInto(titles, o.optJSONObject("titles"), false);
                home = o.optString("home", null);
            } catch (Exception e) {
                tried.append(e);
            }
        }
        if (home != null && HomeCache.restoreRaw(context, home)) {
            // the start page as it was (a new install, offline too): shown now if it's open
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                try {
                    com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.instance(context)
                            .refreshIfShown(com.liskovsoft.mediaserviceinterfaces.data.MediaGroup.TYPE_HOME);
                } catch (Throwable ignored) {
                }
            });
        }
        sReadNote = (o != null ? "gelesen (" + byId.size() + " im Verlauf" + (home != null ? ", Start" : "") + ")" : "keine")
                + (failed ? ", nicht lesbar" : "");
        android.util.Log.i(TAG, "outside: " + tried);
        if (failed) {
            return;         // tried again at the next start; nothing written outside meanwhile
        }
        sRestored = true;
        synchronized (LOCK) {
            try {
                JSONArray own = new JSONArray(prefs(context).getString("list", "[]"));
                for (int i = 0; i < own.length(); i++) {
                    JSONObject e = own.optJSONObject(i);
                    if (e == null || TextUtils.isEmpty(e.optString("id")) || wasDeleted(e, removed, clearedAt)) continue;
                    JSONObject had = byId.get(e.optString("id"));
                    if (had == null || e.optLong("ts") >= had.optLong("ts")) {
                        if (had != null && TextUtils.isEmpty(e.optString("t", null)) && !TextUtils.isEmpty(had.optString("t", null))) {
                            e.put("t", had.optString("t"));
                        }
                        byId.put(e.optString("id"), e);
                    }
                }
                List<JSONObject> all = new ArrayList<>(byId.values());
                java.util.Collections.sort(all, (x, y) -> Long.compare(y.optLong("ts"), x.optLong("ts")));
                JSONArray merged = new JSONArray();
                for (JSONObject e : all) {
                    if (merged.length() >= MAX) break;
                    merged.put(e);
                }
                prefs(context).edit().putString("list", merged.toString()).commit();
                for (JSONObject e : all) {
                    String id = e.optString("id");
                    VideoBackups.restore(context, id, plays.optInt(id, 0), e.optString("t", null), e.optString("a", null));
                }
                java.util.Iterator<String> keys = titles.keys();
                while (keys.hasNext()) {
                    String id = keys.next();
                    JSONObject t = titles.optJSONObject(id);
                    if (t != null) VideoBackups.restore(context, id, plays.optInt(id, 0), t.optString("t", null), t.optString("a", null));
                }
                android.util.Log.i(TAG, "merged: " + merged.length() + " lines, " + titles.length() + " titles of saved videos");
            } catch (Exception e) {
                android.util.Log.w(TAG, "merge: " + e);
            }
        }
        persist(context);
    }

    private static void mergeInto(JSONObject into, @androidx.annotation.Nullable JSONObject from, boolean max) throws org.json.JSONException {
        if (from == null) return;
        java.util.Iterator<String> keys = from.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if (max) {
                into.put(k, Math.max(into.optInt(k, 0), from.optInt(k, 0)));
            } else if (!into.has(k)) {
                into.put(k, from.get(k));
            }
        }
    }

    /** the History (and the plays) written to the files outside the app, a moment later (a few changes at once) */
    public static void persist(Context context) {
        if (context == null || sWriteQueued || !sRestored) return;   // not before what's outside was read (see mergeOutside)
        sWriteQueued = true;
        Context app = context.getApplicationContext();
        IO.execute(() -> {
            try {
                Thread.sleep(1_500);
            } catch (InterruptedException ignored) {
            }
            sWriteQueued = false;
            try {
                JSONArray list;
                synchronized (LOCK) {
                    list = new JSONArray(prefs(app).getString("list", "[]"));
                }
                JSONObject plays = new JSONObject();
                for (int i = 0; i < list.length(); i++) {
                    String id = list.optJSONObject(i) != null ? list.optJSONObject(i).optString("id") : null;
                    if (TextUtils.isEmpty(id)) continue;
                    int n = VideoBackups.plays(app, id);
                    if (n > 0) plays.put(id, n);
                }
                // the titles of all saved videos too: after a new install their cards and pieces have them at once
                JSONObject titles = new JSONObject();
                for (java.io.File f : VideoBackups.all(app)) {
                    String id = VideoBackups.idOf(f);
                    String t = VideoBackups.title(app, id);
                    if (TextUtils.isEmpty(t)) continue;
                    JSONObject e = new JSONObject();
                    e.put("t", t);
                    String a = VideoBackups.author(app, id);
                    if (!TextUtils.isEmpty(a)) e.put("a", a);
                    titles.put(id, e);
                    int n = VideoBackups.plays(app, id);
                    if (n > 0) plays.put(id, n);
                }
                JSONObject all = new JSONObject();
                all.put("v", 2);
                all.put("list", list);
                all.put("plays", plays);
                all.put("titles", titles);
                all.put("removed", removed(app));
                all.put("cleared_at", prefs(app).getLong("cleared_at", 0));
                String home = HomeCache.raw(app);
                if (home != null) all.put("home", home);
                StringBuilder done = new StringBuilder();
                OutsideStore.write(all, done);
                sWriteNote = done + " (" + list.length() + " im Verlauf" + (home != null ? ", Start" : "") + ")";
                android.util.Log.i(TAG, "written " + list.length() + ": " + done);
            } catch (Throwable e) {
                android.util.Log.w(TAG, "write: " + e);
            }
        });
    }

    private LocalHistory() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences("local_history", Context.MODE_PRIVATE);
    }

    /** the video was opened (again: it moves to the top); what's known of it is kept, what was known before stays when it's missing now */
    public static void add(Context context, @Nullable Video video) {
        if (context == null || video == null || TextUtils.isEmpty(video.videoId) || video.isLive) {
            return;
        }
        mergeOutside(context.getApplicationContext());
        persist(context);
        synchronized (LOCK) {
            try {
                JSONArray old = new JSONArray(prefs(context).getString("list", "[]"));
                JSONObject entry = new JSONObject();
                JSONArray list = new JSONArray();
                for (int i = 0; i < old.length(); i++) {
                    JSONObject o = old.optJSONObject(i);
                    if (o == null) continue;
                    if (video.videoId.equals(o.optString("id"))) {
                        entry = o;              // what was known of it
                    } else if (list.length() < MAX - 1) {
                        list.put(o);
                    }
                }
                entry.put("id", video.videoId);
                String title = video.getTitle();
                if (!TextUtils.isEmpty(title) && !"Video".equals(title)) entry.put("t", title);
                if (!TextUtils.isEmpty(video.author)) entry.put("a", video.author);
                if (!TextUtils.isEmpty(video.cardImageUrl) && video.cardImageUrl.startsWith("http")) entry.put("img", video.cardImageUrl);
                CoverStore.ensure(video.videoId, video.cardImageUrl);       // its picture kept for offline and a new install
                if (!TextUtils.isEmpty(video.channelId)) entry.put("ch", video.channelId);
                entry.put("ts", System.currentTimeMillis());
                JSONArray result = new JSONArray();
                result.put(entry);
                for (int i = 0; i < list.length(); i++) result.put(list.get(i));
                prefs(context).edit().putString("list", result.toString()).apply();
            } catch (Exception ignored) {
            }
        }
    }

    /** the title and channel came later (e.g. a cast video, known by its id only at first) */
    public static void update(Context context, @Nullable String videoId, @Nullable String title, @Nullable String author) {
        if (context == null || TextUtils.isEmpty(videoId) || (TextUtils.isEmpty(title) && TextUtils.isEmpty(author))) {
            return;
        }
        // a saved video gets it too (its card, its piece's title, its file's name)
        VideoBackups.restore(context, videoId, 0, "Video".equals(title) ? null : title, author);
        synchronized (LOCK) {
            try {
                JSONArray list = new JSONArray(prefs(context).getString("list", "[]"));
                for (int i = 0; i < list.length(); i++) {
                    JSONObject o = list.optJSONObject(i);
                    if (o != null && videoId.equals(o.optString("id"))) {
                        boolean changed = false;
                        if (!TextUtils.isEmpty(title) && !"Video".equals(title) && !title.equals(o.optString("t", null))) {
                            o.put("t", title);
                            changed = true;
                        }
                        if (!TextUtils.isEmpty(author) && !author.equals(o.optString("a", null))) {
                            o.put("a", author);
                            changed = true;
                        }
                        if (changed) {
                            // not commit(): written in the background, the player's start isn't held up by it
                            prefs(context).edit().putString("list", list.toString()).apply();
                            persist(context);
                        }
                        return;
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static volatile boolean sFixing;

    /**
     * Lines without a title (opened by a link or a cast, the player's answer without one): the title from YouTube (oEmbed, when there's a
     * line), kept, then the History shown again
     */
    private static void fixTitles(Context context) {
        if (sFixing) return;
        sFixing = true;
        Context app = context.getApplicationContext();
        new Thread(() -> {
            boolean changed = false;
            try {
                JSONArray list;
                synchronized (LOCK) {
                    list = new JSONArray(prefs(app).getString("list", "[]"));
                }
                for (int i = 0; i < list.length() && i < 100; i++) {
                    JSONObject o = list.optJSONObject(i);
                    if (o == null || !TextUtils.isEmpty(o.optString("t", null))) continue;
                    String id = o.optString("id");
                    try {
                        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(
                                "https://www.youtube.com/oembed?format=json&url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D" + id).openConnection();
                        c.setConnectTimeout(8_000);
                        c.setReadTimeout(8_000);
                        if (c.getResponseCode() != 200) continue;
                        StringBuilder sb = new StringBuilder();
                        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), "UTF-8"))) {
                            String line;
                            while ((line = r.readLine()) != null) sb.append(line);
                        }
                        JSONObject j = new JSONObject(sb.toString());
                        update(app, id, j.optString("title", null), j.optString("author_name", null));
                        changed = true;
                    } catch (Exception e) {
                        android.util.Log.w(TAG, "title of " + id + ": " + e);
                    }
                }
            } catch (Exception ignored) {
            } finally {
                sFixing = false;
            }
            if (changed) {
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    try {
                        com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.instance(app)
                                .refreshIfShown(com.liskovsoft.mediaserviceinterfaces.data.MediaGroup.TYPE_HISTORY);
                    } catch (Throwable ignored) {
                    }
                });
            }
        }, "history-titles").start();
    }

    public static List<Video> videos(Context context) {
        List<Video> result = new ArrayList<>();
        mergeOutside(context.getApplicationContext());
        boolean missing = false;
        JSONArray list;
        synchronized (LOCK) {
            try {
                list = new JSONArray(prefs(context).getString("list", "[]"));
            } catch (Exception e) {
                return result;
            }
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null || TextUtils.isEmpty(o.optString("id"))) continue;
            String id = o.optString("id");
            Video v;
            if (VideoBackups.isSaved(context, id)) {
                v = VideoBackups.toVideo(context, id);          // saved: its own (local) picture and title
            } else {
                v = new Video();
                v.videoId = id;
                v.title = o.optString("t", "Video");
                v.author = o.optString("a", null);
                v.secondTitle = v.author;
                v.cardImageUrl = CoverStore.cardImage(id, o.optString("img", null));
                v.bgImageUrl = v.cardImageUrl;
            }
            if (TextUtils.isEmpty(v.title) || "Video".equals(v.title)) {
                String t = o.optString("t", null);
                if (!TextUtils.isEmpty(t)) v.title = t;
                else missing = true;
            }
            v.channelId = o.optString("ch", null);
            result.add(v);
        }
        if (missing) fixTitles(context);
        return result;
    }

    /** Electric Eel (Oma & Opa): the History as it's kept, newest first: {id, title, channel, when (ms)} (for the list, see HistoryDialog) */
    public static List<String[]> entries(Context context) {
        List<String[]> result = new ArrayList<>();
        synchronized (LOCK) {
            try {
                JSONArray list = new JSONArray(prefs(context).getString("list", "[]"));
                for (int i = 0; i < list.length(); i++) {
                    JSONObject o = list.optJSONObject(i);
                    if (o == null || TextUtils.isEmpty(o.optString("id"))) continue;
                    result.add(new String[] {o.optString("id"), o.optString("t", ""), o.optString("a", ""), String.valueOf(o.optLong("ts"))});
                }
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    /** the title kept in the History for a video, or null */
    @androidx.annotation.Nullable
    public static String title(Context context, String videoId) {
        synchronized (LOCK) {
            try {
                JSONArray list = new JSONArray(prefs(context).getString("list", "[]"));
                for (int i = 0; i < list.length(); i++) {
                    JSONObject o = list.optJSONObject(i);
                    if (o != null && videoId.equals(o.optString("id"))) {
                        String t = o.optString("t", null);
                        return TextUtils.isEmpty(t) ? null : t;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /** the videos in the History */
    public static java.util.Set<String> ids(Context context) {
        java.util.Set<String> result = new java.util.HashSet<>();
        synchronized (LOCK) {
            try {
                JSONArray list = new JSONArray(prefs(context).getString("list", "[]"));
                for (int i = 0; i < list.length(); i++) {
                    JSONObject o = list.optJSONObject(i);
                    if (o != null && !TextUtils.isEmpty(o.optString("id"))) result.add(o.optString("id"));
                }
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    /** the whole History emptied (also the copy kept outside the app) */
    public static void clear(Context context) {
        synchronized (LOCK) {
            prefs(context).edit().putString("list", "[]").putLong("cleared_at", System.currentTimeMillis()).commit();
        }
        persist(context);
    }

    public static void remove(Context context, String videoId) {
        synchronized (LOCK) {
            try {
                JSONArray list = new JSONArray(prefs(context).getString("list", "[]"));
                JSONArray result = new JSONArray();
                for (int i = 0; i < list.length(); i++) {
                    JSONObject o = list.optJSONObject(i);
                    if (o != null && !videoId.equals(o.optString("id"))) result.put(o);
                }
                // remembered as deleted (when): the copy outside the app may still have the line, it doesn't come back from there
                JSONObject removed = removed(context);
                removed.put(videoId, System.currentTimeMillis());
                prefs(context).edit().putString("list", result.toString()).putString("removed", trim(removed).toString()).commit();
            } catch (Exception ignored) {
            }
        }
        persist(context);
    }

    /** the deleted lines: id -> when */
    private static JSONObject removed(Context context) {
        try {
            return new JSONObject(prefs(context).getString("removed", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** (the latest 1000 kept) */
    private static JSONObject trim(JSONObject removed) throws org.json.JSONException {
        if (removed.length() <= 1000) return removed;
        List<String> ids = new ArrayList<>();
        java.util.Iterator<String> it = removed.keys();
        while (it.hasNext()) ids.add(it.next());
        java.util.Collections.sort(ids, (a, b) -> Long.compare(removed.optLong(b), removed.optLong(a)));
        JSONObject r = new JSONObject();
        for (int i = 0; i < 1000; i++) r.put(ids.get(i), removed.optLong(ids.get(i)));
        return r;
    }

    /** a line deleted (or the History emptied) after it was last opened */
    private static boolean wasDeleted(JSONObject e, JSONObject removed, long clearedAt) {
        long ts = e.optLong("ts");
        return ts <= clearedAt || ts <= removed.optLong(e.optString("id"), Long.MIN_VALUE);
    }
}
