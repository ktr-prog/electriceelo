package com.liskovsoft.smartyoutubetv2.common.app.presenters;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.TextUtils;
import android.util.Pair;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.locale.LocaleUtility;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.BrowseSection;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SettingsGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SettingsItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SimpleMediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.CategoryEmptyError;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.ErrorFragmentData;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.PasswordError;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.SignInError;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService.State;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.VideoActionPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.ChannelUploadsMenuPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.SectionMenuPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter.VideoMenuCallback;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.providers.channelgroup.ChannelGroupServiceWrapper;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.interfaces.SectionPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.interfaces.VideoGroupPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.service.GroupReferences;
import com.liskovsoft.smartyoutubetv2.common.app.views.BrowseView;
import com.liskovsoft.smartyoutubetv2.common.misc.AppDataSourceManager;
import com.liskovsoft.smartyoutubetv2.common.misc.BlockedChannelResolver;
import com.liskovsoft.smartyoutubetv2.common.misc.BrowseProcessorManager;
import com.liskovsoft.smartyoutubetv2.common.misc.DuplicateFilter;
import com.liskovsoft.smartyoutubetv2.common.misc.HiddenVideoResolver;
import com.liskovsoft.smartyoutubetv2.common.misc.HomeRowOrderer;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager.AccountChangeListener;
import com.liskovsoft.smartyoutubetv2.common.misc.PlaylistOrderKeeper;
import com.liskovsoft.smartyoutubetv2.common.misc.PlaylistSearch;
import com.liskovsoft.smartyoutubetv2.common.misc.SectionSearch;
import com.liskovsoft.smartyoutubetv2.common.misc.Skins;
import com.liskovsoft.smartyoutubetv2.common.misc.WatchLaterManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.AccountsData;
import com.liskovsoft.smartyoutubetv2.common.misc.AiSListManager;
import com.liskovsoft.smartyoutubetv2.common.misc.VideoCategoryManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.BlockedChannelData;
import com.liskovsoft.smartyoutubetv2.common.prefs.DuplicatesData;
import com.liskovsoft.smartyoutubetv2.common.prefs.HiddenVideosData;
import com.liskovsoft.smartyoutubetv2.common.prefs.HomeRowsData;
import com.liskovsoft.smartyoutubetv2.common.prefs.HomeRowsData.Row;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SectionFilterData;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.common.utils.ErrorMessages;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.reactivex.Observable;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;

public class BrowsePresenter extends BasePresenter<BrowseView> implements SectionPresenter, VideoGroupPresenter, AccountChangeListener {
    private static final String TAG = BrowsePresenter.class.getSimpleName();
    // A row whose next pages have only videos the rows above have (see DuplicateFilter) stops looking after these
    private static final int MAX_DUPLICATE_PAGES = 5;
    // The sections with the Videos/Shorts toggle that are grids of one kind (see hasKindToggle). Not Channels: its uploads beside its
    // channels switch (see toggleKind). Not the pinned channel groups: their sections are made with their kind (see createPinnedSection).
    private static final int[] KIND_SECTIONS =
            {MediaGroup.TYPE_WATCH_LATER, MediaGroup.TYPE_HISTORY, MediaGroup.TYPE_MY_VIDEOS, MediaGroup.TYPE_SUBSCRIPTIONS};
    @SuppressLint("StaticFieldLeak")
    private static BrowsePresenter sInstance;
    private final List<BrowseSection> mSections;
    private final List<BrowseSection> mErrorSections;
    private final Map<Integer, Observable<MediaGroup>> mGridMapping;
    private final Map<Integer, Observable<List<MediaGroup>>> mRowMapping;
    private final Map<Integer, Callable<List<SettingsItem>>> mSettingsGridMapping;
    private final Map<Integer, Callable<List<Video>>> mLocalGridMappings;
    private final Map<Integer, BrowseSection> mSectionsMapping;
    private final AppDataSourceManager mDataSourcePresenter;
    private final BrowseProcessorManager mBrowseProcessor;
    private final List<Disposable> mActions;
    // The rows added to Home in its last load: they're not YouTube's (see HomeRowsData, cleared as Home loads)
    private final Map<MediaGroup, Row> mAddedHomeRows = Collections.synchronizedMap(new IdentityHashMap<>());
    // The rows of channels of the last load of Home, with the channel: their cards don't name it (see findAddedHomeRowChannelId)
    private final Map<VideoGroup, String> mAddedHomeRowChannelIds = Collections.synchronizedMap(new IdentityHashMap<>());
    private final Runnable mRefreshSection = this::refresh;
    private final Runnable mUpdateSections = this::updateSections;
    /**
     * The section shows the videos of one of its channels: a load error doesn't reload the whole section, in a skin that keeps
     * it (see SkinTraits)
     */
    private boolean mIsChannelContent;
    private BrowseSection mCurrentSection;
    private Video mCurrentVideo;
    // The cards of the Blocked channels section last shown: the ids, avatars and statuses found are filled into them
    // (see onBlockedChannelsFound)
    private List<Video> mBlockedChannels;
    private long mLastUpdateTimeMs = -1;
    // The search of the section shown, History, Subscriptions, Watch later or My videos (see searchSection): the query whose results are
    // shown in place of its cards, null while its cards are
    private String mSearchQuery;
    // The card of the section selected before the results took its place
    private Video mSearchVideo;
    // Apart from the loads of the section: a search that finds nothing leaves the section as it is
    private Disposable mSearchAction;
    // The pages of the section read by its searches, while it's shown (see SectionSearch), and the section's id
    private SectionSearch mSectionSearch;
    private int mSectionSearchId = -1;
    // Watch later read whole by its searches, while it's shown (see readPlaylist)
    private PlaylistSearch.Videos mPlaylistVideos;
    // The sections with the Videos/Shorts toggle that show their shorts (see isShortsShown)
    private final Set<Integer> mShortsSections = new HashSet<>();
    // The channel whose uploads Channels shows beside its channels, null while none is (see updateChannelUploadsMultiGrid): loaded
    // again of the other kind by the Videos/Shorts toggle (see toggleKind)
    private Video mUploadsChannel;
    // The last search of the section, and whether its reading of the section waits for the screen (see onViewPaused)
    private SectionResults mSearchResults;
    private boolean mIsSearchPaused;
    private int mBootSectionIndex;
    private int mBootstrapSectionId = -1;
    private Locale mSectionsLocale;

    private BrowsePresenter(Context context) {
        super(context);
        mDataSourcePresenter = AppDataSourceManager.instance();
        mSections = new ArrayList<>();
        mErrorSections = new ArrayList<>();
        mGridMapping = new HashMap<>();
        mRowMapping = new HashMap<>();
        mSettingsGridMapping = new HashMap<>();
        mLocalGridMappings = new HashMap<>();
        mSectionsMapping = new HashMap<>();
        MediaServiceManager.instance().addAccountListener(this);

        mBrowseProcessor = new BrowseProcessorManager(getContext(), this::syncItem);
        mActions = new ArrayList<>();
        BlockedChannelResolver.instance(context).addListener(this::onBlockedChannelsFound);
        initSectionMappings();
        // Read above: the Home rows and the pinned items refer to the groups by the ids they have now, before the sections are made
        GroupReferences.instance(context).update();
        updateChannelSorting();
        updatePlaylistsStyle();
    }

    /**
     * The cards shown again get their DeArrow and unlocalized titles too: the ones that have them aren't asked again
     */
    @Override
    public void onFiltersApplied(List<VideoGroup> groups) {
        for (VideoGroup group : groups) {
            mBrowseProcessor.process(group);
        }

        // The Shorts quick toggle hides My videos' shorts, or shows them while the settings hide them (see hasKindToggle)
        updateKindSections();
    }

    public static BrowsePresenter instance(Context context) {
        if (sInstance == null) {
            sInstance = new BrowsePresenter(context);
        }

        sInstance.setContext(context);

        return sInstance;
    }

    public static void unhold() {
        sInstance = null;
    }

    @Override
    public void onViewInitialized() {
        super.onViewInitialized();

        if (getView() == null) {
            return;
        }

        // Recreated in another language or country, another account's (see LocaleData): the titles are in the old one
        if (!Helpers.equals(LocaleUtility.getCurrentLocale(getContext()), mSectionsLocale)) {
            initSectionMappings();
            updateChannelSorting();
            updatePlaylistsStyle();
        }

        updateSections();

        // Move default focus
        int selectedSectionIndex = findSectionIndex(mCurrentSection != null ? mCurrentSection.getId() : mBootstrapSectionId);
        mBootstrapSectionId = -1;
        getView().selectSection(selectedSectionIndex != -1 ? selectedSectionIndex : mBootSectionIndex, true);
    }

    @Override
    public void onViewPaused() {
        super.onViewPaused();

        saveSelectedItems();

        // E.g. a video it found is played: the section's pages aren't read behind it, the rest is read when the screen is back (Watch
        // later, read whole, is read again)
        if (RxHelper.isAnyActionRunning(mSearchAction)) {
            RxHelper.disposeActions(mSearchAction);
            mIsSearchPaused = true;
        }
    }

    /** the player was left (see PlaybackFragment): the next resume shows the Verbinden page */
    public static volatile boolean sBackFromPlayer;
    /** the video left was one a phone sent (see PlaybackFragment.onPause): back on Verbinden */
    public static volatile boolean sBackFromCast;

    @Override
    public void onViewResumed() {
        super.onViewResumed();

        // Electric Eel (Oma & Opa): back from a video
        // (set when the player is left, before this screen comes back; not by its onStop, which comes after: a dialog's closing later
        // jumped to Verbinden, e.g. after deleting in the History)
        if ((sBackFromPlayer || com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager.sLastStarted
                == com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView.class) && getView() != null) {
            sBackFromPlayer = false;
            boolean cast = sBackFromCast;
            sBackFromCast = false;
            com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager.sLastStarted = null;
            // back where the video was started (e.g. the History): no more a jump to Verbinden (it showed as a flicker); Verbinden
            // after a video the phone sent (the menu was wherever, maybe empty), or when no page is selected (none would show)
            if (cast || mCurrentSection == null) {
                int index = findSectionIndex(com.liskovsoft.smartyoutubetv2.common.offline.ConnectPage.SECTION_ID);
                if (index != -1) {
                    getView().selectSection(index, false);
                }
            }
        }

        if (mIsSearchPaused) {
            mIsSearchPaused = false;

            if (mSearchResults != null) {
                readResults(mSearchResults);
            }
        }

        refreshIfNeeded();
        MediaServiceManager.instance().warmUpPlaybackIfExpired();
    }

    private void refreshIfNeeded() {
        if (getView() == null || !isHomeSection() || mLastUpdateTimeMs == -1 || System.currentTimeMillis() - mLastUpdateTimeMs < 3 * 60 * 60 * 1_000) {
            return;
        }

        Utils.testUrl("https://www.youtube.com", () -> refresh(false));
    }

    private void saveSelectedItems() {
        // The results of a search aren't the section's cards: one of them can be far down its feed, which the next visit would load
        // page after page to select it (see VideoGridFragment.restorePosition). The card selected before them is the section's.
        Video video = isSearchShown() ? mSearchVideo : mCurrentVideo;

        // Fix position reset when jumping between sections
        if (video != null && video.getPositionInsideGroup() == 0 && (System.currentTimeMillis() - video.timestamp) < 10_000) {
            return;
        }

        // A card of its shorts (see toggleKind): the one kept is of its videos, as its grid of videos is read page after page until the
        // card kept is found (see VideoGridFragment.restorePosition)
        if (video != null && video.isShorts && mCurrentSection != null && hasKindToggle(mCurrentSection.getId())) {
            return;
        }

        if ((isSubscriptionsSection() && getGeneralData().isRememberSubscriptionsPositionEnabled()) ||
                (isPinnedSection() && getGeneralData().isRememberPinnedPositionEnabled())) {
            getGeneralData().setSelectedItem(mCurrentSection.getId(), video);
        }
    }

    private void restoreSelectedItems() {
        // Its shorts are shown: the card kept is one of its videos (see saveSelectedItems)
        if (getView() == null || (mCurrentSection != null && isShortsShown(mCurrentSection.getId()))) {
            return;
        }

        if ((isSubscriptionsSection() && getGeneralData().isRememberSubscriptionsPositionEnabled()) ||
                (isPinnedSection() && getGeneralData().isRememberPinnedPositionEnabled())) {
            getView().selectSectionItem(getGeneralData().getSelectedItem(mCurrentSection.getId()));
        }
    }

    private void initSectionMappings() {
        mSectionsLocale = LocaleUtility.getCurrentLocale(getContext());

        initSectionMapping();

        initRowAndGridMapping();

        initSettingsGridMapping();
        initLocalGridMapping();
    }

