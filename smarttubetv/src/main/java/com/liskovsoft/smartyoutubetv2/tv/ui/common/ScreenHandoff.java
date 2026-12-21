package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;

import java.lang.ref.WeakReference;

/**
 * Electric Eel (Oma & Opa): a video opens as the search does: the player's screen begins as the very picture of the screen it's opened
 * from (taken a moment before, with the piece playing behind), so its fade in shows no change; that picture then fades into the
 * video at its first frame (or into the player's black after 1.2 s, if the video takes longer).
 */
public final class ScreenHandoff {
    private static final long MAX_WAIT_MS = 1_200;
    private static WeakReference<Activity> sTop = new WeakReference<>(null);
    private static Bitmap sShot;
    private static long sShotAt;
    private static WeakReference<View> sOverlay = new WeakReference<>(null);
    private static final Handler sUi = new Handler(Looper.getMainLooper());
    private static final Runnable FADE = ScreenHandoff::fadeOut;

    // (not used: a video opens at once, no picture first; kept for reference)

    private ScreenHandoff() {
    }

    /** the screen in front (LeanbackActivity, at its resume and pause) */
    public static void setTop(@Nullable Activity activity) {
        sTop = new WeakReference<>(activity);
    }

    public static void clearTop(Activity activity) {
        if (sTop.get() == activity) sTop = new WeakReference<>(null);
    }

    /** the screen now, at half size: the piece behind (a surface of its own) under the window's drawing; then start */
    private static void capture(Runnable start) {
        Activity a = sTop.get();
        boolean[] done = {false};
        Runnable once = () -> {
            if (done[0]) return;
            done[0] = true;
            start.run();
        };
        if (a == null || Build.VERSION.SDK_INT < 26 || a.isFinishing() || a.getWindow() == null) {
            sShot = null;
            once.run();
            return;
        }
        sUi.postDelayed(once, 250);        // never waits longer than that
        try {
            View decor = a.getWindow().getDecorView();
            int w = Math.max(1, decor.getWidth() / 2), h = Math.max(1, decor.getHeight() / 2);
            Bitmap window = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            SurfaceView piece = findSurface(decor);
            PixelCopy.request(a.getWindow(), window, result -> {
                if (result != PixelCopy.SUCCESS) {
                    sShot = null;
                    once.run();
                    return;
                }
                if (piece == null || !piece.isShown() || piece.getHolder().getSurface() == null || !piece.getHolder().getSurface().isValid()) {
                    keep(window);
                    once.run();
                    return;
                }
                Bitmap under = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                // the piece's view can be bigger than the screen (its picture filling it, see BackdropClips.fill): copied whole, then
                // put where it is
                int[] at = new int[2];
                piece.getLocationInWindow(at);
                Bitmap whole = Bitmap.createBitmap(Math.max(1, piece.getWidth() / 2), Math.max(1, piece.getHeight() / 2), Bitmap.Config.ARGB_8888);
                try {
                    PixelCopy.request(piece, whole, r2 -> {
                        if (r2 == PixelCopy.SUCCESS) {
                            Canvas c = new Canvas(under);
                            c.drawBitmap(whole, null, new android.graphics.RectF(at[0] / 2f, at[1] / 2f,
                                    (at[0] + piece.getWidth()) / 2f, (at[1] + piece.getHeight()) / 2f), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
                            c.drawBitmap(window, 0, 0, null);
                            keep(under);
                        } else {
                            keep(window);
                        }
                        once.run();
                    }, sUi);
                } catch (Throwable t) {
                    keep(window);
                    once.run();
                }
            }, sUi);
        } catch (Throwable t) {
            sShot = null;
            once.run();
        }
    }

    private static void keep(Bitmap b) {
        sShot = b;
        sShotAt = SystemClock.uptimeMillis();
    }

    @Nullable
    private static SurfaceView findSurface(View v) {
        if (v instanceof SurfaceView) return (SurfaceView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                SurfaceView s = findSurface(g.getChildAt(i));
                if (s != null) return s;
            }
        }
        return null;
    }

    /** the player's screen: the picture over everything at first (see class) */
    public static void showOn(Activity player) {
        Bitmap shot = sShot;
        sShot = null;
        if (shot == null || SystemClock.uptimeMillis() - sShotAt > 3_000) return;
        ViewGroup content = player.findViewById(android.R.id.content);
        if (content == null) return;
        ImageView iv = new ImageView(player);
        iv.setScaleType(ImageView.ScaleType.FIT_XY);
        iv.setImageBitmap(shot);
        content.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sOverlay = new WeakReference<>(iv);
        sUi.removeCallbacks(FADE);
        sUi.postDelayed(FADE, MAX_WAIT_MS);
    }

    /** the video's first frame (or the time's up): the picture fades away (as the search's fade) */
    public static void fadeOut() {
        View iv = sOverlay.get();
        if (iv == null) return;
        sOverlay = new WeakReference<>(null);
        sUi.removeCallbacks(FADE);
        iv.animate().alpha(0f).setDuration(220).withLayer().withEndAction(() -> {
            if (iv.getParent() instanceof ViewGroup) ((ViewGroup) iv.getParent()).removeView(iv);
        }).start();
    }
}
