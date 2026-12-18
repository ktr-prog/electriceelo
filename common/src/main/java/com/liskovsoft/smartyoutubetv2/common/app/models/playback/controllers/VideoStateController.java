package com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers;

import androidx.annotation.VisibleForTesting;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.BasePlayerController;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerUI;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService.State;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.misc.ScreensaverManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.util.HashSet;
import java.util.Set;

import javax.annotation.Nullable;

public class VideoStateController extends BasePlayerController {
    private static java.lang.ref.WeakReference<Video> sLastRestored;
    /**
     * The start of the video. Above 0, as a {@link Video#pendingPosMs} of 0 means "none".
     */
    public static final long START_POSITION_MS = 100;
    private static final String TAG = VideoStateController.class.getSimpleName();
    private static final long MUSIC_VIDEO_MAX_DURATION_MS = 6 * 60 * 1000;
    private static final long RESTORE_LIVE_BUFFER_MS = 60_000;
    /**
     * Loaded past the position the live one is restored to (see restoreActualLivePosition): the player's buffer after a rebuffer
     * (DefaultLoadControl#bufferForPlaybackAfterRebufferMs), so it plays at once
     */
    private static final long LIVE_RESTORE_MARGIN_MS = 5_000;
    /**
     * The least a restore of the live position gains (see restoreActualLivePosition): its seek buffers for a moment. After a
     * rebuffer only a second or two is loaded past the margin, after a pause up to the whole buffer (30 s by default).
     */
    private static final long LIVE_RESTORE_MIN_GAIN_MS = 5_000;
    /**
     * Within this of the end of its window, a live stream has caught up with it (see restoreSpeedAndPositionIfNeeded)
     */
    private static final long LIVE_END_MS = 1_000;
    /**
     * A live stream joined at its live position is played from the start of the segment that has it, when that's this far back at most
     * (see getLiveJoinMs): inside LiveEdge's margin behind its buffer (5 s), with room left for the time the start takes
     */
    private static final long LIVE_JOIN_MAX_BACK_MS = 3_000;
    /**
     * Past the start of the segment as the timeline has it: the server's first keyframe of it may come a few frames later, and a
     * position before that one is in the segment before, decoded whole to get there
     */
    private static final long LIVE_JOIN_PAST_SEGMENT_MS = 100;
    private static final long BEGIN_THRESHOLD_MS = 10_000;
    private static final long EMBED_THRESHOLD_MS = 30_000;
    private static final int HISTORY_UPDATE_INTERVAL_MINUTES = 3; // Sync history every x minutes
    private boolean mIsPlayEnabled;
    /**
     * What blocks the play state restored at a load (see blockPlay), e.g. the AFR's hold for a mode switch
     */
    private final Set<String> mPlayBlocks = new HashSet<>();
    /**
     * A load's play state, and the controls with it, wait for the blocks to let go (see restorePlayState)
     */
    private boolean mIsPlayStatePending;
    private int mTickleCount;
    private boolean mIncognito;
    private final Runnable mUpdateHistory = this::saveState;
    private long mNewVideoTimeMs;
    @Nullable
    private Boolean mIsRestoreActualLive;
    /**
     * The live position is being restored (see restoreActualLivePosition): the play after that seek's buffering isn't a new one
     */
    private boolean mIsRestoringActualLive;
    /**
     * The start has played (onPlay since onSourceChanged): before, the position is the one restorePosition placed
     */
    private boolean mIsStartPlayed;
    private long mSleepTimerStartMs;
    /**
     * The sleep timer paused the video since the last key press (see checkSleepTimer)
     */
    private boolean mIsSleepTimerFired;
    /**
     * A card's preview with its sound keeps the screen on (see showHideScreensaver, releasePreviewScreenHold)
     */
    private boolean mIsPreviewHoldingScreen;
    /**
     * Of the live stream in mLiveSegmentsVideoId: how long its segments are on its timeline (see setLiveSegmentDurationUs), -1 when not
     * known
     */
    @Nullable
    private String mLiveSegmentsVideoId;
    private long mLiveSegmentDurationUs = -1;

    @Override
    public void onInit() {
        mSleepTimerStartMs = System.currentTimeMillis();
    }

