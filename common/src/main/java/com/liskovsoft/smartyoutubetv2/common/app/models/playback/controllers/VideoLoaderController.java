package com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers;

import android.content.Context;
import android.os.Build.VERSION;
import android.os.SystemClock;
import android.text.TextUtils;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.google.android.exoplayer2.source.sabr.ValidatedNetwork;
import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata;
import com.liskovsoft.mediaserviceinterfaces.data.PlaylistInfo;
import com.liskovsoft.sharedutils.helpers.DateHelper;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SimpleMediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.BasePlayerController;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerConstants;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService.State;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.VideoActionPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.diagnostics.FormatAttempts;
import com.liskovsoft.smartyoutubetv2.common.diagnostics.PlayerFailure;
import com.liskovsoft.smartyoutubetv2.common.diagnostics.Plays;
import com.liskovsoft.smartyoutubetv2.common.diagnostics.RunClient;
import com.liskovsoft.smartyoutubetv2.common.diagnostics.VideoStart;
import com.liskovsoft.smartyoutubetv2.common.diagnostics.VideoStarts;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.misc.MusicAutoplayManager;
import com.liskovsoft.smartyoutubetv2.common.misc.VideoCategoryManager;
import com.liskovsoft.smartyoutubetv2.common.misc.VideoClientPicks;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import com.liskovsoft.youtubeapi.videoinfo.V2.ClientAttempts;

import java.util.ArrayList;
import java.util.Collections;
import java.io.File;
import android.net.Uri;
import com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import io.reactivex.Observable;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.Disposable;

public class VideoLoaderController extends BasePlayerController {
    private static final String TAG = VideoLoaderController.class.getSimpleName();
    private static final Random sRandom = new Random();
    /**
     * A live stream a client answered OK for with nothing to play it from: the clients tried for it, one after another, before it's
     * only reloaded (see processFormatInfo)
     */
    private static final int MAX_LIVE_CLIENT_SWITCHES = 3;
    private static final int EMPTY_FORMATS_RELOAD_MS = 30_000;
    /**
     * A client whose server refused the video is passed over by its next move this long (see isRefusedForVideo): as long as a client's
     * refusal of another video tells it's the client's (see ErrorFixerController#FORBIDDEN_WINDOW_MS)
     */
    private static final long REFUSED_CLIENT_MS = 10 * 60_000;
    /**
     * A premiere or a live stream that hasn't started: it has no formats yet, and that's no failure (see processFormatInfo)
     */
    private static final String STATUS_LIVE_STREAM_OFFLINE = "LIVE_STREAM_OFFLINE";
    /**
     * The longest wait between the reloads of one that starts later (see getEmptyFormatsReloadMs)
     */
    private static final int MAX_UPCOMING_RELOAD_MS = 10 * 60 * 1_000;
    /**
     * Where a stopped video is left, before its end: its length is whole seconds (lengthSeconds), up to a second past its media
     * (see stopPlayback)
     */
    static final long STOP_BEFORE_END_MS = 1_000;
    /**
     * Of the video's media left to play, when the formats of the one its end opens are fetched (see prefetchNextIfNeeded)
     */
    @VisibleForTesting
    static final long PREFETCH_BEFORE_END_MS = 20_000;
    /**
     * Played again this close to when its streams expire (YouTube gives them about 6 h), the video's are fetched again first. Resumed
     * 7.6 min before, a video played 8 min and the server stopped it for a reload (FARAJV5R #100). See onPlay.
     */
    @VisibleForTesting
    static final long RESUME_REFRESH_BEFORE_EXPIRY_MS = 30 * 60_000;
    /**
     * While a SABR video plays, this long before its streams expire they're fetched again and played on with, without a reload (see
     * refreshStreamsWhilePlaying). The cached formats are fetched again from then too (see MediaItemFormatInfo#STREAMS_EXPIRE_MARGIN_MS).
     */
    @VisibleForTesting
    static final long STREAMS_REFRESH_BEFORE_EXPIRY_MS = MediaItemFormatInfo.STREAMS_EXPIRE_MARGIN_MS;
    /**
     * With less left, the streams fetched again might come after the ones in use expired: the video is reloaded instead (see onPlay)
     */
    @VisibleForTesting
    static final long MIN_REFRESH_WHILE_PLAYING_MS = 60_000;
    /**
     * What the end of a video does, of the videos (see getEndStep): opens the next one, the previous one, or stays with it (repeats it,
     * stops, closes…)
     */
    private static final int END_NEXT = 0;
    private static final int END_PREVIOUS = 1;
    private static final int END_STAY = 2;
    /**
     * After the user's last key, an engine restart with a reason that the keys put off runs (see deferRestartForKeys)
     */
    @VisibleForTesting
    static final long RESTART_AFTER_KEYS_MS = 1_500;
    /**
     * Of a card, the focus resting on it this long fetches the formats of its video ahead (see #prefetchFocused): not each card the
     * user scrolls past
     */
    public static final long FOCUS_PREFETCH_DWELL_MS = 600;
    /**
     * The fetch ahead of the formats of the focused card's video (see #prefetchFocused): one at a time, never disposed, as the next
     * video's (see mNextPrefetchAction). Its video, and the one focused while it ran, fetched after it. On the main thread.
     */
    @Nullable
    private static Disposable sFocusPrefetchAction;
    @Nullable
    private static String sFocusPrefetchVideoId;
    @Nullable
    private static String sFocusPendingVideoId;
    /**
     * The video the end opens, its formats fetched ahead while this one plays (see prefetchNext): a card's fetch ahead doesn't replace
     * them, one video's are kept fetched ahead (see FormatInfoCache). On the main thread.
     */
    @Nullable
    private static String sNextPrefetchVideoId;
    private final Playlist mPlaylist;
    private Video mPendingVideo;
    private SuggestionsController mSuggestionsController;
    private ErrorFixerController mErrorFixerController;
    private CensoredWordsController mCensoredWordsController;
    private SecondSubtitlesController mSecondSubtitlesController;
    private EndScreenController mEndScreenController;
    private SubtitlesLookupController mSubtitlesLookupController;
    private PlayerUIController mPlayerUIController;
    private VideoStateController mVideoStateController;
    private SponsorBlockController mSponsorBlockController;
    private Disposable mFormatInfoAction;
    /**
     * The streams of the SABR video playing, fetched again to play on with (see refreshStreams)
     */
    private Disposable mRefreshStreamsAction;
    /**
     * Fetched while the engine starts (see prefetchFormatInfo), for the video in mPrefetchVideoId
     */
    private Observable<MediaItemFormatInfo> mPrefetchedFormatInfo;
    private String mPrefetchVideoId;
    /**
     * When the prefetch asked for its formats, and when the load asked for the ones it plays (the prefetch's when it took them), on the
     * wall clock: formats made before were cached (see FormatAttempts#onFormatsMade)
     */
    private long mPrefetchAskedMs;
    private long mFormatsAskedMs;
    /**
     * The fetch of the formats of the video the end opens, ahead of it (see prefetchNext): one at a time, never disposed (that would
     * cancel its request, and its client would be thought to fail). Its video, once per load of the video playing.
     */
    private Disposable mNextPrefetchAction;
    private String mNextPrefetchVideoId;
    private Disposable mMusicAutoplayAction;
    /**
     * Shuffle (see applyShuffle), of the video in mShuffleVideo, from its metadata (see initShuffle): YouTube's next video, put back when
     * another mode is picked while it plays, and the videos of its playlist when the metadata has them all (see findWholePlaylist). Null
     * till its metadata is there.
     */
    private Video mShuffleVideo;
    private MediaItem mSequentialNext;
    @Nullable
    private List<MediaItem> mWholePlaylist;
    /**
     * The random video of a playlist the metadata has part of only, fetched by its index (see shuffleNext). Not the shared action of
     * MediaServiceManager: switching to Shuffle would cancel another load.
     */
    private Disposable mShuffleAction;
    /**
     * Where the formats in use are from and how they're played (see PlayerFailure#source), of the video in mFormatVideoId
     */
    private String mFormatVideoId;
    private String mFormatClient;
    private String mFormatProtocol;
    /**
     * When the streams of the formats in use expire (see MediaItemFormatInfo#getStreamsExpireTimeMs), of the video in mFormatVideoId:
     * 0 when unknown, or once they're being fetched again for it
     */
    private long mStreamsExpireTimeMs;
    /**
     * How long the server gave them, from when they were made: 0 when unknown (see onPlay)
     */
    private long mStreamsLifetimeMs;
    /**
     * The live stream the clients are switched for, and how many times (see MAX_LIVE_CLIENT_SWITCHES)
     */
    private String mLiveSwitchVideoId;
    private int mLiveClientSwitches;
    /**
     * By video and channel: the switches a live stream took in this run (see applyKnownLiveSwitches)
     */
    private final Map<String, Integer> mLiveSwitches = new HashMap<>();
    /**
     * The client picked in the player for the video in mPickedClientVideoId, its formats asked of it first (see pickClient)
     */
    private String mPickedClient;
    private String mPickedClientVideoId;
    /**
     * The video the client it was moved to before was picked for again (see applyKnownClientPick): once per opening, not on its reloads,
     * where the error fixer may have switched past it
     */
    private String mKnownPickVideoId;
    /**
     * The client remembered for the video in mKnownPickVideoId from a run or an opening before, asked first at this opening (see
     * applyKnownClientPick): null when it had none, or was moved since (see pickNextClientForVideo)
     */
    @Nullable
    private String mKnownPickClient;
    /**
     * The client the video was moved to (see pickNextClientForVideo), remembered for it once it plays there (see confirmClientPick)
     */
    private String mPendingPick;
    private String mPendingPickVideoId;
    /**
     * Of the video in mRefusedVideoId, the clients whose servers refused it and when, elapsed realtime (see onClientRefused)
     */
    private final Map<String, Long> mRefusedClients = new HashMap<>();
    @Nullable
    private String mRefusedVideoId;
    /**
     * The formats came from another client than the one picked, said once (see showPickedClientFallback)
     */
    private boolean mIsPickedClientFallbackShown;
    /**
     * The poToken's network failures said this run (see showPoTokenNetworkFailure), e.g. "TLS failed (www.google.com)"
     */
    private static final Set<String> sToldPoTokenFailures = new HashSet<>();
    /**
     * The video openVideoInt started last and how (see VideoStart#TRIGGER_AUTOPLAY): a video only the channel's members watch is skipped
     * when it came next, not when the user opened it (see skipMembersVideo). Null once a video starts another way (see onNewVideo).
     */
    private Video mStartVideo;
    private Video mCountedVideo;
    private String mStartTrigger;
    /**
     * The videos skipped in a row for only the channel's members watching them (see skipMembersVideo), till one plays
     */
    private int mMembersSkips;
    /**
     * Skipped before its metadata loaded, which says what's next: the next one plays once it has (see skipMembersVideo)
     */
    private String mMembersSkipVideoId;
    /**
     * In a row, at most: each one skipped asks for its formats first
     */
    private static final int MAX_MEMBERS_SKIPS = 5;
    /**
     * When the reload and the engine restart asked for run (elapsed realtime), -1 for none asked for (see isFixPending)
     */
    private long mReloadDueMs = -1;
    private long mRestartDueMs = -1;
    /**
     * The reload asked for ends a wait for the network or a stalled load (see reloadVideoAfterWait): not needed once the video plays
     */
    private boolean mIsReloadWait;
    /**
     * The reload asked for next is a wait's (see reloadVideoAfterWait), taken by #reloadVideo(int)
     */
    private boolean mIsNextReloadWait;
    /**
     * Why the reload and the engine restart asked for last are done, for their start (see VideoStart#reason): the kind of failure the
     * error fixer acted on, or a VideoStart.REASON_ constant. Null when not told.
     */
    @Nullable
    private String mReloadReason;
    @Nullable
    private String mRestartReason;
    /**
     * The reason told for the reload or restart being asked for (see #reloadVideo(int, String)), taken by the one asked for: one
     * asked for without (see #reloadVideo(int)) has none
     */
    @Nullable
    private String mNextReloadReason;
    @Nullable
    private String mNextRestartReason;
    /**
     * An engine restart with a reason (the error fixer's, see #restartEngine(int, String)) that the user's keys put off (see
     * deferRestartForKeys): when it was due first (elapsed realtime), -1 for none, and how many times it was put off
     */
    private long mRestartFirstDueMs = -1;
    private int mRestartDeferrals;
    private final Runnable mReloadVideo = () -> {
        mReloadDueMs = -1;
        mIsReloadWait = false;
        Video video = getVideo();

        if (video != null) {
            video.fromReload = true;
            VideoStarts.onReload(video.videoId, mReloadReason);
        }

        getMainController().onNewVideo(video);
    };
    private final Runnable mLoadNext = () -> loadNext(VideoStart.TRIGGER_AUTOPLAY);
    private final Runnable mMetadataSync = () -> {
        if (getPlayer() != null) {
            pollNextVideo();
        }
    };
    /**
     * Of the start of the next video, while the end of the video or the Next button waits for it (see waitMetadataSync)
     */
    private String mNextWaitTrigger = VideoStart.TRIGGER_AUTOPLAY;
    private final Runnable mRestartEngine = () -> {
        mRestartDueMs = -1;
        // Put off by the user's keys (see deferRestartForKeys): its start says how long
        long deferredMs = mRestartFirstDueMs >= 0 ? Math.max(0, SystemClock.elapsedRealtime() - mRestartFirstDueMs) : 0;
        int deferrals = mRestartDeferrals;
        mRestartFirstDueMs = -1;
        mRestartDeferrals = 0;

        if (getPlayer() != null) {
            Video video = getVideo();

            if (video != null) {
                VideoStarts.onReload(video.videoId, mRestartReason, deferredMs);
            }

            if (deferrals > 0) {
                Log.d(TAG, "Restarting the engine %s ms late: the user's keys put it off %s times", deferredMs, deferrals);
            }

            getPlayer().restartEngine(); // properly save position of the current track
        }
    };
    /**
     * A live stream that ended, left at its end (see stopPlayback): its player is stopped once the controllers have had the end
     */
    private final Runnable mStopEndedLive = this::stopEndedLive;
    /**
     * The live stream that ended whose player was stopped (see stopEndedLive): a play loads it again. Null for none.
     */
    @Nullable
    private String mStoppedLiveVideoId;
    private final Runnable mOnApplyPlaybackMode = () -> {
        if (getPlayer() != null && getPlayer().getPositionMs() >= getPlayer().getDurationMs()) {
            applyPlaybackMode(getPlaybackMode());
        }
    };
    private final Runnable mShowProgressBar = () -> {
        if (getPlayer() != null) {
            getPlayer().showProgressBar(true);
        }
    };
    private final Runnable mPrefetchNext = this::prefetchNextIfNeeded;
    /** the video playing from its saved copy (see VideoBackups), null when it streams */
    @Nullable
    private String mBackupVideoId;
    /** a saved copy that did not play: the video streams instead */
    @Nullable
    private String mBrokenBackupId;
    private final Runnable mRefreshStreams = this::refreshStreamsWhilePlaying;