    private void initSectionMapping() {
        String country = LocaleUtility.getCurrentLocale(getContext()).getCountry();
        int uploadsType = getMainUIData().isUploadsOldLookEnabled() ? BrowseSection.TYPE_GRID : BrowseSection.TYPE_MULTI_GRID;

        mSectionsMapping.put(MediaGroup.TYPE_HOME, new BrowseSection(MediaGroup.TYPE_HOME, getContext().getString(R.string.header_home), BrowseSection.TYPE_ROW, R.drawable.icon_home, false));
        // Electric Eel (Oma & Opa): the first page connects the phone, the third shows the saved videos (see initPinnedSections)
        mSectionsMapping.put(com.liskovsoft.smartyoutubetv2.common.offline.ConnectPage.SECTION_ID,
                new BrowseSection(com.liskovsoft.smartyoutubetv2.common.offline.ConnectPage.SECTION_ID, "Verbinden", BrowseSection.TYPE_ERROR,
                        R.drawable.icon_cast, false, new com.liskovsoft.smartyoutubetv2.common.offline.ConnectPage(getContext())));
        mSectionsMapping.put(MediaGroup.TYPE_SHORTS, new BrowseSection(MediaGroup.TYPE_SHORTS, getContext().getString(R.string.header_shorts), BrowseSection.TYPE_SHORTS_GRID, R.drawable.icon_shorts));
        mSectionsMapping.put(MediaGroup.TYPE_KIDS_HOME, new BrowseSection(MediaGroup.TYPE_KIDS_HOME, getContext().getString(R.string.header_kids_home), BrowseSection.TYPE_ROW, R.drawable.icon_kids_home));
        mSectionsMapping.put(MediaGroup.TYPE_SPORTS, new BrowseSection(MediaGroup.TYPE_SPORTS, getContext().getString(R.string.header_sports), BrowseSection.TYPE_ROW, R.drawable.icon_sports));
        mSectionsMapping.put(MediaGroup.TYPE_LIVE, new BrowseSection(MediaGroup.TYPE_LIVE, getContext().getString(R.string.badge_live), BrowseSection.TYPE_ROW, R.drawable.icon_live));
        mSectionsMapping.put(MediaGroup.TYPE_MY_VIDEOS, new BrowseSection(MediaGroup.TYPE_MY_VIDEOS, getContext().getString(R.string.my_videos), getKindType(MediaGroup.TYPE_MY_VIDEOS), R.drawable.icon_playlist));
        mSectionsMapping.put(MediaGroup.TYPE_GAMING, new BrowseSection(MediaGroup.TYPE_GAMING, getContext().getString(R.string.header_gaming), BrowseSection.TYPE_ROW, R.drawable.icon_gaming));
        if (!Helpers.equalsAny(country, "RU", "BY")) {
            mSectionsMapping.put(MediaGroup.TYPE_NEWS, new BrowseSection(MediaGroup.TYPE_NEWS, getContext().getString(R.string.header_news), BrowseSection.TYPE_ROW, R.drawable.icon_news));
        }
        mSectionsMapping.put(MediaGroup.TYPE_MUSIC, new BrowseSection(MediaGroup.TYPE_MUSIC, getContext().getString(R.string.header_music), BrowseSection.TYPE_ROW, R.drawable.icon_music));
        mSectionsMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, new BrowseSection(MediaGroup.TYPE_CHANNEL_UPLOADS, getContext().getString(R.string.header_channels), uploadsType, R.drawable.icon_channels, false));
        mSectionsMapping.put(MediaGroup.TYPE_SUBSCRIPTIONS, new BrowseSection(MediaGroup.TYPE_SUBSCRIPTIONS, getContext().getString(R.string.header_subscriptions), getKindType(MediaGroup.TYPE_SUBSCRIPTIONS), R.drawable.icon_subscriptions, false));
        mSectionsMapping.put(MediaGroup.TYPE_HISTORY, new BrowseSection(MediaGroup.TYPE_HISTORY, getContext().getString(R.string.header_history), getKindType(MediaGroup.TYPE_HISTORY), R.drawable.icon_history, true));
        mSectionsMapping.put(MediaGroup.TYPE_WATCH_LATER, new BrowseSection(MediaGroup.TYPE_WATCH_LATER, getContext().getString(R.string.watch_later), getKindType(MediaGroup.TYPE_WATCH_LATER), R.drawable.icon_watch_later, true));
        mSectionsMapping.put(MediaGroup.TYPE_BLOCKED_CHANNELS,
                new BrowseSection(MediaGroup.TYPE_BLOCKED_CHANNELS, getContext().getString(R.string.header_blocked_channels), BrowseSection.TYPE_GRID, R.drawable.icon_blocked_channels, false));
        BrowseSection blockedAiChannels =
                new BrowseSection(MediaGroup.TYPE_BLOCKED_AI_CHANNELS, getContext().getString(R.string.header_blocked_ai_channels), BrowseSection.TYPE_GRID, R.drawable.icon_blocked_channels, false);
        // Easily taken for the whole AiSList
        blockedAiChannels.setMessage(getContext().getString(R.string.blocked_ai_channels_message));
        mSectionsMapping.put(MediaGroup.TYPE_BLOCKED_AI_CHANNELS, blockedAiChannels);
        mSectionsMapping.put(MediaGroup.TYPE_HIDDEN_VIDEOS,
                new BrowseSection(MediaGroup.TYPE_HIDDEN_VIDEOS, getContext().getString(R.string.unhide), BrowseSection.TYPE_ROW, R.drawable.icon_unhide, false));
        mSectionsMapping.put(MediaGroup.TYPE_USER_PLAYLISTS, new BrowseSection(MediaGroup.TYPE_USER_PLAYLISTS, getContext().getString(R.string.header_playlists), BrowseSection.TYPE_ROW, R.drawable.icon_playlist, false));
        mSectionsMapping.put(MediaGroup.TYPE_NOTIFICATIONS, new BrowseSection(MediaGroup.TYPE_NOTIFICATIONS, getContext().getString(R.string.header_notifications), BrowseSection.TYPE_GRID, R.drawable.icon_notification, false));
        mSectionsMapping.put(MediaGroup.TYPE_PLAYBACK_QUEUE, new BrowseSection(MediaGroup.TYPE_PLAYBACK_QUEUE, getContext().getString(R.string.playback_queue_category_title), BrowseSection.TYPE_GRID, R.drawable.icon_queue, false));