    /**
     * Fired after user clicked on video in browse activity<br/>
     * or video is opened from the intent
     */
    @Override
    public void onNewVideo(Video item) {
        // Ensure that we aren't running on presenter init stage
        if (getPlayer() != null && getPlayer().containsMedia()) {
            //if (!item.equals(getVideo())) { // a video might be opened twice (when remote connection enabled). Fix for that.

            // NOTE: even for the same videos it's good to save state (switch from embed, video reload etc)
            // Reset auto-save history timer
            mTickleCount = 0;
            // Save state of the previous video.
            // In case video opened from phone and other stuff.
            saveState();
        }

        if (item != null && !item.equals(getVideo())) {
            mNewVideoTimeMs = System.currentTimeMillis();
        }

        mIsPlayStatePending = false;
        setPlayEnabled(true); // video just added

        getPlayerData().setTempVideoFormat(null);

        // The audio format picked in the player is for that video only. Kept when it's reloaded.
        if (item == null || getVideo() == null || !Helpers.equals(item.videoId, getVideo().videoId)) {
            getPlayerData().setTempAudioFormat(null);
        }

        enableIncognitoIfNeeded(item);

        // Don't do reset on videoLoaded state because this will influences minimized music videos.
        resetPositionIfNeeded(item);
        resetGlobalSpeedIfNeeded();
    }

    @Override
    public boolean onPreviousClicked() {
        // Seek to the start on prev
        if (getPlayer() != null && getPlayer().getPositionMs() > BEGIN_THRESHOLD_MS) {
            if (refuseRewind(START_POSITION_MS)) {
                return true; // said: not the previous video instead
            }

            saveState(); // in case the user wants to go to previous video
            getPlayer().setPositionMs(START_POSITION_MS);
            mIsRestoreActualLive = false;
            return true;
        }

        // Pass to others handlers
        return false;
    }

    @Override
    public boolean onNextClicked() {
        // Seek to the actual live position on next
        if (seekToActualLivePosition()) {
            return true;
        }

        setPlayEnabled(true);

        saveState();

        clearStateOfNextVideo();

        return false;
    }

    @Override
    public void onLiveClicked() {
        seekToActualLivePosition();
    }

    @Override
    public void onSuggestionItemClicked(Video item) {
        setPlayEnabled(true); // autoplay video from suggestions

        saveState();
    }

    @Override
    public void onEngineInitialized() {
        // Reset auto-save history timer
        mTickleCount = 0;

        // Show user info instead of black screen.
        //if (getPlayer() != null && !getPlayEnabled()) {
        //    getPlayer().showOverlay(true);
        //}

        resetSleepTimer();
    }

    @Override
    public void onEngineReleased() {
        mIsPlayStatePending = false;
        releasePreviewScreenHold();

        if (getPlayer() == null) {
            return;
        }

        // Save previous state
        if (getPlayer().containsMedia()) {
            setPlayEnabled(getPlayer().getPlayWhenReady());
            saveState();
        }
    }

    @Override
    public boolean onKeyDown(int keyCode) {
        resetSleepTimer();

        // Remove error msg if needed
        if (getPlayer() != null && getPlayerData().getSleepTimerHours() > 0) {
            getPlayer().setVideo(getVideo());
        }

        return false;
    }

    @Override
    public void onTickle() {
        if (getPlayer() == null || !getPlayer().isEngineInitialized()) {
            return;
        }

        if (++mTickleCount > HISTORY_UPDATE_INTERVAL_MINUTES && getPlayer().isPlaying()) {
            mTickleCount = 0;
            saveState();
        }

        checkSleepTimer();
    }

    private void checkSleepTimer() {
        if (getPlayer() == null) {
            return;
        }

        float sleepHours = getPlayerData().getSleepTimerHours();
        boolean isExpired = sleepHours > 0 && System.currentTimeMillis() - mSleepTimerStartMs > sleepHours * 60 * 60 * 1_000;

        // Once, not every minute after it: again only when the video was played since without a key press (e.g. from the phone)
        if (isExpired && (!mIsSleepTimerFired || getPlayer().isPlaying())) {
            mIsSleepTimerFired = true;
            getPlayer().setPlayWhenReady(false);
            getPlayer().setTitle(getContext().getString(R.string.player_sleep_timer)
                    + " (" + getContext().getResources().getQuantityString(R.plurals.hours, (int) sleepHours, Helpers.toString(sleepHours)) + ")");
            getPlayer().showOverlay(true);
            allowSleep(true);
        }
    }

    private void resetSleepTimer() {
        mSleepTimerStartMs = System.currentTimeMillis();
        mIsSleepTimerFired = false;
    }

    /**
     * The screen isn't kept on while allowed: the device goes to its screensaver and standby (see ScreensaverManager#setSleepAllowed)
     */
    private void allowSleep(boolean allow) {
        ScreensaverManager screensaverManager = getScreensaverManager();

        if (screensaverManager != null) {
            screensaverManager.setSleepAllowed(allow);
        } else if (allow) {
            Helpers.enableScreensaver(getActivity());
        }
    }

    @Override
    public void onMetadata(MediaItemMetadata metadata) {
        // Channel info should be loaded at this point
        if (getVideo() != null && !getVideo().isRemote) {
            restoreSubtitleFormat();
        }

        // Need to contain channel id
        restoreSpeedAndPositionIfNeeded();

        // NOTE: needed for the restore after oom crash?
        saveState(); // start watching?
    }

