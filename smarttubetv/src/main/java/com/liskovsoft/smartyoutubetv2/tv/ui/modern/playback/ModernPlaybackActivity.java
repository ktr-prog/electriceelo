package com.liskovsoft.smartyoutubetv2.tv.ui.modern.playback;

import android.view.KeyEvent;

import androidx.fragment.app.Fragment;

import com.liskovsoft.smartyoutubetv2.common.misc.KeyTrace;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernColorScheme;
import com.liskovsoft.smartyoutubetv2.tv.ui.playback.PlaybackActivity;

public class ModernPlaybackActivity extends PlaybackActivity {
    // Electric Eel (Oma & Opa): it begins as the picture of the screen it's opened from (see ScreenHandoff)
    @Override
    public void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.liskovsoft.smartyoutubetv2.tv.ui.common.ScreenHandoff.showOn(this);
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        com.liskovsoft.smartyoutubetv2.tv.ui.common.ScreenHandoff.showOn(this);
    }

    @Override
    protected int getContentLayoutId() {
        return R.layout.modern_fragment_playback;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        Fragment fragment = getSupportFragmentManager().findFragmentById(R.id.playback_controls_fragment);

        // Up selects the end screen cards or an info card's teaser rather than showing the controls
        if (dispatchCardKey(event)) {
            return true;
        }

        if (fragment instanceof ModernPlaybackFragment && ((ModernPlaybackFragment) fragment).dispatchShortsKey(event)) {
            KeyTrace.onTaken(this, event);
            return true;
        }

        if (fragment instanceof ModernPlaybackFragment && ((ModernPlaybackFragment) fragment).dispatchNavigationKey(event)) {
            KeyTrace.onTaken(this, event);
            return true;
        }

        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void initTheme() {
        setTheme(R.style.Theme_Modern_Player);
        ModernColorScheme.applyKeepingWindow(this);
    }
}
