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
 */
public final class LocalHistory {
    private static final int MAX = 500;
    private static final Object LOCK = new Object();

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
                if (!TextUtils.isEmpty(title)) entry.put("t", title);
                if (!TextUtils.isEmpty(video.author)) entry.put("a", video.author);
                if (!TextUtils.isEmpty(video.cardImageUrl) && video.cardImageUrl.startsWith("http")) entry.put("img", video.cardImageUrl);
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
        synchronized (LOCK) {
            try {
                JSONArray list = new JSONArray(prefs(context).getString("list", "[]"));
                for (int i = 0; i < list.length(); i++) {
                    JSONObject o = list.optJSONObject(i);
                    if (o != null && videoId.equals(o.optString("id"))) {
                        if (!TextUtils.isEmpty(title) && TextUtils.isEmpty(o.optString("t", null))) o.put("t", title);
                        if (!TextUtils.isEmpty(author) && TextUtils.isEmpty(o.optString("a", null))) o.put("a", author);
                        prefs(context).edit().putString("list", list.toString()).apply();
                        return;
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    public static List<Video> videos(Context context) {
        List<Video> result = new ArrayList<>();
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
            }
            v.channelId = o.optString("ch", null);
            result.add(v);
        }
        return result;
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
                prefs(context).edit().putString("list", result.toString()).apply();
            } catch (Exception ignored) {
            }
        }
    }
}