    @Override
    public void onSeekPositionChanged(long positionMs) {
        // Need a delay while player internal state changed
        Utils.post(mUpdateHistory);
        mIsRestoreActualLive = false;
    }

    @Override
    public void onEngineError(int type, int rendererIndex, Throwable error) {
        if (getPlayer() == null) {
            return;
        }

        // Oops. Error happens while playing (network lost etc). At the start, before it played, a position of 0 isn't saved over the
        // resume point; once it played, where it is now is (the user's seek to 0:00 too). EMSTDCVP #1: played 3 min, sent back to 0:00
        // by the user and paused there, and the network reload restored 2:54.4, the place saved before the seek.
        if (getPlayer().getPositionMs() > 1_000 || mIsStartPlayed) {
            saveState();
        }
    }

    @Override
    public void onVideoLoaded(Video item) {
        // Actual video that match currently loaded one.
        //mVideo = item;

        // Restore formats again.
        // Maybe this could help with Shield format problem.
        // NOTE: produce multi thread exception:
        // Attempt to read from field 'java.util.TreeMap$TreeMapEntry java.util.TreeMap$TreeMapEntry.left' on a null object reference (TrackSelectorManager.java:181)
        //restoreFormats();

        // In this state video length is not undefined.
        restoreState();
    }

    @Override
    public void onPlay() {
        mIsStartPlayed = true;
        setPlayEnabled(true);

        // Played again after the sleep timer, e.g. from the phone: the screen is kept on as before. Not by a card's preview without
        // its sound, which doesn't keep it on (see showHideScreensaver)
        if (!isEmbedMuted()) {
            allowSleep(false);
        }

        showHideScreensaver(false);
        // throttle seeking calls
        Utils.removeCallbacks(mUpdateHistory);

        if (mIsRestoringActualLive) {
            mIsRestoringActualLive = false;
        } else if (isRestoreActualLive()) {
            restoreActualLivePosition();
        }

        // Not on the start's buffering: the time it took is taken as the live stream left behind, and seeking to the live position
        // then buffers again
        setRestoreActualLive();
    }

    @Override
    public void onPause() {
        // FIX: not the AFR's own pause, for its hold or pause (see blockPlay): taken as the user's, the play state it restores once let go
        // paused the video and showed the controls, and the AFR played it on under them
        if (mPlayBlocks.isEmpty()) {
            setPlayEnabled(false);
        }

        showHideScreensaver(true);
        // throttle seeking calls
        Utils.postDelayed(mUpdateHistory, 10_000);
    }

    @Override
    public void onTrackSelected(FormatItem track) {
        //if (!getPlayer().isInPIPMode()) {
        //    if (track.getType() == FormatItem.TYPE_VIDEO) {
        //        if (getPlayerData().getFormat(FormatItem.TYPE_VIDEO).isPreset()) {
        //            mTempVideoFormat = track;
        //        } else {
        //            mTempVideoFormat = null;
        //            getPlayerData().setFormat(track);
        //        }
        //    } else {
        //        getPlayerData().setFormat(track);
        //    }
        //}

        //if (!getPlayer().isInPIPMode()) {
        //    if (track.getType() == FormatItem.TYPE_VIDEO) {
        //        mTempVideoFormat = getPlayerData().getFormat(FormatItem.TYPE_VIDEO).isPreset() ? track : null;
        //    }
        //}
    }

    @Override
    public void onPlayEnd() {
        saveState();

        // Don't enable screensaver here, or you'll brake 'screen off' logic.
        showHideScreensaver(true);
    }

    @Override
    public void onBuffering() {
        // Restore speed on LIVE end or after seek
        restoreSpeedAndPositionIfNeeded();

        // Live stream starts to buffer after the end
        showHideScreensaver(true);
    }

    @Override
    public void onSourceChanged(Video item) {
        // At this stage video isn't loaded yet. So format switch isn't take any resources.
        restoreFormats();

        // A new start (see setRestoreActualLive), not the previous video's
        mIsRestoreActualLive = null;
        mIsRestoringActualLive = false;
        mIsStartPlayed = false;
    }

    @Override
    public void onSpeedChanged(float speed) {
        if (getVideo() == null) {
            return;
        }

        getPlayerData().setSpeed(getVideo().channelId, speed);
    }

    @Override
    public void onButtonClicked(int buttonId, int buttonState) {
        if (buttonId == R.id.action_video_speed) {
            onSpeedClicked(buttonState == PlayerUI.BUTTON_ON);
        }
    }

    @Override
    public void onButtonLongClicked(int buttonId, int buttonState) {
        if (buttonId == R.id.action_video_speed) {
            onSpeedLongClicked(buttonState == PlayerUI.BUTTON_ON);
        }
    }