        if (getSidebarService().isSettingsSectionEnabled()) {
            mSectionsMapping.put(MediaGroup.TYPE_SETTINGS, new BrowseSection(MediaGroup.TYPE_SETTINGS, getContext().getString(R.string.header_settings), BrowseSection.TYPE_SETTINGS_GRID, R.drawable.icon_settings));
        }
    }

    private void initRowAndGridMapping() {
        mRowMapping.put(MediaGroup.TYPE_HOME, createHomeObserve());
        mRowMapping.put(MediaGroup.TYPE_KIDS_HOME, getContentService().getKidsHomeObserve());
        mRowMapping.put(MediaGroup.TYPE_SPORTS, getContentService().getSportsObserve());
        mRowMapping.put(MediaGroup.TYPE_LIVE, getContentService().getLiveObserve());
        mRowMapping.put(MediaGroup.TYPE_NEWS, getContentService().getNewsObserve());
        mRowMapping.put(MediaGroup.TYPE_MUSIC, getContentService().getMusicObserve());
        mRowMapping.put(MediaGroup.TYPE_GAMING, getContentService().getGamingObserve());
        mRowMapping.put(MediaGroup.TYPE_USER_PLAYLISTS, getContentService().getPlaylistRowsObserve());
        // Not shown as rows, they're grids of one kind (see getKindType): their videos and shorts together for the content of the section
        // (see getSectionContentObserve)
        mRowMapping.put(MediaGroup.TYPE_MY_VIDEOS, getContentService().getMyVideosObserve());
        mRowMapping.put(MediaGroup.TYPE_HISTORY, getContentService().getHistoryRowsObserve());

        mGridMapping.put(MediaGroup.TYPE_SHORTS, getContentService().getShortsObserve());
        mGridMapping.put(MediaGroup.TYPE_SUBSCRIPTIONS, getContentService().getSubscriptionsObserve());
        // Their videos, or their shorts (see getGridObservable)
        mGridMapping.put(MediaGroup.TYPE_HISTORY, getContentService().getHistoryVideosObserve());
        mGridMapping.put(MediaGroup.TYPE_MY_VIDEOS, getContentService().getMyVideosGridObserve());
        mGridMapping.put(MediaGroup.TYPE_WATCH_LATER, PlaylistOrderKeeper.beforeLoad(getContext(), WatchLaterManager.WATCH_LATER_PLAYLIST_ID,
                getContentService().getWatchLaterObserve()));
        mGridMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, getContentService().getSubscribedChannelsByNewContentObserve());
        mGridMapping.put(MediaGroup.TYPE_NOTIFICATIONS, getNotificationsService().getNotificationItemsObserve());
    }

    /**
     * YouTube's rows of Home and the rows added to it, in the order of HomeRowsData. Read at each load.
     * As YouTube sends them while that's YouTube's order and nothing is added.
     */
    private Observable<List<MediaGroup>> createHomeObserve() {
        Observable<List<MediaGroup>> youTubeRows = getContentService().getHomeObserve();
        HomeRowsData homeRowsData = HomeRowsData.instance(getContext());

        return Observable.defer(() -> {
            if (homeRowsData.isDefault()) {
                return youTubeRows;
            }

            return HomeRowOrderer.order(homeRowsData.getHiddenKinds(), homeRowsData.getRows(), youTubeRows,
                    row -> createAddedHomeRowObserve(row).doOnNext(group -> mAddedHomeRows.put(group, row)));
        });
    }

    private Observable<MediaGroup> createAddedHomeRowObserve(Row row) {
        if (row.type == Row.TYPE_SUBSCRIPTIONS) {
            return getContentService().getSubscriptionsObserve();
        }

        // The uploads of its channels, as the grid of the group in the sidebar. Nothing when the group's gone.
        if (row.type == Row.TYPE_CHANNEL_GROUP) {
            return getContentService().getChannelFeedObserve(ChannelGroupServiceWrapper.instance(getContext()).findChannelIdsForGroup(row.channelGroupId));
        }

        // Its uploads, as the grid of the channel
        Video channel = new Video();
        channel.channelId = row.channelId;
        channel.title = row.title;

        return getContentService().getGroupObserve(SimpleMediaItem.from(channel));
    }

    private void initPinnedSections() {
        mSections.clear();

        Collection<Video> pinnedItems = getSidebarService().getPinnedItems();

        for (Video item : pinnedItems) {
            if (item != null) {
                if (item.sectionId == -1) { // pinned channel or playlist
                    BrowseSection section = createPinnedSection(item);
                    mSections.add(section);
                } else {
                    BrowseSection section = mSectionsMapping.get(item.sectionId);

                    if (section != null) {
                        mSections.add(section);
                    }
                }
            }
        }

        // Child mode: Channels, then Subscriptions first. Settings is last (see SidebarService.keepSettingsLast).
        if (getGeneralData().isChildModeEnabled()) {
            moveSection(MediaGroup.TYPE_SUBSCRIPTIONS);
            moveSection(MediaGroup.TYPE_CHANNEL_UPLOADS);
        }

        // Electric Eel (Oma & Opa): without Shorts, Kids, Sports, Live, Gaming, News, Music; first Verbinden, then Home (Empfohlen),
        // then the saved videos
        for (int removed : new int[] {MediaGroup.TYPE_SHORTS, MediaGroup.TYPE_KIDS_HOME, MediaGroup.TYPE_SPORTS, MediaGroup.TYPE_LIVE,
                MediaGroup.TYPE_GAMING, MediaGroup.TYPE_NEWS, MediaGroup.TYPE_MUSIC, MediaGroup.TYPE_SUBSCRIPTIONS, MediaGroup.TYPE_CHANNEL_UPLOADS,
                MediaGroup.TYPE_WATCH_LATER, MediaGroup.TYPE_NOTIFICATIONS, MediaGroup.TYPE_USER_PLAYLISTS, MediaGroup.TYPE_MY_VIDEOS,
                OFFLINE_SECTION_ID}) {
            Helpers.removeIf(mSections, section -> section.getId() == removed);
        }
        // then the History (kept on the TV; the saved videos are in it, deleted from its menu)
        for (int id : new int[] {MediaGroup.TYPE_HISTORY, MediaGroup.TYPE_HOME,
                com.liskovsoft.smartyoutubetv2.common.offline.ConnectPage.SECTION_ID}) {
            Helpers.removeIf(mSections, section -> section.getId() == id);
            BrowseSection section = mSectionsMapping.get(id);
            if (section != null) {
                mSections.add(0, section);
            }
        }
    }

    /**
     * Electric Eel (Oma & Opa): instead of a page with a message ("sign in", "can't load content"): nothing; the content shows when it
     * comes (the section is loaded again by itself)
     */
    private void showNothing() {
        if (getView() != null) {
            getView().showProgressBar(false);
        }
    }

    /** the section is loaded again, if it's the one shown (e.g. the offline page once titles were found) */
    public void refreshIfShown(int sectionId) {
        if (getView() != null && mCurrentSection != null && mCurrentSection.getId() == sectionId) {
            refresh(false);
        }
    }

    /** the error-like page of the section is shown anew, if it's the one shown (see ConnectPage) */
    public void reshowError(int sectionId, com.liskovsoft.smartyoutubetv2.common.app.models.errors.ErrorFragmentData data) {
        if (getView() != null && mCurrentSection != null && mCurrentSection.getId() == sectionId) {
            getView().showError(data);
        }
    }

    public static final int OFFLINE_SECTION_ID = 9102;

    // Electric Eel (Oma & Opa): Home without an account comes now and then empty, or not at all; it's loaded again by itself (at 3 s,
    // 6 s, ... then every 20 s) until it has its videos, with a message that it's coming instead of "sign in"
    private int mHomeRetries;
    /** the load of Home now (a kept row shown late belongs to it only, see updateVideoRows) */
    private int mHomeLoadToken;
    // a load of Home still on its way (on a slow line that takes long: it's not cut off for that), since when
    private boolean mHomeInFlight;
    private long mHomeLoadStartMs;
    private static final long HOME_HANG_MS = 120_000;
    private final Runnable mHomeWatchdog = () -> {
        if (getView() == null || mCurrentSection == null || mCurrentSection.getId() != MediaGroup.TYPE_HOME) {
            return;
        }
        if (!getView().isEmpty()) {
            mHomeRetries = 0;
            return;
        }
        if (mHomeInFlight && System.currentTimeMillis() - mHomeLoadStartMs < HOME_HANG_MS) {
            Utils.postDelayed(this.mHomeWatchdogRef, 10_000);    // still coming: looked at again later
            return;
        }
        mHomeRetries++;
        refresh(false);
    };
    private final Runnable mHomeWatchdogRef = () -> mHomeWatchdog.run();

    private static final class HomeComing implements com.liskovsoft.smartyoutubetv2.common.app.models.errors.ErrorFragmentData {
        private final Runnable mRetry;
        private final String mMessage;

        HomeComing(Runnable retry) {
            this("Die Empfehlungen kommen gleich …\nYouTube antwortet gerade nicht, es wird von selbst nochmal geladen.", retry);
        }

        HomeComing(String message, Runnable retry) {
            mMessage = message;
            mRetry = retry;
        }

        @Override
        public void onAction() {
            mRetry.run();
        }

        @Override
        public String getMessage() {
            return mMessage;
        }

        @Override
        public String getActionText() {
            return "Jetzt nochmal laden";
        }
    }

    /**
     * To the top of the sidebar, when it's shown
     */
    private void moveSection(int sectionId) {
        BrowseSection section = Helpers.findFirst(mSections, item -> item.getId() == sectionId);

        if (section != null) {
            mSections.remove(section);
            mSections.add(0, section);
        }
    }

    private void initPinnedCallbacks() {
        Collection<Video> pinnedItems = getSidebarService().getPinnedItems();

        for (Video item : pinnedItems) {
            if (item != null && item.sectionId == -1) {
                createPinnedMapping(item);
            }
        }
    }

    private void initSettingsGridMapping() {
        mSettingsGridMapping.put(MediaGroup.TYPE_SETTINGS, () -> mDataSourcePresenter.getSettingItems(getContext()));
    }

    private void initLocalGridMapping() {
        mLocalGridMappings.put(MediaGroup.TYPE_PLAYBACK_QUEUE, () -> Playlist.instance().getAllReversed());
        mLocalGridMappings.put(OFFLINE_SECTION_ID, () -> com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.offlineVideos(getContext()));
        // Electric Eel (Oma & Opa): the History is the one kept on the TV (no account needed, see LocalHistory)
        mGridMapping.remove(MediaGroup.TYPE_HISTORY);
        mRowMapping.remove(MediaGroup.TYPE_HISTORY);
        mLocalGridMappings.put(MediaGroup.TYPE_HISTORY, this::historyWithSwitches);
        mLocalGridMappings.put(MediaGroup.TYPE_BLOCKED_CHANNELS, this::getBlockedChannels);
        mLocalGridMappings.put(MediaGroup.TYPE_BLOCKED_AI_CHANNELS, () -> AiSListManager.instance(getContext()).getBlockedChannels());
    }

    private static final String EE_CLEAR = "ee:clear", EE_AUTOSAVE = "ee:autosave", EE_LIST = "ee:list", EE_OFFLINE = "ee:offline";
    /** Electric Eel (Oma & Opa): opens the saved videos (the download button's list; set by the TV module, see OfflineDialog) */
    public static volatile Runnable sShowOffline;
    /** Electric Eel (Oma & Opa): opens the whole History as a list (set by the TV module, see HistoryDialog) */
    public static volatile Runnable sShowHistoryList;
    private static final int HISTORY_PAGE_MAX = 30;

    /** Electric Eel (Oma & Opa): the History, first two switches as cards: "Verlauf leeren", "Automatisch speichern: An/Aus" */
    private List<Video> historyWithSwitches() {
        Context context = getContext();
        List<Video> all = new ArrayList<>();
        Video list = new Video();
        list.title = "Ganzer Verlauf";
        list.reloadPageKey = EE_LIST;
        list.cardImageUrl = "android.resource://" + context.getPackageName() + "/drawable/ee_card_list";
        all.add(list);
        // a test: the download button's list here too
        Video offline = new Video();
        offline.title = "Gespeicherte Videos";
        offline.reloadPageKey = EE_OFFLINE;
        offline.cardImageUrl = "android.resource://" + context.getPackageName() + "/drawable/ee_card_offline";
        all.add(offline);
        Video clear = new Video();
        clear.title = "Verlauf leeren";
        clear.reloadPageKey = EE_CLEAR;
        clear.cardImageUrl = "android.resource://" + context.getPackageName() + "/drawable/ee_card_clear";
        all.add(clear);
        boolean on = com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.isAutoSave(context);
        Video save = new Video();
        save.title = "Automatisch speichern: " + (on ? "An" : "Aus");
        save.reloadPageKey = EE_AUTOSAVE;
        save.cardImageUrl = "android.resource://" + context.getPackageName() + "/drawable/ee_card_autosave_" + (on ? "on" : "off");
        all.add(save);
        // only the latest (a long History made the page slow to build, and long to go through): the whole of it in the list of the
        // "Ganzer Verlauf" card (see HistoryDialog)
        List<Video> history = com.liskovsoft.smartyoutubetv2.common.offline.LocalHistory.videos(context);
        all.addAll(history.size() > HISTORY_PAGE_MAX ? history.subList(0, HISTORY_PAGE_MAX) : history);
        return all;
    }

    /** a switch card of the History pressed (see historyWithSwitches): true when it was one */
    private boolean onSwitchClicked(Video item) {
        if (item == null || item.reloadPageKey == null || !item.reloadPageKey.startsWith("ee:")) {
            return false;
        }
        Context context = getContext();
        if (EE_LIST.equals(item.reloadPageKey) || EE_OFFLINE.equals(item.reloadPageKey)) {
            Runnable show = EE_LIST.equals(item.reloadPageKey) ? sShowHistoryList : sShowOffline;
            if (show != null) {
                show.run();
            }
            return true;
        }
        if (EE_AUTOSAVE.equals(item.reloadPageKey)) {
            com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.setAutoSave(context,
                    !com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.isAutoSave(context));
            refreshIfShown(MediaGroup.TYPE_HISTORY);
            return true;
        }
        // "Verlauf leeren": asked first; the saved videos can go too, or stay (found offline in the search)
        com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter confirm =
                com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter.instance(context);
        List<com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem> options = new ArrayList<>();
        options.add(com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem.from("Verlauf leeren", o -> {
            confirm.goBack();
            com.liskovsoft.smartyoutubetv2.common.offline.LocalHistory.clear(context);
            refreshIfShown(MediaGroup.TYPE_HISTORY);
        }));
        options.add(com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem.from("Verlauf und gespeicherte Videos löschen", o -> {
            confirm.goBack();
            for (String id : com.liskovsoft.smartyoutubetv2.common.offline.LocalHistory.ids(context)) {
                com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups.delete(context, id);
            }
            com.liskovsoft.smartyoutubetv2.common.offline.LocalHistory.clear(context);
            refreshIfShown(MediaGroup.TYPE_HISTORY);
        }));
        options.add(com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem.from("Abbrechen", o -> confirm.goBack()));
        confirm.appendStringsCategory("Verlauf leeren?", options);
        confirm.showDialog("Verlauf leeren?");
        return true;
    }

    /**
     * A channel's card each, round, with the avatar once it's found. One blocked by its name alone has no id to open: it opens a search
     * for the name, and says when no channel or several have that name now (see BlockedChannelResolver).
     */
    private List<Video> getBlockedChannels() {
        BlockedChannelData blockedChannelData = BlockedChannelData.instance(getContext());
        List<Video> videos = new ArrayList<>();

        for (Pair<String, String> entry : blockedChannelData.getChannelIdsWithNames()) {
            Video video = new Video();
            video.itemType = MediaItem.TYPE_CHANNEL;
            applyBlockedChannel(video, entry.first, entry.second);
            videos.add(video);
        }

        mBlockedChannels = videos;
        // The ones without an id or an avatar yet: the cards are filled in once they're found
        BlockedChannelResolver.instance(getContext()).onSectionShown();

        return videos;
    }

    private void applyBlockedChannel(Video video, String channelId, String channelName) {
        BlockedChannelResolver resolver = BlockedChannelResolver.instance(getContext());
        // Not a playlist page's "VL..." id (blocked from a playlist's card by the name): it would open the playlist
        boolean hasId = BlockedChannelData.isChannelId(channelId);

        video.channelId = hasId ? channelId : null;
        video.title = channelName;
        // Unblocked from its menu by the name, also without the id
        video.author = channelName;
        video.cardImageUrl = hasId ? resolver.getAvatarUrl(channelId) : null;
        video.secondTitle = hasId ? null : getBlockedChannelStatus(resolver.getStatus(channelName));
        video.searchQuery = hasId ? null : channelName;
    }

    @Nullable
    private String getBlockedChannelStatus(int status) {
        switch (status) {
            case BlockedChannelResolver.STATUS_NOT_FOUND:
                return getContext().getString(R.string.blocked_channel_not_found);
            case BlockedChannelResolver.STATUS_SEVERAL:
                return getContext().getString(R.string.blocked_channel_several);
            default:
                return null;
        }
    }

    /**
     * Ids, avatars or statuses found for the blocked channels: filled into the cards shown, in place (the focus stays on its card).
     * The section is loaded again when the list changed meanwhile.
     */
    private void onBlockedChannelsFound() {
        List<Video> shown = mBlockedChannels;

        if (getView() == null || getContext() == null || shown == null || mCurrentSection == null
                || mCurrentSection.getId() != MediaGroup.TYPE_BLOCKED_CHANNELS) {
            return;
        }

        List<Pair<String, String>> channels = BlockedChannelData.instance(getContext()).getChannelIdsWithNames();

        if (!isSameChannelNames(shown, channels)) {
            refresh(false);
            return;
        }

        for (int i = 0; i < shown.size(); i++) {
            applyBlockedChannel(shown.get(i), channels.get(i).first, channels.get(i).second);
        }

        syncItem(shown);
    }

    private static boolean isSameChannelNames(List<Video> videos, List<Pair<String, String>> channels) {
        if (videos.size() != channels.size()) {
            return false;
        }

        for (int i = 0; i < videos.size(); i++) {
            if (!Helpers.equals(videos.get(i).title, channels.get(i).second)) {
                return false;
            }
        }

        return true;
    }

    public void updateSections() {
        if (getView() == null) {
            return;
        }

        initPinnedData();

        refreshSections();
    }

    private void refreshSections() {
        if (getView() == null) {
            return;
        }

        // clean up (profile changed etc)
        getView().removeAllSections();

        // Electric Eel (Oma & Opa): it always starts on the Verbinden page
        int bootSectionId = com.liskovsoft.smartyoutubetv2.common.offline.ConnectPage.SECTION_ID;

        int index = 0;

        for (BrowseSection section : mErrorSections) {
            getView().addSection(index++, section);
        }

        // The top of the sidebar, past the error sections: First section, or the boot section isn't in the sidebar
        mBootSectionIndex = index;

        for (BrowseSection section : mSections) { // contains sections and pinned items!
            if (section.getId() == MediaGroup.TYPE_SETTINGS) {
                section.setEnabled(true);
            }

            if (section.isEnabled()) {
                if (section.getId() == bootSectionId) {
                    mBootSectionIndex = index;
                }
                getView().addSection(index++, section);
            } else {
                getView().removeSection(section);
            }
        }

        // Refresh and restore last focus
        int selectedSectionIndex = findSectionIndex(mCurrentSection != null ? mCurrentSection.getId() : -1);
        getView().selectSection(selectedSectionIndex != -1 ? selectedSectionIndex : mBootSectionIndex, false);
    }

    private void initPinnedData() {
        initPinnedSections();
        initPinnedCallbacks();
        initPasswordSection();
    }

    private void sortSections() {
        // NOTE: Comparator.comparingInt API >= 24
        Collections.sort(mSections, (o1, o2) -> {
            return getSidebarService().getSectionIndex(o1.getId()) - getSidebarService().getSectionIndex(o2.getId());
        });
    }

    public void updateChannelSorting() {
        int sortingType = getMainUIData().getChannelCategorySorting();

        switch (sortingType) {
            case MainUIData.CHANNEL_SORTING_DEFAULT:
                mGridMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, getContentService().getSubscribedChannelsObserve());
                break;
            case MainUIData.CHANNEL_SORTING_NAME2:
            case MainUIData.CHANNEL_SORTING_NAME:
                mGridMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, getContentService().getSubscribedChannelsByNameObserve());
                break;
            case MainUIData.CHANNEL_SORTING_NEW_CONTENT:
                mGridMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, getContentService().getSubscribedChannelsByNewContentObserve());
                break;
            case MainUIData.CHANNEL_SORTING_MOST_RELEVANT:
                mGridMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, getContentService().getSubscribedChannelsByRelevanceObserve());
                break;
        }
    }

    /**
     * The Playlists section as a grid or as rows, by title or as YouTube gives it, the latest edited first (Sort options)
     */
    public void updatePlaylistsStyle() {
        int playlistsStyle = getMainUIData().getPlaylistsStyle();
        boolean byTitle = getMainUIData().getPlaylistsSorting() == MainUIData.PLAYLISTS_SORTING_NAME;

        switch (playlistsStyle) {
            case MainUIData.PLAYLISTS_STYLE_GRID:
                mRowMapping.remove(MediaGroup.TYPE_USER_PLAYLISTS);
                mGridMapping.put(MediaGroup.TYPE_USER_PLAYLISTS,
                        byTitle ? getContentService().getPlaylistsObserve() : getContentService().getPlaylistsByLastEditedObserve());
                updateCategoryType(MediaGroup.TYPE_USER_PLAYLISTS, BrowseSection.TYPE_GRID);
                break;
            case MainUIData.PLAYLISTS_STYLE_ROWS:
                mGridMapping.remove(MediaGroup.TYPE_USER_PLAYLISTS);
                mRowMapping.put(MediaGroup.TYPE_USER_PLAYLISTS,
                        byTitle ? getContentService().getPlaylistRowsObserve() : getContentService().getPlaylistRowsByLastEditedObserve());
                updateCategoryType(MediaGroup.TYPE_USER_PLAYLISTS, BrowseSection.TYPE_ROW);
                break;
        }
    }

    /**
     * Hide Shorts History, Hide content's shorts of My videos or the Shorts quick toggle changed: the grid of the section's videos,
     * without the Videos/Shorts toggle, or the toggle back with the kind it had (see hasKindToggle). The section shown is made again
     * when its grid changes, which loads it.
     */
    public void updateKindSections() {
        for (int sectionId : KIND_SECTIONS) {
            BrowseSection section = mSectionsMapping.get(sectionId);
            int kindType = getKindType(sectionId);
            boolean isChanged = section != null && section.getType() != kindType;
            updateCategoryType(sectionId, kindType);

            if (isChanged && getView() != null && isSection(sectionId)) {
                // The one shown too, whichever list it's from (see findSectionById)
                mCurrentSection.setType(kindType);
                getView().recreateSection(mCurrentSection);
            }
        }

        if (getView() != null) {
            getView().updateKindToggle();
        }
    }

    /**
     * Watch later, History, My videos and Subscriptions are grids of one kind, their videos or their shorts (#196, #211), as are the
     * pinned channel groups: the Videos/Shorts toggle next to the search box of the modern skins, and next to the account button of the
     * classic one, switches the section shown (see toggleKind). Not History with Hide Shorts History, nor My videos while Hide content
     * hides its shorts: their videos only. Hide content's shorts of Subscriptions don't take it away: its grid of videos has none, its
     * grid of shorts shows them all the same (see ContentService.getSubscriptionsShortsObserve).<br/>
     * Channels with the uploads beside the channels (not its old look, a grid of the channels): the uploads of the channel shown.
     */
    public boolean hasKindToggle(int sectionId) {
        if (sectionId == MediaGroup.TYPE_HISTORY) {
            return false;       // Electric Eel (Oma & Opa): the History has no Videos/Shorts toggle
        }
        switch (sectionId) {
            case MediaGroup.TYPE_WATCH_LATER:
            case MediaGroup.TYPE_SUBSCRIPTIONS:
                return true;
            case MediaGroup.TYPE_HISTORY:
                return !isShortsHistoryHidden();
            case MediaGroup.TYPE_MY_VIDEOS:
                // As its shorts are read (see MediaGroupOptions): the Shorts quick toggle shows them while the settings hide them
                return !MediaServiceData.instance().isContentHidden(MediaServiceData.CONTENT_SHORTS_MY_VIDEOS);
            case MediaGroup.TYPE_CHANNEL_UPLOADS:
                BrowseSection channels = mSectionsMapping.get(MediaGroup.TYPE_CHANNEL_UPLOADS);
                return channels != null && channels.getType() == BrowseSection.TYPE_MULTI_GRID;
            default:
                return findChannelGroup(sectionId) != null;
        }
    }

    /**
     * The channel group of a pinned section that shows it as a grid (see createPinnedSection), null for any other section
     */
    @Nullable
    private Video findChannelGroup(int sectionId) {
        if (!isPinnedId(sectionId)) {
            return null;
        }

        BrowseSection section = findSectionById(sectionId);
        Object data = section != null ? section.getData() : null;

        return data instanceof Video && ((Video) data).channelGroupId != null && section.getType() != BrowseSection.TYPE_ROW ?
                (Video) data : null;
    }

    /**
     * The section shows its shorts, not its videos (see hasKindToggle). Videos at first, each section's kind kept while the app runs.
     */
    public boolean isShortsShown(int sectionId) {
        return hasKindToggle(sectionId) && mShortsSections.contains(sectionId);
    }

    /**
     * The Videos/Shorts toggle of the section shown (see hasKindToggle): the other kind, loaded in its own grid, the shorts as the Shorts
     * section shows them. The results of a search of the section go: the next search looks in the kind shown.
     * @param sectionId the section the view shows, focused here a moment later (e.g. the page of the modern skins, see onSectionFocused)
     */
    public void toggleKind(int sectionId) {
        BrowseSection section = findSectionById(sectionId);

        if (getView() == null || section == null || !hasKindToggle(sectionId)) {
            return;
        }

        if (!mShortsSections.remove(sectionId)) {
            mShortsSections.add(sectionId);
        }

        // Channels: its channels stay, and the uploads of the one shown load again of the kind beside them (see
        // updateChannelUploadsMultiGrid), in a grid of the kind's cards
        if (sectionId == MediaGroup.TYPE_CHANNEL_UPLOADS) {
            getView().setChannelUploadsKind(isShortsShown(sectionId));
            getView().updateKindToggle();

            if (mUploadsChannel != null && isMultiGridChannelUploadsSection()) {
                updateChannelUploadsMultiGrid(mUploadsChannel);
            }

            return;
        }

        updateCategoryType(sectionId, getKindType(sectionId));
        // The one the view shows too, whichever list it's from (see findSectionById)
        section.setType(getKindType(sectionId));
        // Made again with the grid of the kind, which loads it (see onSectionFocused)
        getView().recreateSection(section);
        getView().updateKindToggle();
    }

    /**
     * The grid of the kind the section shows (see isShortsShown): the shorts as the Shorts section's grid shows them
     */
    private int getKindType(int sectionId) {
        return isShortsShown(sectionId) ? BrowseSection.TYPE_SHORTS_GRID : BrowseSection.TYPE_GRID;
    }

    /**
     * The grid of the section, of the kind it shows for the ones with the Videos/Shorts toggle (see isShortsShown)
     */
    @Nullable
    private Observable<MediaGroup> getGridObservable(int sectionId) {
        boolean isShorts = isShortsShown(sectionId);

        switch (sectionId) {
            case MediaGroup.TYPE_HISTORY:
                return isShorts ? getContentService().getHistoryShortsObserve() : getContentService().getHistoryVideosObserve();
            case MediaGroup.TYPE_MY_VIDEOS:
                return isShorts ? getContentService().getMyShortsObserve() : getContentService().getMyVideosGridObserve();
            case MediaGroup.TYPE_WATCH_LATER:
                return PlaylistOrderKeeper.beforeLoad(getContext(), WatchLaterManager.WATCH_LATER_PLAYLIST_ID,
                        isShorts ? getContentService().getWatchLaterShortsObserve() : getContentService().getWatchLaterVideosObserve());
            case MediaGroup.TYPE_SUBSCRIPTIONS:
                return isShorts ? getContentService().getSubscriptionsShortsObserve() : mGridMapping.get(sectionId);
            default:
                // A pinned channel group: the shorts of its channels, its channels as they are now
                Video channelGroup = isShorts ? findChannelGroup(sectionId) : null;

                if (channelGroup != null) {
                    return getContentService().getChannelFeedShortsObserve(
                            ChannelGroupServiceWrapper.instance(getContext()).findChannelIdsForGroup(channelGroup.channelGroupId));
                }

                return mGridMapping.get(sectionId);
        }
    }

    /**
     * Not the Shorts quick toggle's: History isn't one of its sections (see QuickTogglePresenter)
     */
    private static boolean isShortsHistoryHidden() {
        return MediaServiceData.instance().isContentHiddenInSettings(MediaServiceData.CONTENT_SHORTS_HISTORY_ROW);
    }

    private void updateCategoryType(int categoryId, int categoryType) {
        if (categoryType == -1 || categoryId == -1 || mSections == null) {
            return;
        }

        BrowseSection section = mSectionsMapping.get(categoryId);

        if (section != null) {
            section.setType(categoryType);
        }

        for (BrowseSection category : mSections) {
            if (category.getId() == categoryId) {
                category.setType(categoryType);
                break;
            }
        }
    }

    @Override
    public void onViewDestroyed() {
        super.onViewDestroyed();
        disposeActions();
        RxHelper.disposeActions(mSearchAction);
        saveSelectedItems();
    }

    @Override
    public void onVideoItemSelected(Video item) {
        if (getView() == null) {
            return;
        }

        if (belongsToChannelUploadsMultiGrid(item)) {
            if (getMainUIData().isUploadsAutoLoadEnabled()) {
                updateChannelUploadsMultiGrid(item);
            } else {
                updateChannelUploadsMultiGrid(null); // clear
            }
        }

        mCurrentVideo = item;
    }

    @Override
    public void onVideoItemClicked(Video item) {
        if (getContext() == null) {
            return;
        }

        if (onSwitchClicked(item)) {
            return;
        }

        // Check that channels new look enabled and we're on the first columnAdd commentMore actions
        if (belongsToChannelUploadsMultiGrid(item)) {
            if (getMainUIData().isUploadsAutoLoadEnabled()) {
                VideoActionPresenter.instance(getContext()).apply(item);
            } else {
                updateChannelUploadsMultiGrid(item);
            }
        } else {
            VideoActionPresenter.instance(getContext()).apply(item);
        }
    }

    @Override
    public void onVideoItemLongClicked(Video item) {
        if (getContext() == null) {
            return;
        }

        if (item != null && item.reloadPageKey != null && item.reloadPageKey.startsWith("ee:")) {
            return;         // a switch of the History: no menu
        }

        if (belongsToChannelUploads(item)) { // We need to be sure we exactly on Channels section
            ChannelUploadsMenuPresenter.instance(getContext()).showMenu(item, (videoItem, action) -> {
                if (action == VideoMenuCallback.ACTION_UNSUBSCRIBE) { // works with any uploads section look
                    // The card of the channel unsubscribed from: another one's when it was picked among a collaboration's channels
                    removeItem(videoItem);
                }
            });
        } else {
            VideoMenuPresenter.instance(getContext()).showMenu(item, (videoItem, action) -> {
                if (action == VideoMenuCallback.ACTION_REMOVE || action == VideoMenuCallback.ACTION_HIDE ||
                    action == VideoMenuCallback.ACTION_REMOVE_FROM_PLAYLIST ||
                    (action == VideoMenuCallback.ACTION_REMOVE_FROM_QUEUE && isPlaybackQueueSection())) {
                    removeItem(videoItem);

                    // Out of Watch later: a search finds it no more (see readPlaylist)
                    if (action == VideoMenuCallback.ACTION_REMOVE_FROM_PLAYLIST && isWatchLaterSection() && mPlaylistVideos != null) {
                        mPlaylistVideos.remove(videoItem.videoId);
                    }
                } else if (action == VideoMenuCallback.ACTION_UNSUBSCRIBE && isMultiGridChannelUploadsSection()) {
                    removeItem(mCurrentVideo);
                    VideoMenuPresenter.instance(getContext()).closeDialog();
                } else if (action == VideoMenuCallback.ACTION_UNSUBSCRIBE && isSubscriptionsSection()) {
                    removeItemAuthor(videoItem);
                    VideoMenuPresenter.instance(getContext()).closeDialog();
                } else if (action == VideoMenuCallback.ACTION_REMOVE_AUTHOR) {
                    removeItemAuthor(videoItem);
                }
            });
        }
    }

    @Override
    public void onScrollEnd(Video item) {
        if (item == null) {
            Log.e(TAG, "Can't scroll. Video is null.");
            return;
        }

        // The results of a search of the section come as it's read (see readSection), not from next pages of their own
        if (isSearchShown()) {
            return;
        }

        VideoGroup group = item.getGroup();

        continueGroup(group);
    }

    @Override
    public void onScrollNearEnd(Video item) {
        if (item == null) {
            Log.e(TAG, "Can't scroll. Video is null.");
            return;
        }

        // The results of a search of the section come as it's read (see readSection), not from next pages of their own
        if (isSearchShown()) {
            return;
        }

        continueGroup(item.getGroup(), false);
    }

    @Override
    public void onSectionFocused(int sectionId) {
        saveSelectedItems(); // save previous state
        mCurrentSection = findSectionById(sectionId);
        mCurrentVideo = null; // fast scroll through the sections (fix empty selected item)

        if (getView() != null) {
            getView().updateKindToggle();
        }

        updateCurrentSection();
        restoreSelectedItems(); // Don't place anywhere else
    }

    @Override
    public void onSectionLongPressed(int sectionId) {
        SectionMenuPresenter.instance(getContext()).showMenu(findSectionById(sectionId));
    }

    @Override
    public boolean hasPendingActions() {
        return RxHelper.isAnyActionRunning(mActions);
    }

    public boolean isItemPinned(Video item) {
        Collection<Video> items = getSidebarService().getPinnedItems();

        return items.contains(item);
    }

    public void moveSectionUp(BrowseSection section) {
        mCurrentSection = section; // move current focus
        getSidebarService().moveSectionUp(section.getId());
        updateSections();
    }

    public void moveSectionDown(BrowseSection section) {
        mCurrentSection = section; // move current focus
        getSidebarService().moveSectionDown(section.getId());
        updateSections();
    }

    public void sortSectionsByDefault() {
        getSidebarService().sortSectionsByDefault();
        updateSections();
    }

    /**
     * @param items pinned items of the sidebar (see SidebarService.getPinnedItems), the others come after them
     */
    public void setSectionsOrder(List<Video> items) {
        getSidebarService().setPinnedItemsOrder(items);
        // Once the moves stop: told at each one, with the key held down too (see ReorderListPreferenceDialogFragment)
        Utils.postDelayed(mUpdateSections, 500);
    }

    public void renameSection(BrowseSection section) {
        mCurrentSection = section; // move current focus
        getSidebarService().renameSection(section.getId(), section.getTitle());
        updateSections();
    }

    public void renameSection(Video section) {
        getSidebarService().renameSection(section.getId(), section.getTitle());
        updateSections();
    }

    public void enableAllSections(boolean enable) {
        enableSection(MediaGroup.TYPE_HISTORY, enable);
        enableSection(MediaGroup.TYPE_WATCH_LATER, enable);
        enableSection(MediaGroup.TYPE_USER_PLAYLISTS, enable);
        enableSection(MediaGroup.TYPE_SUBSCRIPTIONS, enable);
        enableSection(MediaGroup.TYPE_CHANNEL_UPLOADS, enable);
        enableSection(MediaGroup.TYPE_GAMING, enable);
        enableSection(MediaGroup.TYPE_MUSIC, enable);
        enableSection(MediaGroup.TYPE_NEWS, enable);
        enableSection(MediaGroup.TYPE_HOME, enable);
        enableSection(MediaGroup.TYPE_SHORTS, enable);
        enableSection(MediaGroup.TYPE_KIDS_HOME, enable);
        enableSection(MediaGroup.TYPE_SPORTS, enable);
        enableSection(MediaGroup.TYPE_LIVE, enable);
        enableSection(MediaGroup.TYPE_MY_VIDEOS, enable);
        enableSection(MediaGroup.TYPE_NOTIFICATIONS, enable);

        // Hidden by default (see SidebarService.initPinnedItems): only ever hidden here
        if (!enable) {
            enableSection(MediaGroup.TYPE_BLOCKED_CHANNELS, false);
            enableSection(MediaGroup.TYPE_BLOCKED_AI_CHANNELS, false);
        }
    }

    public void enableSection(int sectionId, boolean enable) {
        getSidebarService().enableSection(sectionId, enable);

        if (!enable && mCurrentSection != null && mCurrentSection.getId() == sectionId) {
            mCurrentSection = findNearestSection(sectionId);
        }

        updateSections();
    }

    /**
     * Saved also without the Browse screen (e.g. pinned from Search opened by a link or the voice search): the sidebar is made from
     * the saved items when it opens (see initPinnedSections)
     */
    public void pinItem(Video item) {
        int idx = getSidebarService().addPinnedItem(item);

        createPinnedMapping(item);

        BrowseSection newSection = createPinnedSection(item);
        if (!mSections.contains(newSection)) {
            // Past the end when stored items aren't shown (e.g. a section that isn't there anymore)
            if (idx != -1 && idx <= mSections.size()) {
                mSections.add(idx, newSection);
            } else {
                mSections.add(newSection);
            }
        }

        if (getView() != null) {
            // The error sections are shown first (see refreshSections)
            getView().addSection(idx != -1 ? idx + mErrorSections.size() : -1, newSection);
        }
    }

    /**
     * @return false when it isn't pinned: there's no Browse screen
     */
    public boolean pinItem(String title, int resId, ErrorFragmentData data) {
        if (getView() == null) {
            return false;
        }

        BrowseSection newSection = new BrowseSection(title.hashCode(), title, BrowseSection.TYPE_ERROR, resId, false, data);
        Helpers.removeIf(mErrorSections, section -> section.getId() == newSection.getId());
        mErrorSections.add(newSection);
        getView().addSection(0, newSection);

        return true;
    }

    private void appendToSections(String title, int resId, ErrorFragmentData data) {
        int id = title.hashCode();
        Helpers.removeIf(mSections, section -> section.getId() == id);
        mSections.add(new BrowseSection(id, title, BrowseSection.TYPE_ERROR, resId, false, data));
    }

    public void unpinItem(Video item) {
        getSidebarService().removePinnedItem(item);
        getGeneralData().removeSelectedItem(item.getId());

        BrowseSection section = null;

        for (BrowseSection cat : mSections) {
            if (cat.getId() == item.getId()) {
                section = cat;
                break;
            }
        }

        mGridMapping.remove(item.getId());

        if (getView() != null) {
            getView().removeSection(section);
        }
    }

    public void refresh() {
        refresh(true);
    }

    /**
     * The channel of a card of the row of a channel added to Home, which the card doesn't name (see HomeRowsData)
     */
    @Nullable
    public String findAddedHomeRowChannelId(Video video) {
        VideoGroup group = video != null ? video.getGroup() : null;

        return group != null ? mAddedHomeRowChannelIds.get(group) : null;
    }

    /**
     * Home is loaded again, with its rows in their new order (see HomeRowsData). From another section, it gets them when it's next shown.
     */
    public void updateHomeRows() {
        if (isHomeSection()) {
            refresh(false);
        }
    }

    public void refresh(boolean focusOnContent) {
        // Loaded again from YouTube: its shorts too, not the ones kept (see ContentService.getSubscriptionsShortsObserve)
        if (mCurrentSection != null && mCurrentSection.getId() == MediaGroup.TYPE_SUBSCRIPTIONS) {
            getContentService().clearSubscriptionsShorts();
        }

        updateCurrentSection();
        if (focusOnContent && getView() != null) {
            getView().focusOnContent();
        }
    }

    /**
     * The section shown can be searched (see searchSection)
     */
    public boolean canSearchSection() {
        return mCurrentSection != null && isSearchable(mCurrentSection.getId());
    }

    /**
     * The section can be searched when it's shown (see canSearchSection), whichever section is focused here: a view shows its section
     * before it's focused here (e.g. the search box of the modern skins, named after it at once). History, Subscriptions, Watch later
     * and My videos of the account signed in: signed out, History is the videos watched here that take its place, and the others have
     * none.
     */
    public boolean isSearchable(int sectionId) {
        return (sectionId == MediaGroup.TYPE_HISTORY || sectionId == MediaGroup.TYPE_SUBSCRIPTIONS
                || sectionId == MediaGroup.TYPE_WATCH_LATER || sectionId == MediaGroup.TYPE_MY_VIDEOS) && getSignInService().isSigned();
    }

    /**
     * The name of the search of the section (see isSearchable), one in every skin: Search history, Search subscriptions, Search Watch
     * later or Search My videos. In the search box of the modern skins before a query, on the keyboard of the search in both skins,
     * and on the item of its cards' menu (see VideoMenuPresenter).
     */
    public static int getSectionSearchName(int sectionId) {
        switch (sectionId) {
            case MediaGroup.TYPE_SUBSCRIPTIONS:
                return R.string.search_box_subscriptions;
            case MediaGroup.TYPE_WATCH_LATER:
                return R.string.search_box_watch_later;
            case MediaGroup.TYPE_MY_VIDEOS:
                return R.string.search_box_my_videos;
            default:
                return R.string.search_box_history;
        }
    }

    /**
     * The query whose results take the place of the cards of the section shown, null while its cards are shown
     */
    @Nullable
    public String getSectionSearchQuery() {
        return mSearchQuery;
    }

    /**
     * The results of a search take the place of the section's cards
     */
    private boolean isSearchShown() {
        return mSearchQuery != null && mSearchResults != null && isSection(mSearchResults.section.getId());
    }

    /**
     * Search inside the section shown, History (#187), Subscriptions, Watch later (#196) or My videos (#197): its videos whose title or
     * channel has each word of the query (see SectionSearch), in place of its cards, in its grid. Of the kind the section shows, its
     * videos or its shorts (see isShortsShown), Subscriptions' too (#211). The section is read a page at a time, the grid of the kind
     * it shows, and the ones found show as their pages come, the first of them in place of its cards; Watch later is read whole (see
     * readPlaylist). The section all read without one stays as it is and says so, as Search in playlist does (see
     * ChannelUploadsPresenter.onSearchSubmit). Back brings the section back (see onBack).
     */
    public void searchSection(@Nullable String query) {
        List<String> queryWords = PlaylistSearch.getQueryWords(query);

        if (getView() == null || !canSearchSection() || queryWords.isEmpty()) {
            return;
        }

        RxHelper.disposeActions(mSearchAction);

        SectionResults results = new SectionResults(mCurrentSection, query.trim(), queryWords);
        mSearchResults = results;
        mIsSearchPaused = false;
        getView().showProgressBar(true);

        if (results.isPlaylist) {
            readPlaylist(results);
            return;
        }

        // Of the kind shown: the other kind loads the section again, which starts the reading again (see resetSectionSearch)
        if (mSectionSearch == null || mSectionSearchId != mCurrentSection.getId()) {
            mSectionSearch = new SectionSearch();
            mSectionSearchId = mCurrentSection.getId();
        }

        // The pages read before at once, then the rest of the section
        showSectionResults(results, mSectionSearch.find(queryWords, 0));
        readSection(results);
    }

    /**
     * Reads on for the search: Watch later whole (see readPlaylist), the other sections from the page after the last one read (see
     * readSection)
     */
    private void readResults(SectionResults results) {
        if (results.isPlaylist) {
            readPlaylist(results);
        } else {
            readSection(results);
        }
    }

    /**
     * Search inside Watch later (#196): the playlist read whole, as Search in playlist reads one (see ChannelUploadsPresenter
     * .getPlaylistVideos), its pages several at once rather than one after another as the section's, and kept for the next search while
     * it's shown. Thousands of videos: they're matched off the main thread, and only the ones found are looked up for what hides some of
     * them, as the section's pages are (see updateVideoGrid). They show at once, the ones of the kind it shows (see SectionResults).
     */
    private void readPlaylist(SectionResults results) {
        if (getView() == null) {
            return;
        }

        PlaylistSearch.Videos read = mPlaylistVideos;
        Observable<PlaylistSearch.Videos> playlist = read != null ? Observable.just(read) :
                getContentService().getPlaylistVideosObserve(WatchLaterManager.WATCH_LATER_PLAYLIST_ID)
                        .observeOn(Schedulers.computation())
                        .map(group -> new PlaylistSearch.Videos(group, results.section.getTitle()))
                        .observeOn(AndroidSchedulers.mainThread())
                        // Not after the section is loaded again: that disposes the search first (see resetSectionSearch)
                        .doOnNext(videos -> mPlaylistVideos = videos);

        mSearchAction = playlist
                .concatMap(videos -> {
                    List<Video> found = videos.find(results.queryWords);
                    Observable<MediaGroup> group = Observable.just(PlaylistSearch.toMediaGroup(found, MediaGroup.TYPE_WATCH_LATER));

                    return HiddenVideoResolver.resolveGroup(getContext(), VideoCategoryManager.instance(getContext()).resolveGroup(group),
                            results.section).map(unused -> found);
                })
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                        found -> {
                            showSectionResults(results, found);

                            if (getView() != null) {
                                getView().showProgressBar(false);
                            }

                            if (!results.isShown) {
                                MessageHelpers.showMessage(getContext(), R.string.nothing_found);
                            }
                        },
                        error -> {
                            Log.e(TAG, "searchSection error: %s", error.getMessage());

                            if (getView() != null) {
                                getView().showProgressBar(false);
                            }

                            // Says why and the server's host (e.g. "HTTP 429 (www.youtube.com)"). The next search reads it again.
                            MessageHelpers.showLongMessage(getContext(), ErrorMessages.describe(error));
                        });
    }

    /**
     * Reads the next page of the section and shows what the search finds in it, then the one after, till the section is all read. A
     * search that found nothing in all of it says so.
     */
    private void readSection(SectionResults results) {
        SectionSearch sectionSearch = mSectionSearch;

        if (sectionSearch == null || getView() == null) {
            return;
        }

        if (sectionSearch.isComplete()) {
            getView().showProgressBar(false);

            if (!results.isShown) {
                MessageHelpers.showMessage(getContext(), R.string.nothing_found);
            }

            return;
        }

        // The grid the section shows: of its kind (e.g. the shorts of History), each next page too (see getGridObservable)
        MediaGroup lastPage = sectionSearch.getLastPage();
        Observable<MediaGroup> page = lastPage != null ? getContentService().continueGroupObserve(lastPage) :
                getGridObservable(results.section.getId());

        // As the section's pages are (see updateVideoGrid): what hides some of their videos is known before they're matched
        mSearchAction = HiddenVideoResolver.resolveGroup(getContext(), VideoCategoryManager.instance(getContext()).resolveGroup(page),
                        results.section)
                .subscribe(
                        mediaGroup -> {
                            int from = sectionSearch.size();
                            sectionSearch.addPage(mediaGroup);
                            showSectionResults(results, sectionSearch.find(results.queryWords, from));
                        },
                        error -> {
                            Log.e(TAG, "searchSection error: %s", error.getMessage());

                            // No page after the last one read (e.g. the next one came back empty)
                            if (ErrorMessages.isEmptyResult(error)) {
                                sectionSearch.setComplete();
                                readSection(results);
                                return;
                            }

                            if (getView() != null) {
                                getView().showProgressBar(false);
                            }

                            // A request that failed says why and the server's host (e.g. "HTTP 429 (www.youtube.com)"). The next search
                            // reads on from the page before it.
                            MessageHelpers.showLongMessage(getContext(), ErrorMessages.describe(error));
                        },
                        () -> readSection(results));
    }

    /**
     * The videos found in a page, in the grid after the ones found before. The first of them take the place of the section's cards, and
     * are selected.
     */
    private void showSectionResults(SectionResults results, List<Video> found) {
        if (getView() == null || found.isEmpty() || !isSection(results.section.getId())) {
            return;
        }

        int videoCount = results.videos.getSize();

        for (Video video : found) {
            if (results.isOfKind(video)) {
                results.videos.add(video);
            }
        }

        // Left out when hidden (see VideoGroup.add), as on the section's cards
        if (results.videos.getSize() == videoCount) {
            return;
        }

        if (!results.isShown) {
            if (mSearchQuery == null) {
                mSearchVideo = mCurrentVideo;
            }

            mSearchQuery = results.query;
            results.isShown = true;
            // The section's loads and next pages: their cards would go among the results
            disposeActions();
            getView().showProgressBar(false);

            VideoGroup clear = VideoGroup.from(results.section);
            clear.setAction(VideoGroup.ACTION_REPLACE);
            getView().updateSection(clear);
        }

        // The same group each time: only the videos not shown yet are added (see VideoGroupObjectAdapter)
        getView().updateSection(results.videos);
        mBrowseProcessor.process(results.videos);

        if (videoCount == 0) {
            getView().setSectionSearchQuery(results.query);
            getView().focusOnContent();
        }
    }

    /**
     * The results of one search of a section, in its grid: its videos or its shorts, the kind the section shows (see isShortsShown).
     * Subscriptions' grid of videos has no shorts: YouTube's Subscriptions has its shorts on a shelf of their own, which its grid leaves
     * out; its grid of shorts is read from its channels (see ContentService.getSubscriptionsShortsObserve).
     */
    private final class SectionResults {
        final BrowseSection section;
        final String query;
        final List<String> queryWords;
        final VideoGroup videos;
        // Watch later: read whole (see readPlaylist), not a page at a time
        final boolean isPlaylist;
        // The shorts of the section, not its videos
        final boolean isShorts;
        // Shown in place of the section's cards
        boolean isShown;

        SectionResults(BrowseSection section, String query, List<String> queryWords) {
            this.section = section;
            this.query = query;
            this.queryWords = queryWords;
            videos = VideoGroup.from(section, -1);
            isPlaylist = section.getId() == MediaGroup.TYPE_WATCH_LATER;
            isShorts = isShortsShown(section.getId());
        }

        /**
         * Of the kind the section shows. The pages of the others are of that kind (see getGridObservable). Watch later, read whole,
         * has both: its shorts are told apart as everything tells them (see Video.isShorts, YouTubeHelper.isShort).
         */
        boolean isOfKind(Video video) {
            if (!isPlaylist) {
                return true;
            }

            return video.isShorts == isShorts;
        }
    }

    /**
     * Back while the results of a search of the section are shown: the section again. Its grid selects the card selected before when
     * it's among the ones shown.
     * @return true when they were
     */
    public boolean onBack() {
        if (mSearchQuery == null) {
            // A search still running ends with the screen or the section
            if (RxHelper.isAnyActionRunning(mSearchAction)) {
                RxHelper.disposeActions(mSearchAction);

                if (getView() != null) {
                    getView().showProgressBar(false);
                }
            }

            return false;
        }

        Video selected = mSearchVideo;

        // Loaded again: a result watched meanwhile is on top now. Not refreshed (see refresh): the shorts of Subscriptions kept are
        // still its shorts, read again they'd take long.
        updateCurrentSection();

        if (getView() != null) {
            getView().focusOnContent();
            getView().selectSectionItem(selected);
        }

        return true;
    }

    private void resetSectionSearch() {
        RxHelper.disposeActions(mSearchAction);
        boolean isShown = mSearchQuery != null;
        mSearchQuery = null;
        mSearchVideo = null;
        // The section loaded again can have more videos on top: the next search reads it again
        mSectionSearch = null;
        mSectionSearchId = -1;
        mPlaylistVideos = null;
        mSearchResults = null;
        mIsSearchPaused = false;

        if (isShown && getView() != null) {
            getView().setSectionSearchQuery(null);
        }
    }

    private void updateRefreshTime() {
        mLastUpdateTimeMs = System.currentTimeMillis();
    }

    private void updateCurrentSection() {
        disposeActions();
        // The section loaded again (shown again, refreshed, another account): the section, not the results of a search of it
        resetSectionSearch();

        if (getView() == null || mCurrentSection == null) {
            return;
        }

        Log.d(TAG, "Update section %s", mCurrentSection.getTitle());
        updateSection(mCurrentSection);
    }

    private void updateSection(BrowseSection section) {
        mIsChannelContent = false;

        switch (section.getType()) {
            case BrowseSection.TYPE_GRID:
            case BrowseSection.TYPE_SHORTS_GRID:
                if (mGridMapping.containsKey(section.getId())) {
                    Observable<MediaGroup> group = getGridObservable(section.getId());
                    updateVideoGrid(section, group, section.isAuthOnly());
                } else if (mLocalGridMappings.containsKey(section.getId())) {
                    Callable<List<Video>> localVideos = mLocalGridMappings.get(section.getId());
                    updateLocalGrid(section, localVideos);
                }
                break;
            case BrowseSection.TYPE_ROW:
                if (section.getId() == MediaGroup.TYPE_HIDDEN_VIDEOS) {
                    updateHiddenVideoRows(section);
                    break;
                }

                Observable<List<MediaGroup>> groups = mRowMapping.get(section.getId());
                updateVideoRows(section, groups, section.isAuthOnly());
                break;
            case BrowseSection.TYPE_SETTINGS_GRID:
                Callable<List<SettingsItem>> items = mSettingsGridMapping.get(section.getId());
                updateSettingsGrid(section, items);
                break;
            case BrowseSection.TYPE_MULTI_GRID:
                // The channels load again: the uploads beside them go with them
                mUploadsChannel = null;
                Observable<MediaGroup> group2 = mGridMapping.get(section.getId());
                updateVideoGrid(section, group2, 0, section.isAuthOnly());
                break;
            case BrowseSection.TYPE_ERROR:
                getView().showProgressBar(false);
                break;
        }

        updateRefreshTime();
    }

    private void updateSettingsGrid(BrowseSection section, Callable<List<SettingsItem>> items) {
        getView().updateSection(SettingsGroup.from(Helpers.get(items), section));
        getView().showProgressBar(false);
    }

    private void updateLocalGrid(BrowseSection section, Callable<List<Video>> items) {
        VideoGroup videoGroup = VideoGroup.from(Helpers.get(items), section);
        videoGroup.setAction(VideoGroup.ACTION_REPLACE);
        videoGroup.setId(videoGroup.hashCode());
        videoGroup.setTitle(section.getTitle());
        getView().updateSection(videoGroup);
        getView().showProgressBar(false);
    }

    /**
     * A row per section the videos were hidden from (see HiddenVideosData.sortForRows), the newest hidden first. Kept on the device:
     * signed out too, and nothing to load or continue.
     */
    private void updateHiddenVideoRows(BrowseSection section) {
        VideoGroup clear = VideoGroup.from(section);
        clear.setAction(VideoGroup.ACTION_REPLACE);
        getView().updateSection(clear);

        List<HiddenVideosData.Section> hiddenSections = HiddenVideosData.sortForRows(HiddenVideosData.instance(getContext()).getSections(),
                getSidebarService().getDefaultSections().values());

        for (HiddenVideosData.Section hidden : hiddenSections) {
            // A list of its own: the row's cards are removed from it (see VideoGroup.remove)
            VideoGroup row = VideoGroup.from(new ArrayList<>(hidden.videos), section, -1);
            row.setId(row.hashCode());
            row.setTitle(getHiddenVideosRowTitle(hidden));
            getView().updateSection(row);
        }

        getView().showProgressBar(false);
    }

    /**
     * The section's title of now: a pinned one (e.g. a channel) can be renamed, otherwise the one it had when a video was hidden there
     */
    private String getHiddenVideosRowTitle(HiddenVideosData.Section hidden) {
        switch (hidden.sectionId) {
            case SectionFilterData.SECTION_CHANNEL_GROUPS:
                return getContext().getString(R.string.subscription_groups);
            case MediaGroup.TYPE_SEARCH:
                return getContext().getString(R.string.action_search);
            case MediaGroup.TYPE_CHANNEL:
                return getContext().getString(R.string.unhide_channel_pages);
            case MediaGroup.TYPE_SUGGESTIONS:
                return getContext().getString(R.string.suggestions);
        }

        for (Entry<Integer, Integer> defaultSection : getSidebarService().getDefaultSections().entrySet()) {
            if (defaultSection.getValue() == hidden.sectionId) {
                return getContext().getString(defaultSection.getKey());
            }
        }

        BrowseSection pinned = findSectionById(hidden.sectionId);

        return pinned != null ? pinned.getTitle() : hidden.title;
    }

    private void updateVideoRows(BrowseSection section, Observable<List<MediaGroup>> groups, boolean authCheck) {
        Log.d(TAG, "loadRowsHeader: Start loading section: " + section.getTitle());

        authCheck(authCheck, () -> updateVideoRows(section, groups));
    }

    private void updateVideoGrid(BrowseSection section, Observable<MediaGroup> group, boolean authCheck) {
        updateVideoGrid(section, group, -1, authCheck);
    }

    private void updateVideoGrid(BrowseSection section, Observable<MediaGroup> group, int column, boolean authCheck) {
        Log.d(TAG, "loadMultiGridHeader: Start loading section: " + section.getTitle());

        authCheck(authCheck, () -> updateVideoGrid(section, group, column));
    }

    private void updateVideoRows(BrowseSection section, Observable<List<MediaGroup>> groups) {
        Log.d(TAG, "updateRowsHeader: Start loading section: " + section.getTitle());

        disposeActions();

        if (getView() == null) {
            Log.e(TAG, "Browse view has been unloaded from the memory. Low RAM?");
            getViewManager().startView(BrowseView.class);
            return;
        }
        
        getView().showProgressBar(true);

        if (section.getId() == MediaGroup.TYPE_HOME) {
            // a request that hangs (2 min without an answer): loaded again
            mHomeInFlight = true;
            mHomeLoadStartMs = System.currentTimeMillis();
            Utils.removeCallbacks(mHomeWatchdog);
            Utils.removeCallbacks(mHomeWatchdogRef);
            Utils.postDelayed(mHomeWatchdog, 20_000);
        }

        VideoGroup firstGroup = VideoGroup.from(section);
        firstGroup.setAction(VideoGroup.ACTION_REPLACE);
        getView().updateSection(firstGroup);

        // Electric Eel (Oma & Opa): Home as it was last time (see HomeCache), at once and without loading. YouTube is asked again only
        // when what's kept is older than 10 minutes (and there's a line), in the background: its rows are kept for the next time and
        // not swapped in under the eyes (that lagged).
        boolean[] showingCache = {false};
        List<VideoGroup> freshRows = new ArrayList<>();
        Runnable[] showCacheNow = {null};
        if (section.getId() == MediaGroup.TYPE_HOME && groups != null) {
            ++mHomeLoadToken;
            List<VideoGroup> cached = com.liskovsoft.smartyoutubetv2.common.offline.HomeCache.load(getContext(), section);
            if (!cached.isEmpty()) {
                showingCache[0] = true;
                for (VideoGroup row : cached) {
                    getView().updateSection(row);
                }
                getView().showProgressBar(false);
                if (com.liskovsoft.smartyoutubetv2.common.offline.HomeCache.ageMs(getContext()) < 10 * 60_000L
                        || !com.liskovsoft.smartyoutubetv2.common.offline.OmaOpaSetup.isOnline(getContext())) {
                    mHomeInFlight = false;
                    return;     // fresh enough (or no line): nothing loaded at all
                }
            }
        }

        if (groups == null) {
            // No group. Maybe just clear.
            getView().showProgressBar(false);
            return;
        }

        // While it loads, not after: the first video's player can take longer than the section
        MediaServiceManager.instance().warmUpPlaybackOnLoad();

        // Not where Home is loaded: a load of its content elsewhere (e.g. the preview of KeywordFilterSettingsPresenter) runs alongside
        if (section.getId() == MediaGroup.TYPE_HOME) {
            mAddedHomeRows.clear();
            mAddedHomeRowChannelIds.clear();
        }

        AtomicInteger groupIndex = new AtomicInteger(-1);
        // The top row (Recommended) mixes everything: the categories leave it its single video (see VideoGroup.hideCategoryRowIfNeeded)
        AtomicBoolean isTopRowPending = new AtomicBoolean(true);
        // The rows of this load share it: a video is kept by the first row that has it
        DuplicateFilter duplicateFilter = DuplicatesData.instance(getContext()).isSectionEnabled(section.getId()) ? new DuplicateFilter() : null;

        // Electric Eel (Oma & Opa): Home has its first three rows only (more aren't looked at): no more loaded once they're shown
        int[] homeShown = {0};
        List<VideoGroup> homeOthers = new ArrayList<>();      // rows not about music: only if there aren't 3 that are
        Disposable[] self = {null};
        Disposable updateAction = HiddenVideoResolver.resolveGroups(getContext(), VideoCategoryManager.instance(getContext()).resolveGroups(groups), section)
                // The rows that lost their videos to Hide content get the next ones before they're shown. Not the hidden ones: they're
                // kept as they are (see isHiddenRow).
                .concatMap(mediaGroups -> {
                    List<VideoGroup> rows = createRowGroups(section, mediaGroups, groupIndex, isTopRowPending, duplicateFilter);

                    return MediaServiceManager.instance().fillRowGroups(getContext(), getShownRows(rows), this::continueGroupObserve)
                            .map(filled -> rows);
                })
                .subscribe(
                        videoGroups -> {
                            if (section.getId() == MediaGroup.TYPE_HOME) {
                                mHomeInFlight = false;
                            }
                            // E.g. the app is closing while the rows are filled
                            if (getView() == null) {
                                Log.e(TAG, "Can't show the rows. The view is null.");
                                return;
                            }

                            getView().showProgressBar(false);

                            if (section.getId() == MediaGroup.TYPE_HOME) {
                                boolean any = false;
                                for (VideoGroup g : videoGroups) {
                                    if (!isHiddenRow(g) && g.getVideos() != null && !g.getVideos().isEmpty()) {
                                        any = true;
                                        freshRows.add(g);
                                    }
                                }
                                if (any) {
                                    // kept for the next time: the music rows first (3 are kept)
                                    List<VideoGroup> keep = new ArrayList<>();
                                    for (VideoGroup g : freshRows) if (isMusicRow(g)) keep.add(g);
                                    for (VideoGroup g : freshRows) if (!isMusicRow(g)) keep.add(g);
                                    com.liskovsoft.smartyoutubetv2.common.offline.HomeCache.save(getContext(), keep);
                                }
                                if (showingCache[0]) {
                                    // the kept rows stay as they are while they're looked at (no jumping, no reload under the
                                    // focus): the new ones are shown the next time Home opens
                                    return;
                                }
                            }

                            for (VideoGroup videoGroup : videoGroups) {
                                // Hidden as a whole (see createRowGroups): kept by the view, to show when the filters change. Not
                                // continued.
                                if (isHiddenRow(videoGroup)) {
                                    getView().updateSection(videoGroup);
                                    continue;
                                }

                                if (section.getId() == MediaGroup.TYPE_HOME) {
                                    if (homeShown[0] >= HOME_ROWS) {
                                        continue;
                                    }
                                    // Electric Eel (Oma & Opa): Start shows 3 rows about music; the others only to fill up (at the end)
                                    if (!isMusicRow(videoGroup)) {
                                        if (homeOthers.size() < HOME_ROWS) homeOthers.add(videoGroup);
                                        continue;
                                    }
                                    homeShown[0]++;
                                }

                                getView().updateSection(videoGroup);
                                mBrowseProcessor.process(videoGroup);
                                MediaServiceManager.instance().warmUpPlaybackIfNeeded(videoGroup);

                                continueGroupIfNeeded(videoGroup, false);
                            }

                            if (section.getId() == MediaGroup.TYPE_HOME && homeShown[0] >= HOME_ROWS && self[0] != null) {
                                self[0].dispose();
                            }

                        },
                        error -> {
                            Log.e(TAG, "updateRowsHeader error: %s", error.getMessage());
                            if (section.getId() == MediaGroup.TYPE_HOME) mHomeInFlight = false;
                            // nothing came: the kept rows at once (not after the 2.5 s)
                            if (showCacheNow[0] != null) showCacheNow[0].run();
                            handleLoadError(error);
                        }, () -> {
                            if (section.getId() == MediaGroup.TYPE_HOME) {
                                mHomeInFlight = false;
                                // fewer than 3 about music: filled up with the others
                                for (VideoGroup g : homeOthers) {
                                    if (homeShown[0] >= HOME_ROWS || getView() == null) break;
                                    homeShown[0]++;
                                    getView().updateSection(g);
                                    mBrowseProcessor.process(g);
                                    continueGroupIfNeeded(g, false);
                                }
                            }
                            if (showCacheNow[0] != null) showCacheNow[0].run();
                            handleLoadError(null);
                        });

        self[0] = updateAction;
        mActions.add(updateAction);
    }

    private static final int HOME_ROWS = 3;

    private static final String[] MUSIC_WORDS = {"musik", "music", "mix", "song", "hit", "chart", "playlist", "album", "künstler",
            "artist", "konzert", "concert", "radio", "schlager", "karaoke", "dance", "tanz", "volksmusik", "oldies", "rock", "pop"};

    /** a row about music (by its title) */
    private static boolean isMusicRow(VideoGroup g) {
        String t = g != null ? g.getTitle() : null;
        if (t == null) return false;
        t = t.toLowerCase(java.util.Locale.ROOT);
        for (String w : MUSIC_WORDS) if (t.contains(w)) return true;
        return false;
    }

    /**
     * @param isTopRowPending the top row of the load isn't made yet
     * @param duplicateFilter the videos of the rows created before, or null to keep them
     * @return the rows, the ones hidden as a whole too (see isHiddenRow)
     */
    private List<VideoGroup> createRowGroups(BrowseSection section, List<MediaGroup> mediaGroups, AtomicInteger groupIndex,
                                             AtomicBoolean isTopRowPending, DuplicateFilter duplicateFilter) {
        List<VideoGroup> result = new ArrayList<>();

        filterHomeIfNeeded(mediaGroups);

        for (MediaGroup mediaGroup : mediaGroups) {
            // Its items all left out by Hide content are kept, to show when it changes (see MediaGroup.getAllMediaItems)
            if (mediaGroup.isEmpty() && mediaGroup.getAllMediaItems() == null) {
                Log.e(TAG, "loadRowsHeader: MediaGroup is empty. Group Name: " + mediaGroup.getTitle());
                continue;
            }

            // Before its videos: a subscription group may hide its channels from the Subscriptions row (see ChannelGroupFilter)
            Row addedRow = mAddedHomeRows.get(mediaGroup);
            VideoGroup videoGroup = VideoGroup.from(mediaGroup, section, groupIndex.get() + 1, duplicateFilter, addedRow);
            videoGroup.setTopRow(!mediaGroup.isEmpty() && isTopRowPending.getAndSet(false));
            // A row about a hidden topic, or that the categories left a single video
            videoGroup.hideCategoryRowIfNeeded();

            if (section.getId() == MediaGroup.TYPE_USER_PLAYLISTS && YouTubeMediaItemService.instance().isKeptOnDevice(mediaGroup)) {
                // Apart from one on YouTube of the same title: they're separate playlists
                videoGroup.setTitle(String.format("%s %s %s", videoGroup.getTitle(), Video.TERTIARY_TEXT_DELIM,
                        getContext().getString(R.string.on_this_device)));
            }

            // Named after the channel, the subscription group, or Subscriptions
            if (addedRow != null) {
                String title = getAddedHomeRowTitle(addedRow);

                if (title != null) {
                    videoGroup.setTitle(title);
                }

                if (addedRow.type == Row.TYPE_CHANNEL) {
                    mAddedHomeRowChannelIds.put(videoGroup, addedRow.channelId);
                }
            }

            if (TextUtils.isEmpty(videoGroup.getTitle())) {
                videoGroup.setTitle(getContext().getString(R.string.suggestions));
            }

            result.add(videoGroup);

            // Not in the order of the rows shown
            if (isHiddenRow(videoGroup)) {
                continue;
            }

            groupIndex.incrementAndGet();
        }

        return result;
    }

    /**
     * A card alone says nothing, e.g. "More music" of a row that lost its videos to Hide content. A hidden row of channels or topics,
     * one the categories hide, or one whose items the service's Hide content left out (e.g. the shorts of Home with Hide Shorts) isn't
     * continued in search of cards to show (see GroupFiller). The view keeps them, to show when the filters change
     * (see ShownVideoFilter).
     */
    private static boolean isHiddenRow(VideoGroup videoGroup) {
        MediaGroup mediaGroup = videoGroup.getMediaGroup();

        return videoGroup.hasOnlyHiddenVideos() || videoGroup.isHiddenRow() || (mediaGroup != null && mediaGroup.isEmpty());
    }

    private static List<VideoGroup> getShownRows(List<VideoGroup> rows) {
        List<VideoGroup> result = new ArrayList<>();

        for (VideoGroup row : rows) {
            if (!isHiddenRow(row)) {
                result.add(row);
            }
        }

        return result;
    }

    /**
     * A subscription group under its title of now: it can be renamed
     */
    @Nullable
    private String getAddedHomeRowTitle(Row row) {
        if (row.type == Row.TYPE_SUBSCRIPTIONS) {
            return getContext().getString(R.string.header_subscriptions);
        }

        if (row.type == Row.TYPE_CHANNEL_GROUP) {
            ItemGroup group = ChannelGroupServiceWrapper.instance(getContext()).findChannelGroupById(row.channelGroupId);

            if (group != null) {
                return group.getTitle();
            }
        }

        return row.title;
    }

    /**
     * The cards of the playlists kept on this device in the Playlists section say so: one on YouTube may have the same title, and
     * they're separate playlists
     */
    private void markKeptOnDevice(BrowseSection section, VideoGroup group) {
        if (section.getId() != MediaGroup.TYPE_USER_PLAYLISTS || group.getVideos() == null) {
            return;
        }

        for (Video video : group.getVideos()) {
            if (video.mediaItem != null && YouTubeMediaItemService.instance().isKeptOnDevice(video.mediaItem)) {
                video.secondTitle = getContext().getString(R.string.on_this_device);
            }
        }
    }

    private void updateVideoGrid(BrowseSection section, Observable<MediaGroup> group, int column) {
        disposeActions();

        if (getView() == null) {
            Log.e(TAG, "Browse view has been unloaded from the memory. Low RAM?");
            getViewManager().startView(BrowseView.class);
            return;
        }

        Log.d(TAG, "updateGridHeader: Start loading section: " + section.getTitle());

        getView().showProgressBar(true);

        // Stay on the same group in case of multiple subscribe calls
        VideoGroup baseGroup = VideoGroup.from(section, column);
        baseGroup.setAction(VideoGroup.ACTION_REPLACE);
        getView().updateSection(baseGroup);

        if (group == null) {
            // No group. Maybe just clear.
            getView().showProgressBar(false);
            return;
        }

        // While it loads, not after: the first video's player can take longer than the section
        MediaServiceManager.instance().warmUpPlaybackOnLoad();
        // The first page has no card to show and its next pages are read for some (e.g. Watch later's shorts further down): its end
        // isn't an empty section, the end of that reading is (see continueGroup)
        AtomicBoolean isReadOn = new AtomicBoolean();

        Disposable updateAction = HiddenVideoResolver.resolveGroup(getContext(), VideoCategoryManager.instance(getContext()).resolveGroup(group), section)
                .subscribe(
                        mediaGroup -> {
                            if (getView() == null) {
                                Log.e(TAG, "Browse view has been unloaded from the memory. Low RAM?");
                                getViewManager().startView(BrowseView.class);
                                return;
                            }

                            getView().showProgressBar(false);

                            VideoGroup videoGroup = VideoGroup.from(baseGroup, mediaGroup);
                            markKeptOnDevice(section, videoGroup);
                            // The grid of History: the videos or the shorts watched here, of the kind it shows. A first page without
                            // one of the kind isn't an empty History when it has a next page (e.g. its shorts are further down).
                            appendLocalHistory(videoGroup, section.getType() == BrowseSection.TYPE_SHORTS_GRID,
                                    videoGroup.isEmpty() && mediaGroup.getNextPageKey() == null);
                            getView().updateSection(videoGroup);
                            mBrowseProcessor.process(videoGroup);
                            MediaServiceManager.instance().warmUpPlaybackIfNeeded(videoGroup);

                            // The uploads beside the channels of Channels with none to show and no next page (e.g. a channel without
                            // shorts, see toggleKind): its empty state takes their place, the channels stay (see mIsChannelContent).
                            // The view isn't empty, it has the channels: nothing else says so, and a next page can't be read.
                            if (mIsChannelContent && column == 1 && videoGroup.isEmpty() && mediaGroup.getNextPageKey() == null) {
                                showNothing();
                                return;
                            }

                            isReadOn.set(continueGroupIfNeeded(videoGroup) && videoGroup.isEmpty());
                        },
                        error -> {
                            Log.e(TAG, "updateGridHeader error: %s", error.getMessage());

                            if (ErrorMessages.isEmptyResult(error) && showLocalHistoryIfEmpty()) {
                                return;
                            }

                            handleLoadError(error);
                        }, () -> {
                            if (isReadOn.get() || showLocalHistoryIfEmpty()) {
                                return;
                            }

                            handleLoadError(null);
                        });

        mActions.add(updateAction);
    }

    private void continueGroup(VideoGroup group) {
        continueGroup(group, true);
    }

    private void continueGroup(VideoGroup group, boolean showLoading) {
        continueGroup(group, showLoading, 0);
    }

    /**
     * @param duplicatePages the pages just before this one that had only videos the rows already have (see DuplicateFilter)
     */
    private void continueGroup(VideoGroup group, boolean showLoading, int duplicatePages) {
        if (getView() == null) {
            Log.e(TAG, "Can't continue group. The view is null.");
            return;
        }

        if (group == null) {
            Log.e(TAG, "Can't continue group. The group is null.");
            return;
        }

        if (getCurrentSection() != null && (mLocalGridMappings.containsKey(getCurrentSection().getId())
                || getCurrentSection().getId() == MediaGroup.TYPE_HIDDEN_VIDEOS)) {
            Log.d(TAG, "Local section doesn't assume a continuation...");
            return;
        }

        Log.d(TAG, "continueGroup: start continue group: " + group.getTitle());

        // Small amount of items == small load time. Loading bar are useless?
        if (showLoading) {
            getView().showProgressBar(true);
        }

        int size = group.getSize();
        int duplicateCount = group.getDuplicateCount();

        Disposable continueAction = continueGroupObserve(group)
                .subscribe(
                        continueGroup -> {
                            if (getView() == null) {
                                Log.e(TAG, "Can't continue group. The view is null.");
                                return;
                            }

                            getView().showProgressBar(false);

                            VideoGroup videoGroup = VideoGroup.from(group, continueGroup);
                            getView().updateSection(videoGroup);
                            mBrowseProcessor.process(videoGroup);

                            // Nothing new to show: the row would stop at the card that asked for the page
                            if (videoGroup.getSize() == size && videoGroup.getDuplicateCount() > duplicateCount
                                    && videoGroup.getNextPageKey() != null && duplicatePages + 1 < MAX_DUPLICATE_PAGES) {
                                continueGroup(videoGroup, showLoading, duplicatePages + 1);
                                return;
                            }

                            // Read on for a first page with no card to show, without one (see updateVideoGrid): the section is empty
                            if (!continueGroupIfNeeded(videoGroup, showLoading) && getView().isEmpty() && !showLocalHistoryIfEmpty()) {
                                handleLoadError(null);
                            }
                        },
                        error -> {
                            Log.e(TAG, "continueGroup error: %s", error.getMessage());
                            if (getView() != null) {
                                getView().showProgressBar(false);

                                // Read on for a first page with no card to show, and failed (see updateVideoGrid): why, and the server's host
                                if (getView().isEmpty() && !(ErrorMessages.isEmptyResult(error) && showLocalHistoryIfEmpty())) {
                                    handleLoadError(error);
                                }
                            }
                        },
                        () -> {
                            if (getView() != null) {
                                getView().showProgressBar(false);
                            }
                        }
                );

        mActions.add(continueAction);
    }

    private Observable<MediaGroup> continueGroupObserve(VideoGroup group) {
        MediaGroup mediaGroup = group.getMediaGroup();

        //if (mediaGroup.getType() == MediaGroup.TYPE_SUGGESTIONS) { // Pinned playlist
        //    continuation = mItemService.continueGroupObserve(mediaGroup);
        //} else {
        //    continuation = getContentService().continueGroupObserve(mediaGroup);
        //}

        return HiddenVideoResolver.resolveGroup(getContext(),
                VideoCategoryManager.instance(getContext()).resolveGroup(getContentService().continueGroupObserve(mediaGroup)), group.getSection());
    }

    private void authCheck(boolean check, Runnable callback) {
        if (!check) {
            callback.run();
            return;
        }

        getView().showProgressBar(true);

        if (getSignInService().isSigned()) {
            callback.run();
        } else if (getView() != null) {
            if (isHistorySection() && !VideoStateService.instance(getContext()).isEmpty()) {
                updateLocalHistory();
            } else {
                getView().showProgressBar(false);
                showNothing();
            }
        }
    }

    /**
     * Most tiny ui has 8 cards in a row or 24 in grid.
     */
    private boolean continueGroupIfNeeded(VideoGroup group) {
        return continueGroupIfNeeded(group, true);
    }

    /**
     * Most tiny ui has 8 cards in a row or 24 in grid.
     * @return its next page is read
     */
    private boolean continueGroupIfNeeded(VideoGroup group, boolean showLoading) {
        if (MediaServiceManager.instance().shouldContinueTheGroup(getContext(), group, isGridSection())) {
            continueGroup(group, showLoading);
            return true;
        }

        return false;
    }

    private void disposeActions() {
        RxHelper.disposeActions(mActions);
        Utils.removeCallbacks(mRefreshSection);
        mLastUpdateTimeMs = -1;
        mBrowseProcessor.dispose();
    }

    /**
     * The uploads of the channel beside the channels of Channels, of the kind of its Videos/Shorts toggle (see toggleKind): its videos,
     * or its shorts. Cleared without a channel.
     */
    private void updateChannelUploadsMultiGrid(Video item) {
        if (mCurrentSection == null) {
            return;
        }

        mUploadsChannel = item;
        mIsChannelContent = Skins.getTraits().keepsSectionOnChannelError();
        ChannelUploadsPresenter uploads = ChannelUploadsPresenter.instance(getContext());
        updateVideoGrid(mCurrentSection, item != null && isShortsShown(MediaGroup.TYPE_CHANNEL_UPLOADS) ?
                uploads.obtainShortsObservable(item) : uploads.obtainUploadsObservable(item), 1, false);
    }

    private boolean belongsToChannelUploadsMultiGrid(Video item) {
        return isMultiGridChannelUploadsSection() && belongsToChannelUploads(item);
    }

    private boolean belongsToChannelUploads(Video item) {
        return item.belongsToChannelUploads() && !item.hasVideo();
    }

    @Nullable
    public BrowseSection getCurrentSection() {
        return mCurrentSection;
    }

    /**
     * The sidebar sections with videos from YouTube (e.g. not Channels, Settings or the playback queue)
     */
    public List<BrowseSection> getVideoSections() {
        List<BrowseSection> result = new ArrayList<>();

        for (BrowseSection section : mSections) { // contains sections and pinned items!
            int sectionId = section.getId();

            if (section.isEnabled() && sectionId != MediaGroup.TYPE_CHANNEL_UPLOADS &&
                    (mRowMapping.containsKey(sectionId) || mGridMapping.containsKey(sectionId))) {
                result.add(section);
            }
        }

        return result;
    }

    /**
     * The rows of a section from {@link #getVideoSections}, in parts. A grid is one row, only its first page.
     */
    @Nullable
    public Observable<List<MediaGroup>> getSectionContentObserve(int sectionId) {
        Observable<List<MediaGroup>> rows = mRowMapping.get(sectionId);

        if (rows != null) {
            return rows;
        }

        Observable<MediaGroup> grid = mGridMapping.get(sectionId);

        return grid != null ? grid.map(Collections::singletonList) : null;
    }

    private BrowseSection findSectionById(int sectionId) {
        for (BrowseSection section : mErrorSections) {
            if (section.getId() == sectionId) {
                return section;
            }
        }

        for (BrowseSection section : mSections) {
            if (section.getId() == sectionId) {
                return section;
            }
        }

        return null;
    }

    /**
     * @return the first section of the sidebar, in the order refreshSections shows them
     */
    @Nullable
    private BrowseSection findTopSection() {
        for (BrowseSection section : mErrorSections) {
            if (section.isEnabled()) {
                return section;
            }
        }

        for (BrowseSection section : mSections) {
            if (section.isEnabled()) {
                return section;
            }
        }

        return null;
    }

    private int findSectionIndex(int sectionId) {
        if (sectionId == -1) {
            return -1;
        }

        int sectionIndex = -1;

        for (BrowseSection section : mErrorSections) {
            if (section.isEnabled()) {
                sectionIndex++;
                if (section.getId() == sectionId) {
                    return sectionIndex;
                }
            }
        }

        for (BrowseSection section : mSections) {
            if (section.isEnabled()) {
                sectionIndex++;
                if (section.getId() == sectionId) {
                    return sectionIndex;
                }
            }
        }

        return -1;
    }

    private BrowseSection findNearestSection(int sectionId) {
        BrowseSection result = findNearestSection(mErrorSections, sectionId);

        if (result == null) {
            result = findNearestSection(mSections, sectionId);
        }

        return result;
    }

    private BrowseSection findNearestSection(List<BrowseSection> sections, int sectionId) {
        BrowseSection result = null;
        BrowseSection previousSection = null;
        boolean found = false;
        for (BrowseSection section : sections) {
            if (section.getId() == sectionId) {
                found = true;
                continue;
            }
            if (section.isEnabled()) {
                if (found) {
                    result = section;
                    break;
                }
                previousSection = section;
            }
        }

        return result != null ? result : previousSection;
    }

    private void filterHomeIfNeeded(List<MediaGroup> mediaGroups) {
        if (mediaGroups == null || !isHomeSection()) {
            return;
        }

        // Not a row added to Home, e.g. a channel with News in its name
        Helpers.removeIf(mediaGroups, value -> !mAddedHomeRows.containsKey(value) && (Helpers.containsAny(
                value.getTitle(),
                "Primetime", // Free movies and shows row
                "News", // Top news
                "news", // Top news
                "NBA TV", // Sports
                "The Life of a Showgirl", // Taylor Swift ADS
                "FIFA", // Sports (FIFA World Cup 2026™)
                "FORMULA 1" // Sports (FORMULA 1 BRITISH GRAND PRIX)
        ) || Helpers.equalsAny(
                value.getTitle(),
                //getContext().getString(R.string.news_row_name),
                getContext().getString(R.string.breaking_news_row_name),
                getContext().getString(R.string.covid_news_row_name)
        )));
    }

    private Observable<MediaGroup> createPinnedGridAction(Video item) {
        if (item.channelGroupId != null) {
            return getContentService().getChannelFeedObserve(ChannelGroupServiceWrapper.instance(getContext()).findChannelIdsForGroup(item.channelGroupId));
        }

        return ChannelUploadsPresenter.instance(getContext()).obtainUploadsObservable(item);
    }

    private Observable<List<MediaGroup>> createPinnedRowAction(Video item) {
        return ChannelPresenter.instance(getContext()).obtainChannelObservable(item.channelId);
    }

    /**
     * Is Channels new look enabled?
     */
    public boolean isMultiGridChannelUploadsSection() {
        return mCurrentSection != null && mCurrentSection.getType() == BrowseSection.TYPE_MULTI_GRID && mCurrentSection.getId() == MediaGroup.TYPE_CHANNEL_UPLOADS;
    }

    public boolean isSettingsSection() {
        return isSection(MediaGroup.TYPE_SETTINGS);
    }

    public boolean isPlaylistsSection() {
        return isSection(MediaGroup.TYPE_USER_PLAYLISTS);
    }

    public boolean isHomeSection() {
        return isSection(MediaGroup.TYPE_HOME);
    }

    public boolean isOfflineSection() {
        return isSection(OFFLINE_SECTION_ID);
    }

    public boolean isHistorySection() {
        return isSection(MediaGroup.TYPE_HISTORY);
    }

    public boolean isWatchLaterSection() {
        return isSection(MediaGroup.TYPE_WATCH_LATER);
    }

    public boolean isMyVideosSection() {
        return isSection(MediaGroup.TYPE_MY_VIDEOS);
    }

    public boolean isSubscriptionsSection() {
        return isSection(MediaGroup.TYPE_SUBSCRIPTIONS);
    }
    
    public boolean isPlaybackQueueSection() {
        return isSection(MediaGroup.TYPE_PLAYBACK_QUEUE);
    }

    public boolean isPinnedSection() {
        return mCurrentSection != null && isPinnedId(mCurrentSection.getId());
    }

    private boolean isPinnedId(int id) {
        return id > 100;
    }

    private boolean isSection(int sectionId) {
        return mCurrentSection != null && mCurrentSection.getId() == sectionId;
    }

    public void selectSection(int sectionId) {
        getViewManager().startView(BrowseView.class); // focus view

        if (getView() == null) {
            mBootstrapSectionId = sectionId;
            return;
        }

        int sectionIndex = findSectionIndex(sectionId);

        if (sectionIndex == -1) {
            enableSection(sectionId, true);
            sectionIndex = findSectionIndex(sectionId);
            getSidebarService().enableSection(sectionId, false); // enable temporally (till restart)
        }

        if (sectionIndex != -1) {
            getView().selectSection(sectionIndex, true);
        }
    }

    /**
     * Shows the section at the top of the sidebar after an account switch (the account button of the Modern skins): the one
     * shown before was in the old account's sidebar.
     */
    public void selectTopSection() {
        BrowseSection top = findTopSection();

        if (getView() == null || top == null) {
            return;
        }

        // Now, not once the view tells the section focused: an activity recreated or replaced meanwhile (another account's
        // color scheme, language or skin) shows it too (see onViewInitialized)
        mCurrentSection = top;
        // The item of the section shown before, not to be remembered as the top section's (see saveSelectedItems)
        mCurrentVideo = null;
        getView().selectSection(findSectionIndex(top.getId()), true);
    }

    public boolean inForeground() {
        return getViewManager().getTopView() == BrowseView.class;
    }

    private boolean isGridSection() {
        return mCurrentSection != null && mCurrentSection.getType() != BrowseSection.TYPE_ROW;
    }

    @Override
    public void onAccountChanged(Account account) {
        Log.d(TAG, "On account changed");

        if (getView() == null) {
            return;
        }

        initSectionMappings();
        updateChannelSorting();
        updatePlaylistsStyle();
        updateSections();
    }

    public Video getCurrentVideo() {
        return mCurrentVideo;
    }

    private void initPasswordSection() {
        AccountsData accountsData = AccountsData.instance(getContext());
        if (accountsData.getAccountPassword() == null || accountsData.isPasswordAccepted()) {
            return;
        }

        mSections.clear();
        appendToSections(getContext().getString(R.string.header_notifications), R.drawable.icon_notification, new PasswordError(getContext()));
    }

    private void createPinnedMapping(Video item) {
        if (enableRows(item)) {
            mRowMapping.put(item.getId(), createPinnedRowAction(item));
        } else {
            mGridMapping.put(item.getId(), createPinnedGridAction(item));
        }
    }

    /**
     * A channel group's grid of the kind of its Videos/Shorts toggle (see isShortsShown): made again for the sidebar, it keeps it
     */
    private BrowseSection createPinnedSection(Video item) {
        int type = enableRows(item) ? BrowseSection.TYPE_ROW :
                item.channelGroupId != null && mShortsSections.contains(item.getId()) ? BrowseSection.TYPE_SHORTS_GRID : BrowseSection.TYPE_GRID;

        return new BrowseSection(item.getId(), item.getTitle(), type, R.drawable.icon_pin, item.getCardImageUrl(), false, item);
    }

    private boolean enableRows(Video item) {
        return getMainUIData().isPinnedChannelRowsEnabled() && item.hasChannel() && !item.isPlaylistAsChannel();
    }

    private void handleLoadError(Throwable error) {
        if (getView() == null) {
            return;
        }

        getView().showProgressBar(false);

        if (getView().isEmpty() && mCurrentSection != null && mCurrentSection.getId() == MediaGroup.TYPE_HOME) {
            // nothing came and nothing kept from before: tried again by itself
            showNothing();
            Utils.removeCallbacks(mHomeWatchdog);
            Utils.postDelayed(mHomeWatchdog, Math.min(30_000, 5_000L * (mHomeRetries + 1)));
            return;
        }

        // Electric Eel (Oma & Opa): what's shown stays (e.g. Home kept from before); an error is no reason to put a page over it
        if (getView().isEmpty()) {
            ErrorFragmentData errorFragmentData;
            // A source that gave nothing (see RxHelper#NULL_RESULT): empty, or its request failed, which says why and the server's host
            // (e.g. "HTTP 429 (www.youtube.com)"), shown with the content's message
            boolean isNullResult = ErrorMessages.isNullResult(error);

            if (error != null && !isNullResult) {
                errorFragmentData = new CategoryEmptyError(getContext(), error);
            } else if (getSignInService().isSigned()) {
                errorFragmentData = new CategoryEmptyError(getContext(), isNullResult && !ErrorMessages.isEmptyResult(error) ? error : null);
            } else {
                errorFragmentData = new SignInError(getContext());
            }

            showNothing();      // Electric Eel: no page with a message (it was errorFragmentData)

            if (mIsChannelContent) {
                return;
            }

            Utils.postDelayed(mRefreshSection, 30_000);
        }
    }

    /**
     * The account's History has no video of the kind it shows: the ones watched here instead (see updateLocalHistory)
     * @return they're shown
     */
    private boolean showLocalHistoryIfEmpty() {
        if (isHistorySection() && getView() != null && getView().isEmpty() && !VideoStateService.instance(getContext()).isEmpty()) {
            updateLocalHistory();
            return true;
        }

        return false;
    }

    /**
     * The grid of History of the videos watched here (see appendLocalHistory), when the account has none to show: signed out, or a
     * history with no video of the kind it shows (see isShortsShown). Without one, as History without a video.
     */
    private void updateLocalHistory() {
        getView().showProgressBar(false);

        VideoGroup grid = VideoGroup.from(getCurrentSection(), -1);
        grid.setAction(VideoGroup.ACTION_REPLACE);
        appendLocalHistory(grid, isShortsShown(MediaGroup.TYPE_HISTORY), true);

        if (grid.isEmpty()) {
            handleLoadError(null);
            return;
        }

        getView().updateSection(grid);
    }

    /**
     * The videos watched here on top of the grid of History of their kind: the shorts on the grid of shorts, the others on the grid of
     * videos. The ones of this launch when the account's history hasn't got them (see VideoStateService.isHistoryBroken), all of them
     * when it has no video.<br/>
     * A video kept from an earlier launch isn't known to be a short (see Video.toString): it's on the grid of videos.
     *
     * @param isShortsGrid the grid of shorts
     * @param isHistoryEmpty the account's History has no video (e.g. signed out)
     */
    private void appendLocalHistory(VideoGroup videoGroup, boolean isShortsGrid, boolean isHistoryEmpty) {
        if (!isHistorySection()) {
            return;
        }

        VideoStateService stateService = VideoStateService.instance(getContext());

        if (stateService.isEmpty() || (!isHistoryEmpty && !stateService.isHistoryBroken())) {
            return;
        }

        List<State> states = new ArrayList<>();

        for (State state : stateService.getStates()) {
            if (state.video.isShorts == isShortsGrid) {
                states.add(state);
            }
        }

        if (states.isEmpty()) {
            return;
        }

        Video lastHistoryItem = videoGroup.isEmpty() ? null : videoGroup.get(0);
        State lastState = states.get(states.size() - 1);

        if (Helpers.equals(lastHistoryItem, lastState.video)) {
            return;
        }

        for (State state : states) {
            if (isHistoryEmpty || state.timestamp > stateService.getSessionStartTimeMs()) {
                videoGroup.add(0, state.video);
            }
        }
    }
}
