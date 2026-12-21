package com.liskovsoft.smartyoutubetv2.common.app.presenters;

import android.annotation.SuppressLint;
import android.content.Context;
import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.MediaServiceSearchTagProvider;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.vineyard.Tag;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.VideoActionPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter.VideoMenuCallback;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.interfaces.VideoGroupPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.SearchView;
import com.liskovsoft.smartyoutubetv2.common.misc.BrowseProcessorManager;
import com.liskovsoft.smartyoutubetv2.common.misc.HiddenVideoResolver;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.AccountsData;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;
import com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog;
import io.reactivex.disposables.Disposable;

import java.util.ArrayList;
import java.util.List;

public class SearchPresenter extends BasePresenter<SearchView> implements VideoGroupPresenter {
    private static final String TAG = SearchPresenter.class.getSimpleName();
    @SuppressLint("StaticFieldLeak")
    private static SearchPresenter sInstance;
    private final BrowseProcessorManager mBrowseProcessor;
    private Disposable mScrollAction;
    // Loads a row's next page before it's needed. Apart, so it never holds up the one the user waits for.
    private Disposable mPreloadAction;
    private Disposable mLoadAction;
    private String mSearchText;
    private boolean mIsVoice;
    private boolean mStartPlay;
    private int mUploadDateOptions;
    private int mDurationOptions;
    private int mTypeOptions;
    private int mFeatureOptions;
    private int mSortingOptions;
    private Video mCurrentVideo;

    private SearchPresenter(Context context) {
        super(context);
        mBrowseProcessor = new BrowseProcessorManager(getContext(), this::syncItem);
    }

    /**
     * The cards shown again get their DeArrow and unlocalized titles too: the ones that have them aren't asked again
     */
    @Override
    public void onFiltersApplied(List<VideoGroup> groups) {
        for (VideoGroup group : groups) {
            mBrowseProcessor.process(group);
        }
    }

    public static SearchPresenter instance(Context context) {
        if (sInstance == null) {
            sInstance = new SearchPresenter(context);
        }

        sInstance.setContext(context);

        return sInstance;
    }

    @Override
    public void onViewInitialized() {
        super.onViewInitialized();

        if (!AccountsData.instance(getContext()).isPasswordAccepted()) {
            getView().finishReally();
            return;
        }

        getView().setTagsProvider(new MediaServiceSearchTagProvider(getSearchData().isSearchHistoryDisabled()));
        // A new view of the same search (e.g. the skin switched) shows the filters still set
        getView().setSearchOptionsActive(hasSearchOptions());

        startSearchInt();
    }

    @Override
    public void onViewDestroyed() {
        super.onViewDestroyed();
        disposeActions();
    }

    @Override
    public void onFinish() {
        super.onFinish();

        mSearchText = null;
        mTypedQuery = null;
        mTypedSearched = null;
        mUploadDateOptions = 0;
        mDurationOptions = 0;
        mTypeOptions = 0;
        mFeatureOptions = 0;
        mSortingOptions = 0;
        mIsVoice = false;
    }

    @Override
    public void onVideoItemSelected(Video item) {
        mCurrentVideo = item;
    }

    @Override
    public void onVideoItemClicked(Video item) {
        if (getView() == null) {
            return;
        }

        VideoActionPresenter.instance(getContext()).apply(item);
    }

    @Override
    public void onVideoItemLongClicked(Video item) {
        if (getView() == null) {
            return;
        }

        VideoMenuPresenter.instance(getContext()).showMenu(item, (videoItem, action) -> {
            // Removed too, as in Browse: e.g. its channel blocked, or a word of its title hidden
            if (action == VideoMenuCallback.ACTION_REMOVE || action == VideoMenuCallback.ACTION_HIDE) {
                removeItem(videoItem);
            }
        });
    }

    public void onTagLongClicked(Tag item) {
        if (getView() == null) {
            return;
        }

        AppDialogPresenter settingsPresenter = AppDialogPresenter.instance(getContext());

        appendEditSearchTagButton(settingsPresenter, item);
        appendRemoveSearchTagButton(settingsPresenter, item);
        appendClearSearchHistoryButton(settingsPresenter);

        settingsPresenter.showDialog(getContext().getString(R.string.settings_search));
    }

    /**
     * The entry stays as it is: the edited text is searched as a tap on an entry searches, so it's added to the history as a new
     * search
     */
    private void appendEditSearchTagButton(AppDialogPresenter settingsPresenter, Tag item) {
        settingsPresenter.appendSingleButton(UiOptionItem.from(getContext().getString(R.string.edit_search), option -> {
            settingsPresenter.closeDialog();
            SimpleEditDialog.showSearch(getContext(), getContext().getString(R.string.edit_search), item.tag, searchText -> {
                if (getView() != null) {
                    getView().startSearch(searchText);
                }

                return true;
            });
        }));
    }