    private void onSpeedClicked(boolean enabled) {
        if (getPlayer() == null || getVideo() == null) {
            return;
        }

        fitVideoIntoDialog();

        float lastSpeed = getPlayerData().getSpeed(getVideo().channelId);
        if (Helpers.floatEquals(lastSpeed, 1.0f)) {
            lastSpeed = getPlayerData().getLastSpeed();
        }
        State state = getStateService().getByVideoId(getVideo() != null ? getVideo().videoId : null);
        if (state != null && getPlayerData().isSpeedPerVideoEnabled()) {
            lastSpeed = !Helpers.floatEquals(1.0f, state.speed) ? state.speed : lastSpeed;
            getStateService().save(new State(state.video, state.positionMs, state.durationMs, enabled ? 1.0f : lastSpeed));
        }

        if (Helpers.floatEquals(lastSpeed, 1.0f) || getPlayerTweaksData().isSpeedButtonOldBehaviorEnabled()) {
            onSpeedLongClicked(enabled);
        } else {
            getPlayer().setSpeed(enabled ? 1.0f : lastSpeed);
        }
    }

    private void onSpeedLongClicked(boolean enabled) {
        fitVideoIntoDialog();

        AppDialogPresenter settingsPresenter = AppDialogPresenter.instance(getContext());

        // suppose live stream if buffering near the end
        // boolean isStream = Math.abs(player.getDuration() - player.getCurrentPosition()) < 10_000;
        settingsPresenter.appendCategory(AppDialogUtil.createSpeedListCategory(getContext(), getPlayer()));

        settingsPresenter.showDialog(getContext().getString(R.string.video_speed), () -> {
            State state = getStateService().getByVideoId(getVideo() != null ? getVideo().videoId : null);
            if (state != null && getPlayerData().isSpeedPerVideoEnabled()) {
                getStateService().save(new State(state.video, state.positionMs, state.durationMs, getPlayerData().getSpeed(getVideo().channelId)));
            }
        });
    }

    @Override
    public void onFinish() {
        mIncognito = false;
        mIsPlayStatePending = false;
    }

    private void clearStateOfNextVideo() {
        if (getVideo() != null && getVideo().nextMediaItem != null) {
            resetPosition(Video.from(getVideo().nextMediaItem));
        }
    }

    /**
     * Reset position of currently opened music and live videos.
     */
    private void resetPositionIfNeeded(Video item) {
        if (getStateService() == null || item == null) {
            return;
        }

        // A reload stays where it was. "Ended" near its end, it played again from 0:00
        boolean isReload = item.fromReload;
        item.fromReload = false;

        if (item.fromCrashRestorer) {
            item.fromCrashRestorer = false;
            return;
        }

        State state = getStateService().getByVideoId(item.videoId);

        // Reset position of music videos
        boolean isShort = state != null && state.durationMs < MUSIC_VIDEO_MAX_DURATION_MS
                && !getPlayerTweaksData().isRememberPositionOfShortVideosEnabled();
        boolean isVideoEnded = !isReload && state != null && state.durationMs - state.positionMs < 3_000;
        boolean isLive = item.isLive;

        if (getPlayerTweaksData().isRememberPositionOfLiveVideosEnabled() && item.isFullLive()) {
            isLive = false;
        }

        // Don't reset if doing switch from the embed to the fullscreen one
        boolean sameVideo = item.equals(getVideo());
        if (sameVideo) {
            isShort = false;
        }

        // Electric Eel (Oma & Opa): a video opened (not a reload; the same one again too) starts from its beginning, its old
        // place forgotten before anything loads: no frame of where it was stopped shows first (the seek to 0 came after it)
        boolean fromStart = !isReload && !item.isLive && item.pendingPosMs <= 0;

        if (isShort || isVideoEnded || isLive || fromStart) {
            resetPosition(item);
        }
    }

    private void resetGlobalSpeedIfNeeded() {
        if (!getPlayerData().isAllSpeedEnabled()) {
            getPlayerData().setSpeed(1.0f);
        }
    }

    private void resetPosition(Video video) {
        if (video == null) {
            return;
        }

        video.markNotViewed();
        State state = getStateService().getByVideoId(video.videoId);

        if (state != null) {
            if (getPlayerData().isSpeedPerVideoEnabled()) {
                getStateService().save(new State(video, 0, state.durationMs, state.speed));
            } else {
                getStateService().removeByVideoId(video.videoId);
            }
        }
    }

    private void enableIncognitoIfNeeded(Video item) {
        if (item == null) {
            return;
        }

        // Enable incognito per session
        // Reset to default when player finished
        if (item.incognito) {
            mIncognito = true;
            item.incognito = false;
        }
    }

