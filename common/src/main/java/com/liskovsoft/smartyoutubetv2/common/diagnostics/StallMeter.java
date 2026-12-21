package com.liskovsoft.smartyoutubetv2.common.diagnostics;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Printer;
import android.view.FrameMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Electric Eel (Oma & Opa): the stutters measured where they happen, for a test run. On (Settings, "Leistungsanzeige an/aus", or
 * "adb shell setprop debug.ee.stall 1"), every screen shows in its corner what held the screen up: each frame that took longer than
 * 25 ms with what took it (building the cards and laying them out, drawing, animations, the remote's key, or the main thread busy
 * with something else before the frame could start), and each message on the main thread that ran 40 ms or more (which one).
 * Written to the log too (tag StallMeter), for a run in the emulator.
 */
public final class StallMeter {
    private static final String TAG = "StallMeter";
    private static final long FRAME_MS = 25;
    private static final long MESSAGE_MS = 40;
    private static final long KEEP_MS = 30_000;

    private static final Object LOCK = new Object();
    private static final ArrayDeque<long[]> sJanks = new ArrayDeque<>();      // {at, totalMs}
    private static final ArrayDeque<String> sLines = new ArrayDeque<>();
    private static String sWorst;
    private static long sWorstMs;
    private static long sWorstAt;
    private static String sScreen = "";

    @Nullable private static HandlerThread sThread;
    @Nullable private static Activity sActivity;
    @Nullable private static Window.OnFrameMetricsAvailableListener sListener;
    @Nullable private static TextView sView;
    private static final Handler sUi = new Handler(Looper.getMainLooper());

    private StallMeter() {
    }

    public static boolean isOn(Context context) {
        if ("1".equals(sysProp("debug.ee.stall"))) return true;
        return context.getApplicationContext().getSharedPreferences("stall_meter", Context.MODE_PRIVATE).getBoolean("on", false);
    }

    /** @return on now */
    public static boolean toggle(Context context) {
        boolean on = !isOn(context);
        context.getApplicationContext().getSharedPreferences("stall_meter", Context.MODE_PRIVATE).edit().putBoolean("on", on).apply();
        return on;
    }

