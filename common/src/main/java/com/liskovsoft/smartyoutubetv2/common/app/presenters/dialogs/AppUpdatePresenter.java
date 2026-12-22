package com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.format.Formatter;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.appupdatechecker2.AppUpdateChecker;
import com.liskovsoft.appupdatechecker2.AppUpdateCheckerListener;
import com.liskovsoft.appupdatechecker2.InstallSpace;
import com.liskovsoft.appupdatechecker2.NotEnoughSpaceException;
import com.liskovsoft.appupdatechecker2.UpdateCheckException;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.UpdateFoundData;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.BusyState;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.diagnostics.UpdateErrors;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.utils.ErrorMessages;
import com.liskovsoft.smartyoutubetv2.common.utils.NetworkReturn;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public class AppUpdatePresenter extends BasePresenter<Void> implements AppUpdateCheckerListener {
    @SuppressLint("StaticFieldLeak")
    private static AppUpdatePresenter sInstance;
    // Waits before the second and the third attempt of a forced check
    private static final long[] RETRY_DELAYS_MS = {10_000, 20_000};
    /**
     * A check at startup that failed is tried once more: when the network comes back (see NetworkReturn), or after this long if it
     * doesn't. 5CA221GC #1 and W89EXT2C #1 checked before the network reached the internet (networkValidated false), DA5VWJ06 #14 and
     * J6KE16NP #1 in an outage; nothing checked again till the app was started again.
     */
    static final long STARTUP_RETRY_MS = 5 * 60_000;
    /**
     * While a screen of the app is shown, the check is made again this long after the last one; with no screen shown it's made as one
     * comes back (see #onScreenShown). The check at startup was the only one of the app's own: a TV that sleeps and wakes with the app
     * on its screen, never started again, didn't learn of an update.
     */
    static final long CHECK_PERIOD_MS = 60 * 60_000;
    /**
     * A screen that comes back with the period over is checked this long after. A start of the app shows a screen too: its own check,
     * 10 s after it (see SplashPresenter), comes first and is the only one then. A TV just woken up mostly has its network back by
     * then (see #STARTUP_RETRY_MS for when it hasn't).
     */
    static final long SCREEN_BACK_DELAY_MS = 20_000;
    /**
     * The user's check running, the waits of its retries included: the rows of its button show a spinner (see createCheckButton).
     * Of whichever instance runs it, so a button made before an instance is replaced (see unhold) still shows the one running.
     */
    private static final BusyState sForceCheckBusy = new BusyState();
    /**
     * The screen of the app that is shown (see #onScreenShown), none when it's hidden: the timer's check isn't made then
     */
    private static WeakReference<Object> sShownScreen = new WeakReference<>(null);
    private final AppUpdateChecker mUpdateChecker;
    private final AppDialogPresenter mSettingsPresenter;
    private final String[] mUpdateManifestUrls;
    /**
     * The failures are recorded with it (see UpdateErrors): the presenter's may be gone by the time a check fails
     */
    private final Context mAppContext;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRetryCheck = this::forceCheck;
    private final Runnable mStartupRetry = this::retryStartupCheck;
    private final Runnable mPeriodicCheck = this::periodicCheck;
    private final NetworkReturn.Listener mStartupNetworkReturn = this::retryStartupCheck;
    /**
     * Of the app's own check (at startup, the timer's): 1, 2 for its retry (see #STARTUP_RETRY_MS)
     */
    private int mStartupAttempt = 1;
    /**
     * When the last check began, by the clock that counts the device's sleep (SystemClock#elapsedRealtime): -1 before the first
     */
    private long mLastCheckMs = -1;
    /**
     * The timer's check waits #SCREEN_BACK_DELAY_MS for a screen that came back: the next screen shown doesn't put it off
     */
    private boolean mIsScreenBackCheckPending;
    /**
     * The user was told of an update (shown, or no room for it): the timer checks no more, till the app is started again. Each of its
     * checks would download the apk again (AppUpdateChecker keeps one for 15 minutes) and tell the same.
     */
    private boolean mIsUpdateTold;
    /**
     * Found and not shown, e.g. the dialog of the old notifications with the player in front, or the section with no Browse screen
     * to pin it on: the timer shows it rather than checking again (see #periodicCheck)
     */
    @Nullable
    private FoundUpdate mUntoldUpdate;
    private boolean mIsForceCheck;
    /**
     * Of the check last started, kept when the app finishes (see #stopForceCheck): an attempt still running then is the user's
     */
    private String mTrigger = UpdateErrors.TRIGGER_STARTUP;
    private boolean mIsForceCheckRunning;
    private int mFailedAttempts;
    /**
     * Install update found the apk gone and the user's check is downloading it again (see #downloadAgain): it's installed as it's
     * back, not offered again
     */
    private boolean mInstallWhenFound;

    public AppUpdatePresenter(Context context) {
        super(context);
        mAppContext = context.getApplicationContext();
        mUpdateChecker = new AppUpdateChecker(context, this);
        mSettingsPresenter = AppDialogPresenter.instance(context);
        mUpdateManifestUrls = context.getResources().getStringArray(R.array.update_urls);
    }

    public static AppUpdatePresenter instance(Context context) {
        if (sInstance == null) {
            sInstance = new AppUpdatePresenter(context);
        }

        sInstance.setContext(context);

        return sInstance;
    }

    /**
     * The Check for updates button (Settings - Updates, About, the menu of a section): its row shows a spinner while the check it
     * starts runs, also when it's shown again during the check. In the row, not the screen's loading spinner (LoadingManager):
     * the dialog the button is in covers the screen under it.
     */
    public static OptionItem createCheckButton(Context context) {
        OptionItem item = UiOptionItem.from(context.getString(R.string.check_for_updates), option -> instance(context).start(true));
        item.setBusyState(sForceCheckBusy);
        return item;
    }

    public static void unhold() {
        if (sInstance != null) {
            sInstance.stopForceCheck();
        }

        sInstance = null;
    }

    /**
     * The instance the screens tell (see #onScreenShown), till unhold()
     */
    @VisibleForTesting
    static void useForTesting(AppUpdatePresenter instance) {
        sInstance = instance;
    }

    /**
     * A screen of the app is shown (resumed, see MotherActivity): the app started or back from the background, the TV woken up with
     * the app on its screen, also a move from one screen to another. With #CHECK_PERIOD_MS over since the last check it's made again,
     * #SCREEN_BACK_DELAY_MS later.
     */
    public static void onScreenShown(Object screen) {
        sShownScreen = new WeakReference<>(screen);

        if (sInstance != null) {
            sInstance.checkIfPeriodOver();
        }
    }

    /**
     * The screen is hidden (paused). Not the one shown when the next screen was shown before it: that one stays.
     */
    public static void onScreenHidden(Object screen) {
        if (sShownScreen.get() == screen) {
            sShownScreen = new WeakReference<>(null);
        }
    }

    private static boolean isScreenShown() {
        return sShownScreen.get() != null;
    }

    /**
     * After the app is finished: no retries, no messages and no checks of the timer
     */
    void stopForceCheck() {
        mIsForceCheck = false;
        mInstallWhenFound = false;
        setForceCheckRunning(false);
        mHandler.removeCallbacks(mRetryCheck);
        mHandler.removeCallbacks(mPeriodicCheck);
        mIsScreenBackCheckPending = false;
        cancelStartupRetry();
    }

    private void setForceCheckRunning(boolean isRunning) {
        mIsForceCheckRunning = isRunning;
        sForceCheckBusy.setBusy(isRunning);
    }

    public void start(boolean forceCheck) {
        start(forceCheck ? UpdateErrors.TRIGGER_MANUAL : UpdateErrors.TRIGGER_STARTUP);
    }

    /**
     * @param trigger TRIGGER_MANUAL for the user's check, TRIGGER_STARTUP or TRIGGER_PERIODIC for the app's own
     */
    private void start(String trigger) {
        boolean forceCheck = UpdateErrors.TRIGGER_MANUAL.equals(trigger);

        // The running forced check reports back, after its retries
        if (mIsForceCheckRunning) {
            return;
        }

        // A build with no update channel (the beta flavor, see its update_urls.xml): nothing to check, and a check of no manifest
        // would only record an error (M6W1A8VB #1 and ~45 beta submissions after it read a 404 at every start)
        if (mUpdateManifestUrls == null || mUpdateManifestUrls.length == 0) {
            if (forceCheck) {
                MessageHelpers.showMessage(getContext(), R.string.update_no_channel);
            }

            return;
        }

        mIsForceCheck = forceCheck;
        mTrigger = trigger;
        // A check now: the startup's retry would be another, and the timer's is an hour after this one
        cancelStartupRetry();
        mStartupAttempt = 1;
        restartPeriod();

        if (forceCheck) {
            setForceCheckRunning(true);
            mFailedAttempts = 0;
            forceCheck();
        } else {
            startupCheck();
        }
    }

    void startupCheck() {
        mUpdateChecker.checkForUpdates(mUpdateManifestUrls);
    }

    void forceCheck() {
        mUpdateChecker.forceCheckForUpdates(mUpdateManifestUrls);
    }

    /**
     * From now: the timer's check is #CHECK_PERIOD_MS later, and a screen that comes back before that isn't checked
     */
    private void restartPeriod() {
        mLastCheckMs = SystemClock.elapsedRealtime();
        mIsScreenBackCheckPending = false;
        mHandler.removeCallbacks(mPeriodicCheck);
        mHandler.postDelayed(mPeriodicCheck, CHECK_PERIOD_MS);
    }

    /**
     * A screen is shown (see #onScreenShown). The timer runs on the clock that stops while the device sleeps, and does nothing with
     * no screen shown, so it's set again here for what's left of the period by the clock that counts the sleep: #SCREEN_BACK_DELAY_MS
     * when it's over, or nearly.
     */
    private void checkIfPeriodOver() {
        // No check yet: the one at startup comes
        if (mLastCheckMs == -1 || mIsScreenBackCheckPending || !hasPeriodicWork()) {
            return;
        }

        long leftMs = CHECK_PERIOD_MS - (SystemClock.elapsedRealtime() - mLastCheckMs);

        mIsScreenBackCheckPending = leftMs <= SCREEN_BACK_DELAY_MS;
        mHandler.removeCallbacks(mPeriodicCheck);
        mHandler.postDelayed(mPeriodicCheck, Math.max(leftMs, SCREEN_BACK_DELAY_MS));
    }

    /**
     * Whether the timer has a check to make, or a found update to show (see #mIsUpdateTold, #mUntoldUpdate)
     */
    private boolean hasPeriodicWork() {
        return !mIsUpdateTold || mUntoldUpdate != null;
    }

    /**
     * The timer's check, as the one at startup: nothing said when it fails, and tried once more (see #STARTUP_RETRY_MS). Not made
     * with no screen shown (the TV asleep, the app in the background): the screen that comes back makes it (see #onScreenShown).
     */
    private void periodicCheck() {
        mIsScreenBackCheckPending = false;

        if (!isScreenShown() || !hasPeriodicWork()) {
            return;
        }

        // The user's check reports back
        if (mIsForceCheckRunning) {
            restartPeriod();
            return;
        }

        FoundUpdate untold = mUntoldUpdate;

        if (untold != null) {
            // Found before and not shown: shown now if it can be, with no check, which would download its apk again
            restartPeriod();
            onUpdateTold(untold, showFoundUpdate(untold, true));
            return;
        }

        start(UpdateErrors.TRIGGER_PERIODIC);
    }

    private void finishForceCheck() {
        setForceCheckRunning(false);
        mHandler.removeCallbacks(mRetryCheck);
    }

    /**
     * Without each version's changes apart (the checker gives them, see the other onUpdateFound): all of them under the new version
     * (see pinUpdateSection)
     */
    @Override
    public void onUpdateFound(String versionName, List<String> changelog, String apkPath) {
        onUpdateFound(versionName, changelog, null, apkPath);
    }

    /**
     * @param changelogByVersion the changes of each version newer than the installed one under its name, the newest first; null when
     *                           they aren't apart
     */
    @Override
    public void onUpdateFound(String versionName, List<String> changelog, Map<String, List<String>> changelogByVersion,
                              String apkPath) {
        FoundUpdate update = new FoundUpdate(versionName, changelog, changelogByVersion, apkPath);

        if (mInstallWhenFound) {
            // Downloaded again for the user's Install update (see #downloadAgain)
            mInstallWhenFound = false;
            finishForceCheck();
            onUpdateTold(update, true);
            install(versionName, changelog, true);
        } else if (mIsForceCheck) {
            finishForceCheck();
            onUpdateTold(update, showUpdateDialog(versionName, changelog, apkPath));
        } else {
            onUpdateTold(update, showFoundUpdate(update, UpdateErrors.TRIGGER_PERIODIC.equals(mTrigger)));
        }
    }

    /**
     * As the app's own checks show it (see the other showFoundUpdate). The timer's dialog isn't shown over a dialog the user is in,
     * e.g. the settings: it would take its place, and the timer's comes at any time, where the one of the check at startup comes 10 s
     * after the start. Shown by the timer later instead (see #mUntoldUpdate).
     */
    private boolean showFoundUpdate(FoundUpdate update, boolean isTimers) {
        if (isTimers && GeneralData.instance(getContext()).isOldUpdateNotificationsEnabled() && mSettingsPresenter.isDialogShown()) {
            return false;
        }

        return showFoundUpdate(update.versionName, update.changelog, update.changelogByVersion, update.apkPath);
    }

    /**
     * As the app's own checks show it: the dialog of the old notifications, or the Update found section pinned
     *
     * @return false when it couldn't be shown (see #showUpdateDialog, #pinUpdateSection)
     */
    boolean showFoundUpdate(String versionName, List<String> changelog, @Nullable Map<String, List<String>> changelogByVersion,
                            String apkPath) {
        if (GeneralData.instance(getContext()).isOldUpdateNotificationsEnabled()) {
            return showUpdateDialog(versionName, changelog, apkPath);
        }

        return pinUpdateSection(versionName, changelog, changelogByVersion, apkPath);
    }

    /**
     * @param isTold false when it couldn't be shown: the timer shows it later (see #mUntoldUpdate)
     */
    private void onUpdateTold(FoundUpdate update, boolean isTold) {
        mIsUpdateTold = isTold;
        mUntoldUpdate = isTold ? null : update;
    }

    /**
     * Of the last URL tried (the manifest or the apk): the server's HTTP code or the connection's failure, and its host
     */
    private static String describeUpdateError(Exception error) {
        if (error instanceof UpdateCheckException) {
            List<UpdateCheckException.Try> tries = ((UpdateCheckException) error).getTries();
            UpdateCheckException.Try last = tries.isEmpty() ? null : tries.get(tries.size() - 1);

            if (last != null) {
                return ErrorMessages.describe(last.error != null ? last.error : error, last.url, last.httpCode);
            }
        }

        return ErrorMessages.describe(error);
    }

    @Override
    public void onUpdateError(Exception error) {
        // The apk's download refused, no room for it (see AppDownloader): not tried again, it would be the same, and the user is told
        // whichever check it was, or the update never shows and nothing says why
        NotEnoughSpaceException noSpace = NotEnoughSpaceException.find(error);
        boolean isLatestVersion = error != null && AppUpdateCheckerListener.LATEST_VERSION.equals(error.getMessage());

        if (isLatestVersion) {
            // None after all, e.g. a release taken back: the timer checks again
            mIsUpdateTold = false;
            mUntoldUpdate = null;
        } else if (noSpace != null) {
            // Told below, whichever check it was: once, not by each of the timer's checks
            mIsUpdateTold = true;
            mUntoldUpdate = null;
        }

        if (mIsForceCheck) {
            if (!isLatestVersion && noSpace == null && mFailedAttempts < RETRY_DELAYS_MS.length) {
                long retryInMs = RETRY_DELAYS_MS[mFailedAttempts];
                UpdateErrors.record(mAppContext, error, UpdateErrors.TRIGGER_MANUAL, mFailedAttempts + 1, retryInMs);
                mFailedAttempts++;
                // The spinner of the button stays while waiting
                mHandler.postDelayed(mRetryCheck, retryInMs);
                return;
            }

            UpdateErrors.record(mAppContext, error, UpdateErrors.TRIGGER_MANUAL, mFailedAttempts + 1, -1);

            finishForceCheck();
            // A download again for Install update ended here too: the user is told below
            mInstallWhenFound = false;

            Context context = getContext();

            if (isLatestVersion) {
                MessageHelpers.showMessage(context, R.string.update_not_found);
            } else if (noSpace != null) {
                showNotEnoughSpace(noSpace.getSpace());
            } else if (context != null) {
                // Why, and the host of the server it failed with, e.g. "Update error: HTTP 404 (raw.githubusercontent.com), try again
                // later": "Update error: try again later" said neither, which UpdateErrors kept for the diagnostics only
                MessageHelpers.showMessage(context, String.format("%s: %s, %s", context.getString(R.string.update_error),
                        describeUpdateError(error), context.getString(R.string.update_try_again_later)));
            }
        } else if (UpdateErrors.TRIGGER_STARTUP.equals(mTrigger) || UpdateErrors.TRIGGER_PERIODIC.equals(mTrigger)) {
            boolean isRetried = mStartupAttempt == 1 && UpdateErrors.isFailure(error) && noSpace == null;
            UpdateErrors.record(mAppContext, error, mTrigger, mStartupAttempt, isRetried ? STARTUP_RETRY_MS : -1);

            if (isRetried) {
                mHandler.postDelayed(mStartupRetry, STARTUP_RETRY_MS);
                NetworkReturn.addListener(mAppContext, mStartupNetworkReturn);
            }

            if (noSpace != null) {
                showNotEnoughSpace(noSpace.getSpace());
            }
        } else {
            UpdateErrors.record(mAppContext, error, mTrigger, mFailedAttempts + 1, -1);
        }

        onFinish();
    }

    /**
     * The app's own check that failed (at startup, the timer's), once more (see #STARTUP_RETRY_MS): not while the user's runs
     */
    private void retryStartupCheck() {
        cancelStartupRetry();

        if (mIsForceCheckRunning) {
            return;
        }

        // With the trigger of the check that failed: a check since would have cancelled this one (see #start)
        mIsForceCheck = false;
        mStartupAttempt = 2;
        startupCheck();
    }

    private void cancelStartupRetry() {
        mHandler.removeCallbacks(mStartupRetry);
        NetworkReturn.removeListener(mStartupNetworkReturn);
    }

    /**
     * @return false when it isn't shown: the player is in front, or the app isn't
     */
    private boolean showUpdateDialog(String versionName, List<String> changelog, String apkPath) {
        // Don't show update dialog if the player opened or the app is collapsed
        if (getContext() == null || getViewManager().isPlayerInForeground() || !Utils.isAppInForegroundFixed()) {
            return false;
        }

        mSettingsPresenter.appendSingleButton(
                UiOptionItem.from(getContext().getString(R.string.install_update), optionItem -> install(versionName, changelog), false));
        mSettingsPresenter.appendStringsCategory(getContext().getString(R.string.update_changelog), createChangelogOptions(changelog));
        //mSettingsPresenter.appendSingleSwitch(UiOptionItem.from(getContext().getString(R.string.show_again), optionItem -> {
        //    mUpdateChecker.enableUpdateCheck(optionItem.isSelected());
        //}, mUpdateChecker.isUpdateCheckEnabled()));

        //mSettingsPresenter.setOnFinish(getOnFinish());
        mSettingsPresenter.showDialog(String.format("%s %s", getContext().getString(R.string.app_name), versionName), AppUpdatePresenter::unhold);

        return true;
    }

    /**
     * @return false when it isn't pinned: there's no Browse screen to pin it on (see BrowsePresenter#pinItem)
     */
    private boolean pinUpdateSection(String versionName, List<String> changelog, Map<String, List<String>> changelogByVersion,
                                     String apkPath) {
        // Don't show update dialog if the player opened or the app is collapsed
        if (getContext() == null) {
            return false;
        }

        // All of them, each version's under its name (all under the new one when they aren't apart): the section scrolls them in every
        // skin
        Map<String, List<String>> changes = changelogByVersion != null ? changelogByVersion :
                Collections.singletonMap(versionName, changelog != null ? changelog : Collections.emptyList());

        return BrowsePresenter.instance(getContext()).pinItem(getContext().getString(R.string.update_found), R.drawable.action_info, new UpdateFoundData() {
            @Override
            public void onAction() {
                install(versionName, changelog);
            }

            @Override
            public String getTitle() {
                return String.format("%s %s %s", getContext().getString(R.string.app_name), versionName,
                        getContext().getString(R.string.update_changelog));
            }

            @Override
            public Map<String, List<String>> getChangesByVersion() {
                return changes;
            }

            @Override
            public String getActionText() {
                return getContext().getString(R.string.install_update);
            }
        });
    }

    /**
     * Install update: the apk given to the system's installer when there's room for its copies (see InstallSpace), and when there
     * isn't, the user told so instead: the installer only says "App not installed" (SmartTube #6654, a Shield with 37 MB free). The
     * storage service is asked off the main thread (see AppUpdateChecker's constructor).
     */
    void install(String versionName, List<String> changelog) {
        install(versionName, changelog, false);
    }

    /**
     * @param isDownloadedAgain the apk was found gone and downloaded again for it (see #downloadAgain): gone again, the installer is
     *                          asked anyway, as before, rather than downloading in a loop
     */
    private void install(String versionName, List<String> changelog, boolean isDownloadedAgain) {
        boolean[] hasApk = {true};
        InstallSpace[] space = new InstallSpace[1];
        // Installed when it can't be told, as before
        RxHelper.runAsyncUser(() -> {
                    hasApk[0] = hasApk();
                    space[0] = hasApk[0] ? getInstallSpace() : null;
                }, error -> onInstallSpace(null, versionName, changelog),
                () -> {
                    if (!hasApk[0] && !isDownloadedAgain) {
                        downloadAgain();
                    } else {
                        onInstallSpace(space[0], versionName, changelog);
                    }
                });
    }

    /**
     * The apk downloaded is there (see AppUpdateChecker#hasApk). Reads it: not on the main thread.
     */
    boolean hasApk() {
        return mUpdateChecker.hasApk();
    }

    /**
     * Of the apk downloaded, null when it can't be told
     */
    @Nullable
    InstallSpace getInstallSpace() {
        return mUpdateChecker.getInstallSpace();
    }

    /**
     * Install update with the apk gone, e.g. Clear storage, or the apk an older version kept in the cache, which Android clears when
     * the storage runs low (see AppDownloader#APK_DIR): the installer would say "There was a problem parsing the package" (the onn 4K
     * Pro, 2026-12-14). Downloaded again by a check of the user's, with the space checked before it (see AppDownloader), and installed
     * as it's back (see #onUpdateFound); a failure is told as the check's.
     */
    private void downloadAgain() {
        mInstallWhenFound = true;
        MessageHelpers.showMessage(getContext() != null ? getContext() : mAppContext, R.string.update_downloading);
        start(true);
    }

    void onInstallSpace(@Nullable InstallSpace space, String versionName, List<String> changelog) {
        if (space != null && space.isShort()) {
            UpdateErrors.record(mAppContext, new UpdateCheckException(UpdateCheckException.STAGE_INSTALL,
                    "Not enough space to install the update", Collections.emptyList(), versionName, new NotEnoughSpaceException(space)),
                    UpdateErrors.TRIGGER_INSTALL, 1, -1);
            showNotEnoughSpace(space);
            return;
        }

        GeneralData.instance(mAppContext).setChangelog(changelog, versionName);
        installUpdate();
    }

    void installUpdate() {
        // (the shared modules now hand an install's failure back: logged)
        mUpdateChecker.installUpdate(e -> com.liskovsoft.sharedutils.mylogger.Log.e("AppUpdatePresenter", "install: " + e));
    }

    /**
     * E.g. "Not enough storage for the update: 39 MB free, about 590 MB needed. …": what to free, in the sizes Settings - Storage shows
     */
    private void showNotEnoughSpace(InstallSpace space) {
        Context context = getContext() != null ? getContext() : mAppContext;

        MessageHelpers.showLongMessage(context, context.getString(R.string.update_not_enough_space,
                Formatter.formatShortFileSize(context, space.getFreeBytes()), Formatter.formatShortFileSize(context, space.getNeededBytes())));
    }

    private List<OptionItem> createChangelogOptions(List<String> changelog) {
        List<OptionItem> options = new ArrayList<>();

        for (String change : changelog) {
            options.add(UiOptionItem.from(change));
        }

        return options;
    }

    /**
     * An update as a check found it (see #onUpdateFound)
     */
    private static final class FoundUpdate {
        final String versionName;
        final List<String> changelog;
        @Nullable
        final Map<String, List<String>> changelogByVersion;
        final String apkPath;

        FoundUpdate(String versionName, List<String> changelog, @Nullable Map<String, List<String>> changelogByVersion, String apkPath) {
            this.versionName = versionName;
            this.changelog = changelog;
            this.changelogByVersion = changelogByVersion;
            this.apkPath = apkPath;
        }
    }
}
