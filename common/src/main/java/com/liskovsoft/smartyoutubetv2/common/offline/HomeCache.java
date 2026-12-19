package com.liskovsoft.smartyoutubetv2.common.offline;

import android.content.Context;
import android.text.TextUtils;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.BrowseSection;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Electric Eel (Oma & Opa): YouTube's own recommendations (Home), kept from the last load that had them. Shown at once the next time
 * Home opens (also without a line, or when YouTube answers with nothing), and replaced once a load brings new ones (see BrowsePresenter).
 */
public final class HomeCache {
    private static final int MAX_ROWS = 3;      // the first three rows: more aren't looked at
    private static final int MAX_VIDEOS = 40;

    private HomeCache() {
    }

    private static android.content.SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences("home_cache", Context.MODE_PRIVATE);
    }

    private static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newSingleThreadExecutor();

    /** the rows of a load (the first page of each), kept for the next time; written in the background (not on the UI's thread) */
    public static void save(Context context, List<VideoGroup> rows) {
        if (context == null || rows == null || rows.isEmpty()) return;
        // the rows' titles and videos copied here (the view adds to its rows meanwhile)
        List<String> titles = new ArrayList<>();
        List<List<Video>> lists = new ArrayList<>();
        for (VideoGroup row : rows) {
            if (row == null || row.getVideos() == null || row.getVideos().isEmpty()) continue;
            titles.add(row.getTitle());
            lists.add(new ArrayList<>(row.getVideos()));
        }
        Context app = context.getApplicationContext();
        IO.execute(() -> saveNow(app, titles, lists));
    }

    private static void saveNow(Context context, List<String> titles, List<List<Video>> lists) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        try {
            JSONArray all = new JSONArray();
            for (int r = 0; r < lists.size(); r++) {
                if (all.length() >= MAX_ROWS) break;
                JSONArray videos = new JSONArray();
                for (Video v : lists.get(r)) {
                    if (videos.length() >= MAX_VIDEOS) break;
                    if (v == null || (TextUtils.isEmpty(v.videoId) && TextUtils.isEmpty(v.playlistId) && TextUtils.isEmpty(v.channelId))) continue;
                    JSONObject o = new JSONObject();
                    o.put("id", v.videoId);
                    o.put("pl", v.playlistId);
                    o.put("t", v.title);
                    o.put("st", v.secondTitle != null ? v.secondTitle.toString() : null);
                    o.put("a", v.author);
                    o.put("img", v.cardImageUrl);
                    o.put("bg", v.bgImageUrl);
                    o.put("b", v.badge);
                    o.put("ch", v.channelId);
                    o.put("live", v.isLive);
                    o.put("it", v.itemType);
                    videos.put(o);
                    if (!TextUtils.isEmpty(v.videoId)) {
                        ids.add(v.videoId);
                        if (videos.length() <= 20) CoverStore.ensure(v.videoId, v.cardImageUrl);   // offline and after a new install
                    }
                }
                if (videos.length() == 0) continue;
                JSONObject row = new JSONObject();
                row.put("title", titles.get(r));
                row.put("videos", videos);
                all.put(row);
            }
            if (all.length() > 0) {
                prefs(context).edit().putString("rows", all.toString()).putLong("ts", System.currentTimeMillis()).apply();
                LocalHistory.persist(context);      // kept outside the app too
                // the pictures still needed: Home's, the History's, the saved videos'
                ids.addAll(LocalHistory.ids(context));
                for (java.io.File f : VideoBackups.all(context)) ids.add(VideoBackups.idOf(f));
                CoverStore.prune(context, ids);
            }
        } catch (Exception ignored) {
        }
    }

    /** how old the kept rows are (a long time when there are none) */
    public static long ageMs(Context context) {
        return System.currentTimeMillis() - prefs(context).getLong("ts", 0);
    }

    /** the rows as kept (for the data kept outside the app, see LocalHistory), null if none */
    @androidx.annotation.Nullable
    public static String raw(Context context) {
        return prefs(context).getString("rows", null);
    }

    /** after a new install: the rows kept outside, where there are none here */
    public static boolean restoreRaw(Context context, String rows) {
        if (prefs(context).getString("rows", null) == null && rows != null) {
            prefs(context).edit().putString("rows", rows).commit();
            return true;
        }
        return false;
    }

    public static List<VideoGroup> load(Context context, BrowseSection section) {
        List<VideoGroup> result = new ArrayList<>();
        if (context == null) return result;
        try {
            JSONArray all = new JSONArray(prefs(context).getString("rows", "[]"));
            for (int i = 0; i < Math.min(all.length(), MAX_ROWS); i++) {     // (older caches had up to 12 rows)
                JSONObject r = all.optJSONObject(i);
                JSONArray videos = r != null ? r.optJSONArray("videos") : null;
                if (videos == null) continue;
                List<Video> list = new ArrayList<>();
                for (int j = 0; j < videos.length(); j++) {
                    JSONObject o = videos.optJSONObject(j);
                    if (o == null) continue;
                    Video v = new Video();
                    v.videoId = o.optString("id", null);
                    if (TextUtils.isEmpty(v.videoId)) v.videoId = null;
                    v.playlistId = o.optString("pl", null);
                    v.title = o.optString("t", null);
                    v.secondTitle = o.optString("st", null);
                    v.author = o.optString("a", null);
                    v.cardImageUrl = !TextUtils.isEmpty(v.videoId) ? CoverStore.cardImage(v.videoId, o.optString("img", null))
                            : o.optString("img", null);
                    v.bgImageUrl = o.optString("bg", null);
                    v.badge = o.optString("b", null);
                    v.channelId = o.optString("ch", null);
                    v.isLive = o.optBoolean("live", false);
                    v.itemType = o.optInt("it", -1);
                    list.add(v);
                }
                if (list.isEmpty()) continue;
                VideoGroup group = VideoGroup.from(list, section, result.size());
                group.setTitle(r.optString("title", null));
                // an id of its own: rows made from cards without a group all had 0, and the view put them all in one row
                group.setId(("electriceel_home_" + result.size()).hashCode());
                result.add(group);
            }
        } catch (Exception ignored) {
        }
        return result;
    }
}
