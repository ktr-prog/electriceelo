package com.liskovsoft.smartyoutubetv2.tv.ui.modern.browse;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.widget.TextViewCompat;
import androidx.fragment.app.Fragment;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.HorizontalGridView;
import androidx.leanback.widget.SinglePresenterSelector;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.BrowseSection;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SettingsGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.ErrorFragmentData;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SearchPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.YTSignInPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.AccountSelectionPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.QuickTogglePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.AccountSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.LanguageSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.BrowseView;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;
import com.liskovsoft.smartyoutubetv2.common.misc.CrashRestorer;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager.AccountChangeListener;
import com.liskovsoft.smartyoutubetv2.common.prefs.AiSListFilterData;
import com.liskovsoft.smartyoutubetv2.common.prefs.ChannelGroupFilterData;
import com.liskovsoft.smartyoutubetv2.common.prefs.CollaborationsData;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.prefs.HideContentData;
import com.liskovsoft.smartyoutubetv2.common.prefs.OldVideosData;
import com.liskovsoft.smartyoutubetv2.common.prefs.OpenedVideosData;
import com.liskovsoft.smartyoutubetv2.common.prefs.StreamedData;
import com.liskovsoft.smartyoutubetv2.common.prefs.WatchLaterData;
import com.liskovsoft.smartyoutubetv2.common.prefs.common.DataChangeBase.OnDataChange;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SplashPresenter;
import com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.presenter.CardHold;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernColorScheme;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernKindToggle;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernRtl;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernSpinner;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernStatePage;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.common.ModernTheme;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.search.ModernVoiceMic;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.search.ModernVoiceSearch;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.widgets.ModernCardPresenter;
import com.liskovsoft.smartyoutubetv2.tv.ui.modern.widgets.ModernNavRail;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.time.DateTimeView;

import java.util.List;

/**
 * Modern main screen: navigation rail, top search bar and the content of the selected section.
 */
public class ModernBrowseFragment extends Fragment implements BrowseView, ModernNavRail.Listener, AccountChangeListener {
    private static final int SECTION_SELECTED_DELAY_MS = 100;
    private final RailModel mRailModel = new RailModel();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private BrowsePresenter mPresenter;
    private ModernNavRail mRail;
    private FrameLayout mContent;
    private View mTopBar;
    private View mProgress;
    private ModernSection mSection;
    private View mErrorView;
    /**
     * Page with a list showing the state of its shown item in place of the videos.
     */
    private ModernSideListView mStateHost;
    private ModernAccountPickerView mAccountPicker;
    private TextView mSearchBox;
    // The Videos/Shorts toggle of Watch later, History and My videos (see updateKindToggle)
    private ImageView mKindToggle;
    private ModernVoiceMic mVoiceMic;
    private ModernVoiceSearch mVoice;
    private final Runnable mUpdateAccount = this::updateAccount;
    // A field: the data classes hold their listeners weakly
    private final OnDataChange mOnQuickToggleChange = this::updateQuickToggle;
    private SinglePresenterSelector mCardPresenter;
    private CrashRestorer mCrashRestorer;
    private int mSectionId = -1;
    private boolean mFocusOnContent;
    private boolean mIsFragmentCreated;
    private boolean mIsLoading;
    private int mPendingItemIndex = -1;
    private Video mPendingItem;
    private final Runnable mOnSectionSelected = this::onSectionSelected;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(null);