    private void restoreVideoFormat() {
        if (getPlayer() == null) {
            return;
        }

        // Audio only (see PlayerData#setVideoOff): over the format picked for this video
        if (getPlayerData().getTempVideoFormat() != null && !getPlayerData().isVideoOff()) {
            getPlayer().setFormat(getPlayerData().getTempVideoFormat());
        } else {
            getPlayer().setFormat(getPlayerData().getFormat(FormatItem.TYPE_VIDEO));
        }
    }

    private void restoreAudioFormat() {
        if (getPlayer() == null) {
            return;
        }

        if (getPlayerData().getTempAudioFormat() != null && !getPlayerData().isSoundOff()) {
            getPlayer().setFormat(getPlayerData().getTempAudioFormat());
        } else {
            getPlayer().setFormat(getPlayerData().getFormat(FormatItem.TYPE_AUDIO));
        }
    }

    private void restoreSubtitleFormat() {
        if (getPlayer() == null) {
            return;
        }

        FormatItem result = getPlayerData().getFormat(FormatItem.TYPE_SUBTITLE);
        Video video = getPlayer().getVideo();

        if (getPlayerData().isSubtitlesPerChannelEnabled()) {
            result = getPlayerData().isSubtitlesPerChannelEnabled(video != null ? video.channelId : null)
                    ? getPlayerData().getLastSubtitleFormat() : FormatItem.SUBTITLE_NONE;
        }

        // Off for this video by the error fixer (e.g. their server answered 429 too many requests), for a while (see
        // PlayerData#setSubtitlesOffFor). Another video's restore, a card's preview among them, no longer turns it back on: it did, and
        // the video's subtitles failed again when it was opened again (EQ82C19S, 5BNBH1NN).
        if (video != null && getPlayerData().isSubtitlesOffFor(video.videoId)) {
            result = FormatItem.SUBTITLE_NONE;
        }

        getPlayer().setFormat(result);
    }

    private void saveState() {
        // Skip mini player, but don't save for the previews (mute enabled)
        if (isMutedEmbed()) {
            return;
        }

        savePosition();

        if (!isBeginEmbed()) {
            updateHistory();
            syncWithNotifications();
        }
    }

    private void restoreState() {
        if (getPlayer() == null) {
            return;
        }

        restorePosition();
        restorePendingPosition();
        // Player thinks that subs not enabled if I enable it too early (e.g. on source change event).
        //restoreSubtitleFormat();

        restoreVolume();
        restorePitch();
    }

    //private void persistState() {
    //    // Skip mini player, but don't save for the previews (mute enabled)
    //    if (isMutedEmbed() || isBeginEmbed()) {
    //        return;
    //    }
    //
    //    getStateService().persistState();
    //}

    private void savePosition() {
        Video video = getVideo();

        if (video == null || getPlayer() == null || !getPlayer().containsMedia()) {
            return;
        }

        // Exceptional cases:
        // 1) Track is ended
        // 2) Pause on end enabled
        // 3) Watching live stream in real time
        long durationMs = getPlayer().getDurationMs();
        long positionMs = getPlayer().getPositionMs();
        long remainsMs = durationMs - positionMs;
        boolean isPositionActual = remainsMs > 1_000;
        boolean isLiveBroken = video.isLive && durationMs <= 30_000; // live without a history
        if (isPositionActual && !isLiveBroken) { // partially viewed
            State state = new State(video, positionMs, durationMs, getPlayer().getSpeed());
            getStateService().save(state);
            // Sync video. You could safely use it later to restore state.
            video.sync(state);
        } else { // fully viewed
            // Mark video as fully viewed. This could help to restore proper progress marker on the video card later.
            getStateService().save(new State(video, durationMs, durationMs, getPlayer().getSpeed()));
            video.markFullyViewed();
        }

        Playlist.instance().sync(video);
    }

