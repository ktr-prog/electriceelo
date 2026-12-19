package com.liskovsoft.smartyoutubetv2.common.misc;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.drawable.Drawable;
import android.os.Build.VERSION;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.KeyCharacterMap.UnavailableException;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentActivity;
import androidx.lifecycle.Lifecycle;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.helpers.KeyHelpers;
import com.liskovsoft.sharedutils.locale.LocaleContextWrapper;
import com.liskovsoft.sharedutils.locale.LocaleUpdater;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.AppUpdatePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs.ProfileChangeListener;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import com.r0adkll.slidr.Slidr;
import com.r0adkll.slidr.model.SlidrConfig;
import com.r0adkll.slidr.model.SlidrListener;
import com.r0adkll.slidr.model.SlidrPosition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

public class MotherActivity extends FragmentActivity {
    private static final String TAG = MotherActivity.class.getSimpleName();
    private static final float DEFAULT_DENSITY = 2.0f; // xhdpi
    private static final float DEFAULT_WIDTH = 1920f; // xhdpi
    private static DisplayMetrics sCachedDisplayMetrics;
    protected static boolean sIsInPipMode;
    private ScreensaverManager mScreensaverManager;
    // Show key presses (see updateKeyTrace)
    private View mKeyTraceView;
    // Make static in case Don't keep activities enabled in Developer settings
    // The activities alive, so the one behind the settings panel takes a picked theme at once (see onThemePicked)
    private static final Set<MotherActivity> sInstances = Collections.newSetFromMap(new WeakHashMap<>());
    // See runWhenScreenBack
    private static Runnable sWhenScreenBack;
    private static List<OnPermissions> mOnPermissions;
    private static List<OnResult> mOnResults;
    private long mLastKeyDownTime;
    private boolean mEnableThrottleKeyDown;
    private boolean mIsOculusQuestFixEnabled;
    private boolean mIsFullscreenModeEnabled;
    private boolean mIsBackPressed;
    private int mColorSchemeId;
    private String mCustomThemeCode;
    private int mSkinId;
    private int mLookId;
    private Locale mLocale;
    private final Runnable mRecreateIfThemeOrLocaleChanged = () -> recreateIfThemeOrLocaleChanged(false);
    /**
     * Stopped (hidden) since it was last resumed: false while it was only paused, visible behind the settings panel
     */
    private boolean mWasHidden;
    // Posted, so the data classes have restored the new profile's settings before the check.
    // A field, because AppPrefs holds its listeners weakly.
    private final ProfileChangeListener mOnProfileChanged = () -> Utils.post(mRecreateIfThemeOrLocaleChanged);

    public interface OnPermissions {
        void onPermissions(int requestCode, String[] permissions, int[] grantResults);
    }

    public interface OnResult {
        void onResult(int requestCode, int resultCode, Intent data);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        // Fixing: Only fullscreen opaque activities can request orientation (api 26)
        // NOTE: You should remove 'screenOrientation' from the manifest.
        // NOTE: Possible side effect: initDpi() won't work: "When you setRequestedOrientation() the view may be restarted"
        //if (VERSION.SDK_INT != 26) {
        //    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        //}
        super.onCreate(savedInstanceState);

        Log.d(TAG, "Starting %s...", this.getClass().getSimpleName());

        mIsOculusQuestFixEnabled = PlayerTweaksData.instance(this).isOculusQuestFixEnabled();
        mIsFullscreenModeEnabled = GeneralData.instance(this).isFullscreenModeEnabled();

        sInstances.add(this);

        initDpi();
        mSkinId = Skins.getAppliedSkinId();
        mLookId = Skins.getAppliedLookId();
        initTheme();
        MainUIData mainUiData = MainUIData.instance(this);
        mColorSchemeId = mainUiData.getColorScheme().id;
        mCustomThemeCode = mColorSchemeId == com.liskovsoft.smartyoutubetv2.common.prefs.CustomTheme.CUSTOM_SCHEME_ID
                ? mainUiData.getCustomTheme().encode() : null;

        // Search Fullscreen routine inside onPause() method
        if (!mIsFullscreenModeEnabled) {
            // There's no way to do this programmatically!
            setTheme(R.style.FitSystemWindows);

            // totally disabling the translucency or any color placed on the status bar and navigation bar
            //if (Build.VERSION.SDK_INT >= 19) {
            //    Window w = getWindow();
            //    w.setFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            //}
        }

