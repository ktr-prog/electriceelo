package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.offline.LocalHistory;
import com.liskovsoft.smartyoutubetv2.common.offline.VideoBackups;

import java.util.ArrayList;
import java.util.List;

/**
 * Electric Eel (Oma & Opa): the whole History as a list (the History page shows the latest only), opened by the History button at
 * the top of the start screen, in the look of the download button's window. Each line: the title, then its channel, how often it was
 * played, "Offline" when it's saved, and when it was last seen. A line pressed: play it, take it out of the History, or delete its
 * saved copy.
 */
public final class HistoryDialog {
    private HistoryDialog() {
    }

    public static void show(Activity activity) {
        List<String[]> entries = new ArrayList<>(LocalHistory.entries(activity));
        float d = activity.getResources().getDisplayMetrics().density;

        ListView list = new ListView(activity);
        list.setDivider(null);
        list.setPadding((int) (12 * d), (int) (4 * d), (int) (12 * d), 0);
        list.setClipToPadding(false);
        TextView empty = new TextView(activity);
        empty.setText("Der Verlauf ist leer.");
        empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        empty.setPadding((int) (24 * d), (int) (16 * d), (int) (24 * d), (int) (16 * d));

        BaseAdapter adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return entries.size();
            }

            @Override
            public Object getItem(int position) {
                return entries.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convert, ViewGroup parent) {
                TextView row = convert instanceof TextView ? (TextView) convert : newRow(activity, d);
                row.setText(line(activity, entries.get(position)));
                return row;
            }
        };
        list.setAdapter(adapter);

        AlertDialog dialog = new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Verlauf (" + entries.size() + (entries.size() == 1 ? " Video)" : " Videos)"))
                .setView(entries.isEmpty() ? empty : list)
                .setPositiveButton("Schließen", null)
                .create();

        list.setOnItemClickListener((parent, view, position, id) -> {
            String[] e = entries.get(position);
            boolean saved = VideoBackups.isSaved(activity, e[0]);
            List<String> actions = new ArrayList<>();
            actions.add("Abspielen");
            actions.add("Aus dem Verlauf entfernen");
            if (saved) actions.add("Gespeichertes Video löschen");
            new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle(e[1].isEmpty() ? "Video" : e[1])
                    .setItems(actions.toArray(new String[0]), (d2, which) -> {
                        String a = actions.get(which);
                        if (a.equals("Abspielen")) {
                            dialog.dismiss();
                            Video v = new Video();
                            v.videoId = e[0];
                            v.title = e[1];
                            v.author = e[2];
                            PlaybackPresenter.instance(activity).openVideo(v);
                        } else if (a.equals("Aus dem Verlauf entfernen")) {
                            LocalHistory.remove(activity, e[0]);
                            entries.remove(position);
                            adapter.notifyDataSetChanged();
                            dialog.setTitle("Verlauf (" + entries.size() + (entries.size() == 1 ? " Video)" : " Videos)"));
                            refreshPages(activity);
                        } else {
                            VideoBackups.delete(activity, e[0]);
                            adapter.notifyDataSetChanged();
                            refreshPages(activity);
                        }
                    })
                    .show();
        });
        dialog.show();
        list.requestFocus();
    }

    /** a video held down (e.g. in the search): as a row of the History list, play it, take it out of the History, delete its saved copy */
    public static void showActions(Activity activity, Video video) {
        if (activity == null || video == null || video.videoId == null) return;
        boolean saved = VideoBackups.isSaved(activity, video.videoId);
        boolean inHistory = false;
        for (String[] e : LocalHistory.entries(activity)) {
            if (video.videoId.equals(e[0])) { inHistory = true; break; }
        }
        List<String> actions = new ArrayList<>();
        actions.add("Abspielen");
        if (inHistory) actions.add("Aus dem Verlauf entfernen");
        if (saved) actions.add("Gespeichertes Video löschen");
        new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle(video.title == null || video.title.isEmpty() ? "Video" : video.title)
                .setItems(actions.toArray(new String[0]), (d2, which) -> {
                    String a = actions.get(which);
                    if (a.equals("Abspielen")) {
                        PlaybackPresenter.instance(activity).openVideo(video);
                    } else if (a.equals("Aus dem Verlauf entfernen")) {
                        LocalHistory.remove(activity, video.videoId);
                        refreshPages(activity);
                    } else {
                        VideoBackups.delete(activity, video.videoId);
                        refreshPages(activity);
                    }
                })
                .show();
    }

    private static void refreshPages(Activity activity) {
        try {
            BrowsePresenter p = BrowsePresenter.instance(activity);
            p.refreshIfShown(MediaGroup.TYPE_HISTORY);
            p.refreshIfShown(BrowsePresenter.OFFLINE_SECTION_ID);
        } catch (Throwable ignored) {
        }
    }

    private static TextView newRow(Activity activity, float d) {
        TextView t = new TextView(activity);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        t.setTextColor(0xFFFFFFFF);
        t.setMaxLines(3);
        t.setPadding((int) (14 * d), (int) (10 * d), (int) (14 * d), (int) (10 * d));
        t.setLineSpacing(0, 1.1f);
        return t;
    }

    /** "Titel" / "Kanal · 12 Aufrufe · Offline · vor 3 Tagen" */
    private static CharSequence line(Activity activity, String[] e) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        b.append(e[1].isEmpty() ? "Video" : e[1]);
        b.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int start = b.length();
        List<String> parts = new ArrayList<>();
        if (!e[2].isEmpty()) parts.add(e[2]);
        int plays = VideoBackups.plays(activity, e[0]);
        if (plays > 0) parts.add(plays == 1 ? "1 Aufruf" : plays + " Aufrufe");
        boolean saved = VideoBackups.isSaved(activity, e[0]);
        if (saved) parts.add("Offline");
        long ts = 0;
        try {
            ts = Long.parseLong(e[3]);
        } catch (NumberFormatException ignored) {
        }
        if (ts > 0) parts.add(ago(ts));
        if (!parts.isEmpty()) {
            b.append("\n").append(android.text.TextUtils.join("  ·  ", parts));
            b.setSpan(new ForegroundColorSpan(0xB3FFFFFF), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new RelativeSizeSpan(0.8f), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (saved) {
                String text = b.toString();
                int o = text.indexOf("Offline", start);
                if (o >= 0) b.setSpan(new ForegroundColorSpan(0xFF4CD964), o, o + 7, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return b;
    }

    private static String ago(long ts) {
        long m = Math.max(0, (System.currentTimeMillis() - ts) / 60_000);
        if (m < 2) return "gerade eben";
        if (m < 60) return "vor " + m + " Minuten";
        long h = m / 60;
        if (h < 24) return h == 1 ? "vor 1 Stunde" : "vor " + h + " Stunden";
        long days = h / 24;
        if (days < 14) return days == 1 ? "gestern" : "vor " + days + " Tagen";
        long w = days / 7;
        if (days < 60) return "vor " + w + " Wochen";
        long mo = days / 30;
        return mo < 12 ? "vor " + mo + " Monaten" : (mo / 12 == 1 ? "vor 1 Jahr" : "vor " + (mo / 12) + " Jahren");
    }
}