    private void restorePosition() {
        Video item = getVideo();

        if (getPlayer() == null || item == null) {
            return;
        }

        State state = getStateService().getByVideoId(item.videoId);

        boolean stateIsOutdated = isStateOutdated(state, item);
        if (stateIsOutdated) { // check that the user logged in
            // Web state is buggy on short videos (e.g. video clips)
            boolean isLongVideo = getPlayer().getDurationMs() > MUSIC_VIDEO_MAX_DURATION_MS;
            if (isLongVideo) {
                state = new State(item, item.getPositionMs());
            }
        }

        // Electric Eel (Oma & Opa): a video opened always starts from its beginning. Only the same opening again (a reload after an
        // error, a refresh of the streams: the same Video object) goes on where it was.
        if (!item.isLive) {
            if (sLastRestored == null || sLastRestored.get() != item) {
                state = null;
            }
            sLastRestored = new java.lang.ref.WeakReference<>(item);
        }

        // Set actual position for live videos with uncommon length. At 0 its position was reset with its speed kept (see resetPosition):
        // it played from the start of its window.
        boolean isLiveJoin = false;

        if (item.isLive && (state == null || state.positionMs <= 0
                || state.durationMs - state.positionMs < Math.max(RESTORE_LIVE_BUFFER_MS, getLiveThreshold()))) {
            // Add buffer. The start of the segment that has it is joined (see getLiveJoinMs).
            state = new State(item, getPlayer().getDurationMs() - getLiveBuffer());
            isLiveJoin = true;
        }

        // Do I need to check that item isn't live? (state != null && !item.isLive)
        if (state != null) {
            if (isLiveJoin) {
                // The start of a segment: a keyframe
                getPlayer().setPositionMs(getLiveJoinMs(item, state.positionMs));
            } else {
                // From the keyframe before it, without decoding every frame to it first. A live stream's place in its window too:
                // JKNY4QKW 19:27:52 decoded 132 frames in 3.8 s to a live restore 15.9 s before the end, from a chunk 1.6 s before it.
                getPlayer().setResumePositionMs(item.isLive ? state.positionMs : getBeforeEndMs(state.positionMs));
            }
        }

        restorePlayState();
    }

    /**
     * The play state of the video loaded, and the controls if it's paused. While blocked (see blockPlay), once the last block lets go.
     */
    @VisibleForTesting
    void restorePlayState() {
        if (!mPlayBlocks.isEmpty()) {
            mIsPlayStatePending = true;
            return;
        }

        if (getPlayer() == null) {
            return;
        }

        boolean playEnabled = isPlayEnabled();
        getPlayer().setPlayWhenReady(playEnabled);
        if (!getPlayer().isOverlayShown()) {
            getPlayer().showOverlay(!playEnabled);
        }
    }

    /**
     * How long the segments of the live stream are on its timeline: one begins every segment duration from its start, as the manifest made
     * of its formats has them (see SabrManifestParser#parseSegmentTemplate, DashManifestParser2#parseSegmentTemplate), anchored at the
     * server's head (see MediaItemFormatInfo#getStartSegmentTimeUs). Told with its formats (see VideoLoaderController#processFormatInfo).
     *
     * @param segmentDurationUs -1 when not known (e.g. a DASH or HLS URL's manifest)
     */
    void setLiveSegmentDurationUs(@Nullable String videoId, long segmentDurationUs) {
        mLiveSegmentsVideoId = videoId;
        mLiveSegmentDurationUs = segmentDurationUs;
    }

    /**
     * Where the live stream is joined at its live position: from the start of the segment that has it, when that's within
     * LIVE_JOIN_MAX_BACK_MS, rather than mid-segment. There the decoder first decoded every frame from the segment's keyframe to the
     * position, unseen: 0.3-3.7 s for 37-287 frames (6BX0H5B1's 17 head starts; X1VT1GQG and MN33MSW2, 16 of 20 joins, e.g. a segment
     * from 15:00.6 joined at 15:01.8, 72 frames in 402 ms). A resume's keyframe go-back can't do it: it goes back from 500 ms saved
     * (see KeyframeResume), more than most of these. The position as it is when the segments aren't known.
     */
    private long getLiveJoinMs(Video video, long positionMs) {
        long segmentUs = video.videoId != null && video.videoId.equals(mLiveSegmentsVideoId) ? mLiveSegmentDurationUs : -1;

        if (segmentUs <= 0 || positionMs <= 0) {
            return positionMs;
        }

        long segmentStartUs = positionMs * 1_000 / segmentUs * segmentUs;
        // Rounded up to the ms: rounded down, it's in the segment before
        long joinMs = (segmentStartUs + 999) / 1_000 + LIVE_JOIN_PAST_SEGMENT_MS;
        long backMs = positionMs - joinMs;

        return backMs > 0 && backMs <= LIVE_JOIN_MAX_BACK_MS ? joinMs : positionMs;
    }

    /**
     * A video's position, no later than a second before its end (as a stopped one is left, see VideoLoaderController): at its
     * length, past its media, the player doesn't get ready
     */
    private long getBeforeEndMs(long positionMs) {
        long lastMs = getPlayer().getDurationMs() - VideoLoaderController.STOP_BEFORE_END_MS;

        return lastMs > 0 && positionMs > lastMs ? lastMs : positionMs;
    }

    private void updateHistory() {
        Video video = getVideo();

        if (video == null || mIncognito || getPlayer() == null || !getPlayer().containsMedia()
                || (video.isRemote && getRemoteControlData().isRemoteHistoryDisabled())
                || getGeneralData().isHistoryPaused()) {
            return;
        }

        MediaServiceManager.instance().updateHistory(video, Math.max(getPlayer().getPositionMs(), 3_000)); // 0 == fully watched
    }

