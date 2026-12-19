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
    private static final int MAX_ROWS = 12;
    private static final int MAX_VIDEOS = 40;

    private HomeCache() {
    }

    private static android.content.SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences("home_cache", Context.MODE_PRIVATE);
    }

    /** the rows of a load (the first page of each), kept for the next time */
    public static void save(Context context, List<VideoGroup> rows) {
        if (context == null || rows == null || rows.isEmpty()) return;
        try {
            JSONArray all = new JSONArray();
            for (VideoGroup row : rows) {
                if (all.length() >= MAX_ROWS) break;
                if (row == null || row.getVideos() == null || row.getVideos().isEmpty()) continue;
                JSONArray videos = new JSONArray();
                for (Video v : row.getVideos()) {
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
                }
                if (videos.length() == 0) continue;
                JSONObject r = new JSONObject();
                r.put("title", row.getTitle());
                r.put("videos", videos);
                all.put(r);
            }
            if (all.length() > 0) {
                prefs(context).edit().putString("rows", all.toString()).putLong("ts", System.currentTimeMillis()).apply();
                LocalHistory.persist(context);      // kept outside the app too
            }
        } catch (Exception ignored) {
        }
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
            for (int i = 0; i < all.length(); i++) {
                JSONObject r = all.optJSONObject(i);
                JSONArray videos = r != null ? r.optJSONArray("videos") : null;
                if (videos == null) continue;
                List<Video> list = new ArrayList<>();
                for (int j = 0; j < videos.length(); j++) {
                    JSONObject o = videos.optJSONObject(j);
                    if (o == null) continue;
                    Video v = new Video();
                    v.videoId = o.optString("id", null);
                    v.playlistId = o.optString("pl", null);
                    v.title = o.optString("t", null);
                    v.secondTitle = o.optString("st", null);
                    v.author = o.optString("a", null);
                    v.cardImageUrl = o.optString("img", null);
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
                result.add(group);
            }
        } catch (Exception ignored) {
        }
        return result;
    }
}
