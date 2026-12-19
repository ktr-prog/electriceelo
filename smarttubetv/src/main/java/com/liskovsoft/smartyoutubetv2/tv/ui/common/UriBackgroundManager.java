package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.util.DisplayMetrics;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.leanback.app.BackgroundManager;
import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.request.target.SimpleTarget;
import com.bumptech.glide.request.transition.Transition;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernGradientDrawable;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

public class UriBackgroundManager {
    private static final String TAG = UriBackgroundManager.class.getSimpleName();
    private static final int BACKGROUND_UPDATE_DELAY_MS = 300;
    private Uri mBackgroundURI;
    private Drawable mDefaultBackground;
    private DisplayMetrics mMetrics;
    private Runnable mBackgroundTask;
    private BackgroundManager mBackgroundManager;
    private final Activity mActivity;
    private final Handler mHandler;
    private int mBackgroundColor = -1;
    /**
     * The last background's load (see #showBackground), stopped when the activity goes (see #onDestroy)
     */
    private SimpleTarget<Bitmap> mBackgroundTarget;
    /** Electric Eel (Oma & Opa): the picture shown till the video comes: it stays over the video's surface till its first frame */
    private Bitmap mShownBitmap;

    public UriBackgroundManager(Activity activity) {
        mActivity = activity;
        mHandler = new Handler();
        prepareBackgroundManager();
        setDefaultBackground();
    }

    private void prepareBackgroundManager() {
        // Read before the background manager takes the window over
        mDefaultBackground = windowGradient();
        mBackgroundManager = BackgroundManager.getInstance(mActivity);
        mBackgroundManager.attach(mActivity.getWindow());

        if (mDefaultBackground == null) {
            mDefaultBackground = ContextCompat.getDrawable(mActivity, Helpers.getThemeAttr(mActivity, R.attr.shelfBackground));
        }
        mBackgroundTask = new UpdateBackgroundTask();
        mMetrics = new DisplayMetrics();
        mActivity.getWindowManager().getDefaultDisplay().getMetrics(mMetrics);
    }

    /**
     * A gradient color scheme of the modern and hybrid skins: the gradient the window was given, as it is (see
     * ModernColorScheme.apply). Not one made again: a screen only the classic look has takes it dark, its text being the
     * classic one (see ModernColorScheme.applyToClassicScreen). Null for the other schemes and skins.
     */
    private Drawable windowGradient() {
        Drawable window = mActivity.getWindow().getDecorView().getBackground();

        if (!(window instanceof ModernGradientDrawable) || window.getConstantState() == null) {
            return null;
        }

        return window.getConstantState().newDrawable();
    }

    private void startBackgroundTimer(Uri backgroundURI) {
        mBackgroundURI = backgroundURI;
        mHandler.removeCallbacks(mBackgroundTask);
        mHandler.postDelayed(mBackgroundTask, BACKGROUND_UPDATE_DELAY_MS);
    }

    public void startBackgroundTimer(String bgImageUrl) {
        if (bgImageUrl != null) {
            startBackgroundTimer(Uri.parse(bgImageUrl));
        }
    }

    public void setBackgroundFrom(Video item) {
        // Selectively change background picture
    }

    public void onStart() {
        if (mBackgroundURI != null) {
            showBackground(mBackgroundURI.toString());
        } else if (mBackgroundColor != -1) {
            setBackgroundColor(mBackgroundColor);
        } else {
            setDefaultBackground();
        }
    }

    public void onStop() {
        mBackgroundManager.release();
    }

    public void onDestroy() {
        mHandler.removeCallbacks(mBackgroundTask);
        mBackgroundManager = null;

        if (mBackgroundTarget != null) {
            // Not the activity's Glide: it throws once the activity is destroyed. The application's finds the load wherever it is.
            Glide.with(mActivity.getApplicationContext()).clear(mBackgroundTarget);
            mBackgroundTarget = null;
        }
    }

    public void removeBackground() {
        mBackgroundManager.setDrawable(null);
    }

    public void setDefaultBackground() {
        mBackgroundManager.setDrawable(mDefaultBackground);
    }

    public void setBackgroundColor(int color) {
        mBackgroundColor = color;
        mBackgroundManager.setColor(color);
    }

    private class UpdateBackgroundTask implements Runnable {
        @Override
        public void run() {
            if (mBackgroundURI != null) {
                showBackground(mBackgroundURI.toString());
            }
        }
    }

    public BackgroundManager getBackgroundManager() {
        return mBackgroundManager;
    }

