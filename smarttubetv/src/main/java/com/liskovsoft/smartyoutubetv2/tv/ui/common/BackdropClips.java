package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.app.Activity;
import android.content.Context;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;

import com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups;

import java.io.File;
import java.util.List;
import java.util.Random;

/**
 * The start screen's background: 30 s pieces of the saved videos (see VideoBackups), one after the other, from a random spot each
 * time, with their sound; to get into the mood for music. Each piece fades in and out (picture and sound). Behind the start screen,
 * under a dark veil so its rows stay easy to read. It stops as soon as the start screen is left (a video is opened): the player gets
 * the video decoder at once.
 */
public final class BackdropClips implements SurfaceHolder.Callback {
    private static final String TAG = "BackdropClips";
    private static final long CLIP_MS = 30_000;
    private static final long FADE_MS = 1_800;
    private static final float VOLUME = 0.55f;
    private static final int VEIL = 0x6B000000;          // 42 % black over the picture (the pieces seen better)
    private final Activity mActivity;
    private final Handler mUi = new Handler(Looper.getMainLooper());
    private final Random mRandom = new Random();
    // A SurfaceView, not a TextureView: its frames go straight to the screen, they don't wait for the app's drawing (which is busy
    // while a page loads, and made the piece stutter). Faded with a black cover over it (a SurfaceView's alpha isn't reliable).
    private SurfaceView mView;
    private View mCover;
    private View mVeil;
    private Surface mSurface;
    private MediaPlayer mPlayer;
    private List<File> mList;
    private int mIndex;
    private boolean mRunning;
    private long mClipStart;
    private long mClipMs;

    /** the saved video playing behind now, null when none (see ModernBrowseFragment#setupNowPlaying) */
    private static volatile String sCurrentId;
    private static volatile MediaPlayer sCurrentPlayer;

    @androidx.annotation.Nullable
    public static String currentId() {
        return sCurrentId;
    }

