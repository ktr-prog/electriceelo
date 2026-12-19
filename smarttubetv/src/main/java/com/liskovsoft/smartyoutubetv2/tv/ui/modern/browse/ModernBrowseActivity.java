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
                // a video opens (a cast, a card): the picture stays as it is under the player coming in, only the sound goes
                mBackdrop.quiet();
            } else {
                mBackdrop.stop();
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