    private void appendRemoveSearchTagButton(AppDialogPresenter settingsPresenter, Tag item) {
        settingsPresenter.appendSingleButton(UiOptionItem.from(getContext().getString(R.string.remove_from_search_history), option -> {
            MediaServiceManager.instance().removeSearchTag(item.tag);
            getView().removeSearchTag(item);
            settingsPresenter.closeDialog();
        }));
    }

    private void appendClearSearchHistoryButton(AppDialogPresenter settingsPresenter) {
        settingsPresenter.appendSingleButton(UiOptionItem.from(getContext().getString(R.string.clear_search_history), option -> {
            AppDialogUtil.showConfirmationDialog(
                    getContext(),
                    getContext().getString(R.string.clear_search_history),
                    () -> {
                        MediaServiceManager.instance().clearSearchHistory();
                        getView().clearSearchTags();
                        settingsPresenter.closeDialog();
                    });
        }));
    }

    @Override
    public boolean hasPendingActions() {
        return RxHelper.isAnyActionRunning(mLoadAction, mScrollAction);
    }

    public void onSearch(String searchText) {
        // Restore the search in case the view unloaded from the memory
        mSearchText = searchText;

        if (getView() == null) {
            Log.e(TAG, "Search view has been unloaded from the memory. Low RAM?");
            startSearch(searchText);
            return;
        }

        loadSearchResult(searchText);
    }

    private int mSearchGen;
    private String mNetRetried;

