package com.liskovsoft.smartyoutubetv2.tv.ui.modern.playback;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.method.SingleLineTransformationMethod;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.leanback.media.PlayerAdapter;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.FocusHighlight;
import androidx.leanback.widget.HorizontalGridView;
import androidx.leanback.widget.ListRowPresenter;
import androidx.leanback.widget.OnChildViewHolderSelectedListener;
import androidx.leanback.widget.RowPresenter;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers.VideoLoaderController;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.Skins;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.presenter.CardHold;
import com.liskovsoft.smartyoutubetv2.tv.presenter.base.LongClickPresenter;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.misc.SeekBar;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernColorScheme;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernSpinner;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernTheme;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.widgets.ModernCardPresenter;
import com.liskovsoft.smartyoutubetv2.tv.ui.playback.PlaybackFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.playback.other.VideoPlayerGlue;

import java.util.List;

/**
 * Player with the modern controls overlay. Playback logic is inherited unchanged.
 */
public class ModernPlaybackFragment extends PlaybackFragment {
    private static final long FOCUS_PLAY_ON_SHOW_MS = 1_000;
    private final ViewTreeObserver.OnGlobalLayoutListener mStyleProgress = this::styleOverlay;
    private final OnChildViewHolderSelectedListener mRowSelected = new OnChildViewHolderSelectedListener() {
        @Override
        public void onChildViewHolderSelected(RecyclerView parent, RecyclerView.ViewHolder child, int position, int subposition) {
            showControlsRow(position);
        }
    };
    private VerticalGridView mRowsGrid;
    private ModernVideoPlayerGlue mGlue;
    private ModernShortsOverlay mShorts;
    private Video mVideo;
    private boolean mIsShortsMode;
    /**
     * The controls just appeared: the base row presenter moves the focus to the progress bar, the reference keeps it on play/pause.
     */
    private boolean mFocusPlayOnShow;
    private final Runnable mEndFocusPlayOnShow = () -> mFocusPlayOnShow = false;
    /**
     * After the Short's first frame, once its start is likely over: a start going on isn't fetched ahead of (see
     * VideoLoaderController#prefetchFocused)
     */
    private final Runnable mPrefetchNextShort = this::prefetchNextShort;
    private final ViewTreeObserver.OnGlobalFocusChangeListener mFocusChanged = this::onFocusChanged;

    @Override
    protected VideoPlayerGlue onCreatePlayerGlue(Context context, PlayerAdapter playerAdapter, VideoPlayerGlue.OnActionClickedListener actionListener) {
        mGlue = new ModernVideoPlayerGlue(context, playerAdapter, actionListener);
        return mGlue;
    }

    @Override
    protected LongClickPresenter onCreateCardPresenter(CardHold imageHold) {
        // Electric Eel (Oma & Opa): over the playing video the cards come at once, their pictures when they're in (no waiting for
        // all of a row's pictures: scrolling down to them stuttered)
        ModernCardPresenter presenter = new ModernCardPresenter(R.dimen.modern_player_tile_width, R.dimen.modern_player_tile_thumb_height);
        if (mCardPresenter == null) mCardPresenter = presenter;
        return presenter;
    }

    @Override
    protected LongClickPresenter onCreateShortsPresenter(CardHold imageHold) {
        return onCreateCardPresenter(imageHold);
    }

    /**
     * Chapters are many and short: smaller tiles, more of them on screen.
     */
    @Override
    protected LongClickPresenter onCreateChaptersPresenter(CardHold imageHold) {
        return new ModernCardPresenter(R.dimen.modern_player_chapter_width, R.dimen.modern_player_chapter_thumb_height);
    }

    @Override
    protected int getRowFocusZoomFactor() {
        return FocusHighlight.ZOOM_FACTOR_NONE;
    }

    @Override
    protected boolean isRowFocusDimmerEnabled() {
        return false;
    }

    @Override
    protected void onRowPresenterCreated(ListRowPresenter presenter) {
        // Item wrappers clip the focus ring drawn outside of the tile
        presenter.enableChildRoundedCorners(false);
        presenter.setShadowEnabled(false);
    }