    public void showBackground(String uri) {
        // Destroyed (see #onDestroy): nothing to show it on, and the activity's Glide would throw
        if (mBackgroundManager == null) {
            return;
        }

        View videoView = mActivity.findViewById(R.id.video_surface);

        if (videoView != null) {
            videoView.setVisibility(uri == null ? View.VISIBLE : View.INVISIBLE);
        }

        if (uri == null) {
            // The video plays: its surface shows, still covered till its first frame (see #uncoverSurface)
            // Electric Eel (Oma & Opa): covered by the picture shown till now (not black in between), faded out at the first frame
            Bitmap shown = mShownBitmap;
            mShownBitmap = null;
            if (shown != null && !shown.isRecycled()) {
                View cover = mActivity.findViewById(R.id.video_surface_cover);
                if (cover != null) {
                    cover.animate().cancel();
                    cover.setAlpha(1f);
                    cover.setBackground(new android.graphics.drawable.BitmapDrawable(mActivity.getResources(), shown));
                    cover.setVisibility(View.VISIBLE);
                }
            }
            removeBackground();
            return;
        }
        mShownBitmap = null;

        // The image shows where the video was: the surface is hidden, its cover goes with it
        setSurfaceCovered(false, 0);

        int width = mMetrics.widthPixels;
        int height = mMetrics.heightPixels;

        RequestOptions options = ViewUtil.glideOptions()
                .centerCrop()
                .error(mDefaultBackground);

        mBackgroundTarget = Glide.with(mActivity)
                .asBitmap()
                .load(uri)
                .apply(options)
                .into(new SimpleTarget<Bitmap>(width, height) {
                    @Override
                    public void onResourceReady(
                            @NonNull Bitmap resource,
                            Transition<? super Bitmap> transition) {
                        // The bitmap may come after the activity went: its callback was already on its way (CX17FXZW #20, 0.8 s after
                        // a video that couldn't play closed the player)
                        if (mBackgroundManager != null) {
                            mBackgroundManager.setBitmap(resource);
                            // still shown (the video not come yet): kept for the cover (see above)
                            View videoView = mActivity.findViewById(R.id.video_surface);
                            mShownBitmap = videoView == null || videoView.getVisibility() != View.VISIBLE ? resource : null;
                        }
                    }
                });
    }

    public void showBackgroundColor(int colorResId) {
        try {
            showBackgroundColorInternal(colorResId);
        } catch (NullPointerException e) {
            // Likely caused by OOM in View.setVisibility
            Log.w(TAG, "showBackgroundColor: NPE swallowed", e);
        }
    }

    private void showBackgroundColorInternal(int colorResId) {
        View videoView = mActivity.findViewById(R.id.video_surface);

        if (colorResId == -1) {
            if (videoView != null) {
                videoView.setVisibility(View.VISIBLE);
            }

            setSurfaceCovered(false, 0);
            removeBackground();
            return;
        }

        int color = ContextCompat.getColor(mActivity, colorResId);
        mShownBitmap = null;

        // The surface shown (a video's): covered in the color, not hidden. A hidden surface is destroyed, and the player's decoder with
        // it, which a stop keeps for the next video (see ExoPlayerController#resetPlayerState): every next video made its video decoder
        // anew. One hidden already (no video track, a background image) stays so.
        if (videoView != null && videoView.getVisibility() == View.VISIBLE && !setSurfaceCovered(true, color)) {
            videoView.setVisibility(View.INVISIBLE);
        }

        if (mBackgroundManager != null) {
            mBackgroundManager.setColor(color);
        }
    }

    /**
     * The video's first frame is shown: the last frame of the one before isn't under its cover any more (see #showBackgroundColor)
     */
    public void uncoverSurface() {
        // Electric Eel (Oma & Opa): softly, from the picture (or the black) into the video
        View cover = mActivity.findViewById(R.id.video_surface_cover);
        if (cover != null && cover.getVisibility() == View.VISIBLE) {
            cover.animate().cancel();
            cover.animate().alpha(0f).setDuration(300).withEndAction(() -> {
                cover.setVisibility(View.GONE);
                cover.setAlpha(1f);
            }).start();
            return;
        }
        setSurfaceCovered(false, 0);
    }

    /**
     * @return whether the player's layout has the cover (see lb_playback_fragment)
     */
    private boolean setSurfaceCovered(boolean covered, int color) {
        View cover = mActivity.findViewById(R.id.video_surface_cover);

        if (cover == null) {
            return false;
        }

        cover.animate().cancel();
        cover.setAlpha(1f);

        if (covered) {
            cover.setBackgroundColor(color);
        }

        cover.setVisibility(covered ? View.VISIBLE : View.GONE);

        return true;
    }
}
