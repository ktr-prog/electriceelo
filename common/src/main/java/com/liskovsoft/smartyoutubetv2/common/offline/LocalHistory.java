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

    /** the name of the History's file beside the saved videos (no saved video, see VideoBackups) */
    public static final String OUTSIDE_NAME = "ElectricEel-Verlauf.mp4";

    /** where the History is kept outside the app (all that can be read are merged) */
    private static java.io.File[] files() {
        java.io.File movies = VideoBackups.sharedDir();
        return new java.io.File[] {
                // the one that can be read back after the app was installed anew: a "video" (by its name, so Android lists it as one)
                // beside the saved videos, read with the permission for videos; the others can't be read then, only written
                movies != null ? new java.io.File(movies, OUTSIDE_NAME) : null,
                movies != null ? new java.io.File(movies, ".verlauf.mp4") : null,
                new java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                        "ElectricEel/verlauf.json"),
                new java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS),
                        "ElectricEel/verlauf.json"),
        };
    }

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
        String perm = android.os.Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_VIDEO" : android.Manifest.permission.READ_EXTERNAL_STORAGE;
        if (context.checkSelfPermission(perm) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            android.util.Log.i(TAG, "outside: not yet (no permission to read videos)");
            return;
        }
        java.util.Map<String, JSONObject> byId = new java.util.HashMap<>();
        JSONObject plays = new JSONObject();
        JSONObject titles = new JSONObject();
        boolean failed = false;
        StringBuilder tried = new StringBuilder();
        for (java.io.File f : files()) {
            if (f == null) continue;
            try {
                if (!f.exists()) {
                    tried.append(f.getName()).append(": none; ");
                    continue;
                }
                byte[] b = new byte[(int) f.length()];
                try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                    int n = 0;
                    while (n < b.length) {
                        int r = in.read(b, n, b.length - n);
                        if (r < 0) break;
                        n += r;
                    }
                }
                JSONObject o = new JSONObject(new String(b, "UTF-8"));
                JSONArray list = o.optJSONArray("list");
                tried.append(f.getName()).append(": ").append(list != null ? list.length() : 0).append("; ");
                if (list != null) {
                    for (int i = 0; i < list.length(); i++) {
                        JSONObject e = list.optJSONObject(i);
                        if (e == null || TextUtils.isEmpty(e.optString("id"))) continue;
                        JSONObject had = byId.get(e.optString("id"));
                        if (had == null || e.optLong("ts") > had.optLong("ts")) byId.put(e.optString("id"), e);
                    }
                }
                mergeInto(plays, o.optJSONObject("plays"), true);
                mergeInto(titles, o.optJSONObject("titles"), false);
            } catch (Throwable e) {
                // e.g. EACCES: Download and Documents after a new install; the video-named file is the one that counts
                tried.append(f.getName()).append(": ").append(e.getClass().getSimpleName()).append("; ");
                if (OUTSIDE_NAME.equals(f.getName())) failed = true;
            }
        }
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
                    if (e == null || TextUtils.isEmpty(e.optString("id"))) continue;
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
                byte[] data = all.toString().getBytes("UTF-8");
                StringBuilder done = new StringBuilder();
                for (java.io.File f : files()) {
                    if (f == null) continue;
                    try {
                        //noinspection ResultOfMethodCallIgnored
                        f.getParentFile().mkdirs();
                        java.io.File tmp = new java.io.File(f.getParentFile(), f.getName() + ".tmp");
                        try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                            out.write(data);
                        }
                        if (!tmp.renameTo(f)) {
                            //noinspection ResultOfMethodCallIgnored
                            f.delete();
                            if (!tmp.renameTo(f)) throw new java.io.IOException("rename");
                        }
                        done.append(f.getPath()).append(" ok; ");
                    } catch (Throwable e) {
                        done.append(f.getPath()).append(": ").append(e.getMessage()).append("; ");
                    }
                }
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
                if (!TextUtils.isEmpty(video.channelId)) entry.put("ch", video.channelId);
                entry.put("ts", System.currentTimeMillis());
                JSONArray result = new JSONArray();
                result.put(entry);
                for (int i = 0; i < list.length(); i++) result.put(list.get(i));
                prefs(context).edit().putString("list", result.toString()).commit();
            } catch (Exception ignored) {
            }
        }
    }

    /** the title and channel came later (e.g. a cast video, known by its id only at first) */
    public static void update(Context context, @Nullable String videoId, @Nullable String title, @Nullable String author) {
        if (context == null || TextUtils.isEmpty(videoId) || (TextUtils.isEmpty(title) && TextUtils.isEmpty(author))) {
            return;
        }
        persist(context);
        // a saved video gets it too (its card, its piece's title, its file's name)
        VideoBackups.restore(context, videoId, 0, "Video".equals(title) ? null : title, author);
        synchronized (LOCK) {
            try {
                JSONArray list = new JSONArray(prefs(context).getString("list", "[]"));
                for (int i = 0; i < list.length(); i++) {
                    JSONObject o = list.optJSONObject(i);
                    if (o != null && videoId.equals(o.optString("id"))) {
                        if (!TextUtils.isEmpty(title) && !"Video".equals(title)) o.put("t", title);
                        if (!TextUtils.isEmpty(author)) o.put("a", author);
                        prefs(context).edit().putString("list", list.toString()).commit();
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
                v.cardImageUrl = o.optString("img", "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg");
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

    public static void remove(Context context, String videoId) {
        persist(context);
        synchronized (LOCK) {
            try {
                JSONArray list = new JSONArray(prefs(context).getString("list", "[]"));
                JSONArray result = new JSONArray();
                for (int i = 0; i < list.length(); i++) {
                    JSONObject o = list.optJSONObject(i);
                    if (o != null && !videoId.equals(o.optString("id"))) result.put(o);
                }
                prefs(context).edit().putString("list", result.toString()).commit();
            } catch (Exception ignored) {
            }
        }
    }
}
