package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.widget.TextView;

import com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups;

import java.util.Locale;

/**
 * What the saving of the videos does (see VideoBackups): the video being saved and how far, how many still wait, how many are saved.
 * Opened by the download button of the start screen; it updates itself every second while it is open.
 */
public final class OfflineDialog {
    private OfflineDialog() {
    }

    public static void show(Activity activity) {
        TextView text = new TextView(activity);
        int pad = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24, activity.getResources().getDisplayMetrics());
        text.setPadding(pad, pad / 2, pad, 0);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        text.setLineSpacing(0, 1.25f);

        AlertDialog dialog = new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Offline gespeicherte Videos")
                .setView(text)
                .setPositiveButton("Schließen", null)
                .create();
        Handler ui = new Handler(Looper.getMainLooper());
        Runnable update = new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing()) {
                    return;
                }
                text.setText(describe(VideoBackups.status(activity)));
                ui.postDelayed(this, 1000);
            }
        };
        dialog.setOnDismissListener(d -> ui.removeCallbacksAndMessages(null));
        dialog.setOnShowListener(d -> ui.post(update));
        dialog.show();
    }

    /**
     * Short, to fit the screen: first how many are saved and how much room they take, then the one being saved, how many wait (the
     * next two by name) and a problem, if any. (The network's details of before are left out: too much for the screen.)
     */
    private static String describe(VideoBackups.Status st) {
        StringBuilder sb = new StringBuilder();
        sb.append("Gespeichert: ").append(st.savedCount).append(st.savedCount == 1 ? " Video" : " Videos")
                .append(" · ").append(gb(st.savedBytes)).append("\n");
        sb.append("Frei: ").append(gb(st.freeBytes)).append("\n\n");
        if (st.title != null) {
            sb.append("Jetzt: ").append(st.title);
            // which part: picture and sound come one after the other, then they're put together
            if (st.step != null && !st.step.isEmpty()) {
                sb.append("\n").append(st.step);
                if (st.total > 0) sb.append(": ").append(st.done * 100 / st.total).append(" %")
                        .append(" (").append(mb(st.done)).append(" von ").append(mb(st.total)).append(")");
            } else if (st.total > 0) {
                sb.append(" – ").append(st.done * 100 / st.total).append(" %");
            }
            sb.append("\n");
        } else {
            sb.append("Gerade wird nichts gespeichert.\n");
        }
        if (st.waiting > 0) {
            sb.append(st.waiting == 1 ? "Danach noch 1 Video" : "Danach noch " + st.waiting + " Videos");
            int n = 0;
            for (String t : st.waitingTitles) {
                if (n++ == 2) break;
                sb.append(n == 1 ? ": " : ", ").append(t);
            }
            if (st.waiting > 2) sb.append(" …");
            sb.append("\n");
        }
        if (st.lastError != null) {
            sb.append("Problem: ").append(st.lastError).append("\n");
        }
        return sb.toString().trim();
    }

    private static String mb(long b) {
        return String.format(Locale.GERMANY, "%.1f MB", b / 1048576.0);
    }

    private static String gb(long b) {
        return b >= 1L << 30 ? String.format(Locale.GERMANY, "%.1f GB", b / 1073741824.0) : mb(b);
    }
}
