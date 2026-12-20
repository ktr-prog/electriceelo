package com.liskovsoft.smartyoutubetv2.tv.ui.modern.browse;

import android.os.Bundle;
import android.widget.FrameLayout;

import androidx.fragment.app.Fragment;

import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.LeanbackActivity;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernColorScheme;

public class ModernBrowseActivity extends LeanbackActivity {
    private static final String FRAGMENT_TAG = "modern_browse";

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout container = new FrameLayout(this);
        container.setId(R.id.modern_browse_container);
        setContentView(container);

        if (getSupportFragmentManager().findFragmentByTag(FRAGMENT_TAG) == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.modern_browse_container, new ModernBrowseFragment(), FRAGMENT_TAG)
                    .commitNow();
        }
        showLoadingIfNeeded();
    }

    /**
     * Electric Eel (Oma & Opa): at the app's start, a short loading screen over the start screen while what it reads is read (see
     * OmaOpaSetup.preload) and its first frames are drawn under it: then it fades away (at least 0.7 s, at most 4 s).
     */
    private void showLoadingIfNeeded() {
        com.liskovsoft.smartyoutubetv2.common.offline.OmaOpaSetup.preload(this);
        if (com.liskovsoft.smartyoutubetv2.common.offline.OmaOpaSetup.isReady() && sLoadedOnce) {
            return;
        }
        sLoadedOnce = true;
        float d = getResources().getDisplayMetrics().density;
        FrameLayout veil = new FrameLayout(this);
        veil.setBackgroundColor(0xFF0B0B0F);
        veil.setClickable(true);
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        android.widget.TextView title = new android.widget.TextView(this);
        title.setText("Dein YouTube. Deine Regeln.");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 34);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        box.addView(title);
        android.widget.ProgressBar spin = new android.widget.ProgressBar(this);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xB3FFFFFF));
        android.widget.LinearLayout.LayoutParams sp = new android.widget.LinearLayout.LayoutParams((int) (36 * d), (int) (36 * d));
        sp.topMargin = (int) (28 * d);
        box.addView(spin, sp);
        veil.addView(box, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER));
        ((FrameLayout) findViewById(R.id.modern_browse_container)).addView(veil, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        long t0 = android.os.SystemClock.uptimeMillis();
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.post(new Runnable() {
            @Override
            public void run() {
                long e = android.os.SystemClock.uptimeMillis() - t0;
                boolean ready = com.liskovsoft.smartyoutubetv2.common.offline.OmaOpaSetup.isReady();
                if ((!ready || e < 700) && e < 4000) {
                    h.postDelayed(this, 100);
                    return;
                }
                veil.animate().alpha(0f).setDuration(300).withLayer().withEndAction(() -> {
                    if (veil.getParent() instanceof android.view.ViewGroup) {
                        ((android.view.ViewGroup) veil.getParent()).removeView(veil);
                    }
                }).start();
            }
        });
    }

    private static boolean sLoadedOnce;

    /** Electric Eel (Oma & Opa): while the piece behind is the whole video, its keys (see ModernBrowseFragment.onFullPreviewKey) */
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        Fragment f = getSupportFragmentManager().findFragmentByTag(FRAGMENT_TAG);
        if (f instanceof ModernBrowseFragment && ((ModernBrowseFragment) f).onFullPreviewKey(event)) {
            return true;
        }
        // the dancers (an experiment, see Dancers) on/off: the remote's star/bookmark, red, menu or guide key
        int k = event.getKeyCode();
        if (k == android.view.KeyEvent.KEYCODE_BOOKMARK || k == android.view.KeyEvent.KEYCODE_PROG_RED
                || k == android.view.KeyEvent.KEYCODE_MENU || k == android.view.KeyEvent.KEYCODE_GUIDE) {
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                boolean on = com.liskovsoft.smartyoutubetv2.common.offline.Dancers.toggle(this);
                com.liskovsoft.sharedutils.helpers.MessageHelpers.showMessage(this, on ? "Tänzer an" : "Tänzer aus");
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    // the start screen's background: 30 s pieces of the saved videos (see BackdropClips)
    private com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips mBackdrop;

    @Override
    protected void onResume() {
        super.onResume();
        if (mBackdrop == null) {
            mBackdrop = new com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips(this);
        }
        mBackdrop.start();
    }

    @Override
    protected void onPause() {
        // a video's menu (a dialog over this screen): the pieces go on under it; stopped when the screen is left (onStop)
        if (mBackdrop != null && !com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.keepUnderDialog()) {
            if (com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager.sLastStarted
                    == com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView.class) {
                // a video: as into the search, the piece goes on under the player fading in, its sound fading out; released at
                // once when this screen is hidden (its decoder free for the video: kept, the video loaded slowly)
                mBackdrop.handOffToPlayer();
            } else {
                // another screen fades in over this one: the picture stays as it is under it, only the sound goes; all stopped
                // once this screen is hidden (onStop)
                mBackdrop.quiet();
            }
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (mBackdrop != null) {
            mBackdrop.stop();
        }
        super.onStop();
    }

    @Override
    protected void initTheme() {
        setTheme(R.style.Theme_Modern);
        ModernColorScheme.apply(this);
    }

    @Override
    public void onBackPressed() {
        Fragment fragment = getSupportFragmentManager().findFragmentByTag(FRAGMENT_TAG);

        if (fragment instanceof ModernBrowseFragment && ((ModernBrowseFragment) fragment).onBackPressed()) {
            return;
        }

        super.onBackPressed();
    }
}