    /**
     * Suggestions behave like home shelves: focused tile aligned to the start, focus ring not clipped.
     */
    @Override
    protected void onRowViewHolderCreated(RowPresenter.ViewHolder holder) {
        if (!(holder instanceof ListRowPresenter.ViewHolder)) {
            return;
        }

        HorizontalGridView grid = ((ListRowPresenter.ViewHolder) holder).getGridView();
        grid.addOnScrollListener(mImagesWhileScrolling);
        // (the cards a little past the screen's edge made ahead too: moving along the row doesn't wait for them)
        grid.setExtraLayoutSpace(getResources().getDisplayMetrics().widthPixels / 2);
        int margin = getResources().getDimensionPixelSize(R.dimen.modern_player_margin);
        grid.setPadding(margin, getResources().getDimensionPixelSize(R.dimen.modern_tile_top_margin), margin, grid.getPaddingBottom());
        grid.setClipToPadding(false);
        grid.setClipChildren(false);
        grid.setHorizontalSpacing(getResources().getDimensionPixelSize(R.dimen.modern_tile_gap));
        grid.setWindowAlignment(BaseGridView.WINDOW_ALIGN_NO_EDGE);
        grid.setWindowAlignmentOffset(margin);
        grid.setWindowAlignmentOffsetPercent(BaseGridView.WINDOW_ALIGN_OFFSET_PERCENT_DISABLED);
        grid.setItemAlignmentOffset(0);
        grid.setItemAlignmentOffsetPercent(0);

        for (View parent = (View) grid.getParent(); parent instanceof ViewGroup && parent != holder.view.getParent(); parent = (View) parent.getParent()) {
            ((ViewGroup) parent).setClipChildren(false);
            ((ViewGroup) parent).setClipToPadding(false);
        }
    }

    @Override
    public void showControlsOverlay(boolean runAnimation) {
        boolean wasVisible = isControlsOverlayVisible();
        super.showControlsOverlay(runAnimation);

        // Like the reference, the controls appear with the focus on play/pause (after the key that showed them has been
        // handled). Up is the exception: it goes to the progress bar (see dispatchNavigationKey)
        if (!wasVisible && !mIsShortsMode && getView() != null) {
            mFocusPlayOnShow = true;
            getView().removeCallbacks(mEndFocusPlayOnShow);
            getView().postDelayed(mEndFocusPlayOnShow, FOCUS_PLAY_ON_SHOW_MS);
            getView().post(this::focusPlayPause);
        }
    }

    private void onFocusChanged(View oldFocus, View newFocus) {
        boolean onProgress = newFocus != null && newFocus.getId() == R.id.playback_progress;

        if (onProgress && mFocusPlayOnShow) {
            mFocusPlayOnShow = false;
            newFocus.post(this::focusPlayPause);
            return;
        }
    }

    private void focusPlayPause() {
        if (isSuggestionsShown()) {
            return;
        }

        View playPause = findPlayPause(getView());

        if (playPause != null) {
            playPause.requestFocus();
        }
    }

    /**
     * Right away, before the controls are drawn: while they're hidden the progress bar usually has the focus already (the row
     * presenter gives it back when they fade out, see PlaybackTransportRowPresenter#onReappear), so nothing moves.
     */
    private void focusProgress() {
        if (isSuggestionsShown()) {
            return;
        }

        View progress = getView() != null ? getView().findViewById(R.id.playback_progress) : null;

        if (progress != null && !progress.hasFocus()) {
            progress.requestFocus();
        }
    }