    /**
     * Electric Eel (Oma & Opa): YouTube asked as its web page asks (see VideoBackups.webSearch), at the same time as the app's own
     * search: its videos shown if they come first; neither brings any: a short note why (it was silent before)
     */
    private void webSearch(String searchText, int gen, boolean[] st) {
        if (searchText == null || searchText.trim().isEmpty() || getContext() == null) return;
        android.content.Context context = getContext();
        new Thread(() -> {
            java.util.List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> found =
                    com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.webSearch(context, searchText);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (getView() == null || gen != mSearchGen) return;
                if (found != null && !found.isEmpty()) {
                    if (st[0]) return;          // the app's own are there already
                    st[1] = true;
                    VideoGroup group = VideoGroup.from(found);
                    group.setTitle("Ergebnisse");
                    getView().showProgressBar(false);
                    getView().updateSearch(group);
                } else {
                    st[3] = true;
                    if (!st[0] && st[2]) nothingFound(searchText);
                }
            });
        }, "web-search").start();
    }

    private void nothingFound(String searchText) {
        if (getContext() == null) return;
        String why = com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.sWebSearchError;
        com.liskovsoft.sharedutils.helpers.MessageHelpers.showMessage(getContext(),
                "YouTube-Suche hat nichts geliefert" + (why != null ? " (" + why + ")" : ""));
    }

    private void loadSearchResult(String searchText) {
        Log.d(TAG, "Start search for '%s'", searchText);

        disposeActions();
        getView().showProgressBar(true);

        ContentService contentService = getContentService();

        getView().clearSearch();

        // Electric Eel (Oma & Opa): the saved videos that match come first, and they are found without a line too
        java.util.List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> offline =
                com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.search(getContext(), searchText);
        if (!offline.isEmpty()) {
            VideoGroup offlineGroup = VideoGroup.from(offline);
            offlineGroup.setTitle("Offline gespeichert");
            getView().updateSearch(offlineGroup);
        }
        final boolean[] anyResult = {!offline.isEmpty()};
        // Electric Eel (Oma & Opa): two ways at once, the first to bring videos shown (the app's own one was slow or refused):
        // [0] the app's results shown, [1] the web search's shown, [2] the app's search over, [3] the web search over without videos
        final boolean[] st = new boolean[4];
        final int gen = ++mSearchGen;
        webSearch(searchText, gen, st);

        // Electric Eel (Oma & Opa): the results as they come (not after the hidden-video lookups for each of them: they waited)
        mLoadAction = contentService.getSearchObserve(searchText,
                mUploadDateOptions | mDurationOptions | mTypeOptions | mFeatureOptions | mSortingOptions)
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(
                        mediaGroups -> {
                            Log.d(TAG, "Receiving results for '%s'", searchText);
                            if (st[1]) return;          // the web search's are there already
                            for (MediaGroup mediaGroup : mediaGroups) {
                                VideoGroup group = VideoGroup.from(mediaGroup);
                                if (withoutPlaylists(group)) continue;
                                anyResult[0] = true;
                                st[0] = true;
                                startPlayFirstVideo(group);
                                getView().updateSearch(group);
                                mBrowseProcessor.process(group);
                            }
                        },
                        error -> {
                            // Electric Eel (Oma & Opa): no message (it came often while the search then worked after all)
                            Log.e(TAG, "loadSearchData error: %s", error.getMessage());
                            if (getView() != null) {
                                getView().showProgressBar(false);
                            }
                            st[2] = true;
                            // the line not up yet (the TV just woke: "UnknownHostException"): the same search once more, a moment later
                            if (!st[0] && !st[1] && com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.isNetDown(error)
                                    && searchText != null && !searchText.equals(mNetRetried)) {
                                mNetRetried = searchText;
                                com.liskovsoft.smartyoutubetv2.common.utils.Utils.postDelayed(() -> {
                                    if (getView() != null && gen == mSearchGen) loadSearchResult(searchText);
                                }, 1200);
                                return;
                            }
                            if (!st[0] && !st[1] && st[3]) nothingFound(searchText);
                        },
                        () -> {
                            if (getView() != null) {
                                getView().showProgressBar(false);
                            }
                            st[2] = true;
                            if (!st[0] && !st[1] && st[3]) nothingFound(searchText);
                        }
                );
    }

    private void continueGroup(VideoGroup group) {
        continueGroup(group, true);
    }

    /**
     * Electric Eel (Oma & Opa): playlists and shorts left out of the results, mixes kept (their list begins with "RD", or a mix by its
     * look).
     * @return true when nothing is left of the row
     */
    private static boolean withoutPlaylists(VideoGroup group) {
        if (group == null || group.getVideos() == null) return true;
        java.util.Iterator<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> it = group.getVideos().iterator();
        while (it.hasNext()) {
            com.liskovsoft.smartyoutubetv2.common.app.models.data.Video v = it.next();
            boolean playlist = v.itemType == com.liskovsoft.mediaserviceinterfaces.data.MediaItem.TYPE_PLAYLIST
                    || (v.videoId == null && v.playlistId != null);
            boolean mix = (v.playlistId != null && v.playlistId.startsWith("RD")) || v.isMix();
            if ((playlist && !mix) || v.isShorts) {
                it.remove();        // (shorts too)
            }
        }
        return group.getVideos().isEmpty();
    }

    private void continueGroup(VideoGroup group, boolean showLoading) {
        if (RxHelper.isAnyActionRunning(showLoading ? mScrollAction : mPreloadAction)) {
            return;
        }

        if (getView() == null) {
            return;
        }

        Log.d(TAG, "continueGroup: start continue group: " + group.getTitle());

        if (showLoading) {
            getView().showProgressBar(true);
        }

        MediaGroup mediaGroup = group.getMediaGroup();

        ContentService contentService = getContentService();

        Disposable action = HiddenVideoResolver.resolveGroup(getContext(), contentService.continueGroupObserve(mediaGroup), group.getSection())
                .subscribe(
                        continueMediaGroup -> {
                            VideoGroup newGroup = VideoGroup.from(group, continueMediaGroup);
                            if (withoutPlaylists(newGroup)) return;
                            getView().updateSearch(newGroup);
                            mBrowseProcessor.process(newGroup);
                        },
                        error -> {
                            Log.e(TAG, "continueGroup error: %s", error.getMessage());
                            if (showLoading && getView() != null) {
                                getView().showProgressBar(false);
                            }
                        },
                        () -> {
                            if (showLoading && getView() != null) {
                                getView().showProgressBar(false);
                            }
                        }
                );

        if (showLoading) {
            mScrollAction = action;
        } else {
            mPreloadAction = action;
        }
    }

    @Override
    public void onScrollEnd(Video item) {
        if (item == null) {
            Log.e(TAG, "Can't scroll. Video is null.");
            return;
        }

        if (item.getGroup() == null) {
            Log.e(TAG, "Can't scroll. Video group is null.");
            return;
        }

        VideoGroup group = item.getGroup();

        Log.d(TAG, "onScrollEnd: Group title: " + group.getTitle());

        continueGroup(group);
    }

    @Override
    public void onScrollNearEnd(Video item) {
        if (item == null || item.getGroup() == null) {
            Log.e(TAG, "Can't scroll. Video or its group is null.");
            return;
        }

        continueGroup(item.getGroup(), false);
    }

    public void startVoice() {
        startSearch(null, true, false);
    }

    public void startSearch(String searchText) {
        startSearch(searchText, false, false);
    }

    public void startPlay(String searchText) {
        startSearch(searchText, false, true);
    }

    public Video getCurrentVideo() {
        return mCurrentVideo;
    }

    private void startSearch(String searchText, boolean isVoice, boolean startPlay) {
        mSearchText = searchText;
        mIsVoice = isVoice;
        mStartPlay = startPlay;

        getViewManager().startView(SearchView.class);
        startSearchInt();
    }

    private void startSearchInt() {
        if (getView() == null) {
            return;
        }

        // Electric Eel (Oma & Opa): no voice search
        // what was typed the last time forgotten: the same words typed again are searched again (they weren't: "already searched",
        // nothing came till a suggestion was pressed)
        com.liskovsoft.smartyoutubetv2.common.utils.Utils.removeCallbacks(mTypedSearch);
        mTypedQuery = null;
        mTypedSearched = null;
        com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.warmUpNames();
        getView().startSearch(mSearchText);

        // and before anything is searched: all saved videos, the ones played most first
        if (mSearchText == null || mSearchText.isEmpty()) {
            com.liskovsoft.smartyoutubetv2.common.utils.Utils.postDelayed(mShowOfflineAll, 300);
        }
    }

    // Electric Eel (Oma & Opa): the search goes on while typing
    private String mTypedQuery;
    private String mTypedSearched;
    private final Runnable mTypedSearch = () -> {
        if (getView() == null || mTypedQuery == null || mTypedQuery.length() < 3 || mTypedQuery.equals(mTypedSearched)) {
            return;
        }
        mTypedSearched = mTypedQuery;
        mSearchText = mTypedQuery;
        loadSearchResult(mTypedQuery);
    };

    /**
     * Each key typed: the saved videos that match jump to the front right away; from 3 letters, a moment after the last key (or at a
     * space), YouTube is searched too (below them).
     */
    public void onSearchTyping(String query) {
        if (getView() == null) {
            return;
        }
        com.liskovsoft.smartyoutubetv2.common.utils.Utils.removeCallbacks(mTypedSearch);
        com.liskovsoft.smartyoutubetv2.common.utils.Utils.removeCallbacks(mShowOfflineAll);
        String q = query != null ? query.trim() : "";
        if (q.equals(mTypedQuery) && !(query != null && query.endsWith(" "))) {
            return;
        }
        mTypedQuery = q;
        if (q.isEmpty()) {
            mTypedSearched = null;
            disposeActions();
            getView().clearSearch();
            mShowOfflineAll.run();
            return;
        }
        java.util.List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> offline =
                com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.search(getContext(), q);
        if (!q.equals(mTypedSearched)) {
            disposeActions();
            getView().clearSearch();
            if (!offline.isEmpty()) {
                VideoGroup offlineGroup = VideoGroup.from(offline);
                offlineGroup.setTitle("Offline gespeichert");
                getView().updateSearch(offlineGroup);
            }
        }
        // from 3 letters on YouTube is searched alongside, a moment after the last key (not for each key while typing on)
        com.liskovsoft.smartyoutubetv2.common.utils.Utils.postDelayed(mTypedSearch, query.endsWith(" ") ? 0 : 180);     // (quicker: was 450)
    }

    private final Runnable mShowOfflineAll = () -> {
        if (getView() == null) {
            return;
        }
        String text = getView().getSearchText();
        if (text != null && !text.isEmpty()) {
            return;
        }
        java.util.List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> all =
                com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.offlineVideos(getContext());
        if (!all.isEmpty()) {
            getView().clearSearch();
            VideoGroup offlineGroup = VideoGroup.from(all);
            offlineGroup.setTitle("Offline gespeichert");
            getView().updateSearch(offlineGroup);
        }
    };

    public void onSearchSettingsClicked() {
        if (getView() == null) {
            return;
        }

        showSettingsDialog();
    }

    public void disposeActions() {
        RxHelper.disposeActions(mLoadAction, mScrollAction, mPreloadAction);
        if (getView() != null) {
            getView().showProgressBar(false);
        }
        if (getSearchData().isSearchHistoryDisabled()) {
            MediaServiceManager.instance().clearSearchHistory();
        }
        mBrowseProcessor.dispose();
    }

    private void showSettingsDialog() {
        AppDialogPresenter settingsPresenter = AppDialogPresenter.instance(getContext());

        appendFilterByDateCategory(settingsPresenter);
        appendFilterByDurationCategory(settingsPresenter);
        appendFilterByTypeCategory(settingsPresenter);
        appendFilterByFeatureCategory(settingsPresenter);
        appendSortByCategory(settingsPresenter);

        settingsPresenter.showDialog(getContext().getString(R.string.settings_search));
    }

    private void appendFilterByDateCategory(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (int[] pair : new int[][] {
                {R.string.upload_date_any, 0},
                {R.string.upload_date_last_hour, SearchOptions.UPLOAD_DATE_LAST_HOUR},
                {R.string.upload_date_today, SearchOptions.UPLOAD_DATE_TODAY},
                {R.string.upload_date_this_week, SearchOptions.UPLOAD_DATE_THIS_WEEK},
                {R.string.upload_date_this_month, SearchOptions.UPLOAD_DATE_THIS_MONTH},
                {R.string.upload_date_this_year, SearchOptions.UPLOAD_DATE_THIS_YEAR}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]),
                    optionItem -> {
                        mUploadDateOptions = pair[1];
                        onSearchOptionsChanged();
                    },
                    mUploadDateOptions == pair[1]));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.upload_date), options);
    }

    private void appendFilterByDurationCategory(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (int[] pair : new int[][] {
                {R.string.video_duration_any, 0},
                {R.string.video_duration_under_4, SearchOptions.DURATION_UNDER_4},
                {R.string.video_duration_between_4_20, SearchOptions.DURATION_BETWEEN_4_20},
                {R.string.video_duration_over_20, SearchOptions.DURATION_OVER_20}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]),
                    optionItem -> {
                        mDurationOptions = pair[1];
                        onSearchOptionsChanged();
                    },
                    mDurationOptions == pair[1]));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.video_duration), options);
    }

    private void appendFilterByTypeCategory(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (int[] pair : new int[][] {
                {R.string.content_type_any, 0},
                {R.string.content_type_video, SearchOptions.TYPE_VIDEO},
                {R.string.content_type_channel, SearchOptions.TYPE_CHANNEL},
                {R.string.content_type_playlist, SearchOptions.TYPE_PLAYLIST},
                {R.string.content_type_movie, SearchOptions.TYPE_MOVIE}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]),
                    optionItem -> {
                        mTypeOptions = pair[1];
                        onSearchOptionsChanged();
                    },
                    mTypeOptions == pair[1]));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.content_type), options);
    }

    private void appendFilterByFeatureCategory(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (int[] pair : new int[][] {
                {R.string.video_feature_live, SearchOptions.FEATURE_LIVE},
                {R.string.video_feature_4k, SearchOptions.FEATURE_4K},
                {R.string.video_feature_hdr, SearchOptions.FEATURE_HDR}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]),
                    optionItem -> {
                        mFeatureOptions = optionItem.isSelected() ? mFeatureOptions | pair[1] : mFeatureOptions & ~pair[1];
                        onSearchOptionsChanged();
                    },
                    (mFeatureOptions & pair[1]) == pair[1]));
        }

        settingsPresenter.appendCheckedCategory(getContext().getString(R.string.video_features), options);
    }

    private void appendSortByCategory(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        // No upload date or rating: YouTube ignores both since its January 2026 filter change (the results come in the
        // relevance order), and the results don't carry what a local sort would need (no rating; only an "N days ago"
        // in the UI language, for the first page loaded)
        for (int[] pair : new int[][] {
                {R.string.sort_by_relevance, 0},
                {R.string.sort_by_views, SearchOptions.SORT_BY_VIEW_COUNT}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]),
                    optionItem -> {
                        mSortingOptions = pair[1];
                        onSearchOptionsChanged();
                    },
                    mSortingOptions == pair[1]));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.search_sorting), options);
    }

    private boolean hasSearchOptions() {
        return (mUploadDateOptions | mDurationOptions | mTypeOptions | mFeatureOptions | mSortingOptions) != 0;
    }

    private void onSearchOptionsChanged() {
        if (getView() != null) {
            getView().setSearchOptionsActive(hasSearchOptions());
        }

        loadSearchResult();
    }

    public void forceFinish() {
        if (getView() != null) {
            getView().finishReally();
        }
    }

    private void startPlayFirstVideo(VideoGroup group) {
        if (!mStartPlay || group == null || group.isEmpty()) {
            return;
        }

        mStartPlay = false;

        for (Video video : group.getVideos()) {
            if (video.videoId != null) {
                PlaybackPresenter.instance(getContext()).openVideo(video);
                break;
            }
        }
    }

    private void loadSearchResult() {
        if (getView() == null) {
            return;
        }

        String searchText = getView().getSearchText();

        if (searchText != null && !searchText.isEmpty()) {
            loadSearchResult(searchText);
        }
    }
}