        mCrashRestorer = new CrashRestorer(getContext(), savedInstanceState);
        mIsFragmentCreated = true;
        mPresenter = BrowsePresenter.instance(getContext());
        mPresenter.setView(this);
        ModernCardPresenter cardPresenter = new ModernCardPresenter();
        // As the classic screens: the cards bound together show together, with their images (see CardHold)
        cardPresenter.enableImageHold(new CardHold());
        cardPresenter.setOnItemViewLongPressedListener((viewHolder, item) -> {
            if (item instanceof Video) {
                mPresenter.onVideoItemLongClicked((Video) item);
            }
        });
        mCardPresenter = new SinglePresenterSelector(cardPresenter);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        FrameLayout root = new FrameLayout(requireContext()) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && routeKey(event.getKeyCode())) {
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };

        View frame = inflater.inflate(R.layout.modern_browse, root, false);
        root.addView(frame);
        mContent = frame.findViewById(R.id.modern_browse_content);
        mTopBar = frame.findViewById(R.id.modern_browse_top_bar);
        mProgress = frame.findViewById(R.id.modern_browse_progress);
        ModernSpinner.apply((ProgressBar) mProgress);
        ((DateTimeView) mTopBar.findViewById(R.id.modern_top_bar_clock)).showDate(false);
        DateTimeView date = mTopBar.findViewById(R.id.modern_top_bar_date);
        date.showTime(false);
        date.showDate(true);
        updateBadge();

        mRail = new ModernNavRail(requireContext());
        mRail.setListener(this);
        root.addView(mRail);

        // The mic searches by voice, as the remote's voice button does. A device without speech recognition opens the search with
        // the keyboard instead (see ModernSearchFragment), e.g. a Fire TV, whose keyboard takes the remote's mic.
        // While History, Subscriptions, Watch later or My videos is shown, the mic and the box search inside it (#187, #196, #197), as they
        // search inside a playlist on its screen (see ModernChannelUploadsFragment): the same pixels, its results in place of its cards.
        // The remote's search button stays YouTube's. On the Channels page they filter its channels by name (see isChannelsSearch).
        ImageView mic = mTopBar.findViewById(R.id.modern_top_bar_mic);
        mSearchBox = mTopBar.findViewById(R.id.modern_top_bar_search);
        // Listening in the accent of the scheme and throbbing, as the mic of the search screen. The same look otherwise.
        mVoiceMic = new ModernVoiceMic(mic);
        mVoice = new ModernVoiceSearch(requireContext(), new ModernVoiceSearch.Callback() {
            @Override
            public void onListening(boolean listening) {
                mVoiceMic.setListening(listening);

                if (listening) {
                    mSearchBox.setText(R.string.lb_search_bar_hint_speech);
                } else {
                    updateSearchBox();
                }
            }

            @Override
            public void onPartialResult(String text) {
                mSearchBox.setText(text);
            }

            @Override
            public void onResult(String text) {
                if (TextUtils.isEmpty(text)) {
                    return;
                }

                if (isChannelsSearch()) {
                    filterChannels(text);
                } else if (isSectionSearch()) {
                    mPresenter.searchSection(text);
                }
            }

            @Override
            public void onUnavailable() {
                // As the search screen: the keyboard, with its own voice input where it has one
                showSearchKeyboard();
            }
        });
        mic.setOnClickListener(v -> {
            if (isChannelsSearch() || isSectionSearch()) {
                mVoice.start();
            } else {
                SearchPresenter.instance(getContext()).startVoice();
            }
        });
        // Electric Eel offline: in place of the mic, the download button: what the saving of the watched videos does (see VideoBackups).
        // The remote's voice button still searches by voice.
        mic.setImageResource(R.drawable.modern_ic_offline_download);
        mic.setContentDescription("Offline gespeicherte Videos");
        mic.setOnClickListener(v -> com.liskovsoft.smartyoutubetv2.tv.ui.common.OfflineDialog.show(requireActivity()));
        // Electric Eel (Oma & Opa): the download button and the search box white while the remote is on them, their icon and text
        // dark then
        ringWhenFocused(mic, true);
        ringWhenFocused(mSearchBox, false);
        // the search screen puts its box where this one is (see ModernSearchFragment.sStartBoxXY)
        mSearchBox.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (!v.isShown()) return;
            int[] at = new int[2];
            v.getLocationInWindow(at);
            at[0] -= (int) v.getTranslationX();
            at[1] -= (int) v.getTranslationY();
            com.liskovsoft.smartyoutubetv2.tv.ui.modern.search.ModernSearchFragment.sStartBoxXY = at;
        });
        // the download button is gone (see updateSearchGroup): no gap before the search box
        if (mSearchBox.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) mSearchBox.getLayoutParams()).setMarginStart(0);
        }
        // Electric Eel (Oma & Opa): the History's first card "Ganzer Verlauf" opens the whole History as a list (see HistoryDialog)
        com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.sShowHistoryList = () -> {
            if (isAdded() && getActivity() != null) {
                com.liskovsoft.smartyoutubetv2.tv.ui.common.HistoryDialog.show(getActivity());
            }
        };
        com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.sShowOffline = () -> {
            if (isAdded() && getActivity() != null) {
                com.liskovsoft.smartyoutubetv2.tv.ui.common.OfflineDialog.show(getActivity());
            }
        };
        mSearchBox.setTextColor(new android.content.res.ColorStateList(new int[][] {{android.R.attr.state_focused}, {}},
                new int[] {0xFF0F0F0F, 0xE6FFFFFF}));
        androidx.core.widget.ImageViewCompat.setImageTintList(mic, new android.content.res.ColorStateList(
                new int[][] {{android.R.attr.state_focused}, {}}, new int[] {0xFF0F0F0F, 0xE6FFFFFF}));
        mSearchBox.setOnClickListener(v -> {
            com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.handOffToSearch();
            if (isChannelsSearch() || isSectionSearch()) {
                showSearchKeyboard();
            } else {
                SearchPresenter.instance(getContext()).startSearch(null);
            }
        });
        mTopBar.findViewById(R.id.modern_top_bar_language).setOnClickListener(v -> LanguageSettingsPresenter.instance(getContext()).show());
        mTopBar.findViewById(R.id.modern_top_bar_quick_toggle).setOnClickListener(v -> {
            QuickTogglePresenter.instance(getContext()).onClick();
            updateQuickToggle();
        });
        // The quick toggles are changed in the settings and in the panel of the button too
        OldVideosData.instance(getContext()).setOnChange(mOnQuickToggleChange);
        HideContentData.instance(getContext()).setOnChange(mOnQuickToggleChange);
        WatchLaterData.instance(getContext()).setOnChange(mOnQuickToggleChange);
        AiSListFilterData.instance(getContext()).setOnChange(mOnQuickToggleChange);
        StreamedData.instance(getContext()).setOnChange(mOnQuickToggleChange);
        CollaborationsData.instance(getContext()).setOnChange(mOnQuickToggleChange);
        // The watched quick toggle waits for a watched option, some of them are here
        ChannelGroupFilterData.instance(getContext()).setOnChange(mOnQuickToggleChange);
        OpenedVideosData.instance(getContext()).setOnChange(mOnQuickToggleChange);
        mKindToggle = mTopBar.findViewById(R.id.modern_top_bar_kind_toggle);
        // Of the page shown, which the presenter is told of a moment later (see showSection)
        mKindToggle.setOnClickListener(v -> mPresenter.toggleKind(mSectionId));
        TextView backgroundVideo = mTopBar.findViewById(R.id.modern_top_bar_background_video);
        TextViewCompat.setCompoundDrawableTintList(backgroundVideo, ContextCompat.getColorStateList(requireContext(), R.color.modern_search_text));
        backgroundVideo.setOnClickListener(v -> ViewManager.instance(getContext()).startView(PlaybackView.class));

        return root;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        MediaServiceManager.instance().addAccountListener(this);
        updateAccount();

        mPresenter.onViewInitialized();

        mCrashRestorer.restoreHeader((idx, video) -> {
            selectSection(idx, true);
            selectSectionItem(video);
        });
        mCrashRestorer.restorePlayback();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        mCrashRestorer.persistHeaderIndex(outState, mRailModel.indexOf(mSectionId));
        mCrashRestorer.persistVideo(outState, mPresenter.getCurrentVideo());
    }

    @Override
    public void onResume() {
        super.onResume();

        if (!mIsFragmentCreated) {
            mPresenter.onViewResumed();
        }

        mIsFragmentCreated = false;
        updateTopBar();

        // back (e.g. from the player opened over the piece): the menus seen again
        if (getView() != null) {
            getView().animate().cancel();
            getView().setAlpha(1f);
        }
        if (mFullBar != null && !isFullPreview()) {
            mFullBar.animate().cancel();
            mFullBar.setAlpha(0f);
            mHandler.removeCallbacks(mFullBarTick);
        }

        // the title of the piece behind: looked at each second while this screen is shown only
        if (mNowPlaying != null) {
            mHandler.removeCallbacks(mNowPlayingTick);
            mHandler.post(mNowPlayingTick);
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        mHandler.removeCallbacks(mNowPlayingTick);

        if (mVoice != null) {
            mVoice.stop();
        }

        if (!mIsFragmentCreated) {
            mPresenter.onViewPaused();
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        MediaServiceManager.instance().removeAccountListener(this);
        mHandler.removeCallbacksAndMessages(null);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        // The activity of another skin may have taken its place already (see Skins)
        if (!mPresenter.isReplacedView(this)) {
            mPresenter.onViewDestroyed();
        }
    }

    /**
     * @return true if the back key was consumed
     */
    public boolean onBackPressed() {
        if (mAccountPicker != null) {
            hideAccountPicker();
            return true;
        }

        // The results of a search of History or Subscriptions close first, wherever the focus is (see BrowsePresenter.onBack)
        if (mPresenter.onBack()) {
            return true;
        }

        if (mRail != null && !mRail.hasFocus() && mRailModel.size() > 0) {
            mRail.focusSelected();
            return true;
        }

        return false;
    }

    // BrowseView

    @Override
    public void addSection(int index, BrowseSection section) {
        if (section == null) {
            return;
        }

        int existing = mRailModel.indexOf(section.getId());

        if (existing != -1 && (index == -1 || existing == index)) {
            return;
        }

        mRailModel.add(index, section);
        mRail.setModel(mRailModel);
    }

    @Override
    public void removeSection(BrowseSection section) {
        if (section == null) {
            return;
        }

        mRailModel.remove(section.getId());
        mRail.setModel(mRailModel);
    }

    @Override
    public void removeAllSections() {
        mRailModel.clear();
        mRail.setModel(mRailModel);
    }

    @Override
    public void selectSection(int index, boolean focusOnContent) {
        if (index < 0 || mRailModel.size() == 0) {
            return;
        }

        mFocusOnContent = focusOnContent;
        int fixedIndex = index < mRailModel.size() ? index : mRailModel.size() - 1;
        showSection(mRailModel.get(fixedIndex));
    }

    @Override
    public void updateSection(VideoGroup group) {
        // Fast scrolling in the rail: drop late results of a section that isn't shown anymore
        if (group != null && !isShown(group.getSection())) {
            return;
        }

        restoreSection();

        if (mSection != null) {
            boolean wasEmpty = mSection.isEmpty();
            mSection.update(group);
            applyPendingSelection();

            // The first content fades in instead of popping (side list pages fade their parts themselves)
            if (wasEmpty && !mSection.isEmpty() && !(mSection instanceof ModernSideListView)) {
                fadeIn(mSection.getView());
            }
        }
    }

    @Override
    public void updateSection(SettingsGroup group) {
        if (group != null && !isShown(group.getCategory())) {
            return;
        }

        restoreSection();

        if (mSection instanceof ModernSettingsView) {
            ((ModernSettingsView) mSection).update(group);
        }
    }

    @Override
    public void clearSection(BrowseSection section) {
        if (mSection != null && isShown(section)) {
            mSection.clear();
        }
    }

    @Override
    public void selectSectionItem(int index) {
        if (index < 0) {
            return;
        }

        mPendingItemIndex = index;
        mPendingItem = null;
        applyPendingSelection();
    }

    @Override
    public void selectSectionItem(Video item) {
        if (item == null) {
            return;
        }

        mPendingItem = item;
        mPendingItemIndex = -1;
        applyPendingSelection();
    }

    @Override
    public void showError(ErrorFragmentData data) {
        showErrorView(data);
    }

    @Override
    public void showProgressBar(boolean show) {
        mHandler.post(() -> {
            mIsLoading = show;
            applyProgress();
        });
    }

    @Override
    public boolean isProgressBarShowing() {
        return mIsLoading;
    }

    @Override
    public void focusOnContent() {
        if (mErrorView != null) {
            ModernStatePage.focus(mErrorView);
        } else if (mSection != null) {
            mSection.focusContent();
        }
    }

    @Override
    public boolean isEmpty() {
        return mSection == null || mSection.isEmpty();
    }

    @Override
    public void setSectionSearchQuery(@Nullable String query) {
        updateSearchBox();
    }

    @Override
    public void recreateSection(BrowseSection section) {
        // The page shown, made again for its type: it loads it (see showSection)
        if (section != null && section.getId() == mSectionId) {
            showSection(section);
        }
    }

    /**
     * The uploads beside the channels of the Channels page (see ModernSideListView.setShorts)
     */
    @Override
    public void setChannelUploadsKind(boolean isShorts) {
        if (mSection instanceof ModernChannelsView) {
            ((ModernChannelsView) mSection).setShorts(isShorts);
        }
    }

    /**
     * The kind of the grid of the page shown, its videos or its shorts, with its icon: OK shows the other (see BrowsePresenter.toggleKind).
     * Gone on the pages without one: the quick toggle after it sits next to the search box, spaced as the mic and the box.
     */
    @Override
    public void updateKindToggle() {
        if (mKindToggle == null || getContext() == null) {
            return;
        }

        ModernKindToggle.show(mKindToggle, mPresenter.isShortsShown(mSectionId));
        mKindToggle.setVisibility(mPresenter.hasKindToggle(mSectionId) ? View.VISIBLE : View.GONE);
    }

    /**
     * History, Subscriptions, Watch later or My videos is shown and can be searched: the mic and the box search inside it, not YouTube
     * (see BrowsePresenter.searchSection)
     */
    private boolean isSectionSearch() {
        return mPresenter.isSearchable(mSectionId);
    }

    /**
     * The Channels page with its filter on (UI setting, like the field of the classic look): the mic and the box filter its channels
     * by name (see ModernChannelsView), not YouTube
     */
    private boolean isChannelsSearch() {
        return mSection instanceof ModernChannelsView && MainUIData.instance(getContext()).isChannelsFilterEnabled();
    }

    /**
     * The keyboard of the search of the shown page: its channels, History, Subscriptions, Watch later or My videos
     */
    private void showSearchKeyboard() {
        if (isChannelsSearch()) {
            // Empty: all the channels again
            SimpleEditDialog.showSearch(getContext(), getString(R.string.search_box_channels),
                    ((ModernChannelsView) mSection).getFilter(), text -> {
                        filterChannels(text);
                        return true;
                    }, true);
            return;
        }

        SimpleEditDialog.showSearch(getContext(), getString(BrowsePresenter.getSectionSearchName(mSectionId)),
                mPresenter.getSectionSearchQuery(), query -> {
                    if (!TextUtils.isEmpty(query)) {
                        mPresenter.searchSection(query);
                    }
                    return true;
                });
    }

    private void filterChannels(String text) {
        if (isChannelsSearch()) {
            ((ModernChannelsView) mSection).setFilter(text);
            updateSearchBox();
        }
    }

    /**
     * The search group of the top bar. On the Channels page, while its filter is on: the mic and the box filtering the channels, whatever
     * the search button. Hidden on the pages that don't search, its space kept: their title stays where it is (see ModernSideListView).
     * On the Channels page without its filter, its Videos/Shorts toggle alone, on the pixels it has on the other pages: the mic and the
     * box keep their place, the buttons after it are gone (see isKindToggleOnly).
     */
    private void updateSearchGroup() {
        if (mTopBar == null || getContext() == null) {
            return;
        }

        boolean isChannelsSearch = isChannelsSearch();
        boolean isShown = isChannelsSearch || !(mSection instanceof ModernSideListView || mSection instanceof ModernSettingsView);
        boolean isKindToggleOnly = isKindToggleOnly();
        mTopBar.findViewById(R.id.modern_top_bar_search_group).setVisibility(isShown || isKindToggleOnly ? View.VISIBLE : View.INVISIBLE);

        boolean search = isChannelsSearch || MainUIData.instance(getContext()).isTopButtonEnabled(MainUIData.TOP_BUTTON_SEARCH);
        int searchVisibility = !search ? View.GONE : isKindToggleOnly ? View.INVISIBLE : View.VISIBLE;
        // Electric Eel (Oma & Opa): no download button at the top (its list is a card of the History: "Gespeicherte Videos")
        mTopBar.findViewById(R.id.modern_top_bar_mic).setVisibility(View.GONE);
        mTopBar.findViewById(R.id.modern_top_bar_search).setVisibility(searchVisibility);
        updateTopButtons();
    }

    /**
     * The Channels page without its filter (see isChannelsSearch), with the uploads beside the channels: the top bar has its
     * Videos/Shorts toggle alone, as the page has its title there and the box would search YouTube (see BrowsePresenter.hasKindToggle)
     */
    private boolean isKindToggleOnly() {
        return mSection instanceof ModernSideListView && !isChannelsSearch() && mPresenter != null && mPresenter.hasKindToggle(mSectionId);
    }

    /**
     * The buttons after the Videos/Shorts toggle: the language, the quick toggle and the video playing in the background. None with the
     * toggle alone (see isKindToggleOnly).
     */
    private void updateTopButtons() {
        if (mTopBar == null || getContext() == null) {
            return;
        }

        boolean isShown = !isKindToggleOnly();
        mTopBar.findViewById(R.id.modern_top_bar_language).setVisibility(
                isShown && MainUIData.instance(getContext()).isTopButtonEnabled(MainUIData.TOP_BUTTON_CHANGE_LANGUAGE) ? View.VISIBLE : View.GONE);
        updateQuickToggle();

        TextView backgroundVideo = mTopBar.findViewById(R.id.modern_top_bar_background_video);
        PlaybackPresenter playback = PlaybackPresenter.instance(getContext());
        Video video = isShown && playback.isRunningInBackground() ? playback.getVideo() : null;
        backgroundVideo.setVisibility(video != null ? View.VISIBLE : View.GONE);
        backgroundVideo.setText(video != null ? video.getTitle() : null);
    }

    /**
     * The query whose results are shown in place of the cards of History, Subscriptions, Watch later or My videos, Search history, Search
     * subscriptions, Search Watch later or Search My videos before one while the box searches it. The channels' filter, Search channels
     * before one, while the box filters them. Search otherwise. Only the text changes: the box has its width.
     */
    private void updateSearchBox() {
        if (mSearchBox == null) {
            return;
        }

        if (isChannelsSearch()) {
            String filter = ((ModernChannelsView) mSection).getFilter();
            mSearchBox.setText(TextUtils.isEmpty(filter) ? getString(R.string.search_box_channels) : filter);
            return;
        }

        boolean isSectionSearch = isSectionSearch();
        String query = isSectionSearch ? mPresenter.getSectionSearchQuery() : null;

        if (query != null) {
            mSearchBox.setText(query);
        } else if (isSectionSearch) {
            mSearchBox.setText(BrowsePresenter.getSectionSearchName(mSectionId));
        } else {
            mSearchBox.setText(R.string.settings_search);
        }
    }

    @Override
    public void updateBadge() {
        if (getContext() == null || mTopBar == null) {
            return;
        }

        // Started through a bridge app: its icon replaces the logo, like the classic title
        SplashPresenter splashPresenter = SplashPresenter.instance(getContext());
        Drawable bridgeIcon = Utils.getDrawable(getContext(), splashPresenter.getBridgePackageName(), "app_icon");
        ImageView logo = mTopBar.findViewById(R.id.modern_top_bar_logo);

        // Logo of the color scheme, none on the OLED schemes (like the classic interface)
        int logoResId = ModernColorScheme.logo(getContext());

        if (bridgeIcon != null) {
            logo.setImageDrawable(bridgeIcon);
        } else if (logoResId != 0) {
            logo.setImageResource(logoResId);
        }

        logo.setVisibility(bridgeIcon != null || logoResId != 0 ? View.VISIBLE : View.GONE);
        // Electric Eel (Oma & Opa): no (beta) logo; in its place the title of the 30 s piece playing behind (see setupNowPlaying)
        logo.setVisibility(View.GONE);
        setupNowPlaying(logo);
    }

    private com.liskovsoft.smartyoutubetv2.tv.ui.common.TickerView mNowPlaying;
    private String mNowPlayingId;
    private boolean mNowPlayingNoRoom;
    private static final int NOW_PLAYING_END_DP = 28;
    private final Runnable mNowPlayingTick = new Runnable() {
        @Override
        public void run() {
            if (mNowPlaying == null || getContext() == null) {
                return;
            }
            fitNowPlaying();
            String id = com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.currentId();
            if (id != null && !id.equals(mNowPlayingId)) {
                // a new piece: its title fades in where the one before was, running on from where it was (see TickerView)
                mNowPlayingId = id;
                // only its title (the whole card looked for its file and picture on the disk: on the screen's thread, at each piece)
                com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.init(getContext());
                String title = com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.titleFor(getContext(), id);
                mNowPlaying.setTitle("\u266B " + (title != null ? title : ""));
            }
            // (between two pieces the title stays: the next one takes its place)
            // no piece yet (none saved): nothing there to go to with the remote (an empty pill was focused)
            boolean any = mNowPlayingId != null;
            if (mNowPlaying.isFocusable() != any) {
                mNowPlaying.setFocusable(any);
            }
            mHandler.postDelayed(this, 1000);
        }
    };

    /** a pill (or a circle) as the refresh button of the Verbinden page (see ModernStatePage.focusCircle) */
    private void ringWhenFocused(View v, boolean circle) {
        float r = getResources().getDisplayMetrics().density * 100;
        android.graphics.drawable.GradientDrawable on = new android.graphics.drawable.GradientDrawable();
        android.graphics.drawable.GradientDrawable off = new android.graphics.drawable.GradientDrawable();
        for (android.graphics.drawable.GradientDrawable g : new android.graphics.drawable.GradientDrawable[] {on, off}) {
            if (circle) g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            else g.setCornerRadius(r);
        }
        float d = getResources().getDisplayMetrics().density;
        on.setColor(0xFFF1F1F1);
        off.setColor(0x26FFFFFF);
        android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, on);
        bg.addState(new int[] {}, off);
        v.setBackground(bg);
    }

    /** the title keeps to its own place on the right: from past the search box (with a gap) to the screen's edge */
    private boolean mRailOpen;

    // ------------------------------------------------------------------------- the piece behind as the whole video (see BackdropClips)

    private android.widget.LinearLayout mFullBar;
    private android.widget.TextView mFullTime;
    private android.widget.ProgressBar mFullProgress;
    private final Runnable mFullBarTick = new Runnable() {
        @Override
        public void run() {
            long[] st = com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.fullState();
            if (st == null || mFullBar == null) return;
            mFullTime.setText((st[2] == 0 ? "Pause   " : "") + time(st[0]) + " / " + time(st[1]));
            mFullProgress.setMax((int) Math.max(1, st[1] / 1000));
            mFullProgress.setProgress((int) (st[0] / 1000));
            mHandler.postDelayed(this, 500);
        }
    };
    private final Runnable mHideFullBar = () -> {
        // (paused, the bar stays)
        long[] st = com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.fullState();
        if (mFullBar != null && (st == null || st[2] == 1)) mFullBar.animate().alpha(0f).setDuration(300).start();
    };

    private static String time(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    public boolean isFullPreview() {
        return com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.isFull();
    }

    private boolean enterFullPreview() {
        View root = getView();
        if (root == null || getActivity() == null) return false;
        if (!com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.enterFull(this::onFullPreviewEnded)) return false;
        root.animate().cancel();
        root.animate().alpha(0f).setDuration(320).withLayer().start();
        mHandler.removeCallbacks(mNowPlayingTick);
        // a bar at the bottom at each key: the title, where it is, how long
        android.view.ViewGroup content = getActivity().findViewById(android.R.id.content);
        if (mFullBar == null && content != null) {
            float d = getResources().getDisplayMetrics().density;
            mFullBar = new android.widget.LinearLayout(getContext());
            mFullBar.setOrientation(android.widget.LinearLayout.VERTICAL);
            mFullBar.setPadding((int) (48 * d), (int) (24 * d), (int) (48 * d), (int) (28 * d));
            mFullBar.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                    new int[] {0xCC000000, 0x00000000}));
            android.widget.TextView title = new android.widget.TextView(getContext());
            title.setId(View.generateViewId());
            title.setTextColor(0xFFFFFFFF);
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 22);
            title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            title.setTag("title");
            mFullBar.addView(title);
            mFullProgress = new android.widget.ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
            mFullProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
            mFullProgress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x55FFFFFF));
            android.widget.LinearLayout.LayoutParams pp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, (int) (4 * d));
            pp.topMargin = (int) (12 * d);
            mFullBar.addView(mFullProgress, pp);
            mFullTime = new android.widget.TextView(getContext());
            mFullTime.setTextColor(0xCCFFFFFF);
            mFullTime.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
            android.widget.LinearLayout.LayoutParams tp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.topMargin = (int) (8 * d);
            mFullBar.addView(mFullTime, tp);
            content.addView(mFullBar, new android.widget.FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.BOTTOM));
        }
        if (mFullBar != null) {
            String id = com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.currentId();
            com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.init(getContext());
            ((android.widget.TextView) mFullBar.findViewWithTag("title")).setText(id != null
                    ? com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.titleFor(getContext(), id) : "");
            mFullBar.setVisibility(View.VISIBLE);
            mFullBar.setAlpha(0f);
        }
        showFullBar();
        return true;
    }

    private void tryFullPreview(int triesLeft, String id) {
        mHandler.postDelayed(() -> {
            if (getContext() == null || !isResumed()) return;
            if (enterFullPreview()) return;
            if (triesLeft > 1) {
                tryFullPreview(triesLeft - 1, id);
                return;
            }
            // (it never got ready: the player, as before)
            com.liskovsoft.smartyoutubetv2.common.app.models.data.Video video =
                    com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.toVideo(getContext(), id);
            com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter.instance(getContext()).openVideo(video);
        }, 100);
    }

    private void showFullBar() {
        if (mFullBar == null) return;
        mFullBar.animate().cancel();
        mFullBar.animate().alpha(1f).setDuration(200).start();
        mHandler.removeCallbacks(mFullBarTick);
        mHandler.post(mFullBarTick);
        mHandler.removeCallbacks(mHideFullBar);
        mHandler.postDelayed(mHideFullBar, 3000);
    }

    /** keys while the piece is the whole video: OK pause/play, left/right 10 s, back to the menus; true when taken */
    public boolean onFullPreviewKey(android.view.KeyEvent e) {
        if (!isFullPreview()) return false;
        int k = e.getKeyCode();
        if (k == android.view.KeyEvent.KEYCODE_VOLUME_UP || k == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
                || k == android.view.KeyEvent.KEYCODE_VOLUME_MUTE || k == android.view.KeyEvent.KEYCODE_HOME) {
            return false;
        }
        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;
        switch (k) {
            case android.view.KeyEvent.KEYCODE_BACK:
            case android.view.KeyEvent.KEYCODE_ESCAPE:
                com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.leaveFull();
                return true;
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
            case android.view.KeyEvent.KEYCODE_MEDIA_REWIND:
                com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.seekBy(-10_000);
                break;
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
            case android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.seekBy(10_000);
                break;
            case android.view.KeyEvent.KEYCODE_DPAD_CENTER:
            case android.view.KeyEvent.KEYCODE_ENTER:
            case android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case android.view.KeyEvent.KEYCODE_MEDIA_PLAY:
            case android.view.KeyEvent.KEYCODE_MEDIA_PAUSE:
                com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.togglePause();
                break;
            default:
                break;
        }
        showFullBar();
        return true;
    }

    /** back to the menus (a key, the video's end, another screen): they fade in over the piece, which goes on as one */
    private void onFullPreviewEnded() {
        mHandler.removeCallbacks(mFullBarTick);
        mHandler.removeCallbacks(mHideFullBar);
        if (mFullBar != null) mFullBar.animate().alpha(0f).setDuration(250).start();
        View root = getView();
        if (root != null) {
            root.animate().cancel();
            root.animate().alpha(1f).setDuration(320).withLayer().start();
        }
        mHandler.removeCallbacks(mNowPlayingTick);
        mHandler.post(mNowPlayingTick);
    }

    private void fitNowPlaying() {
        if (mNowPlaying == null || mTopBar == null) return;
        View group = mTopBar.findViewById(R.id.modern_top_bar_search_group);
        if (group == null || group.getWidth() == 0 || mTopBar.getWidth() == 0) return;
        float dp = getResources().getDisplayMetrics().density;
        int groupRight = (int) (group.getRight() + group.getTranslationX());
        int endDp = NOW_PLAYING_END_DP;
        if (mNowPlaying.getParent() instanceof ViewGroup) {
            ViewGroup bar = (ViewGroup) mNowPlaying.getParent();
            if (bar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams
                    && ((ViewGroup.MarginLayoutParams) bar.getLayoutParams()).getMarginEnd() != (int) (endDp * dp)) {
                ((ViewGroup.MarginLayoutParams) bar.getLayoutParams()).setMarginEnd((int) (endDp * dp));
                bar.requestLayout();
            }
        }
        int width = mTopBar.getWidth() - groupRight - (int) (endDp * dp) - (int) (32 * dp);
        // in the corner: a small place (up to 160 dp), never into the search box: without room (the sidebar open) it's hidden
        boolean noRoom = mRailOpen || width < (int) (100 * dp);
        if (noRoom != mNowPlayingNoRoom) {
            mNowPlayingNoRoom = noRoom;
            mNowPlaying.animate().cancel();
            mNowPlaying.animate().alpha(noRoom ? 0f : 1f).setDuration(noRoom ? 120 : 200).start();
        }
        if (noRoom) return;
        width = Math.min((int) (160 * dp), width);
        ViewGroup.LayoutParams lp = mNowPlaying.getLayoutParams();
        if (lp != null && lp.width != width) {
            lp.width = width;
            mNowPlaying.setLayoutParams(lp);
        }
    }

    /**
     * Top right: what the 30 s piece behind the start screen is (see BackdropClips). Selected and pressed, it plays on, full screen, in
     * the player, from where the piece is, as if it had been searched.
     */
    private void setupNowPlaying(View logo) {
        if (!(logo.getParent() instanceof ViewGroup)) {
            return;
        }
        mHandler.removeCallbacks(mNowPlayingTick);
        if (mNowPlaying != null && mNowPlaying.getParent() != null) {
            mHandler.post(mNowPlayingTick);
            return;
        }
        // top right, where the logo was (the search box and the download button are in the middle)
        ViewGroup bar = (ViewGroup) logo.getParent();
        com.liskovsoft.smartyoutubetv2.tv.ui.common.TickerView tv = new com.liskovsoft.smartyoutubetv2.tv.ui.common.TickerView(getContext());
        tv.setFocusable(false);     // till a piece plays (see mNowPlayingTick)
        float dp = getResources().getDisplayMetrics().density;
        tv.setTextSizeSp(14);
        // the whole title runs through without stopping (see TickerView)
        tv.setPadding((int) (10 * dp), 0, (int) (6 * dp), 0);
        // no bubble: plain text with a shadow; lit only while the remote is on it
        android.graphics.drawable.GradientDrawable focused = new android.graphics.drawable.GradientDrawable();
        focused.setCornerRadius(20 * dp);
        focused.setColor(0x40FFFFFF);
        android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, focused);
        bg.addState(new int[] {}, new android.graphics.drawable.ColorDrawable(0));
        tv.setBackground(bg);
        tv.setOnClickListener(v -> {
            String id = com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.currentId();
            if (id == null || getContext() == null) {
                return;
            }
            // the piece goes on as the video itself, where it is (nothing stops, nothing loads): the menus fade away over it. Not
            // ready this very moment (between two pieces, its first frame not yet there): tried again for up to 2 s before the player
            if (enterFullPreview()) {
                return;
            }
            if (com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.isRunning()) {
                tryFullPreview(20, id);
                return;
            }
            com.liskovsoft.smartyoutubetv2.common.app.models.data.Video video =
                    com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.toVideo(getContext(), id);
            // (else, as before) the menus fade away over the piece, which comes up to full brightness; then the player opens
            com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.revealForPlayer(320);
            View root = getView();
            Runnable open = () -> {
                if (getContext() == null) return;
                video.pendingPosMs = com.liskovsoft.smartyoutubetv2.tv.ui.common.BackdropClips.currentPositionMs();
                com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter.instance(getContext()).openVideo(video);
            };
            if (root != null) {
                root.animate().alpha(0f).setDuration(320).withEndAction(open).start();
            } else {
                open.run();
            }
        });
        // a fixed width (a long title scrolls); the search box's height, so its text is in the middle of the box's height
        bar.addView(tv, new android.widget.LinearLayout.LayoutParams((int) (160 * dp),
                getResources().getDimensionPixelSize(R.dimen.modern_search_box_height)));
        // further into the corner than the logo was
        if (bar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) bar.getLayoutParams()).setMarginEnd((int) (NOW_PLAYING_END_DP * dp));
            bar.requestLayout();
        }
        mNowPlaying = tv;
        mHandler.post(mNowPlayingTick);
    }

    // Rail

    @Override
    public void onSectionFocused(int sectionId) {
        int index = mRailModel.indexOf(sectionId);

        if (index != -1) {
            showSection(mRailModel.get(index));
        }
    }

    @Override
    public void onSectionClicked(int sectionId) {
        if (sectionId != mSectionId) {
            mFocusOnContent = true;
            onSectionFocused(sectionId);
        } else {
            mPresenter.onSectionFocused(sectionId);
            focusOnContent();
        }
    }

    @Override
    public void onSectionLongPressed(int sectionId) {
        mPresenter.onSectionLongPressed(sectionId);
    }

    @Override
    public void onAccountClicked() {
        MediaServiceManager.instance().loadAccounts(this::showAccountPicker);
    }

    @Override
    public void onAccountLongClicked() {
        AccountSettingsPresenter.instance(getContext()).show();
    }

    @Override
    public void onExpandChanged(float fraction) {
        // Away from the rail: toward the end of the screen
        float shift = ModernRtl.towardEnd(mRail, mRail.getExpandShift() * fraction);
        mContent.setTranslationX(shift);
        // The clock and the logo stay at the end of the screen, only the search group follows the content
        mTopBar.findViewById(R.id.modern_top_bar_search_group).setTranslationX(shift);
        // the title goes as soon as the sidebar begins to open (not once the search box reaches it), back once it's closed
        mRailOpen = fraction > 0.001f;
        fitNowPlaying();
        // Spinner and page states are centered in the page body: they follow the content too
        mProgress.setTranslationX(shift);
    }

    @Override
    public void onAccountChanged(Account account) {
        // give a time to engine to fetch an updated icon url. The fragment's handler: the activity can be gone by then
        // (another account can bring another skin, see Skins)
        mHandler.removeCallbacks(mUpdateAccount);
        mHandler.postDelayed(mUpdateAccount, 1_000);
    }

    // Internal

    private boolean routeKey(int keyCode) {
        // The account picker covers the page: its keys stay in it (see ModernAccountPickerView#focusSearch)
        if (mAccountPicker != null) {
            return false;
        }

        if (keyCode == ModernRtl.endKey(mRail) && mRail.hasFocus()) {
            focusOnContent();
            return true;
        }

        if (keyCode == ModernRtl.startKey(mRail) && !mRail.hasFocus() && isAtStartEdge()) {
            if (mSection instanceof ModernSideListView && ((ModernSideListView) mSection).onStartEdge()) {
                return true;
            }
            return mRail.focusSelected();
        }

        // Down from the top bar of the Channels page: the list of the channels it filters, not the grid below the box
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && mSection instanceof ModernSideListView && mTopBar.hasFocus()) {
            focusOnContent();
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_UP && mContent.hasFocus() && isAtTopEdge()) {
            // The Videos/Shorts toggle without the box before it (e.g. the toggle alone on the Channels page, see isKindToggleOnly).
            // Pages without the top bar (or with the search button off and no toggle) keep the focus where it is.
            View search = mTopBar.findViewById(R.id.modern_top_bar_search);
            if (search.isShown()) {
                search.requestFocus();
            } else if (mKindToggle != null && mKindToggle.isShown()) {
                mKindToggle.requestFocus();
            }
            return true;
        }

        return false;
    }

    /**
     * The start key (Left, Right in a right-to-left language) from the first column (or from the top bar) enters the rail.
     */
    private boolean isAtStartEdge() {
        View focused = getView() != null ? getView().findFocus() : null;

        if (focused == null) {
            return false;
        }

        int startFocus = ModernRtl.startFocus(focused);
        Boolean gridEdge = isAtGridEdge(focused, startFocus);

        if (gridEdge != null) {
            return gridEdge;
        }

        View next = focused.focusSearch(startFocus);
        return next == null || next == focused || isInside(next, mRail);
    }

    /**
     * Up from the first shelf (or grid row) reaches the search bar.
     */
    private boolean isAtTopEdge() {
        View focused = getView() != null ? getView().findFocus() : null;

        if (focused == null) {
            return false;
        }

        Boolean gridEdge = isAtGridEdge(focused, View.FOCUS_UP);

        if (gridEdge != null) {
            return gridEdge;
        }

        View next = focused.focusSearch(View.FOCUS_UP);
        return next == null || next == focused || !isInside(next, mContent);
    }

    /**
     * Edge check by item position, not by geometry: while a row scrolls (or with tiles partially
     * outside the screen) a geometric focus search may wrongly hit the rail or the top bar.
     * @return null when the focus isn't inside a grid
     */
    @Nullable
    private Boolean isAtGridEdge(View focused, int direction) {
        View child = focused;
        ViewParent parent = focused.getParent();

        while (parent instanceof View && parent != mContent) {
            if (parent instanceof BaseGridView) {
                BaseGridView grid = (BaseGridView) parent;
                int position = grid.getChildAdapterPosition(child);

                if (position != RecyclerView.NO_POSITION && grid.getLayoutManager() != null) {
                    boolean horizontal = grid instanceof HorizontalGridView;

                    if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) {
                        if (horizontal) {
                            return position == 0;
                        }
                        if (!isSingleColumn(grid)) {
                            // The first column is at the start: the right in a right-to-left language
                            return ModernRtl.isRtl(grid) ? child.getLeft() >= maxChildLeft(grid) : child.getLeft() <= minChildLeft(grid);
                        }
                    } else if (!horizontal) {
                        View first = grid.getLayoutManager().findViewByPosition(0);
                        return first != null && first.getTop() == child.getTop();
                    }
                }
            }

            child = (View) parent;
            parent = parent.getParent();
        }

        return null;
    }

    private static boolean isSingleColumn(ViewGroup grid) {
        return grid.getChildCount() < 2 || minChildLeft(grid) == maxChildLeft(grid);
    }

    private static int minChildLeft(ViewGroup grid) {
        int left = Integer.MAX_VALUE;
        for (int i = 0; i < grid.getChildCount(); i++) {
            left = Math.min(left, grid.getChildAt(i).getLeft());
        }
        return left;
    }

    private static int maxChildLeft(ViewGroup grid) {
        int left = Integer.MIN_VALUE;
        for (int i = 0; i < grid.getChildCount(); i++) {
            left = Math.max(left, grid.getChildAt(i).getLeft());
        }
        return left;
    }

    private static boolean isInside(View view, View parent) {
        View current = view;

        while (current != null) {
            if (current == parent) {
                return true;
            }
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }

        return false;
    }

    private void showAccountPicker(List<Account> accounts) {
        if (getView() == null) {
            return;
        }

        if (mAccountPicker == null) {
            ViewGroup root = (ViewGroup) getView();
            mAccountPicker = ModernAccountPickerView.inflate(root);
            mAccountPicker.setListener(new ModernAccountPickerView.Listener() {
                @Override
                public void onAccountSelected(@Nullable Account account) {
                    Account selected = MediaServiceManager.instance().getSelectedAccount();
                    AccountSelectionPresenter.instance(getContext()).selectAccount(account);

                    // The top of the sidebar, not the section shown before
                    if (!Helpers.equals(account, selected)) {
                        // The new account's sidebar is its own
                        mPresenter.selectTopSection();
                    } else if (mRailModel.size() > 0 && mRailModel.get(0).getId() != mSectionId) {
                        // The same account: as a click in the rail, the section left keeps its position (shown again,
                        // the top would load again)
                        selectSection(0, true);
                    }

                    hideAccountPicker();
                }

                @Override
                public void onAccountSettings() {
                    AccountSettingsPresenter.instance(getContext()).show();
                }

                @Override
                public void onAddAccount() {
                    hideAccountPicker();
                    YTSignInPresenter.instance(getContext()).start();
                }
            });
            // Below the rail, like the reference
            root.addView(mAccountPicker, root.indexOfChild(mRail));
        }

        mAccountPicker.setAccounts(accounts);
    }

    private void hideAccountPicker() {
        if (mAccountPicker != null) {
            ((ViewGroup) mAccountPicker.getParent()).removeView(mAccountPicker);
            mAccountPicker = null;
            focusOnContent();
        }
    }

    private void showSection(BrowseSection section) {
        if (mAccountPicker != null) {
            ((ViewGroup) mAccountPicker.getParent()).removeView(mAccountPicker);
            mAccountPicker = null;
        }

        mSectionId = section.getId();
        mRail.setSelectedSection(mSectionId);
        // The box of another section isn't the one of History, Subscriptions or the channels: a search listening ends
        if (mVoice != null) {
            mVoice.stop();
        }

        // Electric Eel (Oma & Opa): the page left fades out (as the new one's cards fade in), not gone at once
        fadeOutContent();
        removeErrorView();
        mContent.removeAllViews();
        mSection = createSection(section);

        if (mSection != null) {
            mContent.addView(mSection.getView(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        // Named after the page shown (e.g. Search, Search history or Search channels), with its Videos/Shorts toggle. The clock and the
        // logo stay
        updateSearchBox();
        updateSearchGroup();
        updateKindToggle();

        applyProgress();

        mHandler.removeCallbacks(mOnSectionSelected);
        mHandler.postDelayed(mOnSectionSelected, SECTION_SELECTED_DELAY_MS);
    }

    /**
     * Pages with a side list show the spinner over their grid only, not over the list.
     */
    private void applyProgress() {
        if (mProgress == null) {
            return;
        }

        boolean ownLoading = mSection instanceof ModernSection.LoadingHost;
        mProgress.setVisibility(mIsLoading && !ownLoading ? View.VISIBLE : View.GONE);

        if (ownLoading) {
            ((ModernSection.LoadingHost) mSection).showLoading(mIsLoading);
        }
    }

    private boolean isShown(@Nullable BrowseSection section) {
        return section == null || section.getId() == mSectionId;
    }

    private void onSectionSelected() {
        if (mFocusOnContent) {
            mFocusOnContent = false;
            focusOnContent();
        }

        mPresenter.onSectionFocused(mSectionId);
    }

    private ModernSection createSection(BrowseSection section) {
        Context context = requireContext();

        switch (section.getType()) {
            case BrowseSection.TYPE_ROW:
                return new ModernRowsView(context, mPresenter, mCardPresenter);
            case BrowseSection.TYPE_GRID:
                ModernGridView grid = new ModernGridView(context, mPresenter, mCardPresenter);
                grid.setMessage(section.getMessage());
                return grid;
            case BrowseSection.TYPE_MULTI_GRID:
                if (section.getId() == MediaGroup.TYPE_CHANNEL_UPLOADS) {
                    ModernChannelsView channels = new ModernChannelsView(context, section.getTitle(), mPresenter, mCardPresenter);
                    // Its uploads of the kind of its Videos/Shorts toggle (see setChannelUploadsKind)
                    channels.setShorts(mPresenter.isShortsShown(section.getId()));
                    return channels;
                }
                return new ModernGridView(context, mPresenter, mCardPresenter);
            case BrowseSection.TYPE_SHORTS_GRID:
                ModernGridView shorts = new ModernGridView(context, mPresenter, mCardPresenter);
                shorts.setShorts(true);
                return shorts;
            case BrowseSection.TYPE_SETTINGS_GRID:
                return new ModernSettingsView(context, section.getTitle());
            case BrowseSection.TYPE_ERROR:
                mHandler.post(() -> showErrorView((ErrorFragmentData) section.getData()));
                return null;
        }

        return null;
    }

    private void applyPendingSelection() {
        if (mSection == null || mSection.isEmpty()) {
            return;
        }

        if (mPendingItemIndex != -1) {
            mSection.setPosition(mPendingItemIndex);
            mPendingItemIndex = -1;
        }

        if (mPendingItem != null) {
            mSection.selectItem(mPendingItem);
            mPendingItem = null;
        }
    }

    private void showErrorView(ErrorFragmentData data) {
        if (data == null || getContext() == null) {
            return;
        }

        boolean hadFocus = mContent.hasFocus();
        // the same page again with something new (e.g. the Verbinden page's code come): in place, not faded in anew (it blinked)
        boolean replacing = mErrorView != null && mErrorView.getAlpha() > 0.99f;
        removeErrorView();

        // Page with a list (channels): the state of the shown item takes the place of the videos only
        if (mSection instanceof ModernSideListView && ((ModernSideListView) mSection).isColumnShown()) {
            mStateHost = (ModernSideListView) mSection;
            mStateHost.showState(ModernStatePage.create(getContext(), mStateHost, data, mStateHost::reloadShown));
            return;
        }

        if (mSection != null) {
            mSection.getView().setVisibility(View.GONE);
        }

        mErrorView = ModernStatePage.create(getContext(), mContent, data, () -> mPresenter.refresh());
        mErrorView.setAlpha(replacing ? 1f : 0f);
        mContent.addView(mErrorView);
        if (!replacing) {
            mErrorView.animate().alpha(1).setDuration(200).setInterpolator(ModernTheme.fadeInterpolator()).withLayer();
        }

        // Electric Eel (Oma & Opa): the first page at the start (Verbinden): its button takes the focus (not the download button,
        // the first in the window), so left goes to the sidebar from the start
        View focused = getView() != null ? getView().findFocus() : null;
        boolean nothingChosen = !mPageFocusedOnce && (focused == null || (mTopBar != null && isInside(focused, mTopBar)));
        if ((hadFocus || nothingChosen) && ModernStatePage.focus(mErrorView)) {
            mPageFocusedOnce = true;
        }
    }

    private boolean mPageFocusedOnce;
    private long mSectionShownAt;

    /** the pages shown now go on the content's overlay (drawn where they are, no focus, no layout) and fade out there */
    private void fadeOutContent() {
        long now = android.os.SystemClock.uptimeMillis();
        long shownFor = now - mSectionShownAt;
        mSectionShownAt = now;
        // not a page only just shown (the start of the app goes through a few, and a quick run down the sidebar): it simply goes
        if (mContent == null || !mContent.isAttachedToWindow() || mContent.getChildCount() == 0 || shownFor < 700) {
            return;
        }
        android.view.ViewGroupOverlay overlay = mContent.getOverlay();
        for (int i = mContent.getChildCount() - 1; i >= 0; i--) {
            View child = mContent.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getAlpha() == 0f) {
                continue;
            }
            child.animate().cancel();
            overlay.add(child);        // (taken from the content)
            // drawn once into a layer and faded as a picture (a page of cards redrawn at each step stuttered)
            child.animate().alpha(0f).setDuration(150).setInterpolator(ModernTheme.fadeInterpolator()).withLayer()
                    .withEndAction(() -> overlay.remove(child)).start();
        }
    }

    private static void fadeIn(View view) {
        view.animate().cancel();
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(ModernTheme.ANIM_FAST_MS).setInterpolator(ModernTheme.fadeInterpolator());
    }

    private void restoreSection() {
        if (mStateHost != null) {
            removeErrorView();
        }

        if (mErrorView != null) {
            removeErrorView();
            if (mSection != null) {
                mSection.getView().setVisibility(View.VISIBLE);
            }
        }
    }

    private void removeErrorView() {
        if (mStateHost != null) {
            mStateHost.clearState();
            mStateHost = null;
        }

        if (mErrorView != null) {
            mContent.removeView(mErrorView);
            mErrorView = null;
        }
    }

    /**
     * Same options as the classic title bar: top buttons (search, language, account),
     * the global clock and the way back to a video playing in the background.
     */
    private void updateTopBar() {
        if (mTopBar == null || getContext() == null) {
            return;
        }

        MainUIData mainUIData = MainUIData.instance(getContext());
        // The channels filter may have been switched in the settings. The language, the quick toggle and the video playing in the
        // background too (see updateTopButtons).
        updateSearchGroup();
        updateSearchBox();
        // As the classic title bar: not in Child mode, the account is set by the parent
        mRail.setAccountVisible(!isChildMode() && mainUIData.isTopButtonEnabled(MainUIData.TOP_BUTTON_BROWSE_ACCOUNTS));

        int clock = GeneralData.instance(getContext()).isGlobalClockEnabled() ? View.VISIBLE : View.GONE;
        mTopBar.findViewById(R.id.modern_top_bar_clock).setVisibility(clock);
        mTopBar.findViewById(R.id.modern_top_bar_date).setVisibility(clock);
    }

    private boolean isChildMode() {
        return GeneralData.instance(getContext()).isChildModeEnabled();
    }

    /**
     * As the classic title bar (see NavigateTitleView): shown while a filter has its quick toggle on, not in Child mode.
     * The same button and icon in all the states, the three lines of the quick toggles: with a single filter it toggles it, its state
     * read aloud; else it opens the panel with them all.
     */
    private void updateQuickToggle() {
        if (mTopBar == null || getContext() == null) {
            return;
        }

        ImageView button = mTopBar.findViewById(R.id.modern_top_bar_quick_toggle);
        QuickTogglePresenter presenter = QuickTogglePresenter.instance(getContext());
        // Not with the Videos/Shorts toggle alone (see isKindToggleOnly)
        boolean isShown = !isChildMode() && presenter.isEnabled() && !isKindToggleOnly();

        if (!isShown && button.hasFocus()) {
            focusOnContent();
        }

        button.setVisibility(isShown ? View.VISIBLE : View.GONE);

        if (!isShown) {
            return;
        }

        int toggle = presenter.getSingleToggle();
        button.setImageResource(R.drawable.browse_title_quick_toggles);
        button.setContentDescription(toggle == -1 ? getString(R.string.quick_toggles) : presenter.getState(toggle));
    }

    private void updateAccount() {
        if (mRail == null || getActivity() == null || getActivity().isFinishing() || getActivity().isDestroyed()) {
            return;
        }

        Account current = MediaServiceManager.instance().getSelectedAccount();

        if (current != null) {
            mRail.setAccount(current.getName() != null ? current.getName() : current.getEmail(), current.getAvatarImageUrl());
        } else {
            mRail.setAccount(getString(R.string.dialog_add_account), null);
        }
    }
}
