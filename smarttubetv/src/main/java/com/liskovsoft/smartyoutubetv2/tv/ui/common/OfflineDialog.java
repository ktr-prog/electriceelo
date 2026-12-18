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

        // the saved videos: one picked is deleted (after a "really?")
        android.widget.LinearLayout box = new android.widget.LinearLayout(activity);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.addView(text);
        TextView header = new TextView(activity);
        header.setPadding(pad, pad, pad, pad / 3);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        header.setAlpha(0.7f);
        box.addView(header);
        android.widget.ListView list = new android.widget.ListView(activity);
        box.addView(list, new android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 260, activity.getResources().getDisplayMetrics())));
        java.util.List<String> ids = new java.util.ArrayList<>();
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(activity, android.R.layout.simple_list_item_1);
        list.setAdapter(adapter);
        Runnable fill = () -> {
            ids.clear();
            adapter.clear();
            for (com.liskovsoft.smartyoutubetv2.common.app.models.data.Video v : VideoBackups.offlineVideos(activity)) {
                ids.add(v.videoId);
                adapter.add(v.title + (v.author != null ? "  ·  " + v.author : ""));
            }
            adapter.notifyDataSetChanged();
            header.setText(ids.isEmpty() ? "Noch keine Videos gespeichert." : "Gespeichert – zum Löschen auswählen:");
        };
        fill.run();
        list.setOnItemClickListener((parent, view, position, idl) -> {
            if (position >= ids.size()) return;
            String id = ids.get(position);
            String title = adapter.getItem(position);
            new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle("Löschen?")
                    .setMessage("„" + title + "“ vom Fernseher löschen?")
                    .setPositiveButton("Löschen", (d, w) -> {
                        VideoBackups.delete(activity, id);
                        fill.run();
                        try {
                            com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.instance(activity)
                                    .refreshIfShown(com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.OFFLINE_SECTION_ID);
                        } catch (Throwable ignored) {
                        }
                    })
                    .setNegativeButton("Behalten", null)
                    .show();
        });

        AlertDialog dialog = new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Offline gespeicherte Videos")
                .setView(box)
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

    private static String describe(VideoBackups.Status st) {
        StringBuilder sb = new StringBuilder();
        if (st.title != null) {
            sb.append("Wird gespeichert:\n").append(st.title).append("\n");
            if (st.total > 0) {
                int pct = (int) (100 * st.done / Math.max(1, st.total));
                sb.append(st.step).append(": ").append(pct).append(" %  (").append(mb(st.done)).append(" von ").append(mb(st.total)).append(")\n");
            } else {
                sb.append(st.step).append("…\n");
            }
            if (st.paused) {
                sb.append("Langsamer, solange ein Video aus dem Internet läuft.\n");
            }
        } else {
            sb.append("Gerade wird nichts gespeichert.\n");
        }
        sb.append("\n");
        if (st.waiting > 0) {
            sb.append(st.waiting == 1 ? "1 weiteres Video wartet." : st.waiting + " weitere Videos warten.").append("\n");
        }
        if (st.lastError != null) {
            sb.append("Letztes Problem: ").append(st.lastError).append("\n");
        }
        // casting without a code: is the TV announced on the network, and did a phone ask
        if (com.liskovsoft.smartyoutubetv2.common.misc.DialServer.isRunning()) {
            sb.append("Im WLAN sichtbar als „").append(com.liskovsoft.smartyoutubetv2.common.misc.DialServer.name()).append("“ – ")
                    .append(com.liskovsoft.smartyoutubetv2.common.misc.DialServer.sSearches).append(" Suchen, ")
                    .append(com.liskovsoft.smartyoutubetv2.common.misc.DialServer.sDescriptions).append(" Abrufe, ")
                    .append(com.liskovsoft.smartyoutubetv2.common.misc.DialServer.sLaunches).append(" Verbindungen\n");
        } else {
            sb.append("Im WLAN nicht sichtbar (Dienst läuft nicht)\n");
        }
        if (com.liskovsoft.smartyoutubetv2.common.misc.DialServer.sProblem != null) {
            sb.append("WLAN-Problem: ").append(com.liskovsoft.smartyoutubetv2.common.misc.DialServer.sProblem).append("\n");
        }
        sb.append("Offline verfügbar: ").append(st.savedCount).append(st.savedCount == 1 ? " Video" : " Videos")
                .append(" (").append(gb(st.savedBytes)).append(")");
        return sb.toString();
    }

    private static String mb(long b) {
        return String.format(Locale.GERMANY, "%.1f MB", b / 1048576.0);
    }

    private static String gb(long b) {
        return b >= 1L << 30 ? String.format(Locale.GERMANY, "%.1f GB", b / 1073741824.0) : mb(b);
    }
}