    /**
     * Restore position from description time code
     */
    private void restorePendingPosition() {
        if (getPlayer() == null || getVideo() == null) {
            return;
        }

        Video item = getVideo();

        if (item.pendingPosMs > 0) {
            getPlayer().setPositionMs(item.pendingPosMs);
            item.pendingPosMs = 0;

            // The user picked this position: don't jump back to the live edge on play
            if (item.isLive) {
                mIsRestoreActualLive = false;
            }
        }
    }

    private void restoreSpeedAndPositionIfNeeded() {
        if (getPlayer() == null || getVideo() == null) {
            return;
        }

        Video item = getVideo();

        boolean liveEnd = isLiveEnd();

        // Position: back to the live position from the end the playback caught up with. Not before the start has played:
        // restorePosition has just placed it, and each such seek cancelled the loads in flight (MD8RQZM2: 6 live starts with 2-3
        // seeks each). Nor with the buffer on streams off: the live position is the end itself, so the position was at the end again
        // straight away, and each call sent it to the end as it was by then (2M1DY5CD -BwLZBMKW4g: placed at the end at 0.74 s, sent
        // there again 26 ms and 1.02 s later, the last cutting off its first media loads; 4961 ms).
        if (liveEnd && mIsStartPlayed && getLiveBuffer() > LIVE_END_MS) {
            getPlayer().setPositionMs(getPlayer().getDurationMs() - getLiveBuffer());
        }

        // Speed
        if (liveEnd || isMusicVideo()) {
            getPlayer().setSpeed(1.0f);
        } else {
            State state = getStateService().getByVideoId(item.videoId);
            float speed = getPlayerData().getSpeed(item.channelId);
            getPlayer().setSpeed(
                    state != null && getPlayerData().isSpeedPerVideoEnabled() ? state.speed :
                            getPlayerData().isAllSpeedEnabled() || item.channelId != null ? speed : 1.0f
            );
        }
    }

    /**
     * Blocks the play state restored at a load (see restorePlayState) for the owner, e.g. the AFR's hold for a mode switch, or lets go.
     * Each owner's block is its own: one let go doesn't end another's. The play state skipped meanwhile, and the controls with it, are
     * restored once the last lets go.<br/>
     * FIX: a reload during the AFR's pause with the video paused came back without the controls: the load skipped them while blocked,
     * and the AFR restored the play state only
     */
    public void blockPlay(String owner, boolean block) {
        if (block) {
            mPlayBlocks.add(owner);
        } else if (mPlayBlocks.remove(owner) && mPlayBlocks.isEmpty() && mIsPlayStatePending) {
            mIsPlayStatePending = false;
            restorePlayState();
        }
    }

    /**
     * Drops the owner's block without restoring a pending play state (e.g. when leaving the player or switching videos).
     */
    public void dropPlayBlock(String owner) {
        if (mPlayBlocks.remove(owner) && mPlayBlocks.isEmpty()) {
            mIsPlayStatePending = false;
        }
    }

    public boolean isPlayEnabled() {
        return mIsPlayEnabled;
    }

    public void setPlayEnabled(boolean isPlayEnabled) {
        Log.d(TAG, "setPlayEnabled %s", isPlayEnabled);
        mIsPlayEnabled = isPlayEnabled;
    }

    private void restoreVolume() {
        if (getVideo() == null || getPlayer() == null) {
            return;
        }

        float newVolume = getPlayerData().getPlayerVolume();

        if (getPlayerTweaksData().isPlayerAutoVolumeEnabled()) {
            //newVolume *= getVideo().volume;
            //newVolume = getVideo().volume;
            if (newVolume < 1f) {
                newVolume *= getVideo().volume;
            } else {
                newVolume = getVideo().volume;
            }
        }

        if (getVideo().isShorts) {
            newVolume /= 2;
        }

        getPlayer().setVolume(newVolume);
    }

    private void restorePitch() {
        if (getPlayer() == null) {
            return;
        }

        getPlayer().setPitch(getPlayerData().getPitch());
    }

    private void restoreFormats() {
        restoreVideoFormat();
        restoreAudioFormat();
        // We don't know yet do we really need a subs.
        // NOTE: Some subs can hang the app.
        restoreSubtitleFormat();
    }

    private void showHideScreensaver(boolean show) {
        ScreensaverManager screensaverManager = getScreensaverManager();

        // Card previews without their sound shouldn't keep the screen on. One with its sound is watched as the player is
        if (screensaverManager == null || isEmbedMuted()) {
            return;
        }

        if (show) {
            screensaverManager.enableChecked();
            mIsPreviewHoldingScreen = false;
        } else {
            screensaverManager.disableChecked();
            mIsPreviewHoldingScreen = isEmbedPlayer();
        }
    }

