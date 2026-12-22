package com.liskovsoft.smartyoutubetv2.common.offline;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.googlecommon.common.helpers.DefaultHeaders;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


/**
 * Backups of the watched videos, for a slow connection on the land.
 *
 * <p>Every video that is watched (whatever quality it plays in) is saved once, as 720p with 60 fps when there is such a stream (else
 * the best up to 720p), with its sound, as one file: {@code <videoId>.mp4} (H.264 + AAC, preferred: every TV can play it) or
 * {@code <videoId>.webm} (VP9 + Opus). The next time the video is opened the player plays the file instead of the stream (see
 * VideoLoaderController#loadFormatInfo): no waiting, no buffering, no network.
 *
 * <p>The finished files are kept in the shared storage, {@code Movies/ElectricEel Offline}: they survive a reinstall of the app (it
 * reads them again with the permission to read videos). The pieces being downloaded wait in the app's own folder.
 *
 * <p>On a device with a VP9 decoder in hardware (Google TV Streamer and most TVs) VP9 + Opus in WebM is taken: about a third smaller
 * than H.264 for the same picture, which matters on a slow line. Elsewhere, or when the WebM could not be made, H.264 + AAC in MP4.
 *
 * <p>The download never takes the line from a video that is streaming: it runs only while nothing streams, in pieces of 2 MB
 * (a piece that breaks off costs little, and the download goes on where it stopped, also after a restart of the app). The list of
 * videos still to save survives a restart. When the storage gets short (under 1.5 GB free), the backups played longest ago go first.
 */
public final class VideoBackups {
    private static final String TAG = "VideoBackups";
    private static final long CHUNK = 5L * 1024 * 1024;           // as Radio.fx
    private static final long THROTTLE_BPS = 200L * 1024;
    private static final long MIN_FREE = 1500L * 1024 * 1024;
    private static final long MAX_LENGTH_S = 3 * 60 * 60;          // longer videos (concerts of hours, streams) are not saved
    private static final long FORMATS_MAX_AGE_MS = 3 * 60 * 60 * 1000L;
    private static final int MAX_TRIES = 8;
    private static final String PREFS = "video_backups";
    private static final Object LOCK = new Object();
    @SuppressLint("StaticFieldLeak")
    private static Context sContext;
    private static volatile boolean sStreaming;
    /** the start screen's pieces play (see BackdropClips): the saving writes slower */
    public static volatile boolean sBackdropPlaying;
    private static Thread sWorker;
    /** formats known from the playback (fresh: the download needn't fetch them again) */
    private static final Map<String, Job> sKnown = Collections.synchronizedMap(new HashMap<>());

    private VideoBackups() {
    }

    private static class Job {
        final String videoId;
        final String videoUrl, audioUrl;
        final long videoLen, audioLen;
        final boolean webm;
        final long madeMs;
        String ua = DefaultHeaders.APP_USER_AGENT;