        if (mIsOculusQuestFixEnabled && VERSION.SDK_INT != 26) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        }

        mScreensaverManager = new ScreensaverManager(this); // moved below the theme to fix side effects

        //Helpers.addFullscreenListener(this);

        initEdgeSlide();
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            mScreensaverManager.enable();
        }

        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            mScreensaverManager.enable();
        }

        try {
            return super.dispatchTouchEvent(event);
        } catch (NullPointerException | SecurityException | IllegalStateException | ArrayIndexOutOfBoundsException e) {
            // Attempt to invoke interface method 'boolean android.app.trust.ITrustManager.isDeviceLocked(int)' on a null object reference
            // Permission Denial: starting Intent
            // IllegalStateException: exitFreeformMode: You can only go fullscreen from freeform.
            e.printStackTrace();
            return false;
        }
    }

    @SuppressLint("RestrictedApi")
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // Show key presses: the press, with what the key remapping did with it before (see KeyTrace)
        KeyTrace.Press press = KeyTrace.begin(event);

        if (event == null) { // handled
            KeyTrace.end(this, press, true);
            return true;
        }

        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            // The user is back: the screen is kept on again as before the sleep timer (see VideoStateController#checkSleepTimer)
            mScreensaverManager.setSleepAllowed(false);
            boolean isKeepScreenOff = mScreensaverManager.isScreenOff() && Helpers.equalsAny(event.getKeyCode(),
                    new int[]{KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN});
            if (!isKeepScreenOff) {
                mScreensaverManager.enable();
            }
        }

        boolean isTaken;

        try {
            isTaken = super.dispatchKeyEvent(event);
        } catch (NullPointerException | IllegalArgumentException | IllegalStateException | SecurityException | UnavailableException e) {
            // NullPointerException: 'android.view.Window androidx.core.app.ComponentActivity.getWindow()' on a null object reference
            // IllegalArgumentException: View is not a direct child of HorizontalGridView
            // Fatal Exception: java.lang.IllegalStateException
            // android.permission.RECORD_AUDIO required for search (Android 5 mostly)
            // Fatal Exception: java.lang.SecurityException
            // Not allowed to bind to service Intent { act=android.speech.RecognitionService cmp=com.xgimi.duertts/com.baidu.duer.services.tvser
            e.printStackTrace();
            isTaken = false;
        }

        KeyTrace.end(this, press, isTaken);

        return isTaken;
    }

    /**
     * Show key presses (see KeyTrace): the last keys at the top of this screen, nothing when they aren't shown. A panel of
     * a fixed size over the content: it takes no focus and moves nothing.
     */
    void updateKeyTrace() {
        boolean isShown = KeyTrace.isShown() && isKeyTraceAllowed() && !isInPictureInPictureMode();

        if (!isShown) {
            if (mKeyTraceView != null) {
                mKeyTraceView.setVisibility(View.INVISIBLE);
            }
            return;
        }

        ViewGroup content = findViewById(android.R.id.content);

        if (content == null) {
            return;
        }

        if (mKeyTraceView == null) {
            mKeyTraceView = getLayoutInflater().inflate(R.layout.key_trace, content, false);
        }

        // Added after the content was set, or set again since (setContentView removes the views of the content)
        if (mKeyTraceView.getParent() != content) {
            if (mKeyTraceView.getParent() instanceof ViewGroup) {
                ((ViewGroup) mKeyTraceView.getParent()).removeView(mKeyTraceView);
            }
            content.addView(mKeyTraceView);
        }

        ViewGroup.LayoutParams params = mKeyTraceView.getLayoutParams();
        int gravity = getKeyTraceGravity();

        if (params instanceof FrameLayout.LayoutParams && ((FrameLayout.LayoutParams) params).gravity != gravity) {
            ((FrameLayout.LayoutParams) params).gravity = gravity;
            mKeyTraceView.setLayoutParams(params);
        }

        // Over a view added since. Only then: it lays out the whole content again, at every repeat of a held key.
        if (content.getChildAt(content.getChildCount() - 1) != mKeyTraceView) {
            mKeyTraceView.bringToFront();
        }

        mKeyTraceView.setVisibility(View.VISIBLE);

        List<String> lines = KeyTrace.getLines(this);
        int[] lineIds = {R.id.key_trace_line1, R.id.key_trace_line2, R.id.key_trace_line3};

        for (int i = 0; i < lineIds.length; i++) {
            TextView lineView = mKeyTraceView.findViewById(lineIds[i]);
            String text = i < lines.size() ? lines.get(i) : i == 0 ? getString(R.string.key_trace_waiting) : null;

            if (lineView != null) {
                lineView.setText(text);
                // Each line keeps its place
                lineView.setVisibility(text != null ? View.VISIBLE : View.INVISIBLE);
            }
        }
    }

    /**
     * Show key presses on every screen alive, e.g. as it's turned on in a dialog (see KeyTrace#setShown)
     */
    static void updateKeyTraces() {
        for (MotherActivity activity : new ArrayList<>(sInstances)) {
            if (activity != null && !activity.isFinishing()) {
                activity.updateKeyTrace();
            }
        }
    }

    /**
     * Where Show key presses shows on this screen: at the top in the middle, clear of the player's corner clocks
     */
    protected int getKeyTraceGravity() {
        return Gravity.TOP | Gravity.CENTER_HORIZONTAL;
    }

    /**
     * A screen that shows the keys itself (e.g. the key tester) leaves out the panel of Show key presses
     */
    protected boolean isKeyTraceAllowed() {
        return true;
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode);

        // Not over the video in the little window
        updateKeyTrace();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MEDIA_STOP) { // shortcut for closing PIP
            PlaybackPresenter.instance(this).forceFinish();
            return true;
        }

        boolean result = super.onKeyDown(keyCode, event);

        // Fix buggy G20s menu key (focus lost on key press)
        return KeyHelpers.isMenuKey(keyCode) || throttleKeyDown(keyCode) || result;
    }

    /**
     * The activity of another skin takes its place (see Skins), before it starts: what it shows (e.g. the focused item) can be
     * kept for it, as before a recreation
     */
    public void onReplaced() {
        // NOP
    }

    /**
     * Finishes without starting another view, e.g. when the activity of another skin took its place (see Skins)
     */
    public void finishReplaced() {
        try {
            super.finish();
        } catch (Exception e) {
            // TextView not attached to window manager (IllegalArgumentException)
        }
    }

    public void finishReally() {
        try {
            //if (VERSION.SDK_INT >= 21 && getViewManager().getTopView() != null) { // remain root activity in recents
            //    super.finishAndRemoveTask();
            //} else {
            //    super.finish();
            //}

            // finishAndRemoveTask() must be used carefully for intermediate activities:
            // calling it right after starting a parent activity races with that
            // startActivity() call. On slower devices, task removal can complete
            // first, killing the process instead of navigating back. Use finish()
            // when returning to an existing parent — the task cleans up automatically
            // for singleInstance activities. Reserve finishAndRemoveTask() for actual
            // app exit.
            // The issue: https://github.com/yuliskov/SmartTube/issues/6010
            super.finish();
        } catch (Exception e) {
            // TextView not attached to window manager (IllegalArgumentException)
        }
    }

    @Override
    protected void attachBaseContext(Context context) {
        Context contextWrapper = null;

        if (context != null) {
            mLocale = getLocale(context);
            // NOTE: Use only cached metrics. Because metrics creation involves using WindowManager, which isn't available at this stage.
            contextWrapper = LocaleContextWrapper.wrap(context, getLocaleToApply(context), sCachedDisplayMetrics);
        }

        super.attachBaseContext(contextWrapper);
    }

    /**
     * The chosen language and country, or the system's when none is chosen
     */
    private static Locale getLocale(Context context) {
        Locale locale = LocaleUpdater.getSavedLocale(context);

        return locale != null ? locale : getSystemLocale();
    }

    /**
     * None chosen: the system's, but only when another one is still the default. That's the previous account's, switched
     * from without a restart (see LocaleData).
     */
    @Nullable
    private static Locale getLocaleToApply(Context context) {
        Locale locale = LocaleUpdater.getSavedLocale(context);

        if (locale == null && !Locale.getDefault().equals(getSystemLocale())) {
            locale = getSystemLocale();
        }

        return locale;
    }

    private static Locale getSystemLocale() {
        return Resources.getSystem().getConfiguration().getLocales().get(0);
    }

    @Override
    protected void onResume() {
        mIsBackPressed = false;
        try {
            super.onResume();
        } catch (IllegalArgumentException e) {
            e.printStackTrace();
        }

        // 4K fix with AFR
        applyCustomConfig();

        applyFullscreenModeIfNeeded();

        // Restore this activity's screensaver policy after returning to the foreground.
        mScreensaverManager.resume();

        // Back on the screen, e.g. the TV woken up: checked for an update when the last check was over an hour ago
        AppUpdatePresenter.onScreenShown(this);

        recreateIfThemeOrLocaleChanged(true);

        // Up to date: not one left, nor one replaced or recreated for a picked skin or theme
        if (sWhenScreenBack != null && !isFinishing() && !isThemeOrLocaleStale()) {
            Runnable action = sWhenScreenBack;
            sWhenScreenBack = null;
            action.run();
        }

        mWasHidden = false;
        // Switching the account (e.g. the account button on Home) changes the profile without pausing this activity
        AppPrefs.instance(this).addListener(mOnProfileChanged);

        // Turned on or off, or new keys, while another screen was on top
        updateKeyTrace();
    }

    /**
     * The theme is applied only in onCreate, so a scheme changed since then (picked in the settings or brought by
     * another account's profile) left this activity in the old colors next to new activities in the new ones.
     * The same for the language and country another account's profile brings (see LocaleData).<br/>
     * Recreated in place rather than restarting the app, so the screen doesn't go blank. Activities below the top one
     * are recreated as they come back (onResume).
     */
    /**
     * @param isResumed called as it comes back (onResume), not for a profile switched under it
     */
    private void recreateIfThemeOrLocaleChanged(boolean isResumed) {
        if (isFinishing() || !isRecreatedOnThemeOrLocaleChange()) {
            return;
        }

        // A skin is more than a theme: the activities differ (see Skins)
        Skins.applyPickedSkin(this);
        boolean isSkinChanged = Skins.getAppliedSkinId() != mSkinId;

        if (isSkinChanged && Skins.replace(this)) {
            Log.d(TAG, "Skin changed. Replaced %s", getClass().getSimpleName());
            return;
        }

        if (!isThemeOrLocaleStale()) {
            return;
        }

        showNewThemeBackground();

        if (isResumed && !mWasHidden && isRestartedInPlace() && restartInPlace()) {
            return;
        }

        Log.d(TAG, "Color scheme, skin or locale changed. Recreating %s...", getClass().getSimpleName());
        recreate();
    }

    /**
     * Visible behind the settings panel until it closed: recreate() would leave the screen blank for a few frames (the
     * window goes before the new one draws, Android 11). A new instance of this activity takes its place instead: the
     * screen stays as it is (the new theme's background, see showNewThemeBackground) until the new one has drawn.
     *
     * @return false when it couldn't be started (recreated then)
     */
    private boolean restartInPlace() {
        // Electric Eel: the screens share one task: clearing it (below) would close them all. Recreated instead.
        if (true) {
            return false;
        }

        Log.d(TAG, "Color scheme, skin or locale changed. Restarting %s...", getClass().getSimpleName());

        // What it shows (e.g. the focused card) is kept for the new instance, as when the activity of another skin replaces it
        onReplaced();

        Intent intent = new Intent(this, getClass());

        if (getIntent() != null && getIntent().getExtras() != null) {
            intent.putExtras(getIntent().getExtras());
        }

        // singleInstance: the task of this one is cleared, so a new instance is created rather than this one brought back
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);

        try {
            startActivity(intent);
            overridePendingTransition(0, 0);
        } catch (RuntimeException e) { // ActivityNotFoundException, SecurityException
            Log.e(TAG, "Can't restart %s: %s", getClass().getSimpleName(), e.getMessage());
            return false;
        }

        return true;
    }

    /**
     * The window shows before the recreated activity does: it shows the background of the new theme (e.g. the grey of
     * Modern after Hybrid's blue), not the content in the old colors, which would flash between the two.
     */
    private void showNewThemeBackground() {
        // The new theme on this instance too (it's recreated next), for its window background
        Drawable oldBackground = getWindow().getDecorView().getBackground();
        initTheme();

        // The modern screens set the window's background themselves (e.g. the gradient of a gradient color scheme, see
        // ModernColorScheme.apply): kept. The others: the one of the new theme.
        if (getWindow().getDecorView().getBackground() == oldBackground) {
            TypedArray window = obtainStyledAttributes(new int[] {android.R.attr.windowBackground});
            Drawable background = window.getDrawable(0);
            window.recycle();

            if (background != null) {
                getWindow().setBackgroundDrawable(background);
            }
        }

        View content = findViewById(android.R.id.content);

        if (content != null) {
            content.setVisibility(View.INVISIBLE);
        }
    }

    /**
     * A skin or a color scheme was picked in the settings panel. The screen visible behind the panel would show its old
     * colors once the panel closes, until it's recreated (a flip of the background, e.g. Hybrid's blue to Modern's grey):
     * it shows the new theme's background now, behind the panel, and is recreated as it comes back (onResume). Not
     * recreated now: a relaunch under the panel shows a blank frame, and Android 11 shows the panel again for a moment
     * when going back from that screen. Only when no activity has to be replaced: a skin with other activities (Classic)
     * is applied as the screens come back.
     */
    public static void onThemePicked(Context context) {
        if (!Skins.isPickedSkinInPlace(context)) {
            // Other screens: the one it was picked on goes, the others are replaced as they come back
            for (MotherActivity activity : new ArrayList<>(sInstances)) {
                if (activity.getLifecycle().getCurrentState() == Lifecycle.State.RESUMED && !activity.isFinishing()) {
                    activity.onOtherScreensSkinPicked();
                }
            }
            return;
        }

        Skins.applyPickedSkin(context);

        for (MotherActivity activity : new ArrayList<>(sInstances)) {
            // Started, not resumed: visible behind the panel
            if (activity.getLifecycle().getCurrentState() == Lifecycle.State.STARTED && !activity.isFinishing()
                    && activity.isRecreatedOnThemeOrLocaleChange() && activity.isThemedBehindPanel()
                    && activity.isThemeOrLocaleStale()) {
                Log.d(TAG, "Theme picked. The new background behind the panel for %s", activity.getClass().getSimpleName());
                activity.showNewThemeBackground();
            } else if (activity.getLifecycle().getCurrentState() == Lifecycle.State.RESUMED && !activity.isFinishing()
                    && activity.isThemeOrLocaleStale()) {
                // The one it was picked on (e.g. a settings page)
                activity.onThemePickedHere();
            }
        }
    }

    /**
     * Override for an activity a skin or a color scheme can be picked on (e.g. a settings page) to take it at once, rather than
     * when it's closed
     */
    protected void onThemePickedHere() {
    }

    /**
     * Override for an activity a skin with other screens can be picked on (e.g. Classic, on a settings page that skin doesn't
     * have) to give way to them at once (see runWhenScreenBack)
     */
    protected void onOtherScreensSkinPicked() {
    }

    /**
     * Run once a screen comes back, up to date: e.g. the first screen of a picked skin (the panel the skin was picked on, opened
     * again in it), the screen under a settings page left for another screen (the page opened again over it as that one is left)
     */
    public static void runWhenScreenBack(Runnable action) {
        sWhenScreenBack = action;
    }

    /**
     * Override when a new instance of this activity shows the same as this one (it keeps what it shows in onReplaced): it
     * takes this one's place after the theme changed under the settings panel, rather than a recreation (see
     * restartInPlace). Others are recreated, keeping their saved state.
     */
    protected boolean isRestartedInPlace() {
        return false;
    }

    /**
     * Override to keep this activity as it is while it's visible behind the settings panel (e.g. the player and its video)
     */
    protected boolean isThemedBehindPanel() {
        return true;
    }

    /**
     * An activity of this class is alive in an old skin, color scheme or language: it's recreated as it comes back
     */
    public static boolean hasStaleInstance(Class<?> activityClass) {
        for (MotherActivity activity : new ArrayList<>(sInstances)) {
            if (activity.getClass() == activityClass && !activity.isFinishing() && activity.isRecreatedOnThemeOrLocaleChange()
                    && activity.isThemeOrLocaleStale()) {
                return true;
            }
        }

        return false;
    }

    /**
     * The skin, the color scheme or the language is no longer the one this activity was created with
     */
    private boolean isThemeOrLocaleStale() {
        // The look, not the skin: skins that look the same (the activities that differ are replaced, see Skins.replace)
        boolean isSkinChanged = Skins.getAppliedLookId() != mLookId;
        MainUIData mainUiData = MainUIData.instance(this);
        int schemeId = mainUiData.getColorScheme().id;
        boolean isColorSchemeChanged = schemeId != mColorSchemeId
                || (schemeId == com.liskovsoft.smartyoutubetv2.common.prefs.CustomTheme.CUSTOM_SCHEME_ID
                && !mainUiData.getCustomTheme().encode().equals(mCustomThemeCode));
        boolean isLocaleChanged = mLocale != null && !mLocale.equals(getLocale(this));

        return isSkinChanged || isColorSchemeChanged || isLocaleChanged;
    }

    /**
     * Override to keep the activity in its old colors and language until it's closed, e.g. when recreating would lose what
     * it shows.
     */
    protected boolean isRecreatedOnThemeOrLocaleChange() {
        return true;
    }

    @Override
    protected void onStop() {
        super.onStop();
        mWasHidden = true;
    }

    @Override
    protected void onPause() {
        super.onPause();

        // Stop managing the screensaver so a paused activity cannot keep the display awake.
        mScreensaverManager.suspend();

        AppUpdatePresenter.onScreenHidden(this);

        // onResume checks the scheme and the locale again
        AppPrefs.instance(this).removeListener(mOnProfileChanged);
        Utils.removeCallbacks(mRecreateIfThemeOrLocaleChanged);
    }

    @Override
    protected void onDestroy() {
        sInstances.remove(this);

        if (mScreensaverManager != null) {
            mScreensaverManager.cleanup();
        }

        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        applyCustomConfig();
    }

    public ScreensaverManager getScreensaverManager() {
        return mScreensaverManager;
    }

    protected void initTheme() {
        int rootThemeResId = MainUIData.instance(this).getColorScheme().browseThemeResId;
        if (rootThemeResId > 0) {
            setTheme(rootThemeResId);
        }
    }

    private void initDpi() {
        getResources().getDisplayMetrics().setTo(getDisplayMetrics(this));
    }

    private DisplayMetrics getDisplayMetrics(Context context) {
        // BUG: adapt to resolution change (e.g. on AFR)
        // Don't disable caching or you will experience weird sizes on cards in video suggestions (e.g. after exit from PIP)!
        if (sCachedDisplayMetrics == null) {
            // NOTE: Don't replace with getResources().getDisplayMetrics(). Shows wrong metrics here!
            DisplayMetrics displayMetrics = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getMetrics(displayMetrics);
            float uiScale = MainUIData.instance(context).getUIScale();
            // Take into the account screen orientation (e.g. when running on phone)
            int widthPixels = Math.max(displayMetrics.widthPixels, displayMetrics.heightPixels);
            float widthRatio = DEFAULT_WIDTH / widthPixels;
            float density = DEFAULT_DENSITY / widthRatio * uiScale;
            displayMetrics.density = density;
            displayMetrics.scaledDensity = density;
            sCachedDisplayMetrics = displayMetrics;
        }

        return sCachedDisplayMetrics;
    }

    private void applyCustomConfig() {
        // NOTE: dpi should come after locale update to prevent resources overriding.

        // Fix sudden language change.
        // Could happen when screen goes off or after PIP mode.
        LocaleUpdater.applySavedLocale(this);

        // Fix sudden dpi change.
        // Could happen when screen goes off or after PIP mode.
        initDpi();
    }

    private void applyFullscreenModeIfNeeded() {
        if (mIsFullscreenModeEnabled) {
            // Most of the fullscreen tweaks could be performed in styles but not all.
            // E.g. Hide bottom navigation bar (couldn't be done in styles).
            Helpers.makeActivityFullscreen2(this);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (mOnPermissions != null) {
            for (OnPermissions callback : mOnPermissions) {
                callback.onPermissions(requestCode, permissions, grantResults);
            }
            mOnPermissions.clear();
            mOnPermissions = null;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (mOnResults != null) {
            for (OnResult callback : mOnResults) {
                callback.onResult(requestCode, resultCode, data);
            }
            mOnResults.clear();
            mOnResults = null;
        }
    }

    @Override
    public void onBackPressed() {
        mIsBackPressed = true;
        super.onBackPressed();
        // Oculus Quest fix: back button not closing the activity
        if (mIsOculusQuestFixEnabled) {
            finish();
        }
    }

    public void addOnPermissions(OnPermissions onPermissions) {
        if (mOnPermissions == null) {
            mOnPermissions = new ArrayList<>();
        }

        mOnPermissions.remove(onPermissions);
        mOnPermissions.add(onPermissions);
    }

    public void addOnResult(OnResult onResult) {
        if (mOnResults == null) {
            mOnResults = new ArrayList<>();
        }

        mOnResults.remove(onResult);
        mOnResults.add(onResult);
    }

    /**
     * Use this method only upon exiting from the app.<br/>
     * Big troubles with AFR resolution switch!
     */
    public static void invalidate() {
        sCachedDisplayMetrics = null;
        sIsInPipMode = false;
    }

    public static DisplayMetrics getCachedDisplayMetrics() {
        return sCachedDisplayMetrics;
    }

    /**
     * Comments focus fix<br/>
     * https://stackoverflow.com/questions/34277425/recyclerview-items-lose-focus
     */
    private boolean throttleKeyDown(int keyCode) {
        if (mEnableThrottleKeyDown && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            long current = System.currentTimeMillis();
            if (current - mLastKeyDownTime < 100) {
                return true;
            }

            mLastKeyDownTime = current;
        }

        return false;
    }

    /**
     * Comments focus fix<br/>
     * https://stackoverflow.com/questions/34277425/recyclerview-items-lose-focus
     */
    public void enableThrottleKeyDown(boolean enable) {
        mEnableThrottleKeyDown = enable;
    }

    //@Override
    //public void setTheme(int resid) {
    //    super.setTheme(resid);
    //
    //    // No way to do this programmatically!
    //    if (!GeneralData.instance(this).isFullscreenModeEnabled()) {
    //        super.setTheme(R.style.FitSystemWindows);
    //    }
    //}

    protected ViewManager getViewManager() {
        return ViewManager.instance(this);
    }

    protected GeneralData getGeneralData() {
        return GeneralData.instance(this);
    }

    protected PlayerTweaksData getPlayerTweaksData() {
        return PlayerTweaksData.instance(this);
    }

    protected PlayerData getPlayerData() {
        return PlayerData.instance(this);
    }

    protected MainUIData getMainUIData() {
        return MainUIData.instance(this);
    }

    protected MediaServiceData getMediaServiceData() {
        return MediaServiceData.instance();
    }

    protected final boolean isBackPressed() {
        return mIsBackPressed;
    }

    protected final void resetBackState() {
        mIsBackPressed = false;
    }

    private void initEdgeSlide() {
        if (VERSION.SDK_INT < 21 || !Helpers.isTouchSupported(this) || Utils.isSystemGestureArrowEnabled(this)) {
            return;
        }

        SlidrConfig config = new SlidrConfig.Builder()
                .position(SlidrPosition.LEFT) // Swipe from the left
                .edge(true)              // Only trigger from the screen edge
                .edgeSize(0.18f)              // Grab 18% of the screen (good for cars)
                .scrimStartAlpha(0f)          // Don't dim the background screen
                .scrimEndAlpha(0f)            // Background clear when finished
                .distanceThreshold(0.1f)      // Set drag distance to minimum
                .partial(true)           // Don't do full slide animation
                .listener(new SlidrListener() {
                    @Override
                    public void onSlideStateChanged(int state) {}

                    @Override
                    public void onSlideChange(float percent) {}

                    @Override
                    public void onSlideOpened() {}

                    @Override
                    public boolean onSlideClosed() {
                        // This replaces the default finish() with your back logic
                        onBackPressed();
                        return true; // Tells the library we handled the close
                    }
                })
                .build();

        // Attach to this activity
        Slidr.attach(this, config);
    }
}