    public VideoLoaderController() {
        mPlaylist = Playlist.instance();
    }

    @Override
    public void onInit() {
        mSuggestionsController = getController(SuggestionsController.class);
        mErrorFixerController = getController(ErrorFixerController.class);
        mCensoredWordsController = getController(CensoredWordsController.class);
        mSecondSubtitlesController = getController(SecondSubtitlesController.class);
        mEndScreenController = getController(EndScreenController.class);
        mVideoStateController = getController(VideoStateController.class);
        mSubtitlesLookupController = getController(SubtitlesLookupController.class);
        mSponsorBlockController = getController(SponsorBlockController.class);
        mPlayerUIController = getController(PlayerUIController.class);
    }

    @Override
    public void onNewVideo(Video item) {
        if (item == null) {
            return;
        }

        // Loaded (again): it has media to play (see stopEndedLive)
        mStoppedLiveVideoId = null;

        // Electric Eel offline: a play counts for the order of the offline page (a reload is the same Video object: once)
        if (item != mCountedVideo) {
            mCountedVideo = item;
            VideoBackups.countPlay(getContext(), item.videoId);
            com.liskovsoft.smartyoutubetv2.common.offline.LocalHistory.add(getContext(), item);
        }

        // Not started by openVideoInt (a card, a link, the queue): it didn't come next. A reload is of the same video.
        if (item != mStartVideo) {
            mStartVideo = null;
            mStartTrigger = null;
        }

        // A reload of the same video too: its metadata, loaded again, picks again (see onMetadata)
        unshuffle(item);
        resetShuffle();

        if (!item.fromQueue && !item.belongsToPlaybackQueue()) {
            mPlaylist.add(item);
        } else {
            item.fromQueue = false;
        }

        // A card's preview isn't a play of it
        if (!isEmbedPlayer()) {
            unqueue(item);
        }

        if (getPlayer() != null && getPlayer().isEngineInitialized()) { // player is initialized
            // Fix improperly resized video after exit from PIP (Device Formuler Z8 Pro)
            loadVideo(item); // force play immediately even the same video
        } else {
            VideoStarts.onEngineWait(item.videoId);
            mPendingVideo = item;
            prefetchFormatInfo(item);
        }
    }

    @Override
    public void onEngineInitialized() {
        if (getPlayer() == null) {
            return;
        }

        VideoStarts.onEngineInitialized();
        loadVideo(Helpers.firstNonNull(mPendingVideo, getVideo()));
        updateRepeatButton();
        mPendingVideo = null;
    }

    @Override
    public void onEngineReleased() {
        disposeActions();
        VideoBackups.setStreaming(false);           // the player closed: the saving goes on
        // The player closed (or restarts): the cards' fetches ahead go on
        sNextPrefetchVideoId = null;
    }

    @Override
    public void onVideoLoaded(Video video) {
        if (getPlayer() == null) {
            return;
        }
        
        updateRepeatButton();
        resolveMusicCategory(video);
        // Can't set title at this point
        //checkSleepTimer();
    }

    @Override
    public boolean onPreviousClicked() {
        loadPrevious();

        return true;
    }

    @Override
    public boolean onNextClicked() {
        if (getGeneralData().isChildModeEnabled()) {
            onPlayEnd();
        } else {
            loadNext();
        }

        return true;
    }

    public void loadPrevious() {
        if (getPlayer() == null) {
            return;
        }

        openVideoInt(mSuggestionsController.getPrevious(), VideoStart.TRIGGER_PREVIOUS);

        if (getPlayerTweaksData().isPlayerUiOnNextEnabled()) {
            getPlayer().showOverlay(true);
        }
    }

    public void loadNext() {
        loadNext(VideoStart.TRIGGER_NEXT);
    }

    /**
     * @param trigger of the start of the next video, see VideoStart#TRIGGER_NEXT
     */
    private void loadNext(String trigger) {
        if (getPlayer() == null || getVideo() == null) {
            return;
        }

        Video next = mSuggestionsController.getNext();

        if (next != null) {
            openVideoInt(next, trigger);
        } else if (mSuggestionsController.isShortsGroupPlaying()) {
            // The last of its group's cards: the group's next page has the next Short, never YouTube's next video (SmartTube #6490)
            mSuggestionsController.loadNextShort(() -> loadNext(trigger));
        } else {
            waitMetadataSync(getVideo(), trigger);
        }

        if (getPlayerTweaksData().isPlayerUiOnNextEnabled()) {
            getPlayer().showOverlay(true);
        }
    }

    /**
     * Played again, e.g. after a long pause: when its streams expire before long, the server would refuse the next segment (SABR
     * asks for the player response again, a URL answers 403). Fetched again: a SABR video's while it plays on, when they haven't
     * expired yet; else first, reloaded from where it is.
     */
    @Override
    public void onPlay() {
        Video video = getVideo();
        confirmClientPick(video);
        VideoBackups.setStreaming(true);            // a video plays (also a saved one): the saving goes on slowly, it doesn't make it stutter

        // Streams given for no longer than that: the ones fetched again would be as close to expiring, fetched again at their start, and
        // so on. Only their last minutes then, as before.
        long marginMs = mStreamsLifetimeMs > RESUME_REFRESH_BEFORE_EXPIRY_MS
                ? RESUME_REFRESH_BEFORE_EXPIRY_MS : MediaItemFormatInfo.STREAMS_EXPIRE_MARGIN_MS;

        if (getPlayer() == null || video == null || video.isLive || !isFormatOfVideo() || mStreamsExpireTimeMs <= 0
                || System.currentTimeMillis() < mStreamsExpireTimeMs - marginMs) {
            // Not with a reload: its fetch would wait for the prefetch
            prefetchNextIfNeeded();
            return;
        }

        long leftMs = mStreamsExpireTimeMs - System.currentTimeMillis();
        // Once for these formats: the ones fetched have their own time
        mStreamsExpireTimeMs = 0;

        if (PlayerFailure.PROTOCOL_SABR.equals(mFormatProtocol) && leftMs >= MIN_REFRESH_WHILE_PLAYING_MS) {
            Log.d(TAG, "The streams expire in " + leftMs / 1_000 + " s: fetching them again while it plays on");
            refreshStreams(video, true);
            return;
        }

        Log.d(TAG, "The streams expire: fetching them again before playing on");
        YouTubeServiceManager.instance().reloadPlayerResponse(video.videoId, null);
        reloadVideo(0, VideoStart.REASON_STREAMS_EXPIRED);
    }

    /**
     * Its formats were fetched again as the SABR server asked, or for its requests crawling (see SabrSessionRefresher): the streams in
     * use now expire when theirs do. Played again after a pause, it isn't reloaded for the ones before, and they're fetched again before
     * they expire.
     */
    @Override
    public void onStreamsRefreshed(MediaItemFormatInfo formatInfo) {
        if (isFormatOfVideo() && Helpers.equals(formatInfo.getVideoId(), mFormatVideoId)) {
            setStreamsExpireTime(formatInfo);
            scheduleStreamsRefresh();
            // The fetch cleared the cache (see SabrSessionRefresher#fetchFormatInfo): the next video's formats fetched ahead too, as
            // refreshStreams sees to
            setNextPrefetchVideoId(null);
            prefetchNextIfNeeded();
        }
    }

    /**
     * Before the streams of the SABR video playing expire, they're fetched again and played on with: at their expiry the server
     * would stop it for a reload (6 h after they were fetched, FARAJV5R #100). Not while it's paused: played again, onPlay sees to them.
     */
    private void refreshStreamsWhilePlaying() {
        Video video = getVideo();
        PlaybackView player = getPlayer();

        if (player == null || video == null || !isStreamsToRefresh() || !player.isPlaying()) {
            return;
        }

        Log.d(TAG, "The streams expire soon: fetching them again while it plays");
        refreshStreams(video, false);
    }

    /**
     * Of the formats that reached the player: a SABR video's streams are fetched again before they expire (see
     * refreshStreamsWhilePlaying)
     */
    private void scheduleStreamsRefresh() {
        Utils.removeCallbacks(mRefreshStreams);

        if (!isStreamsToRefresh()) {
            return;
        }

        long delayMs = mStreamsExpireTimeMs - STREAMS_REFRESH_BEFORE_EXPIRY_MS - System.currentTimeMillis();

        // As close to expiring when they came (e.g. streams given for less than that): the ones fetched again would be too, fetched
        // again at once, and so on. Played again, onPlay sees to them.
        if (delayMs <= 0) {
            return;
        }

        Utils.postDelayed(mRefreshStreams, delayMs);
    }

    /**
     * A SABR video's whose streams expire at a known time: a live stream's are fetched again by the player
     */
    private boolean isStreamsToRefresh() {
        Video video = getVideo();

        return video != null && !video.isLive && isFormatOfVideo() && PlayerFailure.PROTOCOL_SABR.equals(mFormatProtocol)
                && mStreamsExpireTimeMs > 0;
    }

    /**
     * The video's streams are fetched again, the cached ones being those in use, and the player plays on with them (see
     * PlayerEngine#refreshSabr)
     *
     * @param reloadOnFailure when they can't be played on with: reloaded (e.g. on a resume, where the video waits anyway), or left to
     *                        the server's ask for a reload when they expire (see ErrorFixerController#applySabrReloadPlayerAction)
     */
    private void refreshStreams(Video video, boolean reloadOnFailure) {
        Utils.removeCallbacks(mRefreshStreams);
        RxHelper.disposeActions(mRefreshStreamsAction);
        String videoId = video.videoId;
        String client = mFormatClient;
        YouTubeServiceManager.instance().reloadPlayerResponse(videoId, null);
        // The cache is cleared: the next video's formats fetched ahead too
        setNextPrefetchVideoId(null);

        mRefreshStreamsAction = fetchStreams(videoId)
                .subscribe(formatInfo -> onStreamsRefreshed(videoId, client, formatInfo, reloadOnFailure),
                           error -> {
                               Log.e(TAG, "The streams weren't fetched again: " + error.getMessage());
                               onStreamsRefreshed(videoId, client, null, reloadOnFailure);
                           });
    }

    private void setStreamsExpireTime(MediaItemFormatInfo formatInfo) {
        mStreamsExpireTimeMs = formatInfo.getStreamsExpireTimeMs();
        mStreamsLifetimeMs = mStreamsExpireTimeMs > 0 && formatInfo.getCreatedTimeMs() > 0
                ? mStreamsExpireTimeMs - formatInfo.getCreatedTimeMs() : 0;
    }

    @VisibleForTesting
    Observable<MediaItemFormatInfo> fetchStreams(String videoId) {
        return getFormatInfoObserve(videoId);
    }

    /**
     * @param formatInfo null when they weren't fetched
     */
    private void onStreamsRefreshed(String videoId, @Nullable String client, @Nullable MediaItemFormatInfo formatInfo,
                                    boolean reloadOnFailure) {
        PlaybackView player = getPlayer();

        // Another video, or the formats again (e.g. a reload), came meanwhile
        if (player == null || !isFormatOfVideo() || !videoId.equals(mFormatVideoId) || !PlayerFailure.PROTOCOL_SABR.equals(mFormatProtocol)
                || !Helpers.equals(client, mFormatClient)) {
            return;
        }

        String newClient = formatInfo != null ? getClientName(formatInfo) : null;

        if (formatInfo != null && Helpers.equals(client, newClient) && player.refreshSabr(formatInfo)) {
            Log.d(TAG, "Playing on with the streams fetched again");
            setStreamsExpireTime(formatInfo);
            scheduleStreamsRefresh();
            return;
        }

        if (formatInfo != null) {
            Log.w(TAG, "The streams fetched again don't fit the ones in use: " + client + " → " + newClient);
        }

        if (reloadOnFailure) {
            reloadVideo(0, VideoStart.REASON_STREAMS_REFRESH_FAILED);
        }
    }

    @Override
    public void onSeekEnd() {
        prefetchNextIfNeeded();
    }

    @Override
    public void onSpeedChanged(float speed) {
        prefetchNextIfNeeded();
    }

