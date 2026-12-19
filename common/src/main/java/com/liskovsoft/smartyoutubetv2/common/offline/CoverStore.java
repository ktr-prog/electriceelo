package com.liskovsoft.smartyoutubetv2.common.offline;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Electric Eel (Oma & Opa): the cards' pictures kept on the TV, outside the app (Pictures/ElectricEel/Cover/&lt;id&gt;.jpg): for the
 * saved videos, the History and Home. Real pictures, so an app installed anew reads them again (with the permission for pictures);
 * offline the cards have them too. Loaded one at a time in the background; the ones no longer needed go once a day.
 */
public final class CoverStore {
    private static final String TAG = "CoverStore";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "covers");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final Set<String> sQueued = Collections.synchronizedSet(new HashSet<>());

    private CoverStore() {
    }

    @Nullable
    public static File dir() {
        try {
            File d = new File(new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "ElectricEel"), "Cover");
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
            return d;
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    public static File file(String videoId) {
        File d = dir();
        return d != null && !TextUtils.isEmpty(videoId) ? new File(d, videoId + ".jpg") : null;
    }

    // the ids of the pictures there, read from the folder once (one listing instead of a look at the disk for each card: Home and the
    // History built hundreds of cards on the UI's thread)
    private static volatile Set<String> sHave;

    private static Set<String> have() {
        Set<String> have = sHave;
        if (have == null) {
            have = Collections.synchronizedSet(new HashSet<>());
            File d = dir();
            String[] names = d != null ? d.list() : null;
            if (names != null) {
                for (String n : names) {
                    if (n.endsWith(".jpg")) have.add(n.substring(0, n.length() - 4));
                }
            }
            sHave = have;
        }
        return have;
    }

    /** read the folder again (e.g. once pictures may be read: an app installed anew sees the ones before only then) */
    public static void reset() {
        sHave = null;
        warmUp();
    }

    /** the folder read in the background, before the first cards need it */
    public static void warmUp() {
        IO.execute(CoverStore::have);
    }

    /** the kept picture as a file:// link, or null */
    @Nullable
    public static String uri(String videoId) {
        if (TextUtils.isEmpty(videoId) || !have().contains(videoId)) return null;
        File f = file(videoId);
        return f != null ? Uri.fromFile(f).toString() : null;
    }

    /** the card's picture: the kept one, else the link (and it's kept for the next time) */
    public static String cardImage(String videoId, @Nullable String url) {
        String kept = uri(videoId);
        if (kept != null) return kept;
        ensure(videoId, url);
        return !TextUtils.isEmpty(url) && url.startsWith("http") ? url : "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
    }

    /** kept in the background, if it isn't yet (YouTube's picture of the video, or the link given) */
    public static void ensure(@Nullable String videoId, @Nullable String url) {
        if (TextUtils.isEmpty(videoId) || !sQueued.add(videoId)) return;
        IO.execute(() -> {
            try {
                File f = file(videoId);
                if (f == null) return;
                if (f.isFile() && f.length() > 0) {
                    have().add(videoId);
                    return;
                }
                String from = !TextUtils.isEmpty(url) && url.startsWith("http") ? url : "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
                download(from, f);
                if (!(f.isFile() && f.length() > 0) && !from.contains("i.ytimg.com/vi/" + videoId + "/mqdefault")) {
                    download("https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg", f);
                }
                if (f.isFile() && f.length() > 0) have().add(videoId);
            } catch (Throwable e) {
                Log.w(TAG, "cover " + videoId + ": " + e);
            } finally {
                sQueued.remove(videoId);
            }
        });
    }

    /** a picture made elsewhere (a frame of a saved video) kept as the cover */
    public static boolean put(String videoId, File picture) {
        File f = file(videoId);
        if (f == null || picture == null || !picture.isFile()) return false;
        if (f.isFile() && f.length() > 0) return true;
        try (InputStream in = new java.io.FileInputStream(picture); FileOutputStream out = new FileOutputStream(f)) {
            byte[] b = new byte[16 * 1024];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            have().add(videoId);
            return true;
        } catch (Throwable e) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            return false;
        }
    }

    private static void download(String url, File f) {
        File tmp = new File(f.getParentFile(), f.getName() + ".part");
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(15_000);
            c.setReadTimeout(15_000);
            if (c.getResponseCode() != 200) return;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] b = new byte[16 * 1024];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            if (tmp.length() > 0 && !tmp.renameTo(f)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** once a day: the pictures of videos no longer saved, in the History or on Home go (ours only: others can't be deleted) */
    public static void prune(Context context, Set<String> keep) {
        android.content.SharedPreferences p = context.getApplicationContext().getSharedPreferences("video_backups", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now - p.getLong("covers_pruned", 0) < 24L * 3600_000L) return;
        p.edit().putLong("covers_pruned", now).apply();
        Set<String> copy = new HashSet<>(keep);
        IO.execute(() -> {
            File d = dir();
            File[] files = d != null ? d.listFiles() : null;
            if (files == null) return;
            int gone = 0;
            for (File f : files) {
                String n = f.getName();
                String id = n.endsWith(".jpg") ? n.substring(0, n.length() - 4) : null;
                if (n.endsWith(".part") || (id != null && !copy.contains(id))) {
                    if (f.delete()) {
                        gone++;
                        if (id != null) have().remove(id);
                    }
                }
            }
            Log.i(TAG, "pruned " + gone + " of " + files.length);
        });
    }
}