    private static String sysProp(String key) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            return (String) c.getMethod("get", String.class).invoke(null, key);
        } catch (Throwable e) {
            return null;
        }
    }

    /** a screen in front (its onResume) */
    public static void onResume(Activity activity) {
        if (Build.VERSION.SDK_INT < 24 || !isOn(activity)) {
            return;
        }
        detach();
        sActivity = activity;
        sScreen = activity.getClass().getSimpleName().replace("Activity", "");
        if (sThread == null) {
            sThread = new HandlerThread("stall-meter");
            sThread.start();
        }
        sListener = (window, metrics, dropCount) -> onFrame(new FrameMetrics(metrics));
        try {
            activity.getWindow().addOnFrameMetricsAvailableListener(sListener, new Handler(sThread.getLooper()));
        } catch (Throwable e) {
            Log.w(TAG, "frame metrics: " + e);
        }
        Looper.getMainLooper().setMessageLogging(PRINTER);
        // the corner
        View content = activity.findViewById(android.R.id.content);
        if (content instanceof FrameLayout) {
            TextView t = new TextView(activity);
            t.setTextSize(11);
            t.setTextColor(0xFFFFFFFF);
            t.setBackgroundColor(0xB0000000);
            float d = activity.getResources().getDisplayMetrics().density;
            t.setPadding((int) (8 * d), (int) (4 * d), (int) (8 * d), (int) (4 * d));
            t.setFocusable(false);
            t.setClickable(false);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.START);
            lp.leftMargin = (int) (8 * d);
            lp.bottomMargin = (int) (8 * d);
            ((FrameLayout) content).addView(t, lp);
            sView = t;
            sUi.removeCallbacks(TICK);
            sUi.post(TICK);
        }
    }

    public static void onPause(Activity activity) {
        if (activity == sActivity) {
            detach();
        }
    }

    private static void detach() {
        sUi.removeCallbacks(TICK);
        if (sActivity != null && sListener != null && Build.VERSION.SDK_INT >= 24) {
            try {
                sActivity.getWindow().removeOnFrameMetricsAvailableListener(sListener);
            } catch (Throwable ignored) {
            }
        }
        if (sView != null && sView.getParent() instanceof ViewGroup) {
            ((ViewGroup) sView.getParent()).removeView(sView);
        }
        sView = null;
        sListener = null;
        sActivity = null;
    }

    // ------------------------------------------------------------------------------------------------------------ the frames

    private static void onFrame(FrameMetrics m) {
        if (Build.VERSION.SDK_INT < 24) return;
        long total = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000;
        if (total < FRAME_MS) return;
        long delay = m.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION) / 1_000_000;
        long input = m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) / 1_000_000;
        long anim = m.getMetric(FrameMetrics.ANIMATION_DURATION) / 1_000_000;
        long layout = m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / 1_000_000;
        long draw = m.getMetric(FrameMetrics.DRAW_DURATION) / 1_000_000;
        long gpu = (m.getMetric(FrameMetrics.SYNC_DURATION) + m.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION)
                + m.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)) / 1_000_000;
        String[] names = {"vorher belegt", "Taste", "Animation", "Karten bauen/Layout", "Zeichnen", "Grafik"};
        long[] parts = {delay, input, anim, layout, draw, gpu};
        int big = 0;
        for (int i = 1; i < parts.length; i++) if (parts[i] > parts[big]) big = i;
        String line = String.format(Locale.ROOT, "%s: Bild %d ms, meist %s %d ms (Layout %d, Zeichnen %d, Anim %d, Taste %d, vorher %d, Grafik %d)",
                sScreen, total, names[big], parts[big], layout, draw, anim, input, delay, gpu);
        Log.i(TAG, line);
        add(total, line);
    }

    private static void add(long ms, String line) {
        long now = SystemClock.uptimeMillis();
        synchronized (LOCK) {
            sJanks.addLast(new long[] {now, ms});
            sLines.addFirst(line);
            while (sLines.size() > 4) sLines.removeLast();
            if (ms > sWorstMs || now - sWorstAt > KEEP_MS) {
                sWorstMs = ms;
                sWorst = line;
                sWorstAt = now;
            }
        }
    }

    // ------------------------------------------------------------------------------------------- the main thread's messages

    private static long sMsgStart;
    private static String sMsg;
    private static final Printer PRINTER = x -> {
        if (x.startsWith(">>>>>")) {
            sMsgStart = SystemClock.uptimeMillis();
            sMsg = x;
        } else if (x.startsWith("<<<<<") && sMsg != null) {
            long ms = SystemClock.uptimeMillis() - sMsgStart;
            if (ms >= MESSAGE_MS && !sMsg.contains("Choreographer")) {
                String line = String.format(Locale.ROOT, "%s: Hauptthread %d ms in %s", sScreen, ms, shortMessage(sMsg));
                Log.i(TAG, line);
                add(ms, line);
            }
            sMsg = null;
        }
    };

    /** ">>>>> Dispatching to Handler (a.b.C) {x} a.b.D$E@12: 0" → "C / D$E" */
    private static String shortMessage(String s) {
        String handler = "", cb = "";
        int a = s.indexOf('('), b = s.indexOf(')');
        if (a >= 0 && b > a) handler = s.substring(a + 1, b);
        int c = s.indexOf("} ");
        if (c >= 0) {
            cb = s.substring(c + 2);
            int at = cb.indexOf('@');
            if (at > 0) cb = cb.substring(0, at);
            int colon = cb.lastIndexOf(':');
            if (colon > 0 && at < 0) cb = cb.substring(0, colon);
        }
        return last(handler) + " / " + last(cb.trim());
    }

    private static String last(String cls) {
        int dot = cls.lastIndexOf('.');
        return dot >= 0 ? cls.substring(dot + 1) : cls;
    }

    // ------------------------------------------------------------------------------------------------------------ the corner

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            TextView v = sView;
            if (v == null) return;
            // (set again now and then: another part of the app sets its own printer for a while, then none)
            Looper.getMainLooper().setMessageLogging(PRINTER);
            long now = SystemClock.uptimeMillis();
            StringBuilder b = new StringBuilder();
            synchronized (LOCK) {
                while (!sJanks.isEmpty() && now - sJanks.peekFirst()[0] > KEEP_MS) sJanks.removeFirst();
                int n = sJanks.size();
                long sum = 0;
                for (long[] j : sJanks) sum += j[1];
                b.append("Ruckler (letzte 30 s): ").append(n).append(n > 0 ? ", zusammen " + sum + " ms" : "");
                if (sWorst != null && now - sWorstAt <= KEEP_MS) b.append("\nSchlimmster: ").append(sWorst);
                List<String> lines = new ArrayList<>(sLines);
                for (String l : lines) b.append("\n· ").append(l);
            }
            v.setText(b);
            sUi.postDelayed(this, 500);
        }
    };
}