    public static long currentPositionMs() {
        MediaPlayer p = sCurrentPlayer;
        try {
            return p != null ? p.getCurrentPosition() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public BackdropClips(Activity activity) {
        mActivity = activity;
    }

    private static boolean sHadReadPermission;

    /**
     * The saved videos lie in the shared storage (Movies/ElectricEel Offline): after a reinstall the app reads them again with the
     * permission to read videos, asked for once; given, the folders are read again.
     */
    private void checkReadPermission() {
        String perm = android.os.Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_VIDEO" : android.Manifest.permission.READ_EXTERNAL_STORAGE;
        // the pictures too: the History, the plays and Home are kept outside the app in one (see OutsideStore)
        String perm2 = com.liskovsoft.smartyoutubetv2.common.offline.OutsideStore.permission();
        boolean granted = mActivity.checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED
                && mActivity.checkSelfPermission(perm2) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (granted && !sHadReadPermission) {
            sHadReadPermission = true;
            VideoBackups.rescan();
            com.liskovsoft.smartyoutubetv2.common.offline.CoverStore.reset();
            // now the History kept outside and the saved videos' titles can be read (a new install asks first)
            com.liskovsoft.smartyoutubetv2.common.offline.LocalHistory.init(mActivity);
            VideoBackups.fixTitles(mActivity);
        }
        android.content.SharedPreferences p = mActivity.getSharedPreferences("video_backups", 0);
        if (!granted && !p.getBoolean("asked_read2", false)) {
            p.edit().putBoolean("asked_read2", true).apply();
            mActivity.requestPermissions(perm.equals(perm2) ? new String[] {perm} : new String[] {perm, perm2}, 4711);
        }
    }

    public void start() {
        VideoBackups.resume(mActivity);         // the videos still to be saved go on
        sGentle = false;
        com.liskovsoft.smartyoutubetv2.common.offline.OmaOpaSetup.apply(mActivity);
        com.liskovsoft.smartyoutubetv2.common.offline.OmaOpaSetup.checkLine(mActivity);
        checkReadPermission();
        if (mRunning && mQuiet) {
            stop();         // back without having been hidden (only paused): on with a new piece, its sound
        }
        if (mRunning) {
            return;
        }
        mList = VideoBackups.byPlays(mActivity);
        // their SponsorBlock segments known (asked for in the background, kept)
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (File f : mList) ids.add(VideoBackups.idOf(f));
        com.liskovsoft.smartyoutubetv2.common.offline.SponsorCache.warmUp(mActivity, ids);
        if (mList.isEmpty()) {
            return;
        }
        // on from where it was (most played first, down to never played), not from the first each time
        mIndex = sNextIndex < mList.size() ? sNextIndex : 0;
        mRunning = true;
        com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.sBackdropPlaying = true;   // (the saving writes slower meanwhile)
        ensureViews();
        if (mSurface != null) {
            next();
        }
    }

    private static boolean sGentle;

    /** the next stop is into the search: the piece's sound fades out instead of stopping */
    public static void handOffToSearch() {
        sGentle = true;
    }

    private static java.lang.ref.WeakReference<BackdropClips> sShown = new java.lang.ref.WeakReference<>(null);

    /** the piece opened in the player: its veil and the cover go away (it shows at full brightness), its sound up */
    public static void revealForPlayer(long ms) {
        BackdropClips b = sShown.get();
        if (b == null || !b.mRunning) return;
        if (b.mVeil != null) b.mVeil.animate().alpha(0f).setDuration(ms).start();
        b.mUi.removeCallbacks(b.mTick);        // no fade of the piece meanwhile
        if (b.mCover != null) b.mCover.animate().alpha(0f).setDuration(ms).start();
    }

    // ------------------------------------------------------------------------------------------- the piece as the whole video

    private boolean mFull;
    private long mFullAt;
    private long mLeftFullAt = -10_000;
    private Runnable mOnFullEnd;

    /**
     * The piece playing goes on as the video itself, at full sight and sound, where it is: nothing stops, nothing loads (the menus fade
     * away over it, see ModernBrowseFragment). Back to the menus with leaveFull; at the video's end by itself.
     */
    public static boolean enterFull(Runnable onEnd) {
        BackdropClips b = sShown.get();
        if (b == null || !b.mRunning || b.mPlayer == null || b.mClipStarted != b.mPlayer || b.mQuiet) return false;
        b.mFull = true;
        b.mFullAt = SystemClock.uptimeMillis();
        b.mOnFullEnd = onEnd;
        b.mUi.removeCallbacks(b.mTick);     // its sound up from now (the tick may be resting up to 0.5 s)
        b.mUi.post(b.mTick);
        if (b.mVeil != null) {
            b.mVeil.animate().cancel();
            b.mVeil.animate().alpha(0f).setDuration(400).start();
        }
        if (b.mView != null) b.mView.setKeepScreenOn(true);
        String id = sCurrentId;
        if (id != null) {
            VideoBackups.countPlay(b.mActivity, id);
            try {
                com.liskovsoft.smartyoutubetv2.common.offline.LocalHistory.add(b.mActivity, VideoBackups.toVideo(b.mActivity, id));
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    /** the start screen's pieces are on (one playing, or the next on its way) */
    public static boolean isRunning() {
        BackdropClips b = sShown.get();
        return b != null && b.mRunning && !b.mQuiet;
    }

    public static boolean isFull() {
        BackdropClips b = sShown.get();
        return b != null && b.mFull;
    }

    public static void leaveFull() {
        BackdropClips b = sShown.get();
        if (b != null) b.leaveFull(false);
    }

    /** back to a piece of the menus: from where it is, 30 s more (or to the video's end), the veil back, the sound down */
    private void leaveFull(boolean ended) {
        if (!mFull) return;
        mFull = false;
        mLeftFullAt = SystemClock.uptimeMillis();       // its sound down over 0.5 s (it dropped at once)
        mUi.removeCallbacks(mTick);
        mUi.post(mTick);
        if (mView != null) mView.setKeepScreenOn(false);
        if (mVeil != null) {
            mVeil.animate().cancel();
            mVeil.animate().alpha(1f).setDuration(400).start();
        }
        MediaPlayer p = mPlayer;
        long now = SystemClock.uptimeMillis();
        if (p != null && !ended) {
            try {
                if (!p.isPlaying()) p.start();
                long left = Math.max(0, mDurationMs - p.getCurrentPosition() - 1_000);
                mClipStart = now - FADE_MS;
                mClipMs = FADE_MS + Math.max(FADE_MS, Math.min(CLIP_MS, left));
            } catch (Exception ignored) {
            }
        }
        Runnable r = mOnFullEnd;
        mOnFullEnd = null;
        if (r != null) r.run();
    }

    public static void togglePause() {
        BackdropClips b = sShown.get();
        MediaPlayer p = b != null && b.mFull ? b.mPlayer : null;
        if (p == null) return;
        try {
            if (p.isPlaying()) p.pause(); else p.start();
        } catch (Exception ignored) {
        }
    }

    public static void seekBy(long ms) {
        BackdropClips b = sShown.get();
        MediaPlayer p = b != null && b.mFull ? b.mPlayer : null;
        if (p == null) return;
        try {
            long to = Math.max(0, Math.min(b.mDurationMs - 1_500, p.getCurrentPosition() + ms));
            p.seekTo((int) to);
        } catch (Exception ignored) {
        }
    }

    /** {position, length, playing 1/0} in ms, for the bar shown at a key */
    public static long[] fullState() {
        BackdropClips b = sShown.get();
        MediaPlayer p = b != null && b.mFull ? b.mPlayer : null;
        if (p == null) return null;
        try {
            return new long[] {p.getCurrentPosition(), b.mDurationMs, p.isPlaying() ? 1 : 0};
        } catch (Exception e) {
            return null;
        }
    }

    /** the next piece across starts of the screen */
    private static int sNextIndex;

    /** a dialog over the start screen (a video's menu): the pieces go on under it */
    public static boolean keepUnderDialog() {
        return com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager.sLastStarted
                == com.liskovsoft.smartyoutubetv2.common.app.views.AppDialogView.class;
    }

    /** silent and still (no next piece, no fade): the screen goes, its picture stays as it was till then (see stop) */
    private boolean mQuiet;

    /**
     * a video opens: exactly as into the search (the liked way): the piece plays on, sound and all, under the player fading in; once
     * this screen is hidden its sound fades out over 1.2 s while the video's fades in (see stop, PlaybackFragment)
     */
    public void handOffToPlayer() {
        if (mFull) {
            mFull = false;
            mOnFullEnd = null;
            if (mView != null) mView.setKeepScreenOn(false);
        }
        sGentle = true;
        quiet();
    }
    private float mVolumeNow;

    public void quiet() {
        if (mFull) {
            mFull = false;
            mOnFullEnd = null;
            if (mView != null) mView.setKeepScreenOn(false);
        }
        mQuiet = true;
        ++mGen;                 // a piece still being opened isn't played
        mUi.removeCallbacksAndMessages(null);
        MediaPlayer p = mPlayer;
        // the sound fades out (0.25 s, not cut), then it stands still (its last picture stays under the screen coming, no black cut;
        // paused it decodes nothing); into the search its sound fades out under the search music instead (see stop)
        if (p != null && !sGentle) {
            long t0 = SystemClock.uptimeMillis();
            Handler h = new Handler(Looper.getMainLooper());
            float from = mVolumeNow;
            h.post(new Runnable() {
                @Override
                public void run() {
                    float k = 1f - Math.min(1f, (SystemClock.uptimeMillis() - t0) / 250f);
                    try {
                        p.setVolume(from * k, from * k);
                    } catch (Exception ignored) {
                    }
                    if (k > 0f) {
                        h.postDelayed(this, 30);
                        return;
                    }
                    // still: its last picture stays under the screen fading in (released once hidden, see stop)
                    try {
                        p.pause();
                    } catch (Exception ignored) {
                    }
                }
            });
        }
    }

    public void stop() {
        mQuiet = false;
        ++mGen;
        com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.sBackdropPlaying = false;
        mRunning = false;
        sCurrentId = null;
        sCurrentPlayer = null;
        mUi.removeCallbacksAndMessages(null);
        MediaPlayer p = mPlayer;
        mPlayer = null;
        boolean gentle = sGentle;
        sGentle = false;
        if (p != null && gentle) {
            // into the search: 1.2 s out, then gone (only its sound: the picture goes with the screen)
            try {
                p.setSurface(null);
            } catch (Exception ignored) {
            }
            Handler h = new Handler(Looper.getMainLooper());
            long t0 = SystemClock.uptimeMillis();
            // from where its sound is now (a piece only just fading in is still quiet: from full it was loud for a moment)
            float from = mVolumeNow;
            h.post(new Runnable() {
                @Override
                public void run() {
                    float k = 1f - Math.min(1f, (SystemClock.uptimeMillis() - t0) / 1200f);
                    try {
                        p.setVolume(from * k * k, from * k * k);
                    } catch (Exception ignored) {
                    }
                    if (k > 0f) {
                        h.postDelayed(this, 40);
                    } else {
                        new Thread(() -> {
                            try {
                                p.release();
                            } catch (Exception ignored) {
                            }
                        }, "backdrop-release").start();
                    }
                }
            });
        } else if (p != null) {
            // not on the UI's thread (a release takes a while: the screen stuttered as the video was opened); the decoder is free long
            // before the player opened needs it
            try {
                p.setVolume(0f, 0f);
            mVolumeSet = 0f;
            } catch (Exception ignored) {
            }
            new Thread(() -> {
                try {
                    p.release();
                } catch (Exception ignored) {
                }
            }, "backdrop-release").start();
        }
        if (mCover != null) {
            mCover.animate().cancel();
            mCover.setAlpha(1f);
        }
        if (mVeil != null) {
            mVeil.animate().cancel();
            mVeil.setVisibility(View.GONE);
        }
    }

    private void ensureViews() {
        sShown = new java.lang.ref.WeakReference<>(this);
        if (mView != null) {
            mVeil.animate().cancel();
            mVeil.setAlpha(1f);
            mVeil.setVisibility(View.VISIBLE);
            return;
        }
        ViewGroup content = mActivity.findViewById(android.R.id.content);
        if (content == null) {
            return;
        }
        mView = new SurfaceView(mActivity);
        mView.setFocusable(false);
        mView.getHolder().addCallback(this);
        mCover = new View(mActivity);
        mCover.setBackgroundColor(0xFF000000);
        mCover.setAlpha(1f);
        mCover.setFocusable(false);
        mVeil = new View(mActivity);
        mVeil.setBackgroundColor(VEIL);
        mVeil.setFocusable(false);
        content.addView(mView, 0, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(mCover, 1, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(mVeil, 2, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** the first piece after the app starts: a moment later, the screen first (its first frames and cards come quicker) */
    private static boolean sWarm;

    private void next() {
        if (!mRunning || mSurface == null) {
            return;
        }
        if (!sWarm) {
            sWarm = true;
            mUi.postDelayed(this::next, 1500);
            return;
        }
        if (mIndex >= mList.size()) {
            mList = VideoBackups.byPlays(mActivity);
            mIndex = 0;
            if (mList.isEmpty()) {
                return;
            }
        }
        File f = mList.get(mIndex++);
        sNextIndex = mIndex;
        if (!f.isFile()) {
            mUi.post(this::next);
            return;
        }
        // the player made and its file opened off the screen's thread (both ask the media server: the screen stuttered between
        // two pieces), the rest here
        final int gen = ++mGen;
        new Thread(() -> {
            MediaPlayer made = new MediaPlayer();
            boolean opened;
            float[] fill = fillOf(f);
            try {
                made.setDataSource(f.getPath());
                opened = true;
            } catch (Exception e) {
                Log.w(TAG, "clip " + f.getName() + ": " + e);
                opened = false;
            }
            boolean ok = opened;
            mUi.post(() -> {
                if (gen != mGen || !mRunning || mSurface == null || mPlayer != null || !ok) {
                    new Thread(made::release, "backdrop-release").start();
                    if (ok || gen != mGen) return;
                    mUi.postDelayed(this::next, 300);   // that file couldn't be opened: the next one
                    return;
                }
                fill(fill);
                play(f, made);
            });
        }, "backdrop-open").start();
    }

    private int mGen;

    // --- the picture fills the screen: the view as big (bigger than the screen) as the picture, without the black bars in its file,
    // covers the screen with its own shape kept; what's over goes off the edges

    /** of each file: the picture's part of the frame (left, top, right, bottom as parts of 1) and the frame's width / height */
    private static final java.util.Map<String, float[]> sFill = java.util.Collections.synchronizedMap(new java.util.HashMap<>());

    /** (off the screen's thread) the picture of the file, its black bars measured on 3 frames */
    private static float[] fillOf(File f) {
        float[] known = sFill.get(f.getPath());
        if (known != null) {
            return known;
        }
        float[] c = {0f, 0f, 1f, 1f, 16f / 9f};
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(f.getPath());
            int w = parseInt(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int h = parseInt(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            int rot = parseInt(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if (rot == 90 || rot == 270) {
                int t = w; w = h; h = t;
            }
            if (w > 0 && h > 0) {
                c[4] = w / (float) h;
            }
            long durMs = parseInt(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));
            float l = 1f, t = 1f, ri = 0f, b = 0f;
            int seen = 0;
            for (float part : new float[] {0.3f, 0.5f, 0.7f}) {
                long us = (long) (durMs * part) * 1000L;
                android.graphics.Bitmap bm = android.os.Build.VERSION.SDK_INT >= 27
                        ? r.getScaledFrameAtTime(us, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 192, 108)
                        : r.getFrameAtTime(us, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (bm == null) {
                    continue;
                }
                if (bm.getWidth() > 256) {
                    android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(bm, 192,
                            Math.max(1, 192 * bm.getHeight() / bm.getWidth()), true);
                    bm.recycle();
                    bm = small;
                }
                float[] box = pictureBox(bm);
                bm.recycle();
                if (box == null) {
                    continue;               // a dark moment: nothing to tell from it
                }
                l = Math.min(l, box[0]); t = Math.min(t, box[1]); ri = Math.max(ri, box[2]); b = Math.max(b, box[3]);
                seen++;
            }
            if (seen > 0) {
                // small edges (under 2 %) kept; never more than a third off a side
                c[0] = l < 0.02f ? 0f : Math.min(l, 0.33f);
                c[1] = t < 0.02f ? 0f : Math.min(t, 0.33f);
                c[2] = ri > 0.98f ? 1f : Math.max(ri, 0.67f);
                c[3] = b > 0.98f ? 1f : Math.max(b, 0.67f);
            }
        } catch (Throwable e) {
            Log.w(TAG, "fill " + f.getName() + ": " + e);
        } finally {
            try {
                r.release();
            } catch (Throwable ignored) {
            }
        }
        sFill.put(f.getPath(), c);
        return c;
    }

    private static int parseInt(String s) {
        try {
            return s != null ? Integer.parseInt(s.trim()) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** the part of the frame that isn't black bars (left, top, right, bottom of 1), null when it's all dark */
    private static float[] pictureBox(android.graphics.Bitmap bm) {
        int w = bm.getWidth(), h = bm.getHeight();
        int[] px = new int[w * h];
        bm.getPixels(px, 0, w, 0, 0, w, h);
        long[] col = new long[w], row = new long[h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x];
                int lum = (((p >> 16) & 0xFF) * 3 + ((p >> 8) & 0xFF) * 6 + (p & 0xFF)) / 10;
                col[x] += lum;
                row[y] += lum;
            }
        }
        final int dark = 22;        // a line's average under it: a bar
        int x0 = 0, x1 = w - 1, y0 = 0, y1 = h - 1;
        while (x0 < w && col[x0] / h < dark) x0++;
        while (x1 > x0 && col[x1] / h < dark) x1--;
        while (y0 < h && row[y0] / w < dark) y0++;
        while (y1 > y0 && row[y1] / w < dark) y1--;
        if (x0 >= w || y0 >= h || x1 - x0 < w / 4 || y1 - y0 < h / 4) {
            return null;
        }
        return new float[] {x0 / (float) w, y0 / (float) h, (x1 + 1) / (float) w, (y1 + 1) / (float) h};
    }

    /** the view sized and placed so the picture (without its bars) covers the screen with its shape kept */
    private void fill(float[] c) {
        if (mView == null || !(mView.getParent() instanceof View)) {
            return;
        }
        View parent = (View) mView.getParent();
        int W = parent.getWidth(), H = parent.getHeight();
        if (W <= 0 || H <= 0 || c == null) {
            return;
        }
        float cw = c[2] - c[0], ch = c[3] - c[1];
        float aspect = c[4] * cw / ch;                 // the picture's own shape
        float pw = Math.max(W, H * aspect), ph = pw / aspect;
        int vw = Math.round(pw / cw), vh = Math.round(ph / ch);
        int left = Math.round((W - pw) / 2f - c[0] * vw), top = Math.round((H - ph) / 2f - c[1] * vh);
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(vw, vh);
        lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
        lp.leftMargin = left;
        lp.topMargin = top;
        ViewGroup.LayoutParams now = mView.getLayoutParams();
        if (now instanceof android.widget.FrameLayout.LayoutParams) {
            android.widget.FrameLayout.LayoutParams n = (android.widget.FrameLayout.LayoutParams) now;
            if (n.width == vw && n.height == vh && n.leftMargin == left && n.topMargin == top) {
                return;
            }
        }
        mView.setLayoutParams(lp);
    }

    private void play(File f, MediaPlayer p) {
        mPlayer = p;
        mVolumeNow = 0f;
        try {
            p.setSurface(mSurface);
            try {
                p.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT);    // the picture over the whole view (see fill)
            } catch (Exception ignored) {
            }
            p.setVolume(0f, 0f);
            mVolumeSet = 0f;        // (of this player: the one before's level doesn't count)
            p.setOnPreparedListener(mp -> {
                if (mp != mPlayer) {
                    return;
                }
                int d = Math.max(0, mp.getDuration());
                mDurationMs = d;
                mSkipTo = -1;
                mClipMs = Math.min(CLIP_MS, Math.max(5_000, d - 1_000));
                // anywhere from 10 % on, as long as the whole piece fits
                int lo = (int) (d * 0.1);
                int hi = (int) (d - mClipMs - 1_000);
                int at = hi > lo ? lo + mRandom.nextInt(hi - lo) : Math.max(0, hi);
                // SponsorBlock: as the player, the segments skipped (the piece doesn't start in one, one met is jumped over)
                mSegments = com.liskovsoft.smartyoutubetv2.common.offline.SponsorCache.get(mActivity, VideoBackups.idOf(f));
                long skipped = com.liskovsoft.smartyoutubetv2.common.offline.SponsorCache.skip(mSegments, at);
                if (skipped != at && skipped < d - 6_000) {
                    at = (int) skipped;
                    mClipMs = Math.min(mClipMs, Math.max(5_000, d - at - 1_000));
                }
                mp.setOnSeekCompleteListener(m2 -> {
                    m2.setOnSeekCompleteListener(null);
                    if (m2 != mPlayer) {
                        return;
                    }
                    m2.start();
                    sCurrentId = VideoBackups.idOf(f);
                    sCurrentPlayer = m2;
                    // the fade in only once the new piece's first frame is on the surface: before it, the surface still has the last
                    // frame of the piece before (it flickered through the fade's first moments)
                    m2.setOnInfoListener((m3, what, extra) -> {
                        if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) beginFade(m3);
                        return false;
                    });
                    mUi.postDelayed(() -> beginFade(m2), 1_200);    // no word of it (some decoders): anyway
                });
                mp.seekTo(at);
            });
            p.setOnErrorListener((mp, what, extra) -> {
                Log.w(TAG, "clip error " + what + "/" + extra + " " + f.getName());
                endClip(mp);
                return true;
            });
            p.setOnCompletionListener(this::endClip);
            p.prepareAsync();
        } catch (Exception e) {
            Log.w(TAG, "clip " + f.getName() + ": " + e);
            endClip(p);
        }
    }

    private void beginFade(MediaPlayer p) {
        if (p != mPlayer || mClipStarted == p) {
            return;
        }
        mClipStarted = p;
        mClipStart = SystemClock.uptimeMillis();
        mUi.post(mTick);
    }

    private MediaPlayer mClipStarted;
    private volatile long[][] mSegments;
    private long mSegCheckedAt;
    private static final int SKIP_FADE_MS = 300;
    private long mSkipTo = -1;
    private long mSkipStartedAt;
    private long mSkipSeekAt;
    private boolean mSkipSeeked;
    private long mDurationMs;

    /** fades: the picture and the sound come in and go out over 1.8 s; at the end the next piece */
    private float mVolumeSet = -1f;

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            MediaPlayer p = mPlayer;
            if (!mRunning || p == null) {
                return;
            }
            long t = SystemClock.uptimeMillis() - mClipStart;
            float k = Math.min(1f, Math.min(t / (float) FADE_MS, (mClipMs - t) / (float) FADE_MS));
            k = Math.max(0f, k);
            long nowMs = SystemClock.uptimeMillis();
            // the whole video (see enterFull): at full sight, its sound up to full over 0.5 s, no end of the piece
            float base = VOLUME;
            if (mFull) {
                k = 1f;
                base = VOLUME + (1f - VOLUME) * Math.min(1f, (nowMs - mFullAt) / 500f);
            } else if (nowMs - mLeftFullAt < 500) {
                base = 1f - (1f - VOLUME) * ((nowMs - mLeftFullAt) / 500f);
            }
            // over a SponsorBlock segment: a short fade to black, the jump under it, a fade back (not a cut)
            if (mSkipTo >= 0) {
                long e = nowMs - mSkipStartedAt;
                float dip;
                if (e < SKIP_FADE_MS) {
                    dip = 1f - e / (float) SKIP_FADE_MS;
                } else if (!mSkipSeeked) {
                    mSkipSeeked = true;
                    mSkipSeekAt = nowMs;
                    if (mSkipTo >= mDurationMs - 1_000) {
                        endClip(p);
                        return;
                    }
                    try {
                        p.seekTo((int) mSkipTo);
                    } catch (Exception ignored) {
                    }
                    dip = 0f;
                } else {
                    long r = nowMs - mSkipSeekAt - 250;          // the new place's picture first
                    dip = r <= 0 ? 0f : Math.min(1f, r / (float) SKIP_FADE_MS);
                    if (dip >= 1f) mSkipTo = -1;
                }
                k *= dip;
            }
            float v = k * k;                     // the sound fades smoothly to the ear
            mVolumeNow = base * v;
            // only when it changes (at full sight, 25 calls a second to the media server for nothing)
            if (Math.abs(base * v - mVolumeSet) > 0.002f || (v == 0f) != (mVolumeSet == 0f)) {
                mVolumeSet = base * v;
                try {
                    p.setVolume(base * v, base * v);
                } catch (Exception ignored) {
                }
            }
            if (mCover != null && mCover.getAlpha() != 1f - k) {
                mCover.setAlpha(1f - k);
            }
            // a SponsorBlock segment coming (as the player skips it): looked at twice a second, a little ahead, so the fade is over
            // before it begins (asking the player for its position goes to the media server: not at each step)
            long[][] segs = mSegments;
            // (not in the piece's last part: its fade to black there would dip, come back and go again, a flicker)
            boolean ending = !mFull && t > mClipMs - FADE_MS - 2 * SKIP_FADE_MS - 600;
            if (mSkipTo < 0 && !ending && segs != null && segs.length > 0 && nowMs > mSegCheckedAt + 500) {
                mSegCheckedAt = nowMs;
                try {
                    long ahead = p.getCurrentPosition() + SKIP_FADE_MS + 300;
                    long to = com.liskovsoft.smartyoutubetv2.common.offline.SponsorCache.skip(segs, ahead);
                    if (to != ahead) {
                        mSkipTo = to;
                        mSkipStartedAt = nowMs;
                        mSkipSeeked = false;
                    }
                } catch (Exception ignored) {
                }
            }
            if (t >= mClipMs && !mFull) {
                endClip(p);
                return;
            }
            // between the fades nothing changes: looked at again twice a second (for a segment coming), or when the fade out begins
            long next = 40;
            if (k >= 1f && mSkipTo < 0 && nowMs - mFullAt > 500 && nowMs - mLeftFullAt > 500) {
                long toFadeOut = mFull ? 500 : mClipMs - FADE_MS - t;
                next = Math.max(40, Math.min(500, toFadeOut));
            }
            mUi.postDelayed(this, next);
        }
    };

    /** the piece is over: its player goes (one video decoder at a time), then the next piece */
    private void endClip(MediaPlayer p) {
        if (p != mPlayer) {
            return;
        }
        if (mFull) {
            leaveFull(true);       // the whole video is over: back to the menu
        }
        mPlayer = null;
        sCurrentId = null;
        sCurrentPlayer = null;
        mUi.removeCallbacks(mTick);
        if (mCover != null) {
            mCover.setAlpha(1f);
        }
        new Thread(() -> {
            try {
                p.release();
            } catch (Exception ignored) {
            }
            mUi.postDelayed(this::next, 300);
        }, "backdrop-release").start();
    }

    @Override
    public void surfaceCreated(@NonNull SurfaceHolder holder) {
        mSurface = holder.getSurface();
        if (mRunning && mPlayer == null) {
            next();
        }
    }

    @Override
    public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int w, int h) {
    }

    @Override
    public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
        stop();
        mSurface = null;                         // the holder's: not released here
    }
}