    /**
     * A card's preview with its sound held the screen on while it played (see showHideScreensaver). Stopped before its end with no
     * key pressed (e.g. its row is loaded again), nothing lets go of it: no pause or end comes, and its card mutes it first (see
     * ModernVideoCard#stopPreview), so those wouldn't be taken for one that holds it. The screen stayed on till the next key press.
     */
    private void releasePreviewScreenHold() {
        if (!mIsPreviewHoldingScreen) {
            return;
        }

        mIsPreviewHoldingScreen = false;
        ScreensaverManager screensaverManager = getScreensaverManager();

        if (screensaverManager != null) {
            screensaverManager.enableChecked();
        }
    }

    private boolean isMusicVideo() {
        if (getVideo() == null) {
            return false;
        }

        Video item = getVideo();
        return item.belongsToMusic();
    }

    //private void setPositionMs(long positionMs) {
    //    boolean samePositions = Math.abs(positionMs - getPlayer().getPositionMs()) < BEGIN_THRESHOLD_MS;
    //    if (!samePositions) {
    //        getPlayer().setPositionMs(positionMs);
    //    }
    //}

    private boolean isStateOutdated(State state, Video item) {
        if (state == null) {
            return true;
        }

        // Web live position is broken. Ignore it.
        if (item.isLive || item.getPositionMs() <= 0) {
            return false;
        }

        float posPercents1 = state.positionMs * 100f / state.durationMs;
        float posPercents2 = item.getPositionMs() * 100f / item.getDurationMs();

        return (posPercents2 != 0 && Math.abs(posPercents1 - posPercents2) > 3) && state.timestamp < item.timestamp;
    }

    private void syncWithNotifications() {
        Video video = getVideo();

        if (video == null) {
            return;
        }

        if (getGeneralData().isHideWatchedFromNotificationsEnabled()) { // remove any watched length
            MediaServiceManager.instance().hideNotification(video);
        }
    }

    private boolean isLiveEnd() {
        if (getPlayer() == null || getVideo() == null || !getVideo().isLive) {
            return false;
        }

        return getPlayer().getDurationMs() - getPlayer().getPositionMs() <= LIVE_END_MS;
    }

    private long getLiveThreshold() {
        return LiveEdge.getThresholdMs(getPlayerTweaksData().isBufferOnStreamsDisabled());
    }

    private long getLiveBuffer() {
        return LiveEdge.getBufferMs(getPlayerTweaksData().isBufferOnStreamsDisabled());
    }

    private boolean isMutedEmbed() {
        return isEmbedPlayer() && getPlayer() != null && Helpers.floatEquals(getPlayer().getVolume(), 0);
    }

    private boolean isBeginEmbed() {
        return isEmbedPlayer() && System.currentTimeMillis() - mNewVideoTimeMs <= EMBED_THRESHOLD_MS &&
                getPlayer() != null && getPlayer().getPositionMs() < getPlayer().getDurationMs();
    }

    private boolean seekToActualLivePosition() {
        if (getPlayer() != null && isBehindActualLive()) {
            getPlayer().setPositionMs(getPlayer().getDurationMs() - getLiveBuffer());
            mIsRestoreActualLive = true;
            return true;
        } else {
            return false;
        }
    }

    /**
     * Back toward the live position after the playback fell behind (buffered or paused), within what's loaded: the live position by
     * the clock may not exist yet (a broadcaster behind real time), and seeking past what's loaded buffers again
     */
    private void restoreActualLivePosition() {
        if (getPlayer() == null) {
            return;
        }

        long targetMs = Math.min(getPlayer().getDurationMs() - getLiveBuffer(), getPlayer().getBufferedPositionMs() - LIVE_RESTORE_MARGIN_MS);

        if (targetMs - getPlayer().getPositionMs() >= LIVE_RESTORE_MIN_GAIN_MS) {
            mIsRestoringActualLive = true;
            getPlayer().setPositionMs(targetMs);
        }
    }

    private boolean isRestoreActualLive() {
        return mIsRestoreActualLive != null && mIsRestoreActualLive && isBehindActualLive();
    }

    private void setRestoreActualLive() {
        if (mIsRestoreActualLive == null) {
            mIsRestoreActualLive = isInsideActualLive();
        }
    }

    private boolean isBehindActualLive() {
        return getVideo() != null && getPlayer() != null && getVideo().isLive
                && LiveEdge.isBehind(getPlayer().getDurationMs(), getPlayer().getPositionMs(), getPlayerTweaksData().isBufferOnStreamsDisabled());
    }

    private boolean isInsideActualLive() {
        return getVideo() != null && getPlayer() != null && getVideo().isLive && (getPlayer().getDurationMs() - getPlayer().getPositionMs() < Math.max(RESTORE_LIVE_BUFFER_MS, getLiveThreshold()));
    }
}