    @Override
    public void onPlayEnd() {
        if (getPlayer() == null) {
            return;
        }

        // Electric Eel (Oma & Opa): a video over a few seconds after it was opened, though it's long (a saved copy cut short, a
        // stream that broke off): not the next one of the playlist (it "skipped" songs), the same video again, streamed. Once.
        Video ended = getVideo();
        if (ended != null && ended.videoId != null && android.os.SystemClock.elapsedRealtime() - mLoadedAtMs < 20_000
                && ended.getDurationMs() > 45_000 && !ended.videoId.equals(mEarlyEndId)) {
            mEarlyEndId = ended.videoId;
            VideoStarts.onNotice(ended.videoId, "ended early (" + (android.os.SystemClock.elapsedRealtime() - mLoadedAtMs)
                    + " ms after it was opened): opened again" + (mBackupVideoId != null ? ", its saved copy dropped" : ""));
            if (mBackupVideoId != null && Helpers.equals(mBackupVideoId, ended.videoId)) {
                mBrokenBackupId = mBackupVideoId;
                VideoBackups.discard(getContext(), mBackupVideoId);
                mBackupVideoId = null;
            }
            loadVideo(ended);
            return;
        }

        // Stop the playback if the user is browsing options or reading comments
        int playbackMode = getPlaybackMode();
        if (getAppDialogPresenter().isDialogShown() && !getAppDialogPresenter().isOverlay() && playbackMode != PlayerConstants.PLAYBACK_MODE_ONE) {
            getAppDialogPresenter().setOnFinish(mOnApplyPlaybackMode);
        } else {
            applyPlaybackMode(playbackMode);
        }
    }

    @Override
    public void onSuggestionItemClicked(Video item) {
        openVideoInt(item, VideoStart.TRIGGER_SUGGESTION);

        if (getPlayer() != null)
            getPlayer().showControls(false);
    }

    @Override
    public boolean onKeyDown(int keyCode) {
        deferRestartForKeys();

        return false;
    }

    /**
     * The user presses keys while an engine restart waits: one without a reason is cancelled, as upstream does for the user's navigation.
     * The error fixer's (it has one) is put off till the keys stop (RESTART_AFTER_KEYS_MS): cancelled, the fixes that end in
     * restart_engine never ran while the user pressed keys (TZGYENAR #2, D5ZZKPFW #1 and #3, EQ82C19S #1; GJ60PAC4 #2 played on the
     * dropping format 17 min after). Its start says how long it was put off (see VideoStarts#onReload(String, String, long)).
     */
    private void deferRestartForKeys() {
        if (mRestartDueMs < 0) {
            return;
        }

        if (mRestartReason == null) {
            Utils.removeCallbacks(mRestartEngine);
            mRestartDueMs = -1;
            mRestartFirstDueMs = -1;
            mRestartDeferrals = 0;
            return;
        }

        long nowMs = SystemClock.elapsedRealtime();
        long delayMs = Math.max(mRestartDueMs - nowMs, RESTART_AFTER_KEYS_MS);

        if (mRestartFirstDueMs < 0) {
            mRestartFirstDueMs = mRestartDueMs;
        }

        mRestartDeferrals++;
        Utils.postDelayed(mRestartEngine, delayMs);
        mRestartDueMs = nowMs + delayMs;
    }

    /**
     * Force load and play!
     */
    /** when the video was opened, and the one opened again for ending early (see onPlayEnd) */
    private long mLoadedAtMs;
    private String mEarlyEndId;

    private void loadVideo(Video item) {
        if (getPlayer() != null && item != null) {
            mLoadedAtMs = android.os.SystemClock.elapsedRealtime();
            mPlaylist.setCurrent(item);
            getPlayer().setVideo(item);
            getPlayer().resetPlayerState();
            loadFormatInfo(item);
        }
    }

    /**
     * Force load suggestions.
     */
    private void loadSuggestions(Video item) {
        if (getPlayer() == null) {
            return;
        }

        if (item != null) {
            mPlaylist.setCurrent(item);
            getPlayer().setVideo(item);
            mSuggestionsController.loadSuggestions(item);
        }
    }

    /**
     * What plays next isn't known yet: the video's metadata says it. Its load is waited for, asked now when none goes on: its one load
     * failing on a proxy (an HTTP error, a refused connection) left the last frame up for good, with "Please wait while data is
     * loading…" and Next doing nothing (YFYMBQ6A, electriceel#157). The user is told why once asking again didn't help (see
     * pollNextVideo).
     *
     * @param trigger of the start of the next video: the Next button's (VideoStart#TRIGGER_NEXT), else the end of the video's
     */
    private void waitMetadataSync(Video current, String trigger) {
        if (current == null) {
            return;
        }

        // As getNext gives it: past a video only the channel's members watch, which the Members setting hides (see MembersVideos). None
        // when YouTube's next one is the video playing (see SuggestionsController#isSameVideo): as when none is known.
        Video next = current.nextMediaItem != null ? mSuggestionsController.getNext() : null;

        if (next != null) {
            openVideoInt(next, trigger);
        } else if (!current.isSynced) { // Maybe there's nothing left. E.g. when casting from phone
            boolean isNextButton = VideoStart.TRIGGER_NEXT.equals(trigger);
            String by = isNextButton ? Plays.METADATA_NEXT : Plays.METADATA_END;
            // Of the load before this one, if it failed
            String error = mSuggestionsController.getMetadataError();

            mSuggestionsController.requestMetadata(current, by);
            Plays.onNextWait(by);
            Context context = getContext();

            if (context != null) {
                MessageHelpers.showMessage(context, error != null ? context.getString(R.string.msg_next_video_retry, error)
                        : context.getString(R.string.wait_data_loading));
            }

            // Short videos next fix (suggestions aren't loaded yet). The Next button's opens it too, once known.
            Utils.removeCallbacks(mMetadataSync);

            if (isNextButton || isAtEnd()) {
                mNextWaitTrigger = trigger;
                Utils.postDelayed(mMetadataSync, 1_000);
            }
        }
    }

    /**
     * Waiting for the next video (see waitMetadataSync): opened once its metadata says what it is, waited for while a load of it goes on
     * or is due, the user told why when none is (asked again till it gave up, see SuggestionsController#METADATA_RETRY_MS)
     */
    private void pollNextVideo() {
        Video current = getVideo();

        if (current == null) {
            return;
        }

        Video next = mSuggestionsController.getNext();

        if (next != null) {
            Plays.onNextWaitEnd(Plays.NEXT_WAIT_OPENED);
            openVideoInt(next, mNextWaitTrigger);
        } else if (current.isSynced) {
            // Nothing plays next (e.g. its suggestions are hidden): it stays, as with its metadata loaded before the end
            Plays.onNextWaitEnd(Plays.NEXT_WAIT_NONE);
        } else if (mSuggestionsController.isMetadataPending()) {
            Utils.postDelayed(mMetadataSync, 1_000);
        } else {
            String error = mSuggestionsController.getMetadataError();
            Video ofRow = getNextOfRow(current);

            if (ofRow != null) {
                // What YouTube plays next never came: the card after the video in the row it was opened from plays instead of nothing.
                // YA5NJ51X: every /next refused for two days (Google's "automated queries" page), no autoplay, and Next did nothing.
                Plays.onNextWaitEnd(Plays.NEXT_WAIT_ROW);
                openVideoInt(ofRow, mNextWaitTrigger);
                return;
            }

            Plays.onNextWaitEnd(Plays.NEXT_WAIT_GAVE_UP);
            Context context = getContext();

            if (context != null) {
                MessageHelpers.showLongMessage(context, context.getString(R.string.msg_next_video_failed,
                        error != null ? error : context.getString(R.string.msg_next_video_unknown_error)));
            }
        }
    }

    /**
     * The card after the video in the row it was opened from (see Video#getGroup), a video and not one to come: null for none (e.g. a
     * video opened by a link)
     */
    @Nullable
    private static Video getNextOfRow(Video current) {
        VideoGroup group = current.getGroup();

        if (group == null || group.isEmpty()) {
            return null;
        }

        boolean isFound = false;

        for (Video video : group.getVideos()) {
            if (isFound && video.hasVideo() && !video.isUpcoming && !Helpers.equals(video.videoId, current.videoId)) {
                return video;
            }

            if (video.equals(current)) {
                isFound = true;
            }
        }

        return null;
    }

    /**
     * At the end of the video, or about: the end of a short video can come before its metadata does
     */
    private boolean isAtEnd() {
        return getPlayer() != null && (isEnded() || Math.abs(getPlayer().getDurationMs() - getPlayer().getPositionMs()) < 100);
    }

    private void loadFormatInfo(Video video) {
        if (getPlayer() == null) {
            return;
        }

        resetPickedClient(video);
        resetLiveClientSwitch(video);
        applyKnownClientPick(video);
        // Fix no progress on next video (the engine may still buffering a bit)
        //getPlayer().showProgressBar(true);
        Utils.post(mShowProgressBar);
        disposeActions();
        // Its own next video, or the same one fetched again (e.g. a reload dropped it, see FormatInfoWrapper#invalidateCache)
        setNextPrefetchVideoId(null);

        // A saved copy of the video plays instead of the stream (see VideoBackups): no waiting on a slow line
        File backup = Helpers.equals(video.videoId, mBrokenBackupId) ? null : VideoBackups.find(getContext(), video.videoId);
        if (backup != null) {
            openBackup(video, backup);
            return;
        }
        mBackupVideoId = null;
        VideoBackups.setPlayingOffline(null);

        if (mPrefetchedFormatInfo == null || !Helpers.equals(video.videoId, mPrefetchVideoId)) {
            VideoStarts.onFetch(video.videoId); // a prefetch was timed when it started
            mFormatsAskedMs = System.currentTimeMillis();
        } else {
            mFormatsAskedMs = mPrefetchAskedMs;
        }

        mFormatInfoAction = takeFormatInfoObserve(video)
                .subscribe(this::processFormatInfo,
                           error -> {
                               if (getPlayer() != null) {
                                   getPlayer().showProgressBar(false);
                               }
                               showPoTokenNetworkFailure();
                               mErrorFixerController.runFormatErrorAction(error);
                           });
    }

    private void openBackup(Video video, File backup) {
        PlaybackView player = getPlayer();
        if (player == null) {
            return;
        }
        if (Helpers.equals(video.videoId, mPrefetchVideoId)) {
            mPrefetchedFormatInfo = null;
            mPrefetchVideoId = null;
        }
        mBackupVideoId = video.videoId;
        VideoBackups.setPlayingOffline(video.videoId);
        mStreamsExpireTimeMs = 0;
        VideoBackups.touch(backup);
        VideoBackups.setStreaming(true);        // the saving slowed down meanwhile (its disk and CPU made the start stutter)
        player.openUrlList(Collections.singletonList(Uri.fromFile(backup).toString()));
    }