    private static View findPlayPause(View view) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return null;
        }

        if (Boolean.TRUE.equals(view.getTag(R.id.modern_play_pause))) {
            return view;
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = findPlayPause(group.getChildAt(i));
                if (result != null) {
                    return result;
                }
            }
        }

        return null;
    }

    @Override
    protected int getControlsBackgroundResId() {
        return ModernColorScheme.drawable(requireContext(), R.attr.modernPlayerScrimControls, R.drawable.modern_player_scrim_controls);
    }

    @Override
    protected int getSuggestionsBackgroundResId() {
        return ModernColorScheme.drawable(requireContext(), R.attr.modernPlayerScrimSuggestions, R.drawable.modern_player_scrim_suggestions);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        view.getViewTreeObserver().addOnGlobalLayoutListener(mStyleProgress);
        view.getViewTreeObserver().addOnGlobalFocusChangeListener(mFocusChanged);

        // The player's loading spinner looks like the rest of the interface
        if (view instanceof ViewGroup) {
            ViewGroup root = (ViewGroup) view;
            for (int i = 0; i < root.getChildCount(); i++) {
                if (root.getChildAt(i) instanceof ProgressBar) {
                    ModernSpinner.apply((ProgressBar) root.getChildAt(i));
                }
            }
        }
    }

    // Shorts

    @Override
    public void setVideo(Video video) {
        super.setVideo(video);
        mVideo = video;
        updateShortsMode();
    }

    @Override
    protected void onRenderedFirstFrame() {
        super.onRenderedFirstFrame();

        if (mIsShortsMode) {
            Utils.postDelayed(mPrefetchNextShort, VideoLoaderController.FOCUS_PREFETCH_DWELL_MS);
        }
    }

    /**
     * Shorts are swiped quickly: the next one is loaded while the current one plays.
     */
    private void prefetchNextShort() {
        if (!mIsShortsMode || mVideo == null || mVideo.getGroup() == null || mVideo.getGroup().getVideos() == null
                || !Skins.getTraits().prefetchesFocusedVideo()) {
            return;
        }

        List<Video> videos = mVideo.getGroup().getVideos();
        int index = videos.indexOf(mVideo);

        if (index != -1 && index + 1 < videos.size()) {
            VideoLoaderController.prefetchFocused(videos.get(index + 1));
        }
    }

    @Override
    public void setChannelIcons(List<String> iconUrls) {
        super.setChannelIcons(iconUrls);
        if (mShorts != null) {
            mShorts.setChannelIcons(iconUrls);
        }
    }

    @Override
    public void setButtonState(int buttonId, int buttonState) {
        super.setButtonState(buttonId, buttonState);
        if (mShorts != null && mIsShortsMode) {
            mShorts.refreshActions();
        }
    }

    /**
     * Arrow keys that behave like the reference:<br/>
     * up shows the controls too (the base one only moves the focus), unless up is set to skip to the previous video. The
     * focus lands on the progress bar, the control up leads to, in one press (#166);<br/>
     * down shows them in one press too, with the focus on play/pause (#218), unless it's set to change the speed or the volume
     * or to skip to the next video: the key remapping and the player controller have it then, as in the classic player;<br/>
     * down from the progress bar goes back to play/pause (not to the button that happens to be below the knob).<br/>
     * Only the press: the release goes on to the player like any other. Its controller drops a press while the release of
     * the previous one is missing (see VideoPlayerGlue#isSingleKeyDown), and the release of the up that closes the controls
     * through the top edge comes once they're hidden: consumed here, the next OK only showed the controls again instead of
     * pausing (#78).
     * @return true if consumed
     */
    public boolean dispatchNavigationKey(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN || mIsShortsMode || getView() == null) {
            return false;
        }

        // From the next press on the user moves the focus: only the presenter's own move to the progress bar is taken back,
        // a quick up to the progress bar stays there (#166)
        mFocusPlayOnShow = false;

        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP && !isControlsOverlayVisible()
                && !PlayerTweaksData.instance(getContext()).isQuickSkipVideosAltEnabled() && !isDpadUpNextChapter()) {
            notifyKey(event);
            // Not this class' showControlsOverlay: it moves the focus to play/pause, a frame later
            super.showControlsOverlay(true);
            focusProgress();
            return true;
        }

        // While they're hidden the progress bar has the focus (see focusProgress): moving it to play/pause alone left them hidden
        // until a second press (#218)
        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN && !isControlsOverlayVisible() && !isDpadDownRemapped()) {
            notifyKey(event);
            // Not this class' showControlsOverlay: it moves the focus to play/pause a frame later, this does it before the first
            // frame of the controls
            super.showControlsOverlay(true);
            focusPlayPause();
            return true;
        }

        View focus = getView().findFocus();
        View thumbs = getView().findViewById(R.id.thumbs_row_wrapper);
        boolean inSeek = thumbs != null && thumbs.getVisibility() == View.VISIBLE;

        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN && isControlsOverlayVisible() && focus != null
                && focus.getId() == R.id.playback_progress && !inSeek) {
            notifyKey(event);
            focusPlayPause();
            return true;
        }

        return false;
    }

    /**
     * Down with the controls hidden skips to the next video (see PlayerUIController#handleUpDownSkip), or changes the speed or
     * the volume: only while a video plays, like the key remapping (see KeyTranslator#checkEvent). Paused, it shows the controls.
     */
    private boolean isDpadDownRemapped() {
        int action = GeneralData.instance(getContext()).getDpadUpDownAction();
        boolean isSpeedOrVolume = action == GeneralData.ACTION_SPEED_UP_DOWN || action == GeneralData.ACTION_VOLUME_UP_DOWN;

        return PlayerTweaksData.instance(getContext()).isQuickSkipVideosAltEnabled() || (isSpeedOrVolume && isPlaying());
    }

    /**
     * The player controller still sees the key (e.g. it restarts the controls auto hide timeout).
     */
    private void notifyKey(KeyEvent event) {
        if (mGlue != null) {
            mGlue.onKey(getView(), event.getKeyCode(), event);
        }
    }

    /**
     * The shorts screen places the video itself: the gravity set around dialogs (fit the video next to a panel and back)
     * would move it out of its area.
     */
    @Override
    public void setVideoGravity(int gravity) {
        if (mIsShortsMode) {
            return;
        }

        super.setVideoGravity(gravity);
    }

    /**
     * Shorts screen handles the keys itself (no controls overlay).
     * @return true if consumed
     */
    public boolean dispatchShortsKey(KeyEvent event) {
        if (!mIsShortsMode || mShorts == null) {
            return false;
        }

        if (mShorts.isPanelFocused()) {
            return mShorts.onPanelKey(event);
        }

        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            return false;
        }

        return mShorts.onVideoKey(event);
    }

    @SuppressLint("RtlHardcoded") // The shorts layout is left to right in every language (see modern_shorts_overlay)
    private void updateShortsMode() {
        boolean shorts = mVideo != null && (mVideo.isShorts || mVideo.belongsToShortsGroup());
        View root = getView();

        if (root == null) {
            return;
        }

        if (shorts && mShorts == null) {
            createShortsOverlay((ViewGroup) root);
        }

        mIsShortsMode = shorts;

        View surface = root.findViewById(R.id.surface_root);
        if (surface != null && surface.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) surface.getLayoutParams();
            if (shorts) {
                params.width = getResources().getDimensionPixelSize(R.dimen.modern_shorts_video_width);
                params.height = ViewGroup.LayoutParams.MATCH_PARENT;
                // At the left in every language: the shorts overlay is laid out left to right around it
                params.gravity = Gravity.LEFT | Gravity.TOP;
                params.leftMargin = getResources().getDimensionPixelSize(R.dimen.modern_shorts_video_left);
            } else {
                params.width = ViewGroup.LayoutParams.MATCH_PARENT;
                params.height = ViewGroup.LayoutParams.MATCH_PARENT;
                params.gravity = Gravity.CENTER;
                params.leftMargin = 0;
            }
            surface.setLayoutParams(params);
        }

        centerProgressBar((ViewGroup) root, shorts);

        if (mShorts != null) {
            mShorts.setVisibility(shorts ? View.VISIBLE : View.GONE);
            if (shorts) {
                hideControlsOverlay(false);
                mShorts.bind(mVideo);
                int left = getResources().getDimensionPixelSize(R.dimen.modern_shorts_video_left);
                // Before the first layout the root has no size yet
                int height = root.getHeight() > 0 ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
                mShorts.setVideoRect(left, 0, left + getResources().getDimensionPixelSize(R.dimen.modern_shorts_video_width), height);
            }
        }
    }

    /**
     * The loading spinner is centered on the screen: in shorts it follows the video area instead.
     */
    private void centerProgressBar(ViewGroup root, boolean shorts) {
        int videoCenter = getResources().getDimensionPixelSize(R.dimen.modern_shorts_video_left)
                + getResources().getDimensionPixelSize(R.dimen.modern_shorts_video_width) / 2;
        int width = root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
        float shift = shorts ? videoCenter - width / 2f : 0;

        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child instanceof ProgressBar) {
                child.setTranslationX(shift);
            }
        }
    }

    private void createShortsOverlay(ViewGroup root) {
        mShorts = ModernShortsOverlay.inflate(root);
        mShorts.setListener(new ModernShortsOverlay.Listener() {
            @Override
            public void onShortsAction(int actionId) {
                if (mGlue != null) {
                    mGlue.performAction(actionId);
                }
            }

            @Override
            public void onShortsNext() {
                if (mGlue != null) {
                    mGlue.next();
                }
            }

            @Override
            public void onShortsPrevious() {
                if (mGlue != null) {
                    mGlue.previous();
                }
            }

            @Override
            public void onShortsTogglePlayback() {
                if (mGlue != null) {
                    mGlue.togglePlayback();
                }
            }

            @Override
            public void onShortsMore() {
                if (mVideo != null) {
                    VideoMenuPresenter.instance(getContext()).showMenu(mVideo);
                }
            }

            @Override
            public boolean isShortsActionActive(int actionId) {
                return mGlue != null && mGlue.isActionActive(actionId);
            }

            @Override
            public long getShortsPositionMs() {
                return getPositionMs();
            }

            @Override
            public long getShortsDurationMs() {
                return getDurationMs();
            }

            @Override
            public boolean isShortsPlaying() {
                // Not isPlaying(): false while the next short loads, the play icon is only for a pause
                return getPlayWhenReady();
            }
        });
        // Above the video, below nothing: the controls overlay is not used for shorts
        root.addView(mShorts);
    }

    @Override
    public void onDestroyView() {
        if (getView() != null) {
            getView().getViewTreeObserver().removeOnGlobalLayoutListener(mStyleProgress);
            getView().getViewTreeObserver().removeOnGlobalFocusChangeListener(mFocusChanged);
            getView().removeCallbacks(mEndFocusPlayOnShow);
        }
        Utils.removeCallbacks(mPrefetchNextShort);
        super.onDestroyView();
    }

    private void styleOverlay() {
        View root = getView();

        if (root == null) {
            return;
        }

        styleRowsGrid(root);
        styleDescription(root);
        styleProgress(root);
        placeAdditionalInfo(root);
    }

    /**
     * The corner clock of the fork (global clock and ending time, top end of the screen) is shown over the player: the quality
     * and date info, at the top end of the controls, goes below it rather than under it
     */
    private void placeAdditionalInfo(View root) {
        View info = root.findViewById(R.id.additional_info);
        View corner = root.findViewById(R.id.player_overlay_wrapper);

        if (info == null || corner == null) {
            return;
        }

        float shift = 0;

        if (corner.getVisibility() == View.VISIBLE && corner.getHeight() > 0 && hasVisibleChild(corner)) {
            int[] location = new int[2];
            corner.getLocationOnScreen(location);
            int cornerBottom = location[1] + corner.getHeight();
            info.getLocationOnScreen(location);
            int infoTop = location[1] - Math.round(info.getTranslationY());
            shift = Math.max(0, cornerBottom - infoTop);
        }

        if (info.getTranslationY() != shift) {
            info.setTranslationY(shift);
        }
    }

    private static boolean hasVisibleChild(View view) {
        if (!(view instanceof ViewGroup)) {
            return true;
        }

        ViewGroup group = (ViewGroup) view;

        for (int i = 0; i < group.getChildCount(); i++) {
            if (group.getChildAt(i).getVisibility() == View.VISIBLE) {
                return true;
            }
        }

        return false;
    }

    /**
     * Electric Eel (Oma & Opa): while the rows move (down to the suggestions, along a row) no pictures are decoded: they come a
     * moment after it stops (the moving stuttered over the playing video while they came in)
     */
    private final java.util.Set<RecyclerView> mScrolling = new java.util.HashSet<>();
    private ModernCardPresenter mCardPresenter;
    private final Runnable mResumeImages = () -> {
        if (mScrolling.isEmpty() && getContext() != null) {
            try {
                com.bumptech.glide.Glide.with(requireContext()).resumeRequests();
            } catch (Throwable ignored) {
            }
        }
    };
    private final RecyclerView.OnScrollListener mImagesWhileScrolling = new RecyclerView.OnScrollListener() {
        @Override
        public void onScrollStateChanged(@NonNull RecyclerView rv, int state) {
            if (getContext() == null) return;
            if (state == RecyclerView.SCROLL_STATE_IDLE) {
                mScrolling.remove(rv);
                rv.removeCallbacks(mResumeImages);
                rv.postDelayed(mResumeImages, 150);
            } else {
                mScrolling.add(rv);
                try {
                    com.bumptech.glide.Glide.with(requireContext()).pauseRequests();
                } catch (Throwable ignored) {
                }
            }
        }
    };

    @Override
    public void onPause() {
        super.onPause();
        // (never left paused)
        mScrolling.clear();
        mResumeImages.run();
    }

    /**
     * Controls row starts at the top of the screen, suggestions peek from the bottom.
     */
    private void styleRowsGrid(View root) {
        View view = root.findViewById(R.id.container_list);

        if (!(view instanceof VerticalGridView)) {
            return;
        }

        if (view != mRowsGrid) {
            mRowsGrid = (VerticalGridView) view;
            mRowsGrid.addOnChildViewHolderSelectedListener(mRowSelected);
            mRowsGrid.addOnScrollListener(mImagesWhileScrolling);
            // Electric Eel (Oma & Opa): the suggestions' rows under the controls made (views, cards, their pictures) a while after
            // the video started, not at the first move down to them (only the first time stuttered: then they were there)
            final VerticalGridView g = mRowsGrid;
            g.postDelayed(() -> {
                if (g == mRowsGrid && getContext() != null) {
                    g.setExtraLayoutSpace(getResources().getDisplayMetrics().heightPixels);
                    android.util.Log.i("StallMeter", "rows before: " + g.getWidth() + "x" + g.getHeight() + ", " + g.getChildCount()
                            + " rows laid out, " + (g.getAdapter() != null ? g.getAdapter().getItemCount() : -1) + " in all, shown "
                            + g.isShown());
                    if (g.getWidth() == 0 || g.getHeight() == 0 || !g.isShown()) {
                        // not laid out while the controls are hidden (measured: the rows were made at the first move down): laid
                        // out here once, at the screen's size, so its rows and their cards are there before
                        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                        g.measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY));
                        g.layout(g.getLeft(), g.getTop(), g.getLeft() + dm.widthPixels, g.getTop() + dm.heightPixels);
                    } else {
                        g.requestLayout();
                    }
                    g.post(() -> android.util.Log.i("StallMeter", "rows after: " + g.getChildCount() + " rows laid out"));
                    // the cards themselves made ahead (measured in the emulator: the first move down made a dozen, 10-50 ms each,
                    // in the frames of the move; the second time none, smooth)
                    if (mCardPresenter != null) mCardPresenter.prepare(g, 18);
                }
            }, 2500);
        }

        // The base fragment may restore its own alignment (and the rows their alpha) when the overlay is shown again
        alignRows(mRowsGrid);
        showControlsRow(mRowsGrid.getSelectedPosition());
    }

    @Override
    protected void setVerticalGridViewLayout(VerticalGridView listview) {
        if (listview != null) {
            alignRows(listview);
        }
    }

    /**
     * One window alignment for every row: suggestions sit in the middle of the screen,
     * the controls row reaches the top through its own item alignment (see {@link ModernVideoPlayerGlue}).
     * Nothing changes while scrolling, so the rows move in one smooth step.
     */
    private void alignRows(VerticalGridView grid) {
        int offset = getResources().getDimensionPixelSize(R.dimen.modern_player_suggestions_top);

        if (grid.getWindowAlignment() != BaseGridView.WINDOW_ALIGN_NO_EDGE || grid.getWindowAlignmentOffset() != offset) {
            grid.setWindowAlignment(BaseGridView.WINDOW_ALIGN_NO_EDGE);
            grid.setWindowAlignmentOffsetPercent(BaseGridView.WINDOW_ALIGN_OFFSET_PERCENT_DISABLED);
            grid.setItemAlignmentOffset(0);
            grid.setItemAlignmentOffsetPercent(0);
            grid.setWindowAlignmentOffset(offset);
        }
    }

    /**
     * Like the reference, controls and title make room for the suggestions.
     */
    private void showControlsRow(int selectedPosition) {
        View root = getView();

        if (root == null) {
            return;
        }

        float alpha = selectedPosition <= 0 ? 1f : 0f;

        for (int id : new int[] {R.id.controls_card, R.id.transport_row, R.id.additional_info}) {
            View view = root.findViewById(id);
            // Self-correcting (also called on layout): only start an animation when the target changes
            if (view != null && view.getAlpha() != alpha && !Float.valueOf(alpha).equals(view.getTag(R.id.modern_action_group))) {
                view.setTag(R.id.modern_action_group, alpha);
                view.animate().cancel();
                // (on a layer of its own while it fades: the controls are many views, faded each by each every frame they stuttered
                // the move down to the suggestions over the playing video)
                view.animate().alpha(alpha).setDuration(ModernTheme.ANIM_FAST_MS).withLayer()
                        .withEndAction(() -> view.setTag(R.id.modern_action_group, null));
            }
        }
    }

    /**
     * Title and metadata margins are recomputed by the description presenter on every bind.<br/>
     * Runs after every layout, so it only sets values that stay set. Two of them didn't, and asked for a new layout on every
     * frame, video playing or not (#201):<br/>
     * the title, the metadata line and the body share one LayoutParams (see MaxControlsVideoPlayerGlue.fixThumbOverlapping), so
     * the metadata line's top margin is the title's too: a second one for the title only changed it back and forth;<br/>
     * the title's line spacing isn't touched: the title is a ResizingTextView, which restores its own spacing on every measure. On
     * one line the spacing changes nothing anyway (none after the last line).
     */
    private void styleDescription(View root) {
        View title = root.findViewById(R.id.lb_details_description_title);
        View subtitle = root.findViewById(R.id.lb_details_description_subtitle);

        // The title's top margin too (see above)
        if (subtitle != null) {
            setTopMargin(subtitle, getResources().getDimensionPixelSize(R.dimen.modern_player_meta_top));
        }

        // Title and metadata line (author, views, date and the SmartTube extras: likes, dislikes, comments, subscribers) on one
        // line each, as wide as the row leaves them (ModernTransportRowLayout), the end cut with an ellipsis
        singleLine(title);
        singleLine(subtitle);
    }

    private static void singleLine(View view) {
        if (view instanceof TextView && !(((TextView) view).getTransformationMethod() instanceof SingleLineTransformationMethod)) {
            ((TextView) view).setSingleLine(true);
            ((TextView) view).setEllipsize(TextUtils.TruncateAt.END);
        }
    }

    private static void setTopMargin(View view, int margin) {
        if (view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
            if (params.topMargin != margin) {
                params.topMargin = margin;
                view.setLayoutParams(params);
            }
        }
    }

    /**
     * The progress bar is created by the controls row presenter. Style it once it exists.
     */
    private void styleProgress(View root) {
        View view = root.findViewById(R.id.playback_progress);

        if (!(view instanceof SeekBar) || Boolean.TRUE.equals(view.getTag(R.id.modern_action_group))) {
            return;
        }

        SeekBar seekBar = (SeekBar) view;
        seekBar.setTag(R.id.modern_action_group, Boolean.TRUE);
        seekBar.setBarHeight(getResources().getDimensionPixelSize(R.dimen.modern_player_bar_height));
        seekBar.setActiveBarHeight(getResources().getDimensionPixelSize(R.dimen.modern_player_bar_active_height));
        seekBar.setActiveRadius(getResources().getDimensionPixelSize(R.dimen.modern_player_knob_radius));
        seekBar.setTrackColor(ContextCompat.getColor(requireContext(), R.color.modern_white_30));
        // The played part in the color of the scheme (as the classic player), focused or not: the focus shows as the taller
        // bar and its knob
        int accent = ModernColorScheme.accent(requireContext());
        seekBar.setProgressColor(accent);
        seekBar.setKnobColor(accent);
    }
}
