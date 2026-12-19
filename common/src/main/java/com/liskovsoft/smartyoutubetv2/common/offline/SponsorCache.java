package com.liskovsoft.smartyoutubetv2.common.offline;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.SponsorSegment;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.prefs.SponsorBlockData;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import org.json.JSONArray;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Electric Eel (Oma & Opa): the SponsorBlock segments of the saved videos, for their 30 s pieces on the start screen (see
 * BackdropClips): the same categories as the player skips. Kept on the TV (asked again after a week), so they're skipped offline too.
 */
public final class SponsorCache {
    private static final String TAG = SponsorCache.class.getSimpleName();
    private static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;
    private static final Set<String> sAsking = new HashSet<>();

    private SponsorCache() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences("sponsor_cache", Context.MODE_PRIVATE);
    }

    /**
     * @return the segments to skip, [start, end] in ms, sorted; null when not known (asked for in the background)
     */
    @Nullable
    public static long[][] get(Context context, @Nullable String videoId) {
        if (videoId == null) {
            return null;
        }
        SponsorBlockData data = SponsorBlockData.instance(context);
        if (!data.isSponsorBlockEnabled() || data.getEnabledCategories().isEmpty()) {
            return new long[0][];
        }
        SharedPreferences p = prefs(context);
        String kept = p.getString(videoId, null);
        long at = p.getLong(videoId + ":at", 0);
        if (kept == null || System.currentTimeMillis() - at > MAX_AGE_MS) {
            ask(context, videoId);
        }
        return kept != null ? parse(kept) : null;
    }

    /** asked for the ones still unknown (e.g. all the saved videos, as the start screen opens) */
    public static void warmUp(Context context, Iterable<String> videoIds) {
        for (String id : videoIds) {
            get(context, id);
        }
    }

    private static synchronized void ask(Context context, String videoId) {
        if (!OmaOpaSetup.isOnline(context) || !sAsking.add(videoId)) {
            return;
        }
        Context app = context.getApplicationContext();
        // one after the other on a thread of its own, low (not on the screen's thread: after a new install all the saved videos
        // were asked for at once there, and the menus stuck)
        EXEC.execute(() -> {
            try {
                List<SponsorSegment> segments = YouTubeServiceManager.instance().getMediaItemService()
                        .getSponsorSegmentsObserve(videoId, SponsorBlockData.instance(app).getEnabledCategories())
                        .blockingFirst(null);
                keep(app, videoId, segments);
            } catch (Throwable t) {
                // none (404): nothing to skip in it, kept so
                Log.d(TAG, "%s: %s", videoId, t.getMessage());
                keep(app, videoId, null);
            }
        });
    }

    private static final java.util.concurrent.ExecutorService EXEC = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sponsor-cache");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        return t;
    });

    private static void keep(Context app, String videoId, @Nullable List<SponsorSegment> segments) {
        JSONArray all = new JSONArray();
        if (segments != null) {
            for (SponsorSegment s : segments) {
                JSONArray one = new JSONArray();
                one.put(s.getStartMs());
                one.put(s.getEndMs());
                all.put(one);
            }
        }
        prefs(app).edit().putString(videoId, all.toString()).putLong(videoId + ":at", System.currentTimeMillis()).apply();
        done(videoId);
    }

    private static synchronized void done(String videoId) {
        sAsking.remove(videoId);
    }

    private static long[][] parse(String json) {
        try {
            JSONArray all = new JSONArray(json);
            long[][] out = new long[all.length()][];
            for (int i = 0; i < all.length(); i++) {
                JSONArray one = all.getJSONArray(i);
                out[i] = new long[] {one.getLong(0), one.getLong(1)};
            }
            java.util.Arrays.sort(out, (a, b) -> Long.compare(a[0], b[0]));
            return out;
        } catch (Exception e) {
            return new long[0][];
        }
    }

    /** where the position lands when it's in a segment: its end (one after the other, if they touch); else the position */
    public static long skip(@Nullable long[][] segments, long positionMs) {
        if (segments == null) {
            return positionMs;
        }
        long pos = positionMs;
        for (long[] s : segments) {
            if (pos >= s[0] - 200 && pos < s[1]) {
                pos = s[1] + 100;
            }
        }
        return pos;
    }
}
