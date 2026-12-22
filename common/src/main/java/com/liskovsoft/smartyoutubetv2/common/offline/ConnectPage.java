package com.liskovsoft.smartyoutubetv2.common.offline;

import android.content.Context;

import com.liskovsoft.smartyoutubetv2.common.app.models.errors.ErrorFragmentData;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.RemoteControlData;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import io.reactivex.disposables.Disposable;

/**
 * The first page (Oma & Opa): only a message in the middle. Connected to a phone: "Verbunden" with a tick. Else the TV code to connect
 * the phone with, and in a few words how: the phone then controls what plays here.
 */
public final class ConnectPage implements ErrorFragmentData {
    public static final int SECTION_ID = 9101;
    private static volatile boolean sConnected;
    private static volatile String sDevice;
    private static volatile String sCode;
    private static Disposable sCodeAction;
    private final Context mContext;

    public ConnectPage(Context context) {
        mContext = context.getApplicationContext();
        sApp = mContext;
        // the code there stays (a new one only by the refresh button, see onAction): not a new one each time the page is shown
        if (sCode == null) {
            loadCode();
        }
    }

    /** a phone connected or left (see RemoteController) */
    /** the phone's connection as it is now (see RemoteController): the page changes with it (the code back when it's gone) */
    public static void setConnected(boolean connected, String device) {
        boolean changed = sConnected != connected || (connected && !android.text.TextUtils.equals(sDevice, device));
        sConnected = connected;
        sDevice = connected ? device : null;
        Context app = sApp;
        if (changed && app != null) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                try {
                    BrowsePresenter.instance(app).reshowError(SECTION_ID, new ConnectPage(app));
                } catch (Exception ignored) {
                }
            });
        }
    }

    private static Context sApp;

    private void loadCode() {
        if (sCodeAction != null && !sCodeAction.isDisposed()) {
            return;
        }
        sCodeAction = YouTubeServiceManager.instance().getRemoteControlService().getPairingCodeObserve()
                .subscribe(code -> {
                    sCode = code;
                    sCodeAt = android.os.SystemClock.elapsedRealtime();
                    // a new one before this one runs out (see CODE_LIFE_MS)
                    RETRY.removeCallbacks(RENEW);
                    RETRY.postDelayed(RENEW, CODE_LIFE_MS);
                    refreshIfShown();
                }, error -> {
                    sCodeAction = null;
                    retryLater();
                }, () -> {
                    sCodeAction = null;
                    if (sCode == null) retryLater();
                });
        // no code after a while (no answer): asked again, until there's one
        RETRY.removeCallbacks(mCheck);
        RETRY.postDelayed(mCheck, 10_000);
    }

    private static final android.os.Handler RETRY = new android.os.Handler(android.os.Looper.getMainLooper());

    /**
     * Electric Eel (Oma & Opa): how long a TV code is taken as good. YouTube doesn't say when it runs out (its answer has the code
     * only); a TV's own YouTube app shows a new one every few minutes, and codes older than about 5 minutes were refused: a new one is
     * fetched after 4, by itself, while no phone is connected (the old one shown till the new one is there). Safe: a code only
     * lets a phone join this TV; a new one replaces the old.
     */
    private static final long CODE_LIFE_MS = 4 * 60_000L;
    private static long sCodeAt;
    private static final Runnable RENEW = () -> {
        Context app = sApp;
        if (app == null || (sConnected && !android.text.TextUtils.isEmpty(sDevice))) return;
        if (sCodeAction != null) sCodeAction.dispose();
        sCodeAction = null;
        new ConnectPage(app).loadCode();
    };
    private final Runnable mCheck = () -> {
        if (sCode == null && !isConnected()) {
            if (sCodeAction != null) sCodeAction.dispose();
            sCodeAction = null;
            loadCode();
        }
    };

    private void retryLater() {
        RETRY.removeCallbacks(mCheck);
        RETRY.postDelayed(mCheck, 5_000);
    }

    private void refreshIfShown() {
        try {
            BrowsePresenter p = BrowsePresenter.instance(mContext);
            android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            h.post(() -> p.reshowError(SECTION_ID, this));
        } catch (Exception ignored) {
        }
    }

    /** for the page (see ModernStatePage): connected, the phone's name (or null), the code to connect with (or "…") */
    public boolean connected() {
        return isConnected();
    }

    @androidx.annotation.Nullable
    public String device() {
        return sDevice;
    }

    public String code() {
        if (sCode == null && (sCodeAction == null || sCodeAction.isDisposed())) {
            loadCode();     // not there yet: loaded by itself
        } else if (sCode != null && android.os.SystemClock.elapsedRealtime() - sCodeAt > CODE_LIFE_MS
                && (sCodeAction == null || sCodeAction.isDisposed())) {
            loadCode();     // old (e.g. the TV slept): a new one, the old shown meanwhile
        }
        return sCode != null ? formatCode(sCode) : "…";
    }

    /** connected now (in this run of the app: a phone that left, or was gone at the start, shows the code again) */
    private boolean isConnected() {
        return sConnected && !android.text.TextUtils.isEmpty(sDevice);     // no phone's name: not connected
    }

    @Override
    public void onAction() {
        // connected anew: a fresh code
        sCode = null;
        if (sCodeAction != null) sCodeAction.dispose();
        loadCode();
        refreshIfShown();
    }

    @Override
    public String getMessage() {
        if (isConnected()) {
            return "✓  Verbunden" + (sDevice != null ? " mit " + sDevice : "") + "\n\n"
                    + "Videos vom Handy aus auf den Fernseher schicken: in der YouTube-App ein Video öffnen und oben auf das Fernseher-Symbol tippen.";
        }
        String code = sCode != null ? formatCode(sCode) : "…";
        return "Mit dem Handy verbinden\n\n"
                + "In der YouTube-App auf dem Handy: Profilbild → Einstellungen → Auf Fernseher ansehen → Mit TV-Code verbinden, "
                + "und diesen Code eingeben:\n\n" + code + "\n\n"
                + "Danach steuert das Handy, was hier läuft.";
    }

    @Override
    public String getActionText() {
        return null;
    }

    private static String formatCode(String code) {
        String c = code.replaceAll("\\s", "");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < c.length(); i++) {
            if (i > 0 && i % 3 == 0) sb.append(' ');
            sb.append(c.charAt(i));
        }
        return sb.toString();
    }
}
