package com.liskovsoft.smartyoutubetv2.tv.ui.modern.search;

import android.os.Bundle;
import android.widget.FrameLayout;

import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.LeanbackActivity;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernColorScheme;

public class ModernSearchActivity extends LeanbackActivity {
    private static final String FRAGMENT_TAG = "modern_search";
    private ModernSearchFragment mFragment;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout container = new FrameLayout(this);
        container.setId(R.id.modern_browse_container);
        setContentView(container);

        mFragment = (ModernSearchFragment) getSupportFragmentManager().findFragmentByTag(FRAGMENT_TAG);

        if (mFragment == null) {
            mFragment = new ModernSearchFragment();
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.modern_browse_container, mFragment, FRAGMENT_TAG)
                    .commitNow();
        }
    }

    // Electric Eel (Oma & Opa): Back in the results goes up to the search box first (then Back leaves the search)
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (event.getKeyCode() == android.view.KeyEvent.KEYCODE_BACK && mFragment != null && mFragment.backToField(event)) {
            return true;
        }
        // Electric Eel (Oma & Opa): the search key (the keyboard's "Suche" sends it on some TVs, the remote's too) with a word typed:
        // that word searched (it started a new, empty search: the word was gone and nothing came)
        if (event.getKeyCode() == android.view.KeyEvent.KEYCODE_SEARCH && mFragment != null && mFragment.hasTypedText()) {
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) mFragment.searchTyped();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void initTheme() {
        setTheme(R.style.Theme_Modern);
        ModernColorScheme.apply(this);
    }

    @Override
    public boolean onSearchRequested() {
        if (mFragment != null && mFragment.hasTypedText()) {
            mFragment.searchTyped();
            return true;
        }
        return super.onSearchRequested();
    }

    @Override
    protected boolean isSearchScreen() {
        return true;
    }

    @Override
    public void finishReally() {
        super.finishReally();
        mFragment.onFinish();
    }

    // Electric Eel (Oma & Opa): the music of the search screen (see MusicBed)
    @Override
    protected void onResume() {
        super.onResume();
        com.liskovsoft.smartyoutubetv2.tv.ui.common.MusicBed.want(this, "search", true);
    }

    @Override
    protected void onPause() {
        // a dialog over the search (its settings): the music goes on; it stops when the search is left (onStop)
        if (com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager.sLastStarted
                != com.liskovsoft.smartyoutubetv2.common.app.views.AppDialogView.class) {
            com.liskovsoft.smartyoutubetv2.tv.ui.common.MusicBed.want(this, "search", false);
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        com.liskovsoft.smartyoutubetv2.tv.ui.common.MusicBed.want(this, "search", false);
        super.onStop();
    }
}