    @Override
    public void onEngineError(int type, int rendererIndex, Throwable error) {
        super.onEngineError(type, rendererIndex, error);
        // the saved copy did not play: it is gone, the video streams (and is saved again)
        if (mBackupVideoId != null && getVideo() != null && Helpers.equals(mBackupVideoId, getVideo().videoId)) {
            mBrokenBackupId = mBackupVideoId;
            VideoBackups.discard(getContext(), mBackupVideoId);
            mBackupVideoId = null;
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        VideoBackups.setStreaming(false);           // paused: the saving goes on meanwhile
    }

    /**
     * The formats are fetched while the engine starts, rather than after: the load of the video gets them (see takeFormatInfoObserve)
     */
    private void prefetchFormatInfo(Video video) {
        if (video.videoId == null || VideoBackups.find(getContext(), video.videoId) != null) {
            return;
        }

        resetPickedClient(video);
        resetLiveClientSwitch(video);
        applyKnownClientPick(video);

        // Its WebView runs on the main thread mostly: the player screen comes up first, the load of the video fetches them
        if (YouTubeServiceManager.instance().isPoTokenToMake()) {
            return;
        }

        VideoStarts.onFetch(video.videoId);
        mPrefetchAskedMs = System.currentTimeMillis();
        // Cached: its fetch isn't disposed with the load, which waits for it rather than fetching again
        mPrefetchedFormatInfo = getFormatInfoObserve(video.videoId).cache();
        mPrefetchVideoId = video.videoId;
        RxHelper.execute(mPrefetchedFormatInfo, error -> {}); // the load handles the error
    }

    /**
     * The formats fetched while the engine started, once. A reload of the video fetches them again.
     */
    private Observable<MediaItemFormatInfo> takeFormatInfoObserve(Video video) {
        Observable<MediaItemFormatInfo> prefetched = Helpers.equals(video.videoId, mPrefetchVideoId) ? mPrefetchedFormatInfo : null;

        mPrefetchedFormatInfo = null;
        mPrefetchVideoId = null;

        // Delivered after the load returns, like a fetch: a prefetch that's done (e.g. its formats were cached) would otherwise reach
        // the player inside onEngineInitialized, before the other controllers have had theirs
        return prefetched != null ? prefetched.observeOn(AndroidSchedulers.mainThread()) : getFormatInfoObserve(video.videoId);
    }

    /**
     * The player waits for them: not queued behind the pool's other tasks (see MediaServiceManager#getFormatInfoObserveNow)
     */
    private static Observable<MediaItemFormatInfo> getFormatInfoObserve(String videoId) {
        return MediaServiceManager.getFormatInfoObserveNow(videoId);
    }

    private void processFormatInfo(MediaItemFormatInfo formatInfo) {
        PlaybackView player = getPlayer();

        if (player == null || getVideo() == null) {
            return;
        }

        String bgImageUrl = null;

        VideoStarts.onFormats(getVideo().videoId, getClientName(formatInfo), formatInfo.getCreatedTimeMs());
        // Before the video takes its formats' live state (see Video#sync): whether it was listed live
        VideoStarts.onLiveState(getVideo().videoId,
                VideoStarts.describeLiveState(formatInfo.isLive(), formatInfo.isLiveContent(), getVideo().isLive));
        VideoStarts.onClientReason(getVideo().videoId, describeClientReason(getVideo().videoId, getClientName(formatInfo)));
        getVideo().sync(formatInfo);

        // Of the formats before, the same video's (e.g. a reload's) or another's
        String previousClient = getFormatClient();
        mFormatVideoId = getVideo().videoId;
        mFormatClient = getClientName(formatInfo);
        forgetFailedClientPick(getVideo(), previousClient, mFormatClient);
        mFormatProtocol = null;
        setStreamsExpireTime(formatInfo);
        showPickedClientFallback(formatInfo);
        showPoTokenNetworkFailure();
        // Fetched again from another client: the start goes on (see VideoStarts#onFetch)
        boolean isRefetched = false;

        Video video = getVideo();
        // Before the others read the subtitles: the ones another client was asked for when the client's answer had none
        mSubtitlesLookupController.onFormatInfo(video, formatInfo, mFormatClient);
        // The "Original language" subtitle row's language (see PlayerUIController#addOriginalOption)
        if (mPlayerUIController != null) {
            mPlayerUIController.onFormatInfo(video, formatInfo);
        }
        VideoStarts.timeOpenStep(VideoStarts.STAGE_CENSORED_WORDS, null, () -> mCensoredWordsController.onFormatInfo(video, formatInfo));
        mSecondSubtitlesController.onFormatInfo(video, formatInfo);
        VideoStarts.timeOpenStep(VideoStarts.STAGE_END_SCREEN, null, () -> mEndScreenController.onFormatInfo(video, formatInfo));

        // Fix stretched video for a couple milliseconds (before the onVideoSizeChanged gets called)
        applyAspectRatio(formatInfo);

        if (formatInfo.getPaidContentText() != null && getSponsorBlockData().isPaidContentNotificationEnabled()) {
            MessageHelpers.showMessage(getContext(), formatInfo.getPaidContentText());
        }

        if (formatInfo.isUnplayable()) {
            PlayerFailure failure = newFailure(PlayerFailure.KIND_UNPLAYABLE, formatInfo);

            if (isEmbedPlayer()) {
                failure.action("finish_embed").record();
                player.finish();
                return;
            }

            failure.action("load_next_video").record();

            player.setTitle(formatInfo.getPlayabilityReason());
            player.showProgressBar(false);
            mSuggestionsController.loadSuggestions(getVideo());
            bgImageUrl = getVideo().getBackgroundUrl();

            // 18+ video or the video is hidden/removed
            player.showOverlay(true);
            loadNextVideo(5_000);

            //if (formatInfo.isUnknownError()) { // the bot error or the video not available
            //    scheduleRebootAppTimer(5_000);
            //} else { // 18+ video or the video is hidden/removed
            //    scheduleNextVideoTimer(5_000);
            //}
        } else if (acceptAdaptiveFormats(formatInfo) && formatInfo.containsDashFormats()) {
            Log.d(TAG, "Loading regular video in dash format...");

            if (getPlayerTweaksData().isHighBitrateFormatsEnabled() && formatInfo.hasExtendedHlsFormats() && isHlsMergeAllowed()) {
                mFormatProtocol = PlayerFailure.PROTOCOL_DASH + "+" + PlayerFailure.PROTOCOL_HLS;
                player.openMerged(formatInfo, formatInfo.getHlsManifestUrl());
            } else {
                mFormatProtocol = PlayerFailure.PROTOCOL_DASH;
                player.openDash(formatInfo);
            }
        } else if (acceptAdaptiveFormats(formatInfo) && formatInfo.containsSabrFormats()) {
            Log.d(TAG, "Loading video in sabr format...");
            mFormatProtocol = PlayerFailure.PROTOCOL_SABR;
            player.openSabr(formatInfo);
        } else if (acceptDashLive(formatInfo)) {
            Log.d(TAG, "Loading live video (current or past live stream) in dash format...");
            mFormatProtocol = PlayerFailure.PROTOCOL_DASH_LIVE;
            player.openDashUrl(formatInfo.getDashManifestUrl());
        } else if (formatInfo.isLive() && formatInfo.containsHlsUrl()) {
            Log.d(TAG, "Loading live video (current or past live stream) in hls format...");
            mFormatProtocol = PlayerFailure.PROTOCOL_HLS;
            player.openHlsUrl(formatInfo.getHlsManifestUrl());
        } else if (formatInfo.containsUrlFormats()) {
            Log.d(TAG, "Loading url list video. This is always LQ...");
            mFormatProtocol = PlayerFailure.PROTOCOL_URL_LIST;
            player.openUrlList(formatInfo.createUrlList());
        } else {
            Log.d(TAG, "Empty format info received. Seems future live translation. No video data to pass to the player.");
            PlayerFailure failure = newFailure(PlayerFailure.KIND_EMPTY_FORMATS, formatInfo);
            addMediaDetails(failure, formatInfo);

            if (isLiveClientToSwitch(formatInfo)) {
                // The client says the live stream plays and has nothing to play it from (e.g. TV for some music channels): the same
                // client again would say the same
                failure.action("switch_next_client_now").action("reload_video").record();
                MessageHelpers.showLongMessage(getContext(), getContext().getString(R.string.msg_live_no_media,
                        mFormatClient != null ? mFormatClient : "YouTube"));
                YouTubeServiceManager.instance().switchNextClientNow();
                reloadVideo(0, failure.getKind());
                isRefetched = true;
            } else {
                // Not started yet: a reload when it does is all there is to do
                if (!isUpcoming(formatInfo)) {
                    failure.action("reload_video").record();
                } else {
                    VideoStarts.onUpcoming(getVideo().videoId);
                }

                String reason = formatInfo.getPlayabilityReason();
                player.setTitle(reason != null ? reason : getContext().getString(R.string.msg_no_media_retry));
                player.showProgressBar(false);
                mSuggestionsController.loadSuggestions(getVideo());
                bgImageUrl = getVideo().getBackgroundUrl();
                player.showOverlay(true);
                reloadVideo(getEmptyFormatsReloadMs(formatInfo, System.currentTimeMillis()), failure.getKind());
            }
        }

        // Where a live stream's segments begin, for its join (see VideoStateController#setLiveSegmentDurationUs): the manifest made of
        // the formats (SABR's, or DASH's) has one every segment duration from the start of its timeline. A DASH or HLS URL's isn't known.
        if (mVideoStateController != null) {
            boolean isMadeOfFormats = PlayerFailure.PROTOCOL_SABR.equals(mFormatProtocol)
                    || PlayerFailure.PROTOCOL_DASH.equals(mFormatProtocol);
            mVideoStateController.setLiveSegmentDurationUs(getVideo().videoId,
                    formatInfo.isLive() && isMadeOfFormats ? formatInfo.getSegmentDurationUs() : -1);
        }

        if (!isRefetched) {
            VideoStarts.onProtocol(mFormatProtocol); // none: the video isn't played
        }

        scheduleStreamsRefresh();

        com.liskovsoft.smartyoutubetv2.common.offline.LocalHistory.update(getContext(), getVideo().videoId,
                formatInfo.getTitle(), formatInfo.getAuthor());

        if (mFormatProtocol != null) {
            // it streams: the saving waits; the video is put on the list to be saved (720p60, see VideoBackups)
            VideoBackups.setStreaming(true);
            // only what was picked, searched or cast: not what came next by itself (autoplay)
            boolean autoplay = getVideo() == mStartVideo && (VideoStart.TRIGGER_AUTOPLAY.equals(mStartTrigger) || VideoStart.TRIGGER_QUEUE.equals(mStartTrigger));
            if (!autoplay) {
                VideoBackups.onWatched(getContext(), getVideo().videoId, getVideo().getTitle(), getVideo().author, formatInfo);
            }
        }

        if (mFormatProtocol != null) {
            mMembersSkips = 0; // one plays: the next run of members' videos is skipped again
        }

        // Their average bitrates, before the player's tracks are known (see FormatAttempts#onTracks)
        FormatAttempts.onFormats(mFormatProtocol != null ? formatInfo.getAdaptiveFormats() : null);
        FormatAttempts.onSource(mFormatClient, mFormatProtocol);
        FormatAttempts.onFormatsMade(formatInfo.getCreatedTimeMs(), mFormatsAskedMs);
        player.showBackground(bgImageUrl); // remove bg (if video playing) or set another bg
    }

    /**
     * Why the video's formats came from another client than the order's first (see VideoStarts#onClientReason), null when they came from
     * it
     */
    @Nullable
    private String describeClientReason(@Nullable String videoId, @Nullable String client) {
        List<String> order = MediaServiceData.instance().getClientOrder();

        if (videoId == null || client == null || order.isEmpty() || client.equals(order.get(0))) {
            return null;
        }

        if (client.equals(getPickedClient())) {
            return "picked in the player";
        }

        if (videoId.equals(mPendingPickVideoId) && client.equals(mPendingPick)) {
            return "moved for the video";
        }

        // Moved for the video to another client, whose fetch gave nothing: which, and what it answered. KZT4NKF7 #14, V621CS34 #2: moved
        // to VISIONOS, the reload ran TV_SAMSUNG, and nothing said why not VISIONOS.
        if (videoId.equals(mPendingPickVideoId) && mPendingPick != null) {
            return "moved for the video to " + describeClientAttempt(videoId, mPendingPick);
        }

        if (client.equals(VideoClientPicks.get(getContext(), videoId))) {
            return "remembered for the video";
        }

        // Tried after others: why those gave nothing
        List<String> failed = new ArrayList<>();

        for (ClientAttempts.Attempt attempt : ClientAttempts.get(videoId)) {
            if (!client.equals(attempt.client) && !ClientAttempts.RESULT_OK.equals(attempt.result) && failed.size() < 4) {
                failed.add(attempt.client + " " + attempt.result);
            }
        }

        // Since when and how it is the run's: its failure is found by them. With the clients YouTube's bot check put after the others
        // (see ServiceManager#describeClientsAtBotCheck): PQ34S8DM and GSBC0QCD read "the run's client" on VISIONOS and WEB, nothing
        // telling that TV was at the bot check.
        String botCheck = failed.isEmpty() ? YouTubeServiceManager.instance().describeClientsAtBotCheck() : null;
        String runClient = "the run's client" + RunClient.describe() + (botCheck != null ? " (" + botCheck + ")" : "");

        return failed.isEmpty() ? runClient : "after " + TextUtils.join(", ", failed);
    }

    /**
     * The high-bitrate HLS formats are merged into the DASH ones (dash+hls) on a client the order or the user chose, not on one a fault
     * moved the video or the run to (see ErrorFixerController): TV_SAMSUNG's dash+hls played 0 of 6 starts on 20TP218P and 2M97DBJ5,
     * reached by a client switch each time, where its plain DASH played. 20TP218P's were held by the load control (see
     * TimedLoadControl#shouldContinueLoading), 2M97DBJ5's had a load that never opened.
     */
    private boolean isHlsMergeAllowed() {
        String client = mFormatClient;
        List<String> order = MediaServiceData.instance().getClientOrder();

        return client == null || order.isEmpty() || client.equals(order.get(0)) || client.equals(getPickedClient());
    }

    /**
     * Of the video playing (or failing to): null when it has none yet
     */
    public String getFormatClient() {
        return isFormatOfVideo() ? mFormatClient : null;
    }

    /**
     * See PlayerFailure.PROTOCOL_ constants. Of the video playing (or failing to): null when it has none yet.
     */
    public String getFormatProtocol() {
        return isFormatOfVideo() ? mFormatProtocol : null;
    }

    /**
     * The formats the player has are of the video: they reached the player (see processFormatInfo). The video before's until then.
     */
    public boolean isFormatOfVideo() {
        return getVideo() != null && mFormatVideoId != null && mFormatVideoId.equals(getVideo().videoId);
    }

    /**
     * The YouTube client's name, e.g. TV
     */
    private static String getClientName(MediaItemFormatInfo formatInfo) {
        MediaItemFormatInfo.ClientInfo client = formatInfo.getClientInfo();

        if (client == null) {
            return null;
        }

        return client instanceof Enum ? ((Enum<?>) client).name() : client.getClientName();
    }

    /**
     * A premiere or a live stream that hasn't started (e.g. "Premieres in 88 minutes")
     */
    @VisibleForTesting
    static boolean isUpcoming(MediaItemFormatInfo formatInfo) {
        return STATUS_LIVE_STREAM_OFFLINE.equals(formatInfo.getPlayabilityStatus());
    }

    /**
     * Of one with no formats: every 30 s. Of a premiere or a live stream that starts later, half the time till it's to start, between
     * 30 s and 10 min, so the reload after it starts comes 30 s after at most (E3RZYG50: "Premieres in 88 minutes" was reloaded every
     * 30 s, ~176 times).
     */
    @VisibleForTesting
    static int getEmptyFormatsReloadMs(MediaItemFormatInfo formatInfo, long nowMs) {
        long startMs = isUpcoming(formatInfo) ? DateHelper.toUnixTimeMs(formatInfo.getStartTimestamp()) : 0;

        if (startMs <= nowMs) {
            return EMPTY_FORMATS_RELOAD_MS;
        }

        return (int) Math.max(EMPTY_FORMATS_RELOAD_MS, Math.min(MAX_UPCOMING_RELOAD_MS, (startMs - nowMs) / 2));
    }

    /**
     * A live stream the client says plays (not one that's yet to start), for the first few times: another client may have it
     */
    private boolean isLiveClientToSwitch(MediaItemFormatInfo formatInfo) {
        Video video = getVideo();

        if (video == null || !formatInfo.isLive() || !"OK".equals(formatInfo.getPlayabilityStatus())) {
            return false;
        }

        if (!Helpers.equals(video.videoId, mLiveSwitchVideoId)) {
            mLiveSwitchVideoId = video.videoId;
            mLiveClientSwitches = 0;
        }

        boolean isToSwitch = ++mLiveClientSwitches <= MAX_LIVE_CLIENT_SWITCHES;
        rememberLiveSwitches(video.videoId, isToSwitch);
        rememberLiveSwitches(formatInfo.getChannelId(), isToSwitch);

        return isToSwitch;
    }

    private void rememberLiveSwitches(@Nullable String id, boolean isToSwitch) {
        if (id == null) {
            return;
        }

        if (isToSwitch) {
            mLiveSwitches.put(id, mLiveClientSwitches);
        } else {
            mLiveSwitches.remove(id); // none of them had it
        }
    }

    /**
     * What the formats had, of the ones the player plays from: a live stream's answer may have none of them
     */
    private static void addMediaDetails(PlayerFailure failure, MediaItemFormatInfo formatInfo) {
        failure.detail("live", formatInfo.isLive())
                .detail("liveContent", formatInfo.isLiveContent())
                .detail("startTimeMs", formatInfo.getStartTimeMs())
                .detail("sabrFormats", formatInfo.containsSabrFormats())
                .detail("dashFormats", formatInfo.containsDashFormats())
                .detail("hlsManifest", formatInfo.containsHlsUrl())
                .detail("dashManifest", formatInfo.containsDashUrl())
                .detail("urlFormats", formatInfo.containsUrlFormats())
                .detail("serverAbrUrl", formatInfo.getServerAbrStreamingUrl() != null);
    }

    /**
     * Of the video playing: its formats are fetched again, asked of the client first and of the order's others after it, and it plays
     * on from where it is. For this video only: another one plays on the order of the settings (see resetPickedClient).
     *
     * @param client e.g. WEB, one of the order's (see MediaServiceData#getClientOrder)
     */
    public void pickClient(String client) {
        Video video = getVideo();

        if (getPlayer() == null || video == null || video.videoId == null || client == null) {
            return;
        }

        mPickedClient = client;
        mPickedClientVideoId = video.videoId;
        mIsPickedClientFallbackShown = false;
        YouTubeServiceManager.instance().pickClient(video.videoId, client);
        reloadVideo(0, VideoStart.REASON_PICK_CLIENT);
    }

    /**
     * The video playing is refused by the client its formats came from (e.g. TV's SABR, see ErrorFixerController): its formats are
     * asked of the client the order has after that one, for this video only, and remembered for when it's opened again once it plays
     * there (see VideoClientPicks, confirmClientPick). The other videos play on the order's first client. The caller reloads it.
     *
     * @return the client picked, null with no other one to pick (e.g. the order has one client)
     */
    @Nullable
    public String pickNextClientForVideo() {
        Video video = getVideo();

        if (video == null || video.videoId == null) {
            return null;
        }

        List<String> order = MediaServiceData.instance().getClientOrder();
        int index = order.indexOf(getFormatClient());

        if (order.size() < 2 || index < 0) {
            return null;
        }

        String next = getNextClient(order, index, client -> YouTubeServiceManager.instance().isClientAtBotCheck(client)
                || isRefusedForVideo(video.videoId, client));
        mPendingPick = next;
        mPendingPickVideoId = video.videoId;
        YouTubeServiceManager.instance().pickClient(video.videoId, next);
        mKnownPickVideoId = video.videoId;
        mKnownPickClient = null;

        return next;
    }

    /**
     * The client the video's formats came from is one a fix moved it to in this opening (see pickNextClientForVideo), not yet played
     * there: the error fixer goes on from it for this video (see ErrorFixerController#applyAttestationWallSwitch)
     */
    boolean isMovedForVideo() {
        Video video = getVideo();
        String client = getFormatClient();

        return video != null && client != null && client.equals(mPendingPick) && Helpers.equals(video.videoId, mPendingPickVideoId);
    }

    /**
     * The client the video's formats came from is the video's own, not the order's first: picked for it in the player (see pickClient),
     * or remembered from a run or an opening before and asked first at this one (see applyKnownClientPick). It failed the video (see
     * ErrorFixerController#applyClientPickDrop): the pick is dropped, and its next formats are asked of the order's clients, from the
     * run's first. One picked in the player stays the one picked, so the user is told which client played it instead (see
     * showPickedClientFallback). Not one a fix moved it to in this opening (see isMovedForVideo): the error fixer goes on from that.
     * The caller reloads it.
     *
     * @return the client dropped, null when the formats' client isn't such a pick
     */
    @Nullable
    String dropClientPick() {
        Video video = getVideo();
        String client = getFormatClient();

        if (video == null || video.videoId == null || client == null) {
            return null;
        }

        List<String> order = MediaServiceData.instance().getClientOrder();

        // The order's first is the run's as much as the video's
        if (!order.isEmpty() && client.equals(order.get(0))) {
            return null;
        }

        boolean isPickedInPlayer = client.equals(getPickedClient());
        boolean isRemembered = client.equals(mKnownPickClient) && video.videoId.equals(mKnownPickVideoId);

        if (!isPickedInPlayer && !isRemembered) {
            return null;
        }

        Log.d(TAG, "%s failed on %s, the video's own client: asked of the order's clients again", video.videoId, client);
        mKnownPickClient = null;
        VideoClientPicks.forget(getContext(), video.videoId);
        YouTubeServiceManager.instance().clearPickedClient();
        // The formats kept are the dropped client's, and the reload would take them again (the service drops them when a client is
        // picked, see FormatInfoWrapper#pickClient, not when the pick is cleared): the same client, the same failure, and its fix the
        // run's
        YouTubeServiceManager.instance().invalidateFormatCache();

        return client;
    }

    /**
     * The video's stream was refused by the client's server (HTTP 401/403, see ErrorFixerController): that client isn't the next one for
     * it for a while (see isRefusedForVideo), whatever moves it next
     */
    public void onClientRefused(@Nullable String client) {
        Video video = getVideo();

        if (video == null || video.videoId == null || client == null) {
            return;
        }

        if (!video.videoId.equals(mRefusedVideoId)) {
            mRefusedVideoId = video.videoId;
            mRefusedClients.clear();
        }

        mRefusedClients.put(client, SystemClock.elapsedRealtime());
    }

    /**
     * The client's server refused the video in the last REFUSED_CLIENT_MS (see onClientRefused): a move of the video to the next client
     * passes over it. D4F2MAZ4 #7, #11, #14: VISIONOS's live DASH answered 403 and the user's pick of it was dropped, then a 503 of TV's
     * HLS 46 s later moved the video to VISIONOS again, which answered 403 again, 32 s on.
     */
    private boolean isRefusedForVideo(String videoId, String client) {
        Long refusedMs = videoId.equals(mRefusedVideoId) ? mRefusedClients.get(client) : null;

        return refusedMs != null && SystemClock.elapsedRealtime() - refusedMs <= REFUSED_CLIENT_MS;
    }

    /**
     * The order's client after the one at the index, past those at YouTube's bot check (see ServiceManager#isClientAtBotCheck): one would
     * ask for a sign-in, and the fetch would go on to the next anyway (N888ND4C #9-#15: TV_SAMSUNG's streams answered 403, each video was
     * moved to VISIONOS, which asked for a sign-in every time, and TV_DOWNGRADED played). Past those that refused the video lately too
     * (see isRefusedForVideo). The next one when every other one is.
     */
    @VisibleForTesting
    static String getNextClient(List<String> order, int index, BotCheck botCheck) {
        for (int step = 1; step < order.size(); step++) {
            String client = order.get((index + step) % order.size());

            if (!botCheck.isAt(client)) {
                return client;
            }
        }

        return order.get((index + 1) % order.size());
    }

    /**
     * Of a client: it's passed over (see ServiceManager#isClientAtBotCheck, isRefusedForVideo)
     */
    @VisibleForTesting
    interface BotCheck {
        boolean isAt(String client);
    }

    /**
     * The video plays on the client it was moved to (see pickNextClientForVideo): remembered for it now, not as it was picked, when it
     * may fail it too (H8ZP1GPV: TV_SAMSUNG answered 503 to every segment, and was asked first again when the video was reopened)
     */
    private void confirmClientPick(@Nullable Video video) {
        if (video == null || mPendingPick == null || !Helpers.equals(video.videoId, mPendingPickVideoId)
                || !mPendingPick.equals(getFormatClient())) {
            return;
        }

        VideoClientPicks.remember(getContext(), video.videoId, mPendingPick);
        mPendingPick = null;
        mPendingPickVideoId = null;
    }

    /**
     * The video stopped at the attestation wall on the client its formats came from (see ErrorFixerController#countWallSwitch): what it
     * played there was the server's grace period, not the client playing it. Not remembered for it, nor confirmed when it plays there
     * again. A remembered pick the error fixer moves on from is forgotten when the next formats come (see forgetFailedClientPick), but
     * stopped at the wall, none come: it would be asked first for a week, signed in too (97Z1YWD3).
     */
    void forgetWallClientPick() {
        Video video = getVideo();
        String client = getFormatClient();

        if (video == null || video.videoId == null || client == null) {
            return;
        }

        if (client.equals(mPendingPick) && video.videoId.equals(mPendingPickVideoId)) {
            mPendingPick = null;
            mPendingPickVideoId = null;
        }

        if (client.equals(VideoClientPicks.get(getContext(), video.videoId))) {
            Log.d(TAG, "%s stopped at the attestation wall on %s: not asked first again", video.videoId, client);
            VideoClientPicks.forget(getContext(), video.videoId);
        }
    }

    /**
     * The client remembered for the video (see VideoClientPicks) failed it, and isn't asked first again: asked, it didn't give the
     * formats (it refused it, or gave none), or the video played on it and its formats are another client's now (its segments failed,
     * and the error fixer moved on). Not when the user picked the client for it, nor for formats of another client it wasn't asked for
     * (e.g. fetched ahead as the next video).
     *
     * @param previousClient of the formats before, the video's when it's reloaded (see getFormatClient)
     */
    private void forgetFailedClientPick(Video video, @Nullable String previousClient, @Nullable String client) {
        if (video.videoId == null || client == null || video.videoId.equals(mPickedClientVideoId)) {
            return;
        }

        String remembered = VideoClientPicks.get(getContext(), video.videoId);

        if (remembered == null || remembered.equals(client)) {
            return;
        }

        if (remembered.equals(previousClient) || hasFailedOn(video.videoId, remembered)) {
            Log.d(TAG, "%s was moved to %s before, which failed it: asked of the order's clients again", video.videoId, remembered);
            VideoClientPicks.forget(getContext(), video.videoId);
        }
    }

    /**
     * The fetch of the video's formats asked the client, which didn't give them (see ClientAttempts)
     */
    private static boolean hasFailedOn(String videoId, String client) {
        List<ClientAttempts.Attempt> attempts = ClientAttempts.get(videoId);

        if (attempts == null) {
            return false;
        }

        for (ClientAttempts.Attempt attempt : attempts) {
            if (client.equals(attempt.client) && !ClientAttempts.RESULT_OK.equals(attempt.result)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Opened again, a video moved to another client before (see pickNextClientForVideo): asked of that one first, without a refusal
     * first. Not over the client the user picked for it, nor on its reloads (the error fixer may have switched past it since).
     */
    private void applyKnownClientPick(Video video) {
        if (video.videoId == null || video.videoId.equals(mKnownPickVideoId)) {
            return;
        }

        mKnownPickVideoId = video.videoId;
        mKnownPickClient = null;

        if (video.videoId.equals(mPickedClientVideoId)) {
            return;
        }

        String client = VideoClientPicks.get(getContext(), video.videoId);

        if (client != null && MediaServiceData.instance().getClientOrder().contains(client)) {
            Log.d(TAG, "%s was moved to %s before: asked of it first", video.videoId, client);
            YouTubeServiceManager.instance().pickClient(video.videoId, client);
            mKnownPickClient = client;
        }
    }

    /**
     * Picked for the video playing (see pickClient), null for none
     */
    @Nullable
    public String getPickedClient() {
        Video video = getVideo();

        return video != null && Helpers.equals(video.videoId, mPickedClientVideoId) ? mPickedClient : null;
    }

    /**
     * Another video than the one a client was picked for: the order's clients again, from the next one
     */
    private void resetPickedClient(Video video) {
        if (mPickedClientVideoId == null || Helpers.equals(video.videoId, mPickedClientVideoId)) {
            return;
        }

        mPickedClient = null;
        mPickedClientVideoId = null;
        YouTubeServiceManager.instance().clearPickedClient();
    }

    /**
     * The client picked for the video didn't give the formats (it can't play it, or failed and was switched past): said once, with the
     * one that did. Not when none could: the player's title says why (see processFormatInfo).
     */
    private void showPickedClientFallback(MediaItemFormatInfo formatInfo) {
        String picked = getPickedClient();

        if (picked == null || picked.equals(mFormatClient) || formatInfo.isUnplayable() || mIsPickedClientFallbackShown) {
            return;
        }

        mIsPickedClientFallbackShown = true;
        MessageHelpers.showLongMessage(getContext(), getContext().getString(R.string.msg_client_fallback, picked,
                mFormatClient != null ? mFormatClient : "YouTube"));
    }

    /**
     * A poToken's make couldn't connect, e.g. "TLS failed (www.google.com)" (see ServiceManager#takePoTokenNetworkFailure): said once a
     * run for each failure, the fetch or its warm-up's. N888ND4C: BotGuard's interpreter, from www.google.com, failed TLS for 5 days, each
     * start waited for it, and only the starts' timings said so. It isn't made again for a while (see PoTokenBackoff).
     */
    private void showPoTokenNetworkFailure() {
        String failure = YouTubeServiceManager.instance().takePoTokenNetworkFailure();

        if (failure == null || getContext() == null || !sToldPoTokenFailures.add(failure)) {
            return;
        }

        // Electric Eel (Oma & Opa): not on the screen (the video plays anyway: it only confused); kept in the start's record
        // Told in the start's record too (see VideoStarts#onNotice)
        Video video = getVideo();
        VideoStarts.onNotice(video != null ? video.videoId : null, "poToken: " + failure);
    }

    /**
     * Another video than the live stream the client was switched for: the first client again, or the switch would stay for all that's
     * played till the app restarts, without what that client has (e.g. being signed in)
     */
    private void resetLiveClientSwitch(Video video) {
        if (mLiveSwitchVideoId != null && !Helpers.equals(video.videoId, mLiveSwitchVideoId)) {
            mLiveSwitchVideoId = null;
            mLiveClientSwitches = 0;
            YouTubeServiceManager.instance().resetClient();
        }

        if (mLiveSwitchVideoId == null) {
            applyKnownLiveSwitches(video);
        }
    }

    /**
     * A live stream, or one of a channel, the first client had nothing for in this run: straight to the client that came after, without
     * the fetch and the message. Only for those: the first client has what others don't (e.g. being signed in).
     */
    private void applyKnownLiveSwitches(Video video) {
        Integer switches = mLiveSwitches.get(video.videoId);

        if (switches == null && video.isLive && video.channelId != null) {
            switches = mLiveSwitches.get(video.channelId);
        }

        if (switches == null) {
            return;
        }

        mLiveSwitchVideoId = video.videoId;
        mLiveClientSwitches = switches;

        for (int i = 0; i < switches; i++) {
            YouTubeServiceManager.instance().switchNextClientNow();
        }
    }

    /**
     * Of a video that has no formats to play
     */
    private PlayerFailure newFailure(String kind, MediaItemFormatInfo formatInfo) {
        Video video = getVideo();

        return addPickedClient(PlayerFailure.create(getContext(), kind)
                .video(video)
                .embed(isEmbedPlayer())
                .source(mFormatClient, null)
                .playability(formatInfo.getPlayabilityStatus(), formatInfo.getPlayabilityReason())
                .clientAttempts(video != null ? ClientAttempts.get(video.videoId) : null));
    }

    /**
     * The client picked in the player for the video, when there's one (see pickClient): its attempt comes first, not the order's
     */
    PlayerFailure addPickedClient(PlayerFailure failure) {
        String picked = getPickedClient();

        if (picked != null) {
            failure.detail("pickedClient", picked);
        }

        // Moved for the video to a client that didn't run (its fetch gave nothing): which, and what it answered, e.g. "VISIONOS http_403"
        // (KZT4NKF7 #14, V621CS34 #2: the failures after the move were TV_SAMSUNG's, and nothing said why not VISIONOS)
        Video video = getVideo();

        if (video != null && video.videoId != null && video.videoId.equals(mPendingPickVideoId) && mPendingPick != null
                && isFormatOfVideo() && !mPendingPick.equals(mFormatClient)) {
            failure.detail("movedClientFailed", describeClientAttempt(video.videoId, mPendingPick));
        }

        return failure;
    }

    /**
     * The client's last attempt at the video, e.g. "VISIONOS http_403", "VISIONOS unplayable", "VISIONOS not asked" for none
     */
    private static String describeClientAttempt(String videoId, String client) {
        String result = null;

        for (ClientAttempts.Attempt attempt : ClientAttempts.get(videoId)) {
            if (client.equals(attempt.client)) {
                result = attempt.result;
            }
        }

        return client + " " + (result != null ? result : "not asked");
    }

    /**
     * @param reason why, for the start it makes (see VideoStart#reason): e.g. the kind of failure the error fixer acted on
     */
    public void reloadVideo(int delayMs, @Nullable String reason) {
        mNextReloadReason = reason;
        reloadVideo(delayMs);
    }

    /**
     * With the reason told for it (see #reloadVideo(int, String)), none otherwise
     */
    public void reloadVideo(int delayMs) {
        String reason = mNextReloadReason;
        mNextReloadReason = null;
        // Another reload asked for takes its place (see Utils#postDelayed): a wait's only when asked as one, and posted
        boolean isWait = mIsNextReloadWait;
        mIsNextReloadWait = false;
        mIsReloadWait = false;

        if (getPlayer() == null) {
            return;
        }

        if (getPlayer().isEngineInitialized()) {
            Log.d(TAG, "Reloading the video...");
            mReloadReason = reason;
            Utils.postDelayed(mReloadVideo, delayMs);

            if (delayMs >= 0) { // posted (see Utils#postDelayed)
                mReloadDueMs = SystemClock.elapsedRealtime() + delayMs;
                mIsReloadWait = isWait;
            }
        }
    }

    private void loadNextVideo(int delayMs) {
        if (getPlayer() == null) {
            return;
        }

        if (getPlayer().isEngineInitialized()) {
            Log.d(TAG, "Starting the next video...");
            Utils.postDelayed(mLoadNext, delayMs);
        }
    }

    /**
     * @param delayMs e.g. longer each time a restart didn't help (see ErrorFixerController)
     * @param reason why, for the start it makes (see VideoStart#reason): e.g. the kind of failure the error fixer acted on
     */
    void restartEngine(int delayMs, @Nullable String reason) {
        mNextRestartReason = reason;
        restartEngine(delayMs);
    }

    /**
     * With the reason told for it (see #restartEngine(int, String)), none otherwise
     */
    void restartEngine(int delayMs) {
        String reason = mNextRestartReason;
        mNextRestartReason = null;

        if (getPlayer() != null) {
            Log.d(TAG, "Restarting the engine...");
            mRestartReason = reason;
            // Asked for again: the one the keys put off before is this one now
            mRestartFirstDueMs = -1;
            mRestartDeferrals = 0;
            Utils.postDelayed(mRestartEngine, delayMs);

            if (delayMs >= 0) { // posted (see Utils#postDelayed)
                mRestartDueMs = SystemClock.elapsedRealtime() + delayMs;
            }
        }
    }

    /**
     * A reload of the video or a restart of the engine was asked for and hasn't run yet: the player it replaces may still fail on its
     * way out (see ErrorFixerController#runEngineErrorAction)
     */
    boolean isFixPending() {
        long nowMs = SystemClock.elapsedRealtime();

        return mReloadDueMs >= 0 && nowMs < mReloadDueMs || mRestartDueMs >= 0 && nowMs < mRestartDueMs;
    }

    /**
     * A reload at the end of a wait for the network or for a stalled load to go on (see ErrorFixerController#reloadLater): dropped when
     * the video plays before it (see cancelWaitReload)
     */
    void reloadVideoAfterWait(int delayMs, @Nullable String reason) {
        mIsNextReloadWait = true;
        reloadVideo(delayMs, reason);
    }

    /**
     * The video plays: the reload asked for at the end of a wait (see reloadVideoAfterWait) would only start it over. DQCZYZHS #47: a
     * 30 s wait's reload ran 14 s after the video played again, and restarted it.
     *
     * @return whether one was dropped
     */
    boolean cancelWaitReload() {
        if (!mIsReloadWait || mReloadDueMs < 0) {
            return false;
        }

        Utils.removeCallbacks(mReloadVideo);
        mReloadDueMs = -1;
        mIsReloadWait = false;

        return true;
    }

    /**
     * A reload asked for later (e.g. a network wait's, see ErrorFixerController#onNetworkReturned) runs now, its reason kept
     *
     * @return whether one was waiting
     */
    boolean runPendingReloadNow() {
        long nowMs = SystemClock.elapsedRealtime();

        if (mReloadDueMs < 0 || nowMs >= mReloadDueMs) {
            return false;
        }

        Utils.postDelayed(mReloadVideo, 0);
        mReloadDueMs = nowMs;

        return true;
    }

    /**
     * What a reload or an engine restart asked for would reload isn't there any more (e.g. the live stream it was for ended, see
     * ErrorFixerController#checkLiveEnd): not run
     */
    void cancelPendingFixes() {
        Utils.removeCallbacks(mReloadVideo, mRestartEngine);
        mReloadDueMs = -1;
        mIsReloadWait = false;
        mRestartDueMs = -1;
        mRestartFirstDueMs = -1;
        mRestartDeferrals = 0;
    }

    /**
     * @param trigger of the start of the video, see VideoStart#TRIGGER_NEXT
     */
    private void openVideoInt(Video item, String trigger) {
        if (item == null) {
            return;
        }

        disposeActions();

        if (item.hasVideo()) {
            mStartVideo = item;
            mStartTrigger = trigger;

            if (!isEmbedPlayer()) { // a card's preview isn't timed
                VideoStarts.start(item.videoId, trigger);
            }

            // NOTE: Next clicked: instant playback even a mix
            // NOTE: Bypass PIP fullscreen on next caused by startView
            getMainController().onNewVideo(item);
            //getPlayer().showOverlay(true);
        } else {
            VideoActionPresenter.instance(getContext()).apply(item);
        }
    }

    /**
     * Not played: only the channel's members watch it, and the account can't (its formats) or the Members setting hides it (its
     * metadata). Started by autoplay or the Next button, the next one plays, as autoplay goes on, past the ones known to be such (see
     * MembersVideos). Opened by the user (a card, a link, the phone), it stays, with the reason. At most MAX_MEMBERS_SKIPS in a row.
     * Its formats failed before its metadata loaded (that loads once a video plays, see SuggestionsController.onVideoLoaded): what's
     * next isn't known, its metadata is loaded first, then the next one plays (see SuggestionsController.syncCurrentVideo).
     *
     * @return whether the next one is played, now or once its metadata loaded
     */
    public boolean skipMembersVideo(Video video) {
        boolean isStartedAsNext = video != null && mStartVideo != null && Helpers.equals(video.videoId, mStartVideo.videoId)
                && Helpers.equalsAny(mStartTrigger, VideoStart.TRIGGER_AUTOPLAY, VideoStart.TRIGGER_NEXT);

        if (getPlayer() == null || !isStartedAsNext) {
            return false;
        }

        // Skipped already, before its metadata said what's next: it has now
        boolean isPending = isMembersSkipPending(video);
        mMembersSkipVideoId = null;

        if (!isPending && mMembersSkips >= MAX_MEMBERS_SKIPS) {
            return false;
        }

        boolean hasNext = mSuggestionsController.getNext() != null;

        // Nothing to play instead (e.g. its suggestions are hidden too): it stays
        if (!hasNext && (isPending || video.isSynced)) {
            return false;
        }

        if (!isPending) {
            mMembersSkips++;
        }

        if (hasNext) {
            loadNext(VideoStart.TRIGGER_AUTOPLAY);
        } else {
            mMembersSkipVideoId = video.videoId;
            mSuggestionsController.loadSuggestions(video);
        }

        return true;
    }

    /**
     * Skipped before its metadata loaded, which says what's next (see skipMembersVideo)
     */
    public boolean isMembersSkipPending(@Nullable Video video) {
        return video != null && mMembersSkipVideoId != null && mMembersSkipVideoId.equals(video.videoId);
    }

    private boolean isActionsRunning() {
        return RxHelper.isAnyActionRunning(mFormatInfoAction);
    }

    private void disposeActions() {
        MediaServiceManager.instance().disposeActions();
        RxHelper.disposeActions(mFormatInfoAction, mMusicAutoplayAction, mRefreshStreamsAction);
        Utils.removeCallbacks(mReloadVideo, mLoadNext, mRestartEngine, mMetadataSync, mPrefetchNext, mRefreshStreams, mStopEndedLive);
        mReloadDueMs = -1;
        mIsReloadWait = false;
        mRestartDueMs = -1;
        mRestartFirstDueMs = -1;
        mRestartDeferrals = 0;
    }

    public void restartEngine() {
        restartEngine((String) null);
    }

    public void restartEngine(@Nullable String reason) {
        restartEngine(1_000, reason);
    }

    public void reloadVideo() {
        reloadVideo((String) null);
    }

    public void reloadVideo(@Nullable String reason) {
        reloadVideo(1_000, reason);
    }

    private void applyPlaybackMode(int playbackMode) {
        if (getPlayer() == null) {
            return;
        }

        Video video = getVideo();
        // Fix simultaneous videos loading (e.g. when playback ends and user opens new video)
        if (video == null || isActionsRunning()) {
            return;
        }

        if (isEmbedPlayer()) {
            playbackMode = PlayerConstants.PLAYBACK_MODE_CLOSE;
        } else if (isNextVideoMode(video, playbackMode) && MusicAutoplayManager.isMusicVideo(getContext(), video)) {
            applyMusicPlaybackMode(video, playbackMode);
            return;
        }

        applyPlaybackModeInt(video, playbackMode);
    }

    private void applyPlaybackModeInt(Video video, int playbackMode) {
        int step = getEndStep(video, playbackMode);

        if (step == END_NEXT) {
            loadNext(VideoStart.TRIGGER_AUTOPLAY);
            return;
        }

        if (step == END_PREVIOUS) {
            onPreviousClicked();
            return;
        }

        switch (playbackMode) {
            case PlayerConstants.PLAYBACK_MODE_REVERSE_LIST:
                // The first video of its list or channel: stops after it
                break;
            case PlayerConstants.PLAYBACK_MODE_ONE:
                if (VERSION.SDK_INT <= 19) {
                    // Fix frozen image on Android 4
                    restartEngine(VideoStart.REASON_REPEAT);
                } else if (!getPlayer().containsMedia()) {
                    // An error ended it (see ErrorFixerController): a seek doesn't play an idle player. Reloaded from its start.
                    getStateService().save(new State(video, 0, getPlayer().getDurationMs(), getPlayer().getSpeed()));
                    reloadVideo(VideoStart.REASON_REPEAT);
                } else {
                    getPlayer().setPositionMs(0);
                }
                break;
            case PlayerConstants.PLAYBACK_MODE_CLOSE:
                // Close player if suggestions not shown
                AppDialogPresenter dialog = getAppDialogPresenter();
                if (!getPlayer().isSuggestionsShown() && (!dialog.isDialogShown() || dialog.isOverlay())) {
                    dialog.closeDialog();
                    getPlayer().finishReally();
                }
                break;
            case PlayerConstants.PLAYBACK_MODE_PAUSE:
                // Stop player after each video.
                stopPlayback();
                break;
            case PlayerConstants.PLAYBACK_MODE_LIST:
                // The end of the playlist
                //restartPlaylistIfNeeded();
                stopPlayback();
                break;
            default:
                Log.e(TAG, "Undetected repeat mode " + playbackMode);
                break;
        }
    }

    /**
     * Whether the end of the video in the mode opens another video (see applyPlaybackModeInt): END_NEXT, END_PREVIOUS, or END_STAY
     * for what the mode does with this one (repeats it, stops, closes…)
     */
    private int getEndStep(Video video, int playbackMode) {
        switch (playbackMode) {
            case PlayerConstants.PLAYBACK_MODE_REVERSE_LIST:
                if (video.hasPlaylist() || video.belongsToChannelUploads() || video.belongsToChannel()) {
                    VideoGroup group = video.getGroup();
                    // stop after first
                    return group != null && group.indexOf(video) != 0 ? END_PREVIOUS : END_STAY;
                }
                return END_NEXT;
            case PlayerConstants.PLAYBACK_MODE_ALL:
            case PlayerConstants.PLAYBACK_MODE_SHUFFLE:
                return END_NEXT;
            case PlayerConstants.PLAYBACK_MODE_CLOSE:
            case PlayerConstants.PLAYBACK_MODE_PAUSE:
                // Except when playing from queue
                return hasQueuedNext() && !getPlayerTweaksData().isQueueRespectsPlaybackMode() ? END_NEXT : END_STAY;
            case PlayerConstants.PLAYBACK_MODE_LIST:
                // if video has a playlist load next
                return video.hasNextPlaylist() || mPlaylist.getNext() != null ? END_NEXT : END_STAY;
            default:
                return END_STAY;
        }
    }

    /**
     * The video played next (the queue's first, see SuggestionsController#getNext) is of the queue after this one, added to it and not
     * played yet (see Video#isQueued). The queue keeps the videos played too: after Previous, its next one is the video played after it,
     * and Close and Pause after each video played it on.
     */
    private boolean hasQueuedNext() {
        Video next = mSuggestionsController != null ? mSuggestionsController.getNext() : null;
        return next != null && next.isQueued && mPlaylist.containsAfterCurrent(next);
    }

    /**
     * The video is played: of the videos played before now, no longer one waiting in the queue (see Video#isQueued). The queue's own
     * object too, when another of the same video was opened (e.g. its card in the suggestions).
     */
    private void unqueue(Video item) {
        item.isQueued = false;

        for (Video video : mPlaylist.getAll()) {
            if (video.isQueued && video.equals(item)) {
                video.isQueued = false;
            }
        }
    }

    /**
     * A music video goes on to the next one only when it's music too, the playback mode of the other videos decides otherwise
     * (e.g. a mix whose next video is a vlog stops with Pause after each video).<br/>
     * Waits for the category of the next video when it isn't known yet: it's usually looked up with the metadata (see resolveMusicCategory).
     * A video still unknown after that isn't music.
     */
    private void applyMusicPlaybackMode(Video video, int playbackMode) {
        Video next = mSuggestionsController.getNext();
        // Not ended when it's the Next button of the child mode (see onNextClicked)
        boolean isEnded = isEnded();

        RxHelper.disposeActions(mMusicAutoplayAction);
        mMusicAutoplayAction = RxHelper.execute(
                VideoCategoryManager.instance(getContext()).resolveVideos(Collections.singletonList(next != null ? next.videoId : null)),
                error -> onNextVideoResolved(video, isEnded, playbackMode),
                () -> onNextVideoResolved(video, isEnded, playbackMode));
    }

    private void onNextVideoResolved(Video video, boolean isEnded, int playbackMode) {
        // Another video was opened, or the user went on with this one meanwhile
        if (getPlayer() == null || video != getVideo() || (isEnded && !isEnded())) {
            return;
        }

        // The next video may have changed meanwhile (e.g. added to the queue)
        if (!isNextMusic()) {
            Log.d(TAG, "Music autoplay: the next video isn't music, the playback mode of the other videos applies");
            playbackMode = getPlayerData().getPlaybackMode();
        }

        applyPlaybackModeInt(video, playbackMode);
    }

    /**
     * The category of the next video is known, and it's music (see applyMusicPlaybackMode)
     */
    private boolean isNextMusic() {
        Video next = mSuggestionsController.getNext();

        return next != null && VideoCategoryManager.instance(getContext()).isMusic(next.videoId);
    }

    /**
     * The video the end of this one opens by itself, as applyPlaybackMode decides it now: null for none (e.g. it repeats, stops after
     * it, or nothing's known to come next yet). A music video with Music autoplay goes on in the mode of the music videos only to
     * music, with the category of the next video known by now (see resolveMusicCategory). Not an embed's: it's a card's preview.
     */
    @Nullable
    private Video getVideoAtEnd() {
        Video video = getVideo();

        if (video == null || isEmbedPlayer()) {
            return null;
        }

        int playbackMode = getPlaybackMode();

        if (isNextVideoMode(video, playbackMode) && MusicAutoplayManager.isMusicVideo(getContext(), video) && !isNextMusic()) {
            playbackMode = getPlayerData().getPlaybackMode();
        }

        switch (getEndStep(video, playbackMode)) {
            case END_NEXT:
                return mSuggestionsController.getNext();
            case END_PREVIOUS:
                return mSuggestionsController.getPrevious();
            default:
                return null;
        }
    }

    /**
     * About 20 s of the video before its end (in real time, at its speed), the formats of the one the end opens are fetched: that video
     * starts without a fetch (see FormatInfoWrapper#prefetchFormatInfo). Looked at again when the time left changes (it plays again, a
     * seek, the speed), and when the next video may have (the metadata, the category of the next video). Only while it plays: not over
     * a video that starts or buffers.
     */
    private void prefetchNextIfNeeded() {
        Utils.removeCallbacks(mPrefetchNext);

        PlaybackView player = getPlayer();
        Video video = getVideo();

        if (player == null || video == null || video.isLive || !player.isPlaying()) {
            return;
        }

        long durationMs = player.getDurationMs();

        if (durationMs <= 0) {
            return;
        }

        float speed = player.getSpeed() > 0 ? player.getSpeed() : 1.0f;
        long positionMs = player.getPositionMs();
        long endMs = durationMs;
        // A skip that runs to the end ends the video where it begins (SponsorBlock's outro, its credits): the lead is of that. BPK85E69
        // _WGVY3EIX2M: the video before skipped from 27:45 to 28:05.5 of 28:05.6, past the point 20 s before its end, so the prefetch
        // began 0.1 s before it ended, and the autoplay waited 1.1 s for it.
        long skipFromMs = mSponsorBlockController != null ? mSponsorBlockController.getSkipToEndStartMs() : -1;

        if (skipFromMs >= 0) {
            endMs = Math.min(endMs, Math.max(skipFromMs, positionMs));
        }

        long untilMs = (long) ((endMs - positionMs - PREFETCH_BEFORE_END_MS) / speed);

        if (untilMs > 0) {
            Utils.postDelayed(mPrefetchNext, untilMs);
            return;
        }

        prefetchNext(getVideoAtEnd());
    }

    /**
     * Where the video ends changed (e.g. SponsorBlock's segments came, see SponsorBlockController#getSkipToEndStartMs): when to fetch the
     * next video's formats is looked at again
     */
    public void onVideoEndChanged() {
        prefetchNextIfNeeded();
    }

    /**
     * One at a time: when it's done, the video at the end is looked at again, it may have changed meanwhile (e.g. one added to the
     * queue). Once per video while this one plays: one that failed is fetched by its start, as without it.
     * Not while offline, nor when a poToken would be made: its WebView runs on the main thread mostly, the start of the video makes it.
     */
    private void prefetchNext(@Nullable Video next) {
        Video video = getVideo();

        if (next == null || next.videoId == null || !next.hasVideo() || next.isLive || next.isUpcoming || video == null
                || next.videoId.equals(video.videoId) || next.videoId.equals(mNextPrefetchVideoId)
                || RxHelper.isAnyActionRunning(mNextPrefetchAction) || !isPrefetchAllowed()) {
            return;
        }

        Log.d(TAG, "Fetching the formats of the video the end opens: %s", next.videoId);
        setNextPrefetchVideoId(next.videoId);
        mNextPrefetchAction = RxHelper.execute(getPrefetchObserve(next.videoId),
                error -> Log.e(TAG, "Can't fetch the formats of the next video: %s", error.getMessage()),
                this::prefetchNextIfNeeded);
    }

    private void setNextPrefetchVideoId(@Nullable String videoId) {
        mNextPrefetchVideoId = videoId;
        sNextPrefetchVideoId = videoId;
    }

    @VisibleForTesting
    boolean isPrefetchAllowed() {
        return isPrefetchAllowedNow();
    }

    /**
     * Online, and no poToken would be made: its WebView runs on the main thread mostly, the start of the video makes it
     */
    private static boolean isPrefetchAllowedNow() {
        return ValidatedNetwork.isAvailable() && !YouTubeServiceManager.instance().isPoTokenToMake();
    }

    @VisibleForTesting
    Observable<Void> getPrefetchObserve(String videoId) {
        return YouTubeServiceManager.instance().getMediaItemService().prefetchFormatInfoObserve(videoId);
    }

    /**
     * The focus rested on the video's card (see FOCUS_PREFETCH_DWELL_MS): its formats are fetched ahead, apart from the ones of a video
     * playing, and its start then takes them without a request (see FormatInfoWrapper#prefetchFormatInfo). A start's formats stage
     * took 0.6-0.75 s at its median, against about 0.1 s cached (4A6ZHHRE: 25 of its 30 slow starts would drop under 2 s; X1VT1GQG;
     * AX3FKJJ1). One at a time: the card focused while a fetch runs is fetched after it. As the next video's (see #prefetchNext): not a
     * live stream nor one yet to begin, not offline nor when a poToken would be made, and not while a video starts, whose fetch would
     * wait for this one.
     */
    public static void prefetchFocused(@Nullable Video video) {
        if (video == null || video.videoId == null || !video.hasVideo() || video.isLive || video.isUpcoming) {
            return;
        }

        if (RxHelper.isAnyActionRunning(sFocusPrefetchAction)) {
            sFocusPendingVideoId = video.videoId.equals(sFocusPrefetchVideoId) ? null : video.videoId;
            return;
        }

        startFocusPrefetch(video.videoId);
    }

    /**
     * The focus left the video's card: not fetched after the fetch running (see #prefetchFocused)
     */
    public static void onFocusLeft(@Nullable Video video) {
        if (video != null && video.videoId != null && video.videoId.equals(sFocusPendingVideoId)) {
            sFocusPendingVideoId = null;
        }
    }

    private static void startFocusPrefetch(String videoId) {
        sFocusPendingVideoId = null;

        if (!isPrefetchAllowedNow() || VideoStarts.isStartInProgress()) {
            return;
        }

        // The next video's, fetched ahead near the end of the one playing, stay for its autoplay (e.g. a suggestion's card rested on):
        // the cache keeps one video's fetched ahead (see FormatInfoCache). Here, for the card fetched after the one running too.
        if (sNextPrefetchVideoId != null && !sNextPrefetchVideoId.equals(videoId)) {
            return;
        }

        Log.d(TAG, "Fetching the formats of the focused video: %s", videoId);
        sFocusPrefetchVideoId = videoId;
        // Named as the focused card's in a start's lock wait (see FormatInfoWrapper#LOCK_FOCUS_PREFETCH in MediaServiceCore)
        Observable<Void> prefetch = YouTubeServiceManager.instance().getMediaItemService().prefetchFocusedFormatInfoObserve(videoId);
        sFocusPrefetchAction = RxHelper.execute(prefetch,
                error -> {
                    Log.e(TAG, "Can't fetch the formats of the focused video: %s", error.getMessage());
                    onFocusPrefetchEnded();
                },
                VideoLoaderController::onFocusPrefetchEnded);
    }

    private static void onFocusPrefetchEnded() {
        String pending = sFocusPendingVideoId;
        sFocusPrefetchVideoId = null;

        if (pending != null) {
            startFocusPrefetch(pending);
        }
    }

    /**
     * The mode goes on to the next video (the queue aside). The reverse order is the next video too outside a playlist or a channel.
     */
    private boolean isNextVideoMode(Video video, int playbackMode) {
        return playbackMode == PlayerConstants.PLAYBACK_MODE_ALL || playbackMode == PlayerConstants.PLAYBACK_MODE_SHUFFLE ||
                (playbackMode == PlayerConstants.PLAYBACK_MODE_LIST && video.hasNextPlaylist()) ||
                (playbackMode == PlayerConstants.PLAYBACK_MODE_REVERSE_LIST &&
                        !(video.hasPlaylist() || video.belongsToChannelUploads() || video.belongsToChannel()));
    }

    private boolean isEnded() {
        return getPlayer() != null && getPlayer().getPositionMs() >= getPlayer().getDurationMs();
    }

    /**
     * Music autoplay: the current video is looked up when it's loaded, the next one with the metadata. The player button shows the mode
     * of the music videos once the current one is known to be music, and the end of the video doesn't wait for the next one.
     */
    private void resolveMusicCategory(Video item) {
        Video current = getVideo();

        if (item == null || current == null || !MusicAutoplayManager.isEnabled(getContext())) {
            return;
        }

        // Not disposed with the video: the categories are kept for later
        RxHelper.execute(VideoCategoryManager.instance(getContext()).resolveVideos(Collections.singletonList(item.videoId)),
                () -> {
                    if (current != getVideo()) {
                        return;
                    }

                    updateRepeatButton();
                    // The mode that applies at its end may be another one now
                    prefetchNextIfNeeded();

                    // The metadata came before the video was known to be music, with another mode (see onMetadata)
                    if (Helpers.equals(item.videoId, current.videoId)) {
                        applyShuffle();
                    }
                });
    }

    /**
     * The playback mode of the video: a music video has its own with Music autoplay on (see MusicAutoplayManager)
     */
    private void updateRepeatButton() {
        Video video = getVideo();

        if (getPlayer() == null || video == null) {
            return;
        }

        getPlayer().setButtonState(R.id.action_repeat, video.finishOnEnded ? PlayerConstants.PLAYBACK_MODE_CLOSE :
                MusicAutoplayManager.getPlaybackMode(getContext(), video));
    }

    private void stopPlayback() {
        if (getPlayer() == null) {
            return;
        }

        Video video = getVideo();

        // A live stream that ended (see ErrorFixerController#checkLiveEnd): sent to its live end and left prepared, its loader went on
        // asking for the segments past it, and their 404s and SABR backoffs were recorded as failures, with actions, after the end
        // (RFH1606Q #10-#12, #81, #110). Nothing is left to load: its player is stopped.
        if (video != null && video.isLive && video.isLiveEnd) {
            getPlayer().setPlayWhenReady(false);
            getPlayer().showSuggestions(true);
            // After the other controllers have had the end (e.g. its position saved, see VideoStateController#onPlayEnd)
            Utils.post(mStopEndedLive);
            return;
        }

        getPlayer().setPositionMs(getStopPositionMs());
        getPlayer().setPlayWhenReady(false);
        getPlayer().showSuggestions(true);
    }

    /**
     * The live stream that ended is left at its end with nothing loading (see stopPlayback). Not once it plays again.
     */
    private void stopEndedLive() {
        Video video = getVideo();

        if (getPlayer() == null || video == null || !video.isLive || !video.isLiveEnd || getPlayer().getPlayWhenReady()) {
            return;
        }

        Log.d(TAG, "The live stream ended: its player is stopped, nothing more to load: %s", video.videoId);
        mStoppedLiveVideoId = video.videoId;
        getPlayer().resetPlayerState();
    }

    /**
     * Of a live stream that ended, stopped at its end (see stopEndedLive): its player has no media to play, a play loads it again, as
     * what the server has of it now
     */
    @Override
    public void onPlayClicked() {
        Video video = getVideo();

        if (getPlayer() == null || video == null || mStoppedLiveVideoId == null || !mStoppedLiveVideoId.equals(video.videoId)
                || getPlayer().containsMedia()) {
            return;
        }

        mStoppedLiveVideoId = null;
        reloadVideo(0);
    }

    /**
     * A second before the end of a video. At its length the player is past the media (e.g. 1972 s of 9lKpEOEbr0U's 1971.719 s)
     * and over DASH never gets ready there: the stall check reloaded the video, from 0:00. A live stream is left at its end
     */
    private long getStopPositionMs() {
        long durationMs = getPlayer().getDurationMs();
        Video video = getVideo();

        if ((video != null && video.isLive) || durationMs <= STOP_BEFORE_END_MS) {
            return durationMs;
        }

        return durationMs - STOP_BEFORE_END_MS;
    }

    private void restartPlaylistIfNeeded() {
        if (getPlayer() == null || getVideo() == null) {
            return;
        }
        
        VideoGroup group = getVideo().getGroup(); // Get the VideoGroup (playlist)

        if (group != null && !group.isEmpty() && getVideo().belongsToSamePlaylistGroup()) {
            openVideoInt(group.get(0), VideoStart.TRIGGER_AUTOPLAY);
        } else {
            Log.e(TAG, "VideoGroup is null or empty. Can't restart playlist.");
            stopPlayback();
        }
    }

    private boolean acceptAdaptiveFormats(MediaItemFormatInfo formatInfo) {
        if (getPlayerData().isLegacyCodecsForced() && formatInfo.containsUrlFormats()) {
            return false;
        }

        if (getPlayerTweaksData().isHlsStreamsForced() && formatInfo.isLive() && formatInfo.containsHlsUrl()) {
            return false;
        }

        // Not enough info for full length live streams
        if (formatInfo.isLive() && formatInfo.getStartTimeMs() == 0) {
            return false;
        }

        // Live dash url doesn't work with None buffer
        //if (formatInfo.isLive() && (getPlayerTweaksData().isDashUrlStreamsForced() || getPlayerData().getVideoBufferType() == PlayerData.BUFFER_NONE)) {
        if (formatInfo.isLive() && getPlayerTweaksData().isDashUrlStreamsForced() && formatInfo.containsDashUrl()) {
            return false;
        }

        if (formatInfo.isLive() && getPlayerTweaksData().isHlsStreamsForced() && formatInfo.containsHlsUrl()) {
            return false;
        }

        return true;
    }

    private boolean acceptDashLive(MediaItemFormatInfo formatInfo) {
        if (getPlayerTweaksData().isHlsStreamsForced() && formatInfo.isLive() && formatInfo.containsHlsUrl()) {
            return false;
        }

        return formatInfo.isLive() && formatInfo.containsDashUrl();
    }

    @Override
    public void onMetadata(MediaItemMetadata metadata) {
        initShuffle(metadata);
        resolveMusicCategory(mSuggestionsController.getNext());
        prefetchNextIfNeeded();
    }

    /**
     * The playback mode was changed in the player (its button, its dialog) while the video plays: Shuffle picks the next video now,
     * another mode goes back to YouTube's next one (see applyShuffle)
     */
    public void onPlaybackModeChanged() {
        applyShuffle();
    }

    /**
     * The metadata of the video playing was just synced (see SuggestionsController.syncCurrentVideo): its next video is YouTube's
     */
    private void initShuffle(MediaItemMetadata metadata) {
        Video current = getVideo();

        resetShuffle();

        if (current == null) {
            return;
        }

        current.isShuffled = false;
        mShuffleVideo = current;
        mSequentialNext = current.nextMediaItem;
        PlaylistInfo playlistInfo = current.playlistInfo;

        if (playlistInfo != null) {
            mWholePlaylist = findWholePlaylist(metadata.getSuggestions(), getShufflePlaylistId(current), current.videoId,
                    playlistInfo.getSize());
        }

        applyShuffle();
    }

    /**
     * Shuffle: the next video is a random one of the playlist of the video playing, never the one playing. Another mode goes on with
     * YouTube's next one. Only a playlist that has a size: YouTube gives none (-1) for a mix or another list it makes, which it orders
     * itself. The queue and a group of Shorts still come first (see SuggestionsController.getNextInt).<br/>
     * Applied once the video's metadata is there (see initShuffle).
     */
    private void applyShuffle() {
        Video current = getVideo();

        if (getPlayer() == null || current == null || current != mShuffleVideo) {
            return;
        }

        if (MusicAutoplayManager.getPlaybackMode(getContext(), current) != PlayerConstants.PLAYBACK_MODE_SHUFFLE) {
            RxHelper.disposeActions(mShuffleAction);

            if (current.isShuffled) {
                unshuffle(current);
                onNextChanged();
            }
        } else if (!current.isShuffled && !RxHelper.isAnyActionRunning(mShuffleAction)) {
            shuffleNext(current);
        }
    }

    /**
     * The random video is of the playlist's videos when the metadata has them all, without another request. Of a bigger one, fetched by
     * its index: the metadata has only about 20 videos of the playlist around the one playing (e.g. from the 10th of 11, the last 7).
     */
    private void shuffleNext(Video current) {
        PlaylistInfo playlistInfo = current.playlistInfo;

        if (playlistInfo == null || playlistInfo.getSize() <= 1) {
            return;
        }

        if (mWholePlaylist != null) {
            MediaItem next = pickRandomOther(mWholePlaylist, current.videoId, sRandom);

            if (next != null) {
                setShuffledNext(current, next);
            }

            return;
        }

        String playlistId = getShufflePlaylistId(current);
        int index = pickRandomIndex(playlistInfo.getCurrentIndex(), playlistInfo.getSize(), sRandom);

        if (playlistId == null || index < 0) {
            return;
        }

        mShuffleAction = RxHelper.execute(getShuffleObserve(playlistId, index),
                metadata -> {
                    // Another video or another mode meanwhile (its metadata loaded again disposes it, see initShuffle)
                    if (current != getVideo() || current != mShuffleVideo || current.isShuffled ||
                            MusicAutoplayManager.getPlaybackMode(getContext(), current) != PlayerConstants.PLAYBACK_MODE_SHUFFLE) {
                        return;
                    }

                    // Not the playlist's, or the one playing (its index unknown)
                    if (metadata.getNextVideo() == null || metadata.getVideoId() == null ||
                            metadata.getVideoId().equals(current.videoId)) {
                        return;
                    }

                    setShuffledNext(current, SimpleMediaItem.from(metadata));
                },
                error -> Log.e(TAG, "Can't fetch the random video of the playlist: %s", error.getMessage()));
    }

    /**
     * The video of the playlist at the index, which YouTube honours without the video's id (e.g. 2000 of 4779 uploads)
     */
    @VisibleForTesting
    Observable<MediaItemMetadata> getShuffleObserve(String playlistId, int index) {
        return YouTubeServiceManager.instance().getMediaItemService().getMetadataObserve(null, playlistId, index, null);
    }

    private void setShuffledNext(Video current, MediaItem next) {
        current.nextMediaItem = next;
        current.isShuffled = true;
        onNextChanged();
    }

    /**
     * YouTube's next video is the next one again, of a video Shuffle picked another one for (see applyShuffle)
     */
    private void unshuffle(Video video) {
        if (video.isShuffled && video == mShuffleVideo) {
            video.nextMediaItem = mSequentialNext;
        }

        video.isShuffled = false;
    }

    private void resetShuffle() {
        RxHelper.disposeActions(mShuffleAction);
        mShuffleVideo = null;
        mSequentialNext = null;
        mWholePlaylist = null;
    }

    private void onNextChanged() {
        if (getPlayer() == null) {
            return;
        }

        getPlayer().setNextTitle(mSuggestionsController.getNext());
        prefetchNextIfNeeded();
    }

    /**
     * Of the playlist YouTube says the video is in, whose size and index its metadata gives
     */
    @Nullable
    private static String getShufflePlaylistId(Video video) {
        String playlistId = video.playlistInfo != null ? video.playlistInfo.getPlaylistId() : null;

        return playlistId != null ? playlistId : video.getPlaylistId();
    }

    /**
     * The videos of the playlist, when a group of the suggestions has them all: the group of the videos of the playlist that has the one
     * playing (not by its position: the chapters or the queue may come first). The first group of YouTube's is a window of about 20 videos
     * of the playlist around the one playing, the whole playlist for a short one only. Null when the group has part of it only.
     *
     * @param playlistSize as YouTube gives it (see PlaylistInfo.getSize), -1 for none
     */
    @VisibleForTesting
    @Nullable
    static List<MediaItem> findWholePlaylist(@Nullable List<MediaGroup> groups, @Nullable String playlistId, @Nullable String videoId,
                                             int playlistSize) {
        if (groups == null || playlistId == null || videoId == null || playlistSize <= 1) {
            return null;
        }

        for (MediaGroup group : groups) {
            List<MediaItem> items = group != null ? group.getMediaItems() : null;

            if (items == null) {
                continue;
            }

            List<MediaItem> playlist = new ArrayList<>();
            boolean hasCurrent = false;

            for (MediaItem item : items) {
                if (item != null && item.getVideoId() != null && playlistId.equals(item.getPlaylistId())) {
                    playlist.add(item);
                    hasCurrent |= videoId.equals(item.getVideoId());
                }
            }

            if (hasCurrent) {
                return playlist.size() >= playlistSize ? playlist : null;
            }
        }

        return null;
    }

    /**
     * A random one of the videos, never the one playing (nor its other entries, in the playlist twice) nor one that's yet to start. Null
     * when there's no other.
     */
    @VisibleForTesting
    @Nullable
    static MediaItem pickRandomOther(List<MediaItem> items, @Nullable String videoId, Random random) {
        List<MediaItem> others = new ArrayList<>();

        for (MediaItem item : items) {
            if (!Helpers.equals(item.getVideoId(), videoId) && !item.isUpcoming()) {
                others.add(item);
            }
        }

        return others.isEmpty() ? null : others.get(random.nextInt(others.size()));
    }

    /**
     * A random index of the playlist, never the one playing: -1 for a playlist of one video, or of no known size. Any index when the
     * current one isn't known.
     */
    @VisibleForTesting
    static int pickRandomIndex(int currentIndex, int playlistSize, Random random) {
        if (playlistSize <= 1) {
            return -1;
        }

        if (currentIndex < 0 || currentIndex >= playlistSize) {
            return random.nextInt(playlistSize);
        }

        int index = random.nextInt(playlistSize - 1);

        return index >= currentIndex ? index + 1 : index;
    }

    /**
     * Loop Shorts repeats any Short, wherever its card is (Subscriptions, Search, a channel…), not only one of a Shorts group (see
     * Video#belongsToShortsGroup, issue #134). Only isShorts tells it: a Short played as a regular video (issue #133) has to be one
     * without it, to play by the playback mode.
     */
    private int getPlaybackMode() {
        Video video = getVideo();
        int playbackMode = MusicAutoplayManager.getPlaybackMode(getContext(), video);

        if (video != null && video.finishOnEnded) {
            playbackMode = PlayerConstants.PLAYBACK_MODE_CLOSE;
        } else if (video != null && video.isShorts && getPlayerTweaksData().isLoopShortsEnabled()) {
            playbackMode = PlayerConstants.PLAYBACK_MODE_ONE;
        }
        return playbackMode;
    }

    /**
     * Fix stretched video for a couple milliseconds (before the onVideoSizeChanged gets called)
     */
    private void applyAspectRatio(MediaItemFormatInfo formatInfo) {
        if (getPlayer() == null) {
            return;
        }

        // Fix stretched video for a couple milliseconds (before the onVideoSizeChanged gets called)
        if (formatInfo.containsDashFormats()) {
            MediaFormat format = formatInfo.getAdaptiveFormats().get(0);
            int width = format.getWidth();
            int height = format.getHeight();
            boolean isShorts = width < height;
            if (width > 0 && height > 0 && (getPlayerData().getAspectRatio() == PlayerData.ASPECT_RATIO_DEFAULT || isShorts)) {
                getPlayer().setAspectRatio((float) width / height);
            } else {
                getPlayer().setAspectRatio(getPlayerData().getAspectRatio());
            }
        }
    }
}
