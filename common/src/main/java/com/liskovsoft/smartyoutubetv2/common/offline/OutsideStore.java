package com.liskovsoft.smartyoutubetv2.common.offline;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Environment;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Electric Eel (Oma & Opa): what must survive deleting the app (History, plays, titles, Home), kept outside it as a real picture: a
 * valid 1x1 PNG in Pictures/ElectricEel, the data in a text chunk of it. Android lets an app installed anew read pictures (with the
 * permission for them) but not other files it made before (seen in an emulator: a .json is refused, a file only named as a video too).
 * A file that belongs to the app before can't be written over: then a new one is made beside it; the newest is read.
 */
public final class OutsideStore {
    private static final String TAG = "OutsideStore";
    private static final String KEY = "ElectricEel";
    private static final String NAME = "ElectricEel-Daten";

    private OutsideStore() {
    }

    @Nullable
    private static File dir() {
        try {
            File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "ElectricEel");
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
            return d;
        } catch (Exception e) {
            return null;
        }
    }

    public static String permission() {
        return android.os.Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_IMAGES" : android.Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    public static boolean canRead(Context context) {
        return context.checkSelfPermission(permission()) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** the newest data kept outside; null when there's none (or it can't be read: see failed) */
    @Nullable
    public static JSONObject read(StringBuilder note) {
        File d = dir();
        File[] files = d != null ? d.listFiles() : null;
        JSONObject best = null;
        if (files == null) {
            note.append("no folder; ");
            return null;
        }
        for (File f : files) {
            if (!f.getName().startsWith(NAME) || !f.getName().endsWith(".png")) continue;
            try {
                JSONObject o = parse(readAll(f));
                note.append(f.getName()).append(" ok; ");
                if (o != null && (best == null || o.optLong("saved") > best.optLong("saved"))) best = o;
            } catch (Throwable e) {
                note.append(f.getName()).append(": ").append(e.getClass().getSimpleName()).append(' ').append(e.getMessage()).append("; ");
                sFailed = true;
            }
        }
        return best;
    }

    /** a file there couldn't be read at the last read (no permission yet): nothing must be written over it meanwhile */
    public static volatile boolean sFailed;

    public static void write(JSONObject data, StringBuilder note) {
        File d = dir();
        if (d == null) {
            note.append("no folder");
            return;
        }
        try {
            data.put("saved", System.currentTimeMillis());
            byte[] png = build(data.toString());
            File main = new File(d, NAME + ".png");
            if (tryWrite(main, png)) {
                note.append(main.getName()).append(" ok");
                return;
            }
            // the one there belongs to the app before (installed anew): one of our own beside it
            File own = new File(d, NAME + "-" + android.os.Process.myUid() + "-" + (System.currentTimeMillis() / 86_400_000L) + ".png");
            note.append(tryWrite(own, png) ? own.getName() + " ok" : "not written");
        } catch (Throwable e) {
            note.append(e.toString());
        }
    }

    private static boolean tryWrite(File f, byte[] data) {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
            return true;
        } catch (Throwable e) {
            Log.i(TAG, "write " + f.getName() + ": " + e.getMessage());
            return false;
        }
    }

    private static byte[] readAll(File f) throws java.io.IOException {
        byte[] b = new byte[(int) f.length()];
        try (FileInputStream in = new FileInputStream(f)) {
            int n = 0;
            while (n < b.length) {
                int r = in.read(b, n, b.length - n);
                if (r < 0) break;
                n += r;
            }
        }
        return b;
    }

    /** a 1x1 PNG with a tEXt chunk "ElectricEel" = base64(gzip(json)) after its header */
    private static byte[] build(String json) throws java.io.IOException {
        Bitmap bmp = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        bmp.eraseColor(0xFF101828);
        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, pngOut);
        bmp.recycle();
        byte[] png = pngOut.toByteArray();

        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(gz)) {
            z.write(json.getBytes("UTF-8"));
        }
        byte[] text = (KEY + "\0" + Base64.encodeToString(gz.toByteArray(), Base64.NO_WRAP)).getBytes("ISO-8859-1");

        // signature (8) + IHDR chunk (4 length + 4 type + 13 data + 4 crc = 25): the text chunk goes after it
        int at = 8 + 25;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(png, 0, at);
        writeInt(out, text.length);
        byte[] type = "tEXt".getBytes("ISO-8859-1");
        out.write(type);
        out.write(text);
        CRC32 crc = new CRC32();
        crc.update(type);
        crc.update(text);
        writeInt(out, (int) crc.getValue());
        out.write(png, at, png.length - at);
        return out.toByteArray();
    }

    @Nullable
    private static JSONObject parse(byte[] png) throws Exception {
        int p = 8;
        while (p + 8 <= png.length) {
            int len = ((png[p] & 0xFF) << 24) | ((png[p + 1] & 0xFF) << 16) | ((png[p + 2] & 0xFF) << 8) | (png[p + 3] & 0xFF);
            String type = new String(png, p + 4, 4, "ISO-8859-1");
            if ("tEXt".equals(type) && len > 0 && p + 8 + len <= png.length) {
                String t = new String(png, p + 8, len, "ISO-8859-1");
                if (t.startsWith(KEY + "\0")) {
                    byte[] gz = Base64.decode(t.substring(KEY.length() + 1), Base64.NO_WRAP);
                    ByteArrayOutputStream raw = new ByteArrayOutputStream();
                    try (GZIPInputStream z = new GZIPInputStream(new java.io.ByteArrayInputStream(gz))) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = z.read(buf)) > 0) raw.write(buf, 0, n);
                    }
                    return new JSONObject(raw.toString("UTF-8"));
                }
            }
            if ("IEND".equals(type)) break;
            p += 12 + len;
        }
        return null;
    }

    private static void writeInt(ByteArrayOutputStream out, int v) {
        out.write((v >>> 24) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write(v & 0xFF);
    }
}
