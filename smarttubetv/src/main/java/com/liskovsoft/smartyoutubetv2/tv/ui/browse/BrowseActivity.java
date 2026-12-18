package com.liskovsoft.smartyoutubetv2.tv.ui.browse;

import android.os.Bundle;

import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.LeanbackActivity;

public class BrowseActivity extends LeanbackActivity {
    private static final String TAG = BrowseActivity.class.getSimpleName();

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            setContentView(R.layout.fragment_main);
        } catch (NoClassDefFoundError e) {
            // Failed resolution of: Landroidx/lifecycle/ViewTreeLifecycleOwner;
            MessageHelpers.showMessage(this, e.getMessage());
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
            mBackdrop.stop();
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
        int browseThemeResId = MainUIData.instance(this).getColorScheme().browseThemeResId;
        if (browseThemeResId > 0) {
            setTheme(browseThemeResId);
        }
    }

    @Override
    public void onBackPressed() {
        // The results of a search of History or Subscriptions close first, wherever the focus is (see BrowsePresenter.onBack)
        if (BrowsePresenter.instance(this).onBack()) {
            return;
        }

        super.onBackPressed();
    }
}
