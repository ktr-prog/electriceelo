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
import android.view.TextureView;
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
    private static final int VEIL = 0x8C000000;          // 55 % black over the picture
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
        // nothing saved yet: the music instead
        MusicBed.want(mActivity, "browse", mList.isEmpty());
        if (mList.isEmpty()) {
            return;
        }
        // on from where it was (most played first, down to never played), not from the first each time
        mIndex = sNextIndex < mList.size() ? sNextIndex : 0;
        mRunning = true;
        ensureViews();
        if (mSurface != null) {
            next();
        }
    }

    private static boolean sGentle;

    /** the next stop is into the search: the piece's sound fades out under the search music (see MusicBed) instead of stopping */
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
        b.enterStage();         // with a dancer: on stage, the piece blurred (see Dancers)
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
        leaveStage();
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
            leaveStage();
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
            leaveStage();
            mFull = false;
            mOnFullEnd = null;
            if (mView != null) mView.setKeepScreenOn(false);
        }
        mQuiet = true;
        ++mGen;                 // a piece still being opened isn't played
        MusicBed.want(mActivity, "browse", false);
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
        removeDancer();         // (its video not decoded on behind another screen)
        mQuiet = false;
        ++mGen;
        MusicBed.want(mActivity, "browse", false);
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

    // ------------------------------------------------------------------------- the dancers (an experiment, see Dancers, DancerView)

    private DancerView mDancer;
    private Spotlight mSpot;
    private TextureView mBlurView;           // the piece, blurred, while a dancer is on stage (see enterStage)
    private Surface mBlurSurface;
    private boolean mOnStage;

    static {
        com.liskovsoft.smartyoutubetv2.common.offline.Dancers.sChanged = BackdropClips::dancersChanged;
    }

    private boolean dancersWanted() {
        return com.liskovsoft.smartyoutubetv2.common.offline.Dancers.isOn(mActivity)
                && com.liskovsoft.smartyoutubetv2.common.offline.Dancers.any(mActivity);
    }

    /** the dancers on, if they're wanted (a new piece: the next block, as a mashup changes) */
    private void showDancer(boolean change) {
        if (!dancersWanted()) {
            removeDancer();
            return;
        }
        if (mDancer != null) {
            if (change) mDancer.change();
            return;
        }
        ViewGroup content = mActivity.findViewById(android.R.id.content);
        if (content == null || mVeil == null) return;
        // the stage's light (only seen on stage) and the dancer: over the piece and its veil, under the menus
        mSpot = new Spotlight(mActivity);
        mSpot.setAlpha(0f);
        content.addView(mSpot, content.indexOfChild(mVeil) + 1,
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        int[] size = stageSize(content);
        mDancer = new DancerView(mActivity);
        mDancer.setFocusable(false);
        mDancer.setPivotX(0f);
        mDancer.setPivotY(0f);
        content.addView(mDancer, content.indexOfChild(mSpot) + 1, new android.widget.FrameLayout.LayoutParams(size[0], size[1]));
        placeDancer(false);
        Context ctx = mActivity.getApplicationContext();
        mDancer.play(com.liskovsoft.smartyoutubetv2.common.offline.Dancers.next(ctx),
                () -> com.liskovsoft.smartyoutubetv2.common.offline.Dancers.next(ctx));
        // the start screen's title gives it room (see ModernBrowseFragment#fitNowPlaying)
        content.post(() -> placeDancer(false));
    }

    /** the dancer's view: big (as on stage), 5:3 as the blocks' picture */
    private int[] stageSize(ViewGroup content) {
        int w = content.getWidth() > 0 ? content.getWidth() : mActivity.getResources().getDisplayMetrics().widthPixels;
        int h = content.getHeight() > 0 ? content.getHeight() : mActivity.getResources().getDisplayMetrics().heightPixels;
        int vh = (int) (h * 0.80f);
        int vw = vh * 640 / 384;
        if (vw > w) {
            vw = w;
            vh = vw * 384 / 640;
        }
        return new int[] {vw, vh};
    }

    /**
     * The dancer's place: on the start screen small, at the right, at the height of the title that runs there; on stage big, in the
     * middle, standing near the bottom. Moved by scale and translation (its view keeps its size: no new layout while it moves).
     */
    private void placeDancer(boolean animated) {
        DancerView d = mDancer;
        if (d == null || !(d.getParent() instanceof ViewGroup)) return;
        ViewGroup content = (ViewGroup) d.getParent();
        float dp = mActivity.getResources().getDisplayMetrics().density;
        int cw = content.getWidth() > 0 ? content.getWidth() : mActivity.getResources().getDisplayMetrics().widthPixels;
        int ch = content.getHeight() > 0 ? content.getHeight() : mActivity.getResources().getDisplayMetrics().heightPixels;
        int vw = d.getLayoutParams().width, vh = d.getLayoutParams().height;
        float scale, tx, ty;
        if (mOnStage) {
            scale = 1f;
            tx = (cw - vw) / 2f;
            ty = ch - vh - ch * 0.03f;
            if (mSpot != null) {
                // the floor: the feet stand at about 86 % of the picture's height
                mSpot.setStage(cw / 2f, ty + vh * 0.86f, vh * 0.75f);
            }
        } else {
            float small = 92 * dp;                   // the view's height: the figure about 70 dp
            scale = small / vh;
            float cy = 44 * dp;                       // the title's middle, if it can't be found
            View title = content.findViewWithTag("ee_now_playing");
            if (title != null && title.getHeight() > 0) {
                int[] a = new int[2], b = new int[2];
                title.getLocationInWindow(a);
                content.getLocationInWindow(b);
                cy = a[1] - b[1] + title.getHeight() / 2f;
            }
            float cx = cw - 28 * dp - 24 * dp;          // right of the title (it keeps clear, see ModernBrowseFragment)
            tx = cx - vw * scale / 2f;
            ty = cy - vh * scale * 0.52f;              // the figure's middle on the title's
        }
        if (animated) {
            d.animate().cancel();
            d.animate().scaleX(scale).scaleY(scale).translationX(tx).translationY(ty).setDuration(480)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
        } else {
            d.setScaleX(scale);
            d.setScaleY(scale);
            d.setTranslationX(tx);
            d.setTranslationY(ty);
        }
    }

    /** the piece as the whole video with a dancer: the dancer to the middle, the light on, the piece blurred behind */
    private void enterStage() {
        if (mDancer == null || mOnStage) return;
        mOnStage = true;
        placeDancer(true);
        if (mSpot != null) {
            mSpot.animate().cancel();
            mSpot.animate().alpha(1f).setDuration(500).start();
        }
        blurPiece(true);
    }

    private void leaveStage() {
        if (!mOnStage) return;
        mOnStage = false;
        placeDancer(true);
        if (mSpot != null) {
            mSpot.animate().cancel();
            mSpot.animate().alpha(0f).setDuration(400).start();
        }
        blurPiece(false);
    }

    /**
     * The piece blurred (Android 12 and later): its frames go into a TextureView (blurred by the system) over its SurfaceView for the
     * while (a SurfaceView can't be blurred); back to the SurfaceView after.
     */
    private void blurPiece(boolean on) {
        if (android.os.Build.VERSION.SDK_INT < 31) return;
        ViewGroup content = mActivity.findViewById(android.R.id.content);
        if (content == null || mView == null) return;
        if (on) {
            if (mBlurView != null) return;
            TextureView tv = new TextureView(mActivity);
            tv.setFocusable(false);
            mBlurView = tv;
            tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(@NonNull android.graphics.SurfaceTexture st, int w, int h) {
                    if (mBlurView != tv) return;
                    mBlurSurface = new Surface(st);
                    MediaPlayer p = mPlayer;
                    try {
                        if (p != null) p.setSurface(mBlurSurface);
                    } catch (Exception ignored) {
                    }
                    // the blur grows (0.5 s)
                    android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(1f, 28f * mActivity.getResources().getDisplayMetrics().density);
                    va.setDuration(500);
                    va.addUpdateListener(a -> {
                        float r = (float) a.getAnimatedValue();
                        tv.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP));
                    });
                    va.start();
                }

                @Override
                public void onSurfaceTextureSizeChanged(@NonNull android.graphics.SurfaceTexture st, int w, int h) {
                }

                @Override
                public boolean onSurfaceTextureDestroyed(@NonNull android.graphics.SurfaceTexture st) {
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(@NonNull android.graphics.SurfaceTexture st) {
                }
            });
            content.addView(tv, content.indexOfChild(mView) + 1,
                    new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            TextureView tv = mBlurView;
            Surface s = mBlurSurface;
            mBlurView = null;
            mBlurSurface = null;
            if (tv == null) return;
            MediaPlayer p = mPlayer;
            try {
                if (p != null && mSurface != null) p.setSurface(mSurface);
            } catch (Exception ignored) {
            }
            // the sharp piece back under it first, then the blurred one fades away
            tv.animate().alpha(0f).setDuration(350).withEndAction(() -> {
                if (tv.getParent() instanceof ViewGroup) ((ViewGroup) tv.getParent()).removeView(tv);
                if (s != null) s.release();
            }).start();
        }
    }

    private void removeDancer() {
        if (mOnStage) {
            mOnStage = false;
            blurPiece(false);
        }
        DancerView d = mDancer;
        Spotlight sp = mSpot;
        mDancer = null;
        mSpot = null;
        if (d != null && d.getParent() instanceof ViewGroup) ((ViewGroup) d.getParent()).removeView(d);
        if (sp != null && sp.getParent() instanceof ViewGroup) ((ViewGroup) sp.getParent()).removeView(sp);
    }

    /** the key or the settings: the dancers on or off at once */
    public static void dancersChanged() {
        BackdropClips b = sShown.get();
        if (b == null) return;
        if (b.dancersWanted()) {
            if (b.mRunning) {
                b.showDancer(false);
                if (b.mFull) b.enterStage();
            }
        } else {
            b.removeDancer();
        }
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
                play(f, made);
            });
        }, "backdrop-open").start();
    }

    private int mGen;

    private void play(File f, MediaPlayer p) {
        showDancer(true);       // a new piece: the next block (the experiment, see Dancers)
        mPlayer = p;
        mVolumeNow = 0f;
        try {
            p.setSurface(mSurface);
            p.setVolume(0f, 0f);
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
            try {
                p.setVolume(base * v, base * v);
            } catch (Exception ignored) {
            }
            if (mCover != null) {
                mCover.setAlpha(1f - k);
            }
            // a SponsorBlock segment coming (as the player skips it): looked at twice a second, a little ahead, so the fade is over
            // before it begins (asking the player for its position goes to the media server: not at each step)
            long[][] segs = mSegments;
            if (mSkipTo < 0 && segs != null && segs.length > 0 && nowMs > mSegCheckedAt + 500) {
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
            mUi.postDelayed(this, 40);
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