        Job(String videoId, String videoUrl, long videoLen, String audioUrl, long audioLen, boolean webm) {
            this.videoId = videoId; this.videoUrl = videoUrl; this.videoLen = videoLen; this.audioUrl = audioUrl; this.audioLen = audioLen;
            this.webm = webm; this.madeMs = System.currentTimeMillis();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------- the files

    /** the app's own folder: the pieces being downloaded (and the backups of the first version) */
    public static File dir(Context context) {
        File d = context.getExternalFilesDir("backups");
        if (d == null) {
            d = new File(context.getFilesDir(), "backups");
        }
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** the shared folder of the finished backups (survives a reinstall), null when it can't be written */
    @Nullable
    public static File sharedDir() {
        try {
            File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "ElectricEel Offline");
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
            return d.isDirectory() ? d : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** videoId -> file of the finished backups, read once from the folders and kept up to date */
    private static Map<String, File> sSaved;

    private static synchronized Map<String, File> saved(Context context) {
        if (sSaved == null) {
            Map<String, File> m = new LinkedHashMap<>();
            for (File d : new File[] {dir(context), sharedDir()}) {
                File[] files = d != null ? d.listFiles() : null;
                if (files == null) {
                    continue;
                }
                for (File f : files) {
                    String n = f.getName();
                    int dot = n.lastIndexOf('.');
                    // (".verlauf.mp4" is the History, see LocalHistory: no video)
                    if (dot > 0 && !n.startsWith(".") && !n.equals(LocalHistory.OUTSIDE_NAME) && f.isFile() && f.length() > 0 && (n.endsWith(".mp4") || n.endsWith(".webm"))) {
                        String id = idOf(f);
                        if (isGone(context, id)) {
                            continue;       // deleted, its file not ours to remove (see delete)
                        }
                        m.put(id, f);
                    }
                }
            }
            sSaved = m;
        }
        return sSaved;
    }

    private static final java.util.regex.Pattern NAMED = java.util.regex.Pattern.compile("^(.*) \\[([A-Za-z0-9_-]{11})\\]$");

    /** the video of a saved file: "<id>.webm", or "<title> [<id>].webm" (the title in the name, so it's still known after a reinstall) */
    public static String idOf(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        String base = dot > 0 ? n.substring(0, dot) : n;
        java.util.regex.Matcher m = NAMED.matcher(base);
        return m.matches() ? m.group(2) : base;
    }

    /** the title in the file's name, or null */
    @Nullable
    private static String titleOf(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        java.util.regex.Matcher m = NAMED.matcher(dot > 0 ? n.substring(0, dot) : n);
        return m.matches() ? m.group(1).trim() : null;
    }

    private static String fileName(String videoId, String ext) {
        String t = prefs().getString("title_" + videoId, null);
        if (TextUtils.isEmpty(t)) {
            return videoId + "." + ext;
        }
        String safe = t.replaceAll("[\\\\/:*?\"<>|\\[\\]\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        if (safe.length() > 80) safe = safe.substring(0, 80).trim();
        return safe.isEmpty() ? videoId + "." + ext : safe + " [" + videoId + "]." + ext;
    }

    /** the saved video is deleted (from the download list): file, picture, title and plays */
    public static void delete(Context context, String videoId) {
        init(context);
        // not saved any more (off the list), and if it's being saved now, stopped
        dequeue(videoId);
        if (videoId.equals(sCurId)) {
            sCancelled = videoId;
        }
        boolean left = removeFiles(context, videoId);
        synchronized (VideoBackups.class) {
            saved(context).remove(videoId);
        }
        //noinspection ResultOfMethodCallIgnored
        thumbFile(context, videoId).delete();
        SharedPreferences.Editor e = prefs().edit().remove("plays_" + videoId).remove("tries_" + videoId);
        if (left) {
            e.putBoolean("gone_" + videoId, true);
        }
        e.apply();
    }

    /** deleted, its file still there (not the app's to remove): not shown, not played */
    private static boolean isGone(Context context, String videoId) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("gone_" + videoId, false);
    }

    /**
     * Every file of the video in both folders (a copy can be in each, or two in one: the title in the name, and not), and the parts
     * of a download.
     * @return a file of it is still there (it couldn't be deleted)
     */
    private static boolean removeFiles(Context context, String videoId) {
        boolean left = false;
        for (File d : new File[] {dir(context), sharedDir()}) {
            File[] files = d != null ? d.listFiles() : null;
            if (files == null) {
                continue;
            }
            for (File f : files) {
                String n = f.getName();
                if (n.equals(LocalHistory.OUTSIDE_NAME)) {
                    continue;
                }
                boolean video = n.startsWith(videoId) || n.startsWith("." + videoId) || (f.isFile() && videoId.equals(idOf(f)));
                if (!video) {
                    continue;
                }
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                if (f.exists()) {
                    deleteByMediaStore(context, f);
                }
                if (f.exists()) {
                    left = true;
                    Log.w(TAG, "delete: still there: " + f);
                }
            }
        }
        return left;
    }

    // --- everything only once

    /** a finished video file (not a part, not the History) */
    private static boolean isVideoFile(File f) {
        String n = f.getName();
        return n.lastIndexOf('.') > 0 && !n.startsWith(".") && !n.equals(LocalHistory.OUTSIDE_NAME) && f.isFile() && f.length() > 0
                && (n.endsWith(".mp4") || n.endsWith(".webm"));
    }

    /** the video's file found on the disk itself (the list read before it was there, or before it could be read), put in the list */
    @Nullable
    private static File onDisk(Context context, String videoId) {
        if (isGone(context, videoId)) {
            return null;
        }
        for (File d : new File[] {sharedDir(), dir(context)}) {
            File[] files = d != null ? d.listFiles() : null;
            if (files == null) continue;
            for (File f : files) {
                if (isVideoFile(f) && videoId.equals(idOf(f))) {
                    synchronized (VideoBackups.class) {
                        saved(context).put(videoId, f);
                    }
                    return f;
                }
            }
        }
        return null;
    }

    /**
     * At the start: a second file of the very same video goes (in the other folder, or with and without its title in the name).
     * Other uploads of a song are other videos: each kept.
     * @return something went
     */
    private static boolean dedupe(Context context) {
        boolean changed = false;
        Map<String, File> list;
        synchronized (VideoBackups.class) {
            list = new HashMap<>(saved(context));
        }
        for (File d : new File[] {dir(context), sharedDir()}) {
            File[] files = d != null ? d.listFiles() : null;
            if (files == null) continue;
            for (File f : files) {
                if (!isVideoFile(f)) continue;
                File kept = list.get(idOf(f));
                if (kept != null && !kept.equals(f)) {
                    Log.i(TAG, "twice: " + f + " (kept " + kept + ")");
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                    if (f.exists()) deleteByMediaStore(context, f);
                    changed = true;
                }
            }
        }
        return changed;
    }

    /** the start: the deleted videos whose files couldn't go, tried again (the permission may be there now) */
    private static void retryGone(Context context) {
        for (String k : prefs().getAll().keySet()) {
            if (k.startsWith("gone_")) {
                String id = k.substring(5);
                if (!removeFiles(context, id)) {
                    prefs().edit().remove(k).apply();
                }
            }
        }
    }

    /**
     * A saved video not ours to delete any more (the app was installed anew: its files belong to the one before): deleted through
     * Android's media list; where Android asks first (Android 11 and later), its own dialog asks once, and deletes it when allowed.
     */
    private static void deleteByMediaStore(Context context, File f) {
        try {
            android.content.ContentResolver resolver = context.getContentResolver();
            android.net.Uri collection = android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            android.net.Uri uri = null;
            try (android.database.Cursor c = resolver.query(collection, new String[] {android.provider.MediaStore.MediaColumns._ID},
                    android.provider.MediaStore.MediaColumns.DATA + "=?", new String[] {f.getAbsolutePath()}, null)) {
                if (c != null && c.moveToFirst()) {
                    uri = android.content.ContentUris.withAppendedId(collection, c.getLong(0));
                }
            }
            if (uri == null) {
                Log.w(TAG, "delete: not in the media list: " + f);
                return;
            }
            try {
                resolver.delete(uri, null, null);
            } catch (SecurityException e) {
                if (Build.VERSION.SDK_INT >= 30) {
                    android.app.Activity activity = com.liskovsoft.smartyoutubetv2.common.utils.Utils.findActivity(context);
                    android.app.PendingIntent request = android.provider.MediaStore.createDeleteRequest(resolver,
                            java.util.Collections.singletonList(uri));
                    if (activity != null) {
                        activity.startIntentSenderForResult(request.getIntentSender(), 4712, null, 0, 0, 0);
                    } else {
                        request.send();
                    }
                } else {
                    throw e;
                }
            }
        } catch (Throwable e) {
            Log.w(TAG, "delete " + f + ": " + e);
        }
    }

    private static volatile boolean sFixingTitles;

    /**
     * The saved videos without a known title (saved by an earlier version, or the app installed anew): from the file's name, else from
     * YouTube (oEmbed, when there's a line). Found ones go into the file's name too. Then the offline page shows them.
     */
    public static void fixTitles(Context context) {
        init(context);
        if (sFixingTitles) return;
        sFixingTitles = true;
        new Thread(() -> {
            boolean changed = false;
            try {
                for (File f : all(context)) {
                    String id = idOf(f);
                    if (!TextUtils.isEmpty(prefs().getString("title_" + id, null))) {
                        if (titleOf(f) == null) changed |= rename(f, id);
                        continue;
                    }
                    String t = titleOf(f);
                    String author = null;
                    if (t == null) {
                        try {
                            String[] r = http("GET", "https://www.youtube.com/oembed?format=json&url="
                                    + java.net.URLEncoder.encode("https://www.youtube.com/watch?v=" + id, "UTF-8"), new HashMap<>(), null);
                            org.json.JSONObject o = new org.json.JSONObject(r[1]);
                            t = o.optString("title", null);
                            author = o.optString("author_name", null);
                        } catch (Throwable e) {
                            Log.w(TAG, "title of " + id + ": " + e);
                        }
                    }
                    if (!TextUtils.isEmpty(t)) {
                        SharedPreferences.Editor ed = prefs().edit().putString("title_" + id, t);
                        if (!TextUtils.isEmpty(author)) ed.putString("author_" + id, author);
                        ed.apply();
                        changed = true;
                        if (titleOf(f) == null) rename(f, id);
                    }
                    saveThumb(id);
                }
            } finally {
                sFixingTitles = false;
            }
            if (changed) {
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    try {
                        com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.instance(context)
                                .refreshIfShown(com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.OFFLINE_SECTION_ID);
                    } catch (Throwable ignored) {
                    }
                });
            }
        }, "offline-titles").start();
    }

    /** the file gets the title in its name (where it's ours to rename) */
    private static boolean rename(File f, String id) {
        String n = f.getName();
        File dst = new File(f.getParentFile(), fileName(id, n.substring(n.lastIndexOf('.') + 1)));
        if (dst.getName().equals(n) || dst.exists() || !f.renameTo(dst)) {
            return false;
        }
        synchronized (VideoBackups.class) {
            if (sSaved != null) sSaved.put(id, dst);
        }
        return true;
    }

    /** read the folders again (e.g. once the permission to read the shared videos was given) */
    public static synchronized void rescan() {
        sSaved = null;
    }

    /** the video has a backup (cheap: for the marks on the cards) */
    public static boolean isSaved(Context context, @Nullable String videoId) {
        return !TextUtils.isEmpty(videoId) && saved(context).containsKey(videoId);
    }

    /** the finished backup of the video, or null */
    @Nullable
    public static synchronized File find(Context context, @Nullable String videoId) {
        if (TextUtils.isEmpty(videoId)) {
            return null;
        }
        File f = saved(context).get(videoId);
        if (f != null && !f.isFile()) {
            saved(context).remove(videoId);
            return null;
        }
        return f;
    }

    /** all finished backups */
    public static synchronized List<File> all(Context context) {
        List<File> list = new ArrayList<>();
        for (File f : saved(context).values()) {
            if (f.isFile()) {
                list.add(f);
            }
        }
        return list;
    }

    /** the backup was played: it is kept longest when space gets short */
    public static void touch(File f) {
        //noinspection ResultOfMethodCallIgnored
        f.setLastModified(System.currentTimeMillis());
    }

    /** a backup that did not play (broken): gone, the video is saved again the next time it streams */
    public static void discard(Context context, String videoId) {
        File f = find(context, videoId);
        if (f != null) {
            Log.w(TAG, "discard broken backup " + f.getName());
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            synchronized (VideoBackups.class) {
                saved(context).remove(videoId);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------- what plays

    private static volatile String sPlayingOffline;

    /** the video the player plays from its saved copy now (for the "Offline" in the player's title), null when it streams */
    @Nullable
    public static String playingOfflineId() {
        return sPlayingOffline;
    }

    public static void setPlayingOffline(@Nullable String videoId) {
        sPlayingOffline = videoId;
    }

    /** a video streams (the download waits) or not (the download goes on) */
    public static void setStreaming(boolean streaming) {
        sStreaming = streaming;
        if (!streaming) {
            synchronized (LOCK) {
                LOCK.notifyAll();
            }
        }
    }

    /**
     * A video is watched (it streams): it is put on the list to be saved. The formats it streams from are kept for the download,
     * which picks its own (720p60) from them.
     */
    public static void onWatched(Context context, @Nullable String videoId, @Nullable String title, @Nullable String author,
                                 @Nullable MediaItemFormatInfo info) {
        if (TextUtils.isEmpty(videoId) || info == null) {
            return;
        }
        init(context);
        String t = !TextUtils.isEmpty(title) ? title : info.getTitle();
        String a = !TextUtils.isEmpty(author) ? author : info.getAuthor();
        SharedPreferences.Editor ed = prefs().edit();
        if (!TextUtils.isEmpty(t)) ed.putString("title_" + videoId, t);
        if (!TextUtils.isEmpty(a)) ed.putString("author_" + videoId, a);
        try {
            ed.putLong("len_" + videoId, Long.parseLong(info.getLengthSeconds()));
        } catch (Exception ignored) {
        }
        ed.apply();
        if (info.isLive() || find(sContext, videoId) != null || !isAutoSave(context)) {
            return;
        }
        try {
            long len = Long.parseLong(info.getLengthSeconds());
            if (len > MAX_LENGTH_S) {
                return;
            }
        } catch (Exception ignored) {
        }
        // the links fetched when it's saved (the visionOS request first, see fetch), not the player's: those can be bound to the
        // client the player used (YouTube answered 403 to them)
        enqueue(videoId);
    }

    public static void init(Context context) {
        synchronized (LOCK) {
            if (sContext == null) {
                sContext = context.getApplicationContext();
            }
            if (sWorker == null) {
                sWorker = new Thread(VideoBackups::work, "video-backups");
                sWorker.setPriority(Thread.MIN_PRIORITY);
                sWorker.setDaemon(true);
                sWorker.start();
            }
        }
    }

    /** the list still to be saved goes on after a restart of the app */
    public static void resume(Context context) {
        init(context);
    }

    // ------------------------------------------------------------------------------------------------------------- the state

    /** what the download does now (for the download button of the start screen) */
    public static final class Status {
        @Nullable public String title;      // the video being saved, null when none
        @Nullable public String lastError;
        public long freeBytes;              // room left on the TV
        public String step = "";            // "Bild", "Ton", "Zusammenfügen"
        public long done, total;            // bytes of the step
        public int waiting;                 // videos still to be saved after this one
        public boolean paused;              // a video streams: the download waits
        public int savedCount;
        public long savedBytes;
        public final List<String> waitingTitles = new ArrayList<>();   // the next ones (up to 5)
    }

    private static volatile String sCurId;
    private static volatile String sUa = DefaultHeaders.APP_USER_AGENT;
    /** the last thing that went wrong (shown in the window of the download button) */
    private static volatile String sLastError;
    private static volatile String sStep = "";
    private static volatile long sDone, sTotal;

    public static Status status(Context context) {
        init(context);
        Status st = new Status();
        String id = sCurId;
        List<String> q = queue();
        st.waiting = Math.max(0, q.size() - (id != null ? 1 : 0));
        st.paused = sStreaming;
        try {
            st.freeBytes = free(dir(sContext));
        } catch (Exception ignored) {
        }
        st.lastError = sLastError;
        if (id != null) {
            st.title = titleFor(context, id);
            st.step = sStep;
            st.done = sDone;
            st.total = sTotal;
        }
        for (String w : q) {
            if (w.equals(id)) continue;
            if (st.waitingTitles.size() >= 5) break;
            st.waitingTitles.add(titleFor(context, w));
        }
        for (File f : all(context)) {
            st.savedCount++;
            st.savedBytes += f.length();
        }
        return st;
    }

    /** a video's title as known anywhere here (its own, the History's), else "Video" */
    public static String titleFor(Context context, String id) {
        String t = prefs().getString("title_" + id, null);
        if (TextUtils.isEmpty(t)) t = LocalHistory.title(context, id);
        return !TextUtils.isEmpty(t) ? t : "Video";
    }

    // ------------------------------------------------------------------------------------------------------------- the list

    private static SharedPreferences prefs() {
        return sContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static List<String> queue() {
        String q = prefs().getString("queue", "");
        List<String> list = new ArrayList<>();
        for (String s : q.split(",")) {
            if (!s.isEmpty()) {
                list.add(s);
            }
        }
        return list;
    }

    private static void saveQueue(List<String> q) {
        prefs().edit().putString("queue", TextUtils.join(",", q)).apply();
    }

    /** Electric Eel (Oma & Opa): each video watched saved by itself (the switch in the History), on unless turned off */
    public static boolean isAutoSave(Context context) {
        init(context);
        return prefs().getBoolean("auto_save", true);
    }

    /** off: nothing more saved by itself, the list still to save emptied and the one being saved stopped */
    public static void setAutoSave(Context context, boolean on) {
        init(context);
        prefs().edit().putBoolean("auto_save", on).apply();
        if (!on) {
            synchronized (LOCK) {
                saveQueue(new java.util.ArrayList<>());
            }
            String cur = sCurId;
            if (cur != null) {
                sCancelled = cur;
            }
        }
    }

    private static void enqueue(String videoId) {
        synchronized (LOCK) {
            List<String> q = queue();
            if (!q.contains(videoId)) {
                q.add(videoId);
                saveQueue(q);
            }
            LOCK.notifyAll();
        }
    }

    private static void dequeue(String videoId) {
        synchronized (LOCK) {
            List<String> q = queue();
            q.remove(videoId);
            saveQueue(q);
            prefs().edit().remove("tries_" + videoId).apply();
        }
        for (String part : new String[] {".video.part", ".audio.part", ".mux.part"}) {
            //noinspection ResultOfMethodCallIgnored
            new File(dir(sContext), videoId + part).delete();
        }
    }

    /** a failed try; after a few the video is given up */
    private static void failed(String videoId) {
        int n = prefs().getInt("tries_" + videoId, 0) + 1;
        if (n >= MAX_TRIES) {
            Log.w(TAG, "giving up " + videoId);
            dequeue(videoId);
        } else {
            prefs().edit().putInt("tries_" + videoId, n).apply();
        }
    }

    // ------------------------------------------------------------------------------------------------------------- the worker

    private static void work() {
        try {
            retryGone(sContext);
        } catch (Throwable e) {
            Log.w(TAG, "gone: " + e);
        }
        try {
            if (dedupe(sContext)) {
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    try {
                        com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.instance(sContext)
                                .refreshIfShown(com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.OFFLINE_SECTION_ID);
                    } catch (Throwable ignored) {
                    }
                });
            }
        } catch (Throwable e) {
            Log.w(TAG, "dedupe: " + e);
        }
        while (true) {
            try {
                String next;
                synchronized (LOCK) {
                    while (queue().isEmpty()) {
                        sCurId = null;
                        LOCK.wait(60_000);
                    }
                    next = queue().get(0);
                }
                if (find(sContext, next) != null || onDisk(sContext, next) != null) {
                    dequeue(next);
                    continue;
                }
                // without a line (bad internet in the country): waited for, not counted as a failed try (4 of them gave a video up)
                if (!OmaOpaSetup.isOnline(sContext)) {
                    Thread.sleep(30_000);
                    continue;
                }
                // a video playing (loading): nothing asked of the network meanwhile (fetching the links took the line from the
                // video starting); the download waits for it anyway
                if (sStreaming) {
                    Thread.sleep(2_000);
                    continue;
                }
                int r = save(next);
                if (next.equals(sCancelled)) {
                    // deleted meanwhile: nothing of it kept (its parts, or the file just made)
                    sCancelled = null;
                    dequeue(next);
                    removeFiles(sContext, next);
                    continue;
                }
                if (r == DONE) {
                    dequeue(next);
                } else if (r == FAILED) {
                    if (OmaOpaSetup.isOnline(sContext)) {
                        failed(next);
                    }
                    // the next one first (this one moves to the end of the list)
                    synchronized (LOCK) {
                        List<String> q = queue();
                        if (q.remove(next)) {
                            q.add(next);
                            saveQueue(q);
                        }
                    }
                    Thread.sleep(20_000);
                } else {
                    Thread.sleep(2_000);        // PAUSED: on a moment later (not at once, again and again)
                }
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                Log.e(TAG, "worker", t);
                try {
                    Thread.sleep(30_000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    private static final int DONE = 0, PAUSED = 1, FAILED = 2, CANCELLED = 3;
    /** the video deleted while it was being saved: its download stops (see delete) */
    private static volatile String sCancelled;

    private static int save(String videoId) {
        Job job = sKnown.get(videoId);
        sCurId = videoId;
        sStep = "Links holen";
        sDone = 0; sTotal = 0;
        if (job == null || System.currentTimeMillis() - job.madeMs > FORMATS_MAX_AGE_MS) {
            job = fetch(videoId);
            if (job == null) {
                Log.w(TAG, "no links for " + videoId + ": " + sLastError);
                return FAILED;
            }
            sKnown.put(videoId, job);
        }
        if (!makeSpace(job.videoLen + job.audioLen)) {
            Log.w(TAG, "not enough space for " + videoId);
            sLastError = "Zu wenig Speicherplatz";
            return FAILED;
        }
        File d = dir(sContext);
        String ext = job.webm ? "webm" : "mp4";
        File v = new File(d, videoId + ".video.part");
        File a = new File(d, videoId + ".audio.part");
        sCurId = videoId;
        sStep = "Bild";
        sUa = job.ua;
        int rv = download(job.videoUrl, job.videoLen, v);
        if (rv == FAILED && sLastError != null && sLastError.contains("403")) {
            // refused (403): the links of the video's player (they may be bound to its client now) or run out: fresh direct links
            // at once (the visionOS request, as Radio.fx), once
            Log.w(TAG, "403 for " + videoId + ": fresh links");
            sKnown.remove(videoId);
            Job fresh = fetchFresh(videoId);
            if (fresh != null) {
                job = fresh;
                sKnown.put(videoId, job);
                sUa = job.ua;
                //noinspection ResultOfMethodCallIgnored
                v.delete();
                //noinspection ResultOfMethodCallIgnored
                a.delete();
                rv = download(job.videoUrl, job.videoLen, v);
            }
        }
        if (rv != DONE) {
            if (rv == FAILED) {
                sKnown.remove(videoId);           // the links may have run out: fetched again next time
            }
            return rv;
        }
        if (job.audioUrl == null) {
            // one file with its sound already
            File local = new File(d, videoId + ".mp4");
            if (!v.renameTo(local)) {
                return FAILED;
            }
            File out = toShared(local, fileName(videoId, "mp4"));
            prefs().edit().remove("gone_" + videoId).apply();
            synchronized (VideoBackups.class) {
                saved(sContext).put(videoId, out);
            }
            sKnown.remove(videoId);
            sLastError = null;
            saveThumb(videoId);
            return DONE;
        }
        sStep = "Ton";
        int ra = download(job.audioUrl, job.audioLen, a);
        if (ra == FAILED && sLastError != null && sLastError.contains("403")) {
            // the sound refused (403) too, also after the picture went through: fresh links (a fresh visitor id), once; the picture
            // kept if the new links are of the same kind (MP4 or WebM)
            Log.w(TAG, "403 for the sound of " + videoId + ": fresh links");
            sKnown.remove(videoId);
            Job fresh = fetchFresh(videoId);
            if (fresh != null && fresh.audioUrl != null && fresh.webm == job.webm) {
                job = fresh;
                sKnown.put(videoId, job);
                sUa = job.ua;
                //noinspection ResultOfMethodCallIgnored
                a.delete();
                ra = download(job.audioUrl, job.audioLen, a);
            }
        }
        if (ra != DONE) {
            if (ra == FAILED) {
                sKnown.remove(videoId);
            }
            return ra;
        }
        sStep = "Zusammenfügen";
        sDone = 0; sTotal = 0;
        File tmp = new File(d, videoId + ".mux.part");
        File local = new File(d, videoId + "." + ext);
        if (!mux(v, a, tmp, job.webm) || !tmp.renameTo(local)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete(); v.delete(); a.delete();
            if (job.webm) {
                Log.w(TAG, "no WebM here: H.264 from now on");
                prefs().edit().putBoolean("no_webm", true).apply();
            }
            sKnown.remove(videoId);
            return FAILED;
        }
        //noinspection ResultOfMethodCallIgnored
        v.delete(); a.delete();
        File out = toShared(local, fileName(videoId, ext));
        prefs().edit().remove("gone_" + videoId).apply();
        synchronized (VideoBackups.class) {
            saved(sContext).put(videoId, out);
        }
        sKnown.remove(videoId);
        sLastError = null;
        saveThumb(videoId);
        Log.i(TAG, "saved " + out.getPath() + " (" + out.length() / 1024 / 1024 + " MB)");
        return DONE;
    }

    /** the finished file into the shared folder (moved, else copied); where it can't go, it stays in the app's folder */
    private static File toShared(File local, String name) {
        File shared = sharedDir();
        if (shared == null) {
            return local;
        }
        File dst = new File(shared, name);
        if (dst.exists() && dst.length() > 0 && dst.canRead()) {
            // the same video there already (an earlier install's): kept, no second copy of it
            //noinspection ResultOfMethodCallIgnored
            local.delete();
            return dst;
        }
        if (dst.exists()) {
            dst = new File(shared, local.getName());
        }
        if (local.renameTo(dst)) {
            return dst;
        }
        File tmp = new File(shared, "." + local.getName() + ".copy");
        try (InputStream in = new java.io.FileInputStream(local); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        } catch (Exception e) {
            Log.w(TAG, "shared folder: " + e);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return local;
        }
        if (tmp.length() == local.length() && tmp.renameTo(dst)) {
            //noinspection ResultOfMethodCallIgnored
            local.delete();
            return dst;
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        return local;
    }

    /** a VP9 decoder in hardware (then the smaller WebM is taken) */
    private static Boolean sHwVp9;

    private static boolean hasHwVp9() {
        if (sHwVp9 == null) {
            boolean hw = false;
            try {
                for (MediaCodecInfo ci : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                    if (ci.isEncoder()) continue;
                    for (String t : ci.getSupportedTypes()) {
                        if (!"video/x-vnd.on2.vp9".equalsIgnoreCase(t)) continue;
                        boolean sw = Build.VERSION.SDK_INT >= 29 ? ci.isSoftwareOnly()
                                : ci.getName().startsWith("OMX.google.") || ci.getName().startsWith("c2.android.");
                        if (!sw) hw = true;
                    }
                }
            } catch (Throwable ignored) {
            }
            sHwVp9 = hw;
        }
        return sHwVp9;
    }

    /** after a 403: the links fetched again with a fresh visitor id (the kept one may be the refused one) */
    @Nullable
    private static Job fetchFresh(String videoId) {
        sFreshVisitor = true;
        try {
            return fetch(videoId);
        } finally {
            sFreshVisitor = false;
        }
    }

    private static volatile boolean sFreshVisitor;

    /** the formats of the video fetched again (the links of the playback last a few hours) */
    @Nullable
    private static Job fetch(String videoId) {
        Job direct = fetchDirect(videoId);
        if (direct != null) {
            return direct;
        }
        try {
            MediaItemFormatInfo info = MediaServiceManager.getFormatInfoObserveNow(videoId).blockingFirst();
            return info != null ? pick(videoId, info) : null;
        } catch (Throwable t) {
            Log.w(TAG, "formats of " + videoId + ": " + t);
            return null;
        }
    }

    private static final class Fmt {
        String url, mime, audioTrack;
        int height;
        long fps, len, bitrate;
        boolean drc;
    }

    @Nullable
    private static Job pick(String videoId, MediaItemFormatInfo info) {
        List<com.liskovsoft.mediaserviceinterfaces.data.MediaFormat> formats = info.getAdaptiveFormats();
        if (formats == null) {
            return null;
        }
        List<Fmt> list = new ArrayList<>();
        for (com.liskovsoft.mediaserviceinterfaces.data.MediaFormat f : formats) {
            if (f.isOtf() || TextUtils.isEmpty(f.getUrl()) || f.getMimeType() == null) continue;
            Fmt x = new Fmt();
            x.url = f.getUrl(); x.mime = f.getMimeType(); x.height = f.getHeight(); x.fps = parse(f.getFps()); x.len = parse(f.getClen());
            x.bitrate = parse(f.getBitrate()); x.drc = f.isDrc(); x.audioTrack = f.getAudioTrackId();
            list.add(x);
        }
        return pickFrom(videoId, list);
    }

    // ---- the own request (as Radio.fx): the player of a client that still gets direct links (the app's own often gets SABR only) ----
    private static final String VIS_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15";

    private static final String WEB_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15";

    /**
     * The visitor id of YouTube's web page (as Radio.fx): without it the player answers "Sign in to confirm you're not a bot". Kept a
     * day; a fresh one when YouTube refuses the kept one.
     */
    @Nullable
    private static String visitorData(boolean fresh) {
        SharedPreferences p = prefs();
        String v = p.getString("visitor", null);
        if (!fresh && v != null && System.currentTimeMillis() - p.getLong("visitor_at", 0) < 24 * 3600_000L) {
            return v;
        }
        Map<String, String> hd = new HashMap<>();
        hd.put("User-Agent", WEB_UA);
        hd.put("Accept-Language", "en-US,en;q=0.9");
        try {
            String[] r = http("GET", "https://www.youtube.com/", hd, null);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"visitorData\":\"([^\"]+)\"").matcher(r[1]);
            if (m.find()) {
                v = m.group(1);
                p.edit().putString("visitor", v).putLong("visitor_at", System.currentTimeMillis()).apply();
                return v;
            }
        } catch (Exception e) {
            Log.w(TAG, "visitor: " + e);
        }
        return null;
    }

    // ---- the sign-in cookie, as Radio.fx's youtube.txt ("COOKIE = ..."): built into the app (secret YT_COOKIE of the build), or a
    // youtube.txt in Movies/ElectricEel Offline, or Radio.fx's own Music/Radio.fx/Plugins/youtube.txt (where the app may read it) ----

    @Nullable
    private static String sCookie;
    private static long sCookieAt;

    @Nullable
    private static String cookie() {
        if (System.currentTimeMillis() - sCookieAt < 10 * 60_000L) {
            return sCookie;
        }
        sCookieAt = System.currentTimeMillis();
        String c = null;
        try (InputStream in = sContext.getAssets().open("offline_youtube.txt")) {
            c = cookieFrom(new String(readAll(in), "UTF-8"));
        } catch (Exception ignored) {
        }
        File shared = sharedDir();
        File[] files = {
                shared != null ? new File(shared, "youtube.txt") : null,
                new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Radio.fx/Plugins/youtube.txt")
        };
        for (File f : files) {
            if (c != null || f == null || !f.canRead()) continue;
            try (InputStream in = new java.io.FileInputStream(f)) {
                c = cookieFrom(new String(readAll(in), "UTF-8"));
            } catch (Exception ignored) {
            }
        }
        sCookie = c;
        return c;
    }

    @Nullable
    private static String cookieFrom(String text) {
        for (String line : text.split("\\r?\\n")) {
            String l = line.trim();
            if (l.startsWith("#") || !l.toUpperCase(java.util.Locale.ROOT).startsWith("COOKIE")) continue;
            int eq = l.indexOf('=');
            if (eq < 0) continue;
            String v = l.substring(eq + 1).trim().replaceAll("^(?i)cookie\\s*:\\s*", "").replaceAll("^[\"']|[\"']$", "").trim();
            if (cookieVal(v, "SAPISID") != null || cookieVal(v, "__Secure-3PAPISID") != null) return v;
        }
        return null;
    }

    @Nullable
    private static String cookieVal(String cookie, String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:^|;\\s*)" + java.util.regex.Pattern.quote(name) + "=([^;]+)").matcher(cookie);
        return m.find() ? m.group(1) : null;
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        return out.toByteArray();
    }

    private static String sha1(String s) throws Exception {
        byte[] d = java.security.MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** as the YouTube web page signs in (SAPISIDHASH), as Radio.fx */
    private static void addAuth(Map<String, String> hd, String cookie) throws Exception {
        String origin = "https://www.youtube.com";
        String ts = String.valueOf(System.currentTimeMillis() / 1000);
        String sid = cookieVal(cookie, "SAPISID");
        if (sid == null) sid = cookieVal(cookie, "__Secure-3PAPISID");
        String[][] parts = {{"SAPISIDHASH", sid}, {"SAPISID1PHASH", cookieVal(cookie, "__Secure-1PAPISID")}, {"SAPISID3PHASH", cookieVal(cookie, "__Secure-3PAPISID")}};
        StringBuilder auth = new StringBuilder();
        for (String[] p : parts) {
            if (p[1] == null) continue;
            if (auth.length() > 0) auth.append(' ');
            auth.append(p[0]).append(' ').append(ts).append('_').append(sha1(ts + " " + p[1] + " " + origin));
        }
        hd.put("Cookie", cookie);
        hd.put("Authorization", auth.toString());
        hd.put("X-Goog-AuthUser", "0");
        hd.put("X-Origin", origin);
    }

    /** tries, as Radio.fx: signed in (with a cookie), the kept visitor id, a fresh one, none */
    @Nullable
    private static Job fetchDirect(String videoId) {
        String kept = visitorData(sFreshVisitor);
        String ck = cookie();
        Job j = null;
        if (ck != null) {
            j = fetchDirect(videoId, kept, ck);
        }
        if (j == null) {
            String err = sLastError;
            j = fetchDirect(videoId, kept);
        }
        if (j == null && sLastError != null && sLastError.contains("LOGIN_REQUIRED")) {
            String fresh = visitorData(true);
            if (fresh != null && !fresh.equals(kept)) {
                j = fetchDirect(videoId, fresh);
            }
        }
        if (j == null && kept != null) {
            String err = sLastError;
            j = fetchDirect(videoId, null);
            if (j == null) sLastError = err;
        }
        return j;
    }

    @Nullable
    private static Job fetchDirect(String videoId, @Nullable String visitor) {
        return fetchDirect(videoId, visitor, null);
    }

    @Nullable
    private static Job fetchDirect(String videoId, @Nullable String visitor, @Nullable String cookie) {
        try {
            org.json.JSONObject client = new org.json.JSONObject()
                    .put("clientName", "VISIONOS").put("clientVersion", "1.02").put("deviceMake", "Apple").put("deviceModel", "RealityDevice17,1")
                    .put("userAgent", VIS_UA).put("osName", "visionOS").put("osVersion", "26.5.23O471").put("hl", "en").put("gl", "US");
            if (visitor != null) client.put("visitorData", visitor);
            org.json.JSONObject body = new org.json.JSONObject()
                    .put("context", new org.json.JSONObject().put("client", client))
                    .put("videoId", videoId).put("contentCheckOk", true).put("racyCheckOk", true)
                    .put("playbackContext", new org.json.JSONObject().put("contentPlaybackContext",
                            new org.json.JSONObject().put("html5Preference", "HTML5_PREF_WANTS")));
            Map<String, String> hd = new LinkedHashMap<>();
            hd.put("Content-Type", "application/json");
            hd.put("X-YouTube-Client-Name", "101");
            hd.put("X-YouTube-Client-Version", "1.02");
            hd.put("Origin", "https://www.youtube.com");
            hd.put("User-Agent", VIS_UA);
            if (visitor != null) hd.put("X-Goog-Visitor-Id", visitor);
            if (cookie != null) addAuth(hd, cookie);
            String[] r = http("POST", "https://www.youtube.com/youtubei/v1/player?prettyPrint=false", hd, body.toString());
            {
                if (!"200".equals(r[0])) {
                    sLastError = "YouTube antwortete mit HTTP " + r[0];
                    return null;
                }
                org.json.JSONObject pr = new org.json.JSONObject(r[1]);
                org.json.JSONObject ps = pr.optJSONObject("playabilityStatus");
                String status = ps != null ? ps.optString("status") : "";
                org.json.JSONObject sd = pr.optJSONObject("streamingData");
                org.json.JSONArray af = sd != null ? sd.optJSONArray("adaptiveFormats") : null;
                if (af == null) {
                    sLastError = "YouTube: " + status + (ps != null && ps.has("reason") ? " – " + ps.optString("reason") : "");
                    return null;
                }
                List<Fmt> list = new ArrayList<>();
                for (int i = 0; i < af.length(); i++) {
                    org.json.JSONObject f = af.getJSONObject(i);
                    if (!f.has("url")) continue;
                    Fmt x = new Fmt();
                    x.url = f.getString("url"); x.mime = f.optString("mimeType"); x.height = f.optInt("height"); x.fps = f.optLong("fps");
                    x.len = parse(f.optString("contentLength")); x.bitrate = f.optLong("bitrate"); x.drc = f.optBoolean("isDrc");
                    org.json.JSONObject at = f.optJSONObject("audioTrack");
                    x.audioTrack = at != null ? at.optString("id") : null;
                    // the video's own sound: named "original" (the default of the request may be a dub in its language)
                    boolean orig = at != null && at.optString("displayName", "").toLowerCase(java.util.Locale.ROOT).contains("original");
                    if (orig) x.audioTrack = x.audioTrack + "#orig";
                    else if (at != null && !at.optBoolean("audioIsDefault", true)) x.audioTrack = "x.dub";
                    list.add(x);
                }
                Job j = pickFrom(videoId, list);
                org.json.JSONArray pf = sd.optJSONArray("formats");
                if (j == null && pf != null) {
                    // as Radio.fx: without a pair, the single MP4 with its sound (360p): nothing to join
                    org.json.JSONObject best = null;
                    for (int i = 0; i < pf.length(); i++) {
                        org.json.JSONObject f = pf.getJSONObject(i);
                        if (!f.has("url") || !f.optString("mimeType").startsWith("video/mp4") || f.optInt("height") > 720) continue;
                        if (best == null || f.optInt("height") > best.optInt("height")) best = f;
                    }
                    if (best != null) {
                        j = new Job(videoId, best.getString("url"), parse(best.optString("contentLength")), null, 0, false);
                    }
                }
                if (j != null) {
                    j.ua = VIS_UA;
                } else {
                    sLastError = "Keine passenden Streams mit direktem Link";
                }
                return j;
            }
        } catch (Throwable t) {
            sLastError = "Anfrage: " + t.getMessage();
            return null;
        }
    }

    /**
     * The video stream: 720p at 60 fps if there is one, else the best up to 720p (more frames before more lines); H.264 before VP9 (an
     * MP4 plays on every TV), no AV1 or HDR. The sound: the best of the same container (AAC with H.264, Opus with VP9).
     */
    @Nullable
    private static Job pickFrom(String videoId, List<Fmt> formats) {
        List<Fmt> videos = new ArrayList<>();
        for (Fmt f : formats) {
            String mime = f.mime;
            if (mime == null || !mime.startsWith("video/")) {
                continue;
            }
            boolean avc = mime.contains("avc1");
            boolean vp9 = mime.contains("vp9") || mime.contains("vp09.00");
            if ((!avc && !vp9) || f.height <= 0 || f.height > 720) {
                continue;
            }
            if (vp9 && (!hasHwVp9() || prefs().getBoolean("no_webm", false))) {
                continue;
            }
            videos.add(f);
        }
        Collections.sort(videos, (x, y) -> Long.compare(score(y), score(x)));
        for (Fmt vf : videos) {
            boolean webm = vf.mime.startsWith("video/webm");
            Fmt best = null;
            for (Fmt f : formats) {
                String mime = f.mime;
                if (mime == null || !mime.startsWith(webm ? "audio/webm" : "audio/mp4")) {
                    continue;
                }
                if (!webm && !mime.contains("mp4a")) {
                    continue;
                }
                if (best == null || audioScore(f) > audioScore(best)) {
                    best = f;
                }
            }
            if (best != null) {
                Log.i(TAG, videoId + ": " + vf.height + "p" + vf.fps + " " + vf.mime + " + " + best.mime);
                return new Job(videoId, vf.url, vf.len, best.url, best.len, webm);
            }
        }
        return null;
    }

    private static long score(Fmt f) {
        long fps = f.fps;
        boolean is720p60 = f.height == 720 && fps >= 50;
        boolean vp9 = !f.mime.contains("avc1");
        return (is720p60 ? 1_000_000L : 0) + f.height * 1000L + Math.min(fps, 99) * 10 + (vp9 ? 5 : 0);
    }

    private static long audioScore(Fmt f) {
        // the plain track before the "drc" one (its loudness squeezed), the original language's before a dubbed one
        long s = f.bitrate;
        if (!f.drc) s += 10_000_000L;
        String track = f.audioTrack;
        if (track != null && track.endsWith("#orig")) s += 200_000_000L;          // named the original: always first
        else if (track == null || track.endsWith(".4") || track.isEmpty()) s += 100_000_000L;
        return s;
    }

    private static long parse(@Nullable String s) {
        try {
            return s == null ? 0 : Long.parseLong(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------------------------------------------------- download

    /** a plain request, exactly as Radio.fx makes it (HttpURLConnection, only the given headers): code and text */
    private static String[] http(String method, String url, Map<String, String> headers, @Nullable String body) throws java.io.IOException {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(30000);
        c.setReadTimeout(30000);
        c.setRequestMethod(method);
        for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
        if (body != null) {
            c.setDoOutput(true);
            try (java.io.OutputStream o = c.getOutputStream()) {
                o.write(body.getBytes("UTF-8"));
            }
        }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String text = in != null ? new String(readAll(in), "UTF-8") : "";
        c.disconnect();
        return new String[] {String.valueOf(code), text};
    }

    /** one stream into the file, in pieces (as Radio.fx's downloader: plain connection, its User-Agent, Range), from where it stopped;
     *  it pauses while a video streams */
    private static int download(String url, long total, File file) {
        byte[] buf = new byte[64 * 1024];
        int errors = 0;
        while (true) {
            long have = file.length();
            sDone = have; sTotal = total;
            if (total > 0 && have >= total) {
                return DONE;
            }
            if (sCancelled != null && sCancelled.equals(sCurId)) {
                return CANCELLED;
            }
            long end = have + CHUNK - 1;
            if (total > 0) {
                end = Math.min(end, total - 1);
            }
            java.net.HttpURLConnection c = null;
            try {
                c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                c.setConnectTimeout(30000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", sUa);
                c.setRequestProperty("Range", "bytes=" + have + "-" + end);
                int code = c.getResponseCode();
                if (code == 416 && total <= 0) {
                    return DONE;                           // the length was unknown: it is all there
                }
                if (code != 206 && code != 200) {
                    Log.w(TAG, "http " + code);
                    sLastError = "Download: HTTP " + code;
                    return FAILED;                         // 403: the link ran out
                }
                if (total <= 0) {
                    String cr = c.getHeaderField("Content-Range");          // bytes a-b/total
                    if (cr != null && cr.contains("/")) {
                        total = parse(cr.substring(cr.indexOf('/') + 1));
                    }
                }
                if (code == 200 && have > 0) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();                         // the whole file came: from the start
                    have = 0;
                }
                long got = 0;
                sTotal = total;
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(file, true)) {
                    int n;
                    long t0 = android.os.SystemClock.elapsedRealtime(), slow = 0;
                    while ((n = in.read(buf)) > 0) {
                        // deleted while it's being saved (see delete): stopped at once
                        if (sCancelled != null && sCancelled.equals(sCurId)) {
                            return CANCELLED;
                        }
                        out.write(buf, 0, n);
                        got += n;
                        sDone = have + got;
                        // while a video streams, the download keeps to a trickle (about 200 KB/s): the video has the line first;
                        // while the start screen plays its pieces, to about 1.5 MB/s (written at full speed, the disk's bursts made
                        // a piece stutter now and then)
                        if (sStreaming || sBackdropPlaying) {
                            slow += n;
                            long bps = sStreaming ? THROTTLE_BPS : 1_500_000L;
                            long due = slow * 1000 / bps - (android.os.SystemClock.elapsedRealtime() - t0);
                            if (due > 0) {
                                Thread.sleep(due);
                            }
                        } else {
                            slow = 0;
                            t0 = android.os.SystemClock.elapsedRealtime();
                        }
                    }
                }
                errors = 0;
                if (got == 0) {
                    return total > 0 && file.length() >= total ? DONE : FAILED;
                }
                if (total <= 0 && got < CHUNK) {
                    return DONE;
                }
            } catch (Exception e) {
                // the line broke off: the piece is tried again a few times (what came is kept)
                if (++errors >= 6) {
                    Log.w(TAG, "download: " + e);
                    sLastError = "Download: " + e.getMessage();
                    return FAILED;
                }
                try {
                    Thread.sleep(5_000L * errors);
                } catch (InterruptedException ie) {
                    return PAUSED;
                }
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------- one file

    /** video and sound into one file (copied, not encoded again), the samples in time order */
    private static boolean mux(File video, File audio, File out, boolean webm) {
        MediaExtractor ve = new MediaExtractor();
        MediaExtractor ae = new MediaExtractor();
        MediaMuxer muxer = null;
        boolean started = false;
        try {
            ve.setDataSource(video.getPath());
            ae.setDataSource(audio.getPath());
            int vt = track(ve, "video/");
            int at = track(ae, "audio/");
            if (vt < 0 || at < 0) {
                return false;
            }
            ve.selectTrack(vt);
            ae.selectTrack(at);
            MediaFormat vf = ve.getTrackFormat(vt);
            MediaFormat af = ae.getTrackFormat(at);
            muxer = new MediaMuxer(out.getPath(), webm ? MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int vi = muxer.addTrack(vf);
            int ai = muxer.addTrack(af);
            muxer.start();
            started = true;
            ByteBuffer buf = ByteBuffer.allocate(Math.max(maxInput(vf), Math.max(maxInput(af), 4 * 1024 * 1024)));
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean vDone = false, aDone = false;
            while (!vDone || !aDone) {
                long vts = vDone ? Long.MAX_VALUE : ve.getSampleTime();
                long ats = aDone ? Long.MAX_VALUE : ae.getSampleTime();
                if (vts < 0) { vDone = true; continue; }
                if (ats < 0) { aDone = true; continue; }
                boolean useVideo = vts <= ats;
                MediaExtractor ex = useVideo ? ve : ae;
                buf.clear();
                int size = ex.readSampleData(buf, 0);
                if (size < 0) {
                    if (useVideo) vDone = true; else aDone = true;
                    continue;
                }
                int flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                info.set(0, size, ex.getSampleTime(), flags);
                muxer.writeSampleData(useVideo ? vi : ai, buf, info);
                ex.advance();
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "mux", t);
            return false;
        } finally {
            try {
                if (muxer != null) {
                    if (started) muxer.stop();
                    muxer.release();
                }
            } catch (Throwable ignored) {
            }
            ve.release();
            ae.release();
        }
    }

    private static int track(MediaExtractor ex, String prefix) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix)) {
                return i;
            }
        }
        return -1;
    }

    private static int maxInput(MediaFormat f) {
        return f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE) ? f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) : 0;
    }

    // ------------------------------------------------------------------------------------------------------------- space

    /** room for a new backup: the backups played longest ago go while less than 1.5 GB would be left */
    /**
     * Room for a new video: when the storage is full, the 3 least played saved videos go (the oldest first among the same plays),
     * then 3 more, as long as there isn't room. Never the one being saved.
     */
    private static boolean makeSpace(long need) {
        File d = dir(sContext);
        if (free(d) - need >= MIN_FREE) {
            return true;
        }
        List<File> files = all(sContext);
        SharedPreferences p = prefs();
        Collections.sort(files, (x, y) -> {
            int px = p.getInt("plays_" + idOf(x), 0), py = p.getInt("plays_" + idOf(y), 0);
            return px != py ? Integer.compare(px, py) : Long.compare(x.lastModified(), y.lastModified());
        });
        int i = 0;
        while (free(d) - need < MIN_FREE) {
            if (i >= files.size()) {
                return false;
            }
            // three at a time
            for (int n = 0; n < 3 && i < files.size(); n++) {
                File f = files.get(i++);
                String id = idOf(f);
                if (id != null && id.equals(sCurId) && f.getName().endsWith(".part")) continue;
                Log.i(TAG, "space: removing " + f.getName() + " (" + p.getInt("plays_" + id, 0) + " plays)");
                if (f.delete()) {
                    synchronized (VideoBackups.class) {
                        saved(sContext).remove(id);
                    }
                }
            }
        }
        return true;
    }

    private static long free(File d) {
        try {
            return new StatFs(d.getPath()).getAvailableBytes();
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------------------------------------------------- the offline page

    private static File thumbFile(Context context, String videoId) {
        File d = new File(dir(context), "thumbs");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return new File(d, videoId + ".jpg");
    }

    /** the card's picture, kept for the offline page (also without a line) */
    private static void saveThumb(String videoId) {
        if (CoverStore.uri(videoId) != null) return;          // kept outside the app already
        File f = thumbFile(sContext, videoId);
        if (f.isFile() && f.length() > 0) {
            CoverStore.put(videoId, f);
            return;
        }
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg").openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(20000);
            if (c.getResponseCode() == 200) {
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(f)) {
                    out.write(readAll(in));
                }
            }
            c.disconnect();
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        if (!(f.isFile() && f.length() > 0)) {
            thumbFromVideo(videoId, f);
        }
        if (f.isFile() && f.length() > 0) {
            CoverStore.put(videoId, f);                       // outside the app too: after a new install it's still there
        }
    }

    /** without a line: the card's picture is taken from the saved video itself (a frame from a quarter in) */
    private static void thumbFromVideo(String videoId, File out) {
        File video = find(sContext, videoId);
        if (video == null) return;
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(video.getPath());
            long durUs = 0;
            try {
                durUs = Long.parseLong(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)) * 1000;
            } catch (Exception ignored) {
            }
            android.graphics.Bitmap b = r.getFrameAtTime(Math.max(1_000_000, durUs / 4),
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) return;
            android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(b, 320, Math.max(1, 320 * b.getHeight() / Math.max(1, b.getWidth())), true);
            try (FileOutputStream o = new FileOutputStream(out)) {
                small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, o);
            }
            if (small != b) small.recycle();
            b.recycle();
        } catch (Throwable e) {
            Log.w(TAG, "picture of " + videoId + ": " + e);
            //noinspection ResultOfMethodCallIgnored
            out.delete();
        } finally {
            try {
                r.release();
            } catch (Throwable ignored) {
            }
        }
    }

    /** a video was opened (not a reload): it counts for the order of the offline page */
    public static void countPlay(Context context, @Nullable String videoId) {
        if (TextUtils.isEmpty(videoId)) return;
        init(context);
        prefs().edit().putInt("plays_" + videoId, prefs().getInt("plays_" + videoId, 0) + 1).apply();
        LocalHistory.persist(context);
    }

    /** from the History's file after a reinstall: plays, title and channel, where not known */
    static void restore(Context context, String videoId, int plays, @Nullable String title, @Nullable String author) {
        init(context);
        SharedPreferences.Editor ed = prefs().edit();
        if (plays > prefs().getInt("plays_" + videoId, 0)) ed.putInt("plays_" + videoId, plays);
        if (!TextUtils.isEmpty(title) && TextUtils.isEmpty(prefs().getString("title_" + videoId, null))) ed.putString("title_" + videoId, title);
        if (!TextUtils.isEmpty(author) && TextUtils.isEmpty(prefs().getString("author_" + videoId, null))) ed.putString("author_" + videoId, author);
        ed.apply();
    }

    public static int plays(Context context, String videoId) {
        init(context);
        return prefs().getInt("plays_" + videoId, 0);
    }

    @Nullable
    public static String author(Context context, String videoId) {
        init(context);
        return prefs().getString("author_" + videoId, null);
    }

    @Nullable
    public static String title(Context context, String videoId) {
        init(context);
        return prefs().getString("title_" + videoId, null);
    }

    /** a card for a saved video (title, channel, its picture: the saved one, else YouTube's) */
    public static com.liskovsoft.smartyoutubetv2.common.app.models.data.Video toVideo(Context context, String videoId) {
        init(context);
        com.liskovsoft.smartyoutubetv2.common.app.models.data.Video v = new com.liskovsoft.smartyoutubetv2.common.app.models.data.Video();
        v.videoId = videoId;
        String t = prefs().getString("title_" + videoId, null);
        if (TextUtils.isEmpty(t)) {
            File f = find(context, videoId);
            t = f != null ? titleOf(f) : null;
        }
        v.title = !TextUtils.isEmpty(t) ? t : "Video";
        String author = prefs().getString("author_" + videoId, null);
        v.secondTitle = author;
        v.author = author;
        File th = thumbFile(context, videoId);
        // the cover kept outside the app (survives a new install), else the one made before in the app's folder, else YouTube's
        String kept = CoverStore.uri(videoId);
        if (kept == null && th.isFile() && th.length() > 0) {
            CoverStore.put(videoId, th);
            kept = CoverStore.uri(videoId);
            if (kept == null) kept = android.net.Uri.fromFile(th).toString();
        }
        v.cardImageUrl = kept != null ? kept : CoverStore.cardImage(videoId, null);
        v.bgImageUrl = v.cardImageUrl;
        return v;
    }

    /** why the last web search gave nothing (for a short note on the screen), null when it worked */
    @Nullable
    public static volatile String sWebSearchError;

    /**
     * YouTube's search as its web page asks it (a second way: the app's own search can be refused, e.g. as "automated queries"):
     * the videos of the first page, null when it didn't answer. Off the screen's thread.
     */
    @Nullable
    public static List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> webSearch(Context context, String query) {
        init(context);
        sWebSearchError = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                String visitor = visitorData(attempt > 0);
                org.json.JSONObject client = new org.json.JSONObject().put("clientName", "WEB").put("clientVersion", "2.20251217.01.00")
                        .put("hl", "de").put("gl", "DE").put("userAgent", WEB_UA);
                if (visitor != null) client.put("visitorData", visitor);
                org.json.JSONObject body = new org.json.JSONObject().put("context", new org.json.JSONObject().put("client", client))
                        .put("query", query).put("params", "EgIQAQ==");       // (videos only)
                Map<String, String> hd = new LinkedHashMap<>();
                hd.put("Content-Type", "application/json");
                hd.put("X-YouTube-Client-Name", "1");
                hd.put("X-YouTube-Client-Version", "2.20251217.01.00");
                hd.put("Origin", "https://www.youtube.com");
                hd.put("User-Agent", WEB_UA);
                hd.put("Accept-Language", "de-DE,de;q=0.9");
                if (visitor != null) hd.put("X-Goog-Visitor-Id", visitor);
                String[] r = http("POST", "https://www.youtube.com/youtubei/v1/search?prettyPrint=false", hd, body.toString());
                if (!"200".equals(r[0])) {
                    sWebSearchError = "HTTP " + r[0] + (r[1].contains("automated queries") ? " (als automatisch abgelehnt)" : "");
                    continue;
                }
                List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> out = new ArrayList<>();
                collectVideos(new org.json.JSONObject(r[1]), out, new java.util.HashSet<>());
                if (out.isEmpty()) sWebSearchError = "keine Videos in der Antwort";
                return out;
            } catch (Throwable e) {
                sWebSearchError = e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
                Log.w(TAG, "web search: " + e);
                // the line not up yet (the TV just woke: its first name lookup fails): a moment, then again
                if (isNetDown(e)) {
                    try {
                        Thread.sleep(700L * (attempt + 1));
                    } catch (InterruptedException ignored) {
                    }
                }
            }
        }
        return null;
    }

    /** the line isn't up (yet): no name lookup, no connection */
    public static boolean isNetDown(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.net.UnknownHostException || t instanceof java.net.ConnectException
                    || t instanceof java.net.SocketTimeoutException || t instanceof java.net.NoRouteToHostException) {
                return true;
            }
        }
        return false;
    }

    /** the names of YouTube's servers looked up ahead (the search screen opens: its first search doesn't wait on them, or fail) */
    public static void warmUpNames() {
        new Thread(() -> {
            for (String host : new String[] {"www.youtube.com", "youtubei.googleapis.com", "suggestqueries-clients6.youtube.com",
                    "suggestqueries.google.com", "i.ytimg.com"}) {
                try {
                    java.net.InetAddress.getAllByName(host);
                } catch (Throwable ignored) {
                }
            }
        }, "warm-names").start();
    }

    /** the videos anywhere in a search answer: its "videoRenderer"s, and its "lockupViewModel"s of videos (the newer form) */
    private static void collectVideos(Object node, List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> out, java.util.Set<String> seen) {
        if (out.size() >= 40) return;
        if (node instanceof org.json.JSONArray) {
            org.json.JSONArray a = (org.json.JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectVideos(a.opt(i), out, seen);
            return;
        }
        if (!(node instanceof org.json.JSONObject)) return;
        org.json.JSONObject o = (org.json.JSONObject) node;
        org.json.JSONObject vr = o.optJSONObject("videoRenderer");
        if (vr != null && vr.has("videoId")) {
            String id = vr.optString("videoId");
            if (seen.add(id)) {
                com.liskovsoft.smartyoutubetv2.common.app.models.data.Video v = new com.liskovsoft.smartyoutubetv2.common.app.models.data.Video();
                v.videoId = id;
                v.title = runs(vr.optJSONObject("title"));
                v.author = runs(vr.optJSONObject("ownerText"));
                if (TextUtils.isEmpty(v.author)) v.author = runs(vr.optJSONObject("longBylineText"));
                v.secondTitle = v.author;
                if (vr.optJSONObject("lengthText") == null) {
                    return;         // no length: a live stream (left out)
                }
                v.cardImageUrl = "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg";
                v.bgImageUrl = v.cardImageUrl;
                if (!TextUtils.isEmpty(v.title)) out.add(v);
            }
            return;
        }
        org.json.JSONObject lv = o.optJSONObject("lockupViewModel");
        if (lv != null && "LOCKUP_CONTENT_TYPE_VIDEO".equals(lv.optString("contentType")) && lv.has("contentId")) {
            String id = lv.optString("contentId");
            if (seen.add(id)) {
                com.liskovsoft.smartyoutubetv2.common.app.models.data.Video v = new com.liskovsoft.smartyoutubetv2.common.app.models.data.Video();
                v.videoId = id;
                org.json.JSONObject md = lv.optJSONObject("metadata");
                md = md != null ? md.optJSONObject("lockupMetadataViewModel") : null;
                org.json.JSONObject t = md != null ? md.optJSONObject("title") : null;
                v.title = t != null ? t.optString("content", null) : null;
                v.cardImageUrl = "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg";
                v.bgImageUrl = v.cardImageUrl;
                if (!TextUtils.isEmpty(v.title)) out.add(v);
            }
            return;
        }
        java.util.Iterator<String> keys = o.keys();
        while (keys.hasNext()) collectVideos(o.opt(keys.next()), out, seen);
    }

    @Nullable
    private static String runs(@Nullable org.json.JSONObject t) {
        if (t == null) return null;
        if (t.has("simpleText")) return t.optString("simpleText");
        org.json.JSONArray r = t.optJSONArray("runs");
        if (r == null) return null;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < r.length(); i++) b.append(r.optJSONObject(i) != null ? r.optJSONObject(i).optString("text") : "");
        return b.toString();
    }

    /** the offline page: all saved videos, the ones played most first */
    public static List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> offlineVideos(Context context) {
        List<String> ids = new ArrayList<>();
        for (File f : all(context)) {
            ids.add(idOf(f));
        }
        fixTitles(context);
        Collections.sort(ids, (x, y) -> Integer.compare(plays(context, y), plays(context, x)));
        List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> list = new ArrayList<>();
        for (String id : ids) list.add(toVideo(context, id));
        return list;
    }

    /** the saved videos whose title or channel has every word of the search (also without a line) */
    public static List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> search(Context context, @Nullable String query) {
        List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> list = new ArrayList<>();
        if (TextUtils.isEmpty(query)) return list;
        String[] words = plain(query).trim().split("\\s+");
        for (com.liskovsoft.smartyoutubetv2.common.app.models.data.Video v : offlineVideos(context)) {
            File f = find(context, v.videoId);
            String hay = plain((v.title != null ? v.title : "") + " " + (v.author != null ? v.author : "") + " " + (f != null ? f.getName() : ""));
            boolean all = true;
            for (String w : words) {
                if (!w.isEmpty() && !hay.contains(w)) { all = false; break; }
            }
            if (all) list.add(v);
        }
        return list;
    }

    /** small letters, without accents (ä → a), for finding words */
    private static String plain(String s) {
        String n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(java.util.Locale.ROOT);
    }

    /** for the clips of the start screen: the backups played most first, down to the ones never played */
    public static List<File> byPlays(Context context) {
        List<File> list = all(context);
        Map<File, Integer> plays = new java.util.HashMap<>();
        for (File f : list) plays.put(f, plays(context, idOf(f)));
        Collections.sort(list, (a, b) -> {
            int c = Integer.compare(plays.get(b), plays.get(a));
            return c != 0 ? c : Long.compare(b.lastModified(), a.lastModified());
        });
        return list;
    }
}
