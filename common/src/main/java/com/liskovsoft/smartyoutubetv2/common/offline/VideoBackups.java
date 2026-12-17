package com.liskovsoft.smartyoutubetv2.common.offline;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.StatFs;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.googlecommon.common.helpers.DefaultHeaders;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Backups of the watched videos, for a slow connection on the land.
 *
 * <p>Every video that is watched (whatever quality it plays in) is saved once, as 720p with 60 fps when there is such a stream (else
 * the best up to 720p), with its sound, as one file: {@code <videoId>.mp4} (H.264 + AAC, preferred: every TV can play it) or
 * {@code <videoId>.webm} (VP9 + Opus). The next time the video is opened the player plays the file instead of the stream (see
 * VideoLoaderController#loadFormatInfo): no waiting, no buffering, no network.
 *
 * <p>The download never takes the line from a video that is streaming: it runs only while nothing streams, in pieces of 2 MB
 * (a piece that breaks off costs little, and the download goes on where it stopped, also after a restart of the app). The list of
 * videos still to save survives a restart. When the storage gets short (under 1.5 GB free), the backups played longest ago go first.
 */
public final class VideoBackups {
    private static final String TAG = "VideoBackups";
    private static final long CHUNK = 2L * 1024 * 1024;
    private static final long MIN_FREE = 1500L * 1024 * 1024;
    private static final long MAX_LENGTH_S = 3 * 60 * 60;          // longer videos (concerts of hours, streams) are not saved
    private static final long FORMATS_MAX_AGE_MS = 3 * 60 * 60 * 1000L;
    private static final int MAX_TRIES = 4;
    private static final String PREFS = "video_backups";
    private static final Object LOCK = new Object();
    @SuppressLint("StaticFieldLeak")
    private static Context sContext;
    private static volatile boolean sStreaming;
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

        Job(String videoId, String videoUrl, long videoLen, String audioUrl, long audioLen, boolean webm) {
            this.videoId = videoId; this.videoUrl = videoUrl; this.videoLen = videoLen; this.audioUrl = audioUrl; this.audioLen = audioLen;
            this.webm = webm; this.madeMs = System.currentTimeMillis();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------- the files

    public static File dir(Context context) {
        File d = context.getExternalFilesDir("backups");
        if (d == null) {
            d = new File(context.getFilesDir(), "backups");
        }
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** the finished backup of the video, or null */
    @Nullable
    public static File find(Context context, @Nullable String videoId) {
        if (TextUtils.isEmpty(videoId)) {
            return null;
        }
        for (String ext : new String[] {"mp4", "webm"}) {
            File f = new File(dir(context), videoId + "." + ext);
            if (f.isFile() && f.length() > 0) {
                return f;
            }
        }
        return null;
    }

    /** all finished backups */
    public static List<File> all(Context context) {
        List<File> list = new ArrayList<>();
        File[] files = dir(context).listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (f.isFile() && f.length() > 0 && (n.endsWith(".mp4") || n.endsWith(".webm"))) {
                    list.add(f);
                }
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
        }
    }

    // ------------------------------------------------------------------------------------------------------------- what plays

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
    public static void onWatched(Context context, @Nullable String videoId, @Nullable MediaItemFormatInfo info) {
        if (TextUtils.isEmpty(videoId) || info == null) {
            return;
        }
        init(context);
        if (info.isLive() || find(sContext, videoId) != null) {
            return;
        }
        try {
            long len = Long.parseLong(info.getLengthSeconds());
            if (len > MAX_LENGTH_S) {
                return;
            }
        } catch (Exception ignored) {
        }
        Job job = pick(videoId, info);
        if (job != null) {
            sKnown.put(videoId, job);
        }
        enqueue(videoId);
    }

    private static void init(Context context) {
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
        while (true) {
            try {
                String next;
                synchronized (LOCK) {
                    while (sStreaming || queue().isEmpty()) {
                        LOCK.wait(sStreaming ? 5_000 : 60_000);
                    }
                    next = queue().get(0);
                }
                if (find(sContext, next) != null) {
                    dequeue(next);
                    continue;
                }
                int r = save(next);
                if (r == DONE) {
                    dequeue(next);
                } else if (r == FAILED) {
                    failed(next);
                    // the next one first (this one moves to the end of the list)
                    synchronized (LOCK) {
                        List<String> q = queue();
                        if (q.remove(next)) {
                            q.add(next);
                            saveQueue(q);
                        }
                    }
                    Thread.sleep(20_000);
                } // PAUSED: a video streams now; on later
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

    private static final int DONE = 0, PAUSED = 1, FAILED = 2;

    private static int save(String videoId) {
        Job job = sKnown.get(videoId);
        if (job == null || System.currentTimeMillis() - job.madeMs > FORMATS_MAX_AGE_MS) {
            job = fetch(videoId);
            if (job == null) {
                return sStreaming ? PAUSED : FAILED;
            }
            sKnown.put(videoId, job);
        }
        if (!makeSpace(job.videoLen + job.audioLen)) {
            Log.w(TAG, "not enough space for " + videoId);
            return FAILED;
        }
        File d = dir(sContext);
        String ext = job.webm ? "webm" : "mp4";
        File v = new File(d, videoId + ".video.part");
        File a = new File(d, videoId + ".audio.part");
        int rv = download(job.videoUrl, job.videoLen, v);
        if (rv != DONE) {
            if (rv == FAILED) {
                sKnown.remove(videoId);           // the links may have run out: fetched again next time
            }
            return rv;
        }
        int ra = download(job.audioUrl, job.audioLen, a);
        if (ra != DONE) {
            if (ra == FAILED) {
                sKnown.remove(videoId);
            }
            return ra;
        }
        File tmp = new File(d, videoId + ".mux.part");
        File out = new File(d, videoId + "." + ext);
        if (!mux(v, a, tmp, job.webm) || !tmp.renameTo(out)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete(); v.delete(); a.delete();
            return FAILED;
        }
        //noinspection ResultOfMethodCallIgnored
        v.delete(); a.delete();
        sKnown.remove(videoId);
        Log.i(TAG, "saved " + out.getName() + " (" + out.length() / 1024 / 1024 + " MB)");
        return DONE;
    }

    /** the formats of the video fetched again (the links of the playback last a few hours) */
    @Nullable
    private static Job fetch(String videoId) {
        try {
            MediaItemFormatInfo info = MediaServiceManager.getFormatInfoObserveNow(videoId).blockingFirst();
            return info != null ? pick(videoId, info) : null;
        } catch (Throwable t) {
            Log.w(TAG, "formats of " + videoId + ": " + t);
            return null;
        }
    }

    /**
     * The video stream: 720p at 60 fps if there is one, else the best up to 720p (more frames before more lines); H.264 before VP9 (an
     * MP4 plays on every TV), no AV1 or HDR. The sound: the best of the same container (AAC with H.264, Opus with VP9).
     */
    @Nullable
    private static Job pick(String videoId, MediaItemFormatInfo info) {
        List<com.liskovsoft.mediaserviceinterfaces.data.MediaFormat> formats = info.getAdaptiveFormats();
        if (formats == null) {
            return null;
        }
        List<com.liskovsoft.mediaserviceinterfaces.data.MediaFormat> videos = new ArrayList<>();
        for (com.liskovsoft.mediaserviceinterfaces.data.MediaFormat f : formats) {
            String mime = f.getMimeType();
            if (mime == null || TextUtils.isEmpty(f.getUrl()) || !mime.startsWith("video/") || f.isOtf()) {
                continue;
            }
            boolean avc = mime.contains("avc1");
            boolean vp9 = mime.contains("vp9") || mime.contains("vp09.00");
            if ((!avc && !vp9) || f.getHeight() <= 0 || f.getHeight() > 720) {
                continue;
            }
            videos.add(f);
        }
        Collections.sort(videos, (x, y) -> Long.compare(score(y), score(x)));
        for (com.liskovsoft.mediaserviceinterfaces.data.MediaFormat vf : videos) {
            boolean webm = vf.getMimeType().startsWith("video/webm");
            com.liskovsoft.mediaserviceinterfaces.data.MediaFormat best = null;
            for (com.liskovsoft.mediaserviceinterfaces.data.MediaFormat f : formats) {
                String mime = f.getMimeType();
                if (mime == null || TextUtils.isEmpty(f.getUrl()) || !mime.startsWith(webm ? "audio/webm" : "audio/mp4") || f.isOtf()) {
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
                Log.i(TAG, videoId + ": " + vf.getHeight() + "p" + vf.getFps() + " " + vf.getMimeType() + " + " + best.getMimeType());
                return new Job(videoId, vf.getUrl(), parse(vf.getClen()), best.getUrl(), parse(best.getClen()), webm);
            }
        }
        return null;
    }

    private static long score(com.liskovsoft.mediaserviceinterfaces.data.MediaFormat f) {
        long fps = parse(f.getFps());
        boolean is720p60 = f.getHeight() == 720 && fps >= 50;
        return (is720p60 ? 1_000_000L : 0) + f.getHeight() * 1000L + Math.min(fps, 99) * 10 + (f.getMimeType().contains("avc1") ? 5 : 0);
    }

    private static long audioScore(com.liskovsoft.mediaserviceinterfaces.data.MediaFormat f) {
        // the plain track before the "drc" one (its loudness squeezed), the original language's before a dubbed one
        long s = parse(f.getBitrate());
        if (!f.isDrc()) s += 10_000_000L;
        String track = f.getAudioTrackId();
        if (track == null || track.endsWith(".4") || track.isEmpty()) s += 100_000_000L;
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

    private static OkHttpClient client() {
        return OkHttpManager.instance().getClient().newBuilder()
                .readTimeout(30, TimeUnit.SECONDS)
                .connectTimeout(20, TimeUnit.SECONDS)
                .build();
    }

    /** one stream into the file, in pieces, from where it stopped; it pauses while a video streams */
    private static int download(String url, long total, File file) {
        OkHttpClient client = client();
        byte[] buf = new byte[64 * 1024];
        int errors = 0;
        while (true) {
            if (sStreaming) {
                return PAUSED;
            }
            long have = file.length();
            if (total > 0 && have >= total) {
                return DONE;
            }
            long end = have + CHUNK - 1;
            if (total > 0) {
                end = Math.min(end, total - 1);
            }
            Request req = new Request.Builder().url(url)
                    .header("User-Agent", DefaultHeaders.APP_USER_AGENT)
                    .header("Range", "bytes=" + have + "-" + end)
                    .build();
            try (Response resp = client.newCall(req).execute()) {
                int code = resp.code();
                if (code == 416 && total <= 0) {
                    return DONE;                           // the length was unknown: it is all there
                }
                if (code != 206 && code != 200) {
                    Log.w(TAG, "http " + code);
                    return FAILED;                         // 403: the link ran out
                }
                if (total <= 0) {
                    String cr = resp.header("Content-Range");             // bytes a-b/total
                    if (cr != null && cr.contains("/")) {
                        total = parse(cr.substring(cr.indexOf('/') + 1));
                    }
                }
                if (code == 200 && have > 0) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();                         // the whole file came: from the start
                    have = 0;
                }
                if (resp.body() == null) {
                    return FAILED;
                }
                long got = 0;
                try (InputStream in = resp.body().byteStream(); FileOutputStream out = new FileOutputStream(file, true)) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        got += n;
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
                    return FAILED;
                }
                try {
                    Thread.sleep(5_000L * errors);
                } catch (InterruptedException ie) {
                    return PAUSED;
                }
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
    private static boolean makeSpace(long need) {
        File d = dir(sContext);
        List<File> files = all(sContext);
        Collections.sort(files, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));
        int i = 0;
        while (free(d) - need < MIN_FREE) {
            if (i >= files.size()) {
                return false;
            }
            Log.i(TAG, "space: removing " + files.get(i).getName());
            //noinspection ResultOfMethodCallIgnored
            files.get(i++).delete();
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

    /** for the clips of the start screen: the backups in random order */
    public static List<File> shuffled(Context context) {
        List<File> list = all(context);
        Collections.shuffle(list);
        return list;
    }
}
