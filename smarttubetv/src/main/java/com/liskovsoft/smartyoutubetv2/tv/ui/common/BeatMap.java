package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Electric Eel (Oma & Opa): the beats and the loudness of a stretch of a piece's sound (for the dancer, see NeonDancer). Read from the
 * piece's own file (its sound decoded once, off the screen's thread); ported 1:1 from the preview page's analysis.
 */
public final class BeatMap {
    private static final String TAG = "BeatMap";
    public final double bpm;
    /** the beats, in ms of the file */
    public final double[] beats;
    public final int down;
    /** loudness 0..1 per 100 ms, from startMs */
    public final float[] en;
    public final long startMs;

    private BeatMap(double bpm, double[] beats, int down, float[] en, long startMs) {
        this.bpm = bpm;
        this.beats = beats;
        this.down = down;
        this.en = en;
        this.startMs = startMs;
    }

    /** {beat (counted from the bar's first), bpm} at a time of the file, or null */
    public double[] beatAt(long ms) {
        double[] B = beats;
        if (B.length == 0) return null;
        double per = 60000.0 / bpm;
        if (ms <= B[0]) return new double[] {-down + (ms - B[0]) / per, bpm};
        int lo = 0, hi = B.length - 1;
        if (ms >= B[hi]) return new double[] {hi - down + (ms - B[hi]) / per, bpm};
        while (hi - lo > 1) {
            int m = (lo + hi) >>> 1;
            if (B[m] <= ms) lo = m; else hi = m;
        }
        return new double[] {lo - down + (ms - B[lo]) / (B[hi] - B[lo]), bpm};
    }

    public float energyAt(long ms) {
        if (en.length == 0) return .2f;
        int i = (int) Math.max(0, Math.min(en.length - 1, (ms - startMs) / 100));
        return en[i];
    }

    // ------------------------------------------------------------------------------------------------------------ reading
    /** the sound of a file from fromMs, lenMs long, as mono samples; then analysed. null if it has no sound or can't be read */
    public static BeatMap read(String path, long fromMs, long lenMs) {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        try {
            ex.setDataSource(path);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (track < 0) return null;
            ex.selectTrack(track);
            ex.seekTo(Math.max(0, fromMs) * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            dec.configure(fmt, null, null, 0);
            dec.start();
            int sr = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int chans = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            int enc = AudioFormat.ENCODING_PCM_16BIT;
            long endUs = (fromMs + lenMs) * 1000;
            float[] mono = new float[(int) (sr * (lenMs / 1000.0 + 2))];
            int n = 0;
            long firstUs = -1;
            boolean inDone = false, outDone = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long deadline = System.currentTimeMillis() + 15_000;
            while (!outDone && System.currentTimeMillis() < deadline) {
                if (!inDone) {
                    int ii = dec.dequeueInputBuffer(5_000);
                    if (ii >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(ii);
                        int size = ib == null ? -1 : ex.readSampleData(ib, 0);
                        long ts = ex.getSampleTime();
                        if (size < 0 || ts > endUs) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            dec.queueInputBuffer(ii, 0, size, ts, 0);
                            ex.advance();
                        }
                    }
                }
                int oi = dec.dequeueOutputBuffer(info, 5_000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sr = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) chans = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey("pcm-encoding")) enc = of.getInteger("pcm-encoding");
                } else if (oi >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                    ByteBuffer ob = dec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0 && info.presentationTimeUs >= fromMs * 1000 - 50_000) {
                        if (firstUs < 0) firstUs = info.presentationTimeUs;
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ByteBuffer b = ob.slice().order(ByteOrder.nativeOrder());
                        if (enc == AudioFormat.ENCODING_PCM_FLOAT) {
                            int frames = info.size / 4 / chans;
                            for (int f = 0; f < frames && n < mono.length; f++) {
                                float s = 0;
                                for (int c = 0; c < chans; c++) s += b.getFloat((f * chans + c) * 4);
                                mono[n++] = s / chans;
                            }
                        } else {
                            int frames = info.size / 2 / chans;
                            for (int f = 0; f < frames && n < mono.length; f++) {
                                float s = 0;
                                for (int c = 0; c < chans; c++) s += b.getShort((f * chans + c) * 2);
                                mono[n++] = s / chans / 32768f;
                            }
                        }
                    }
                    dec.releaseOutputBuffer(oi, false);
                    if (n >= mono.length) outDone = true;
                }
            }
            if (n < sr * 3) return null;
            return analyze(mono, n, sr, firstUs < 0 ? fromMs : firstUs / 1000);
        } catch (Throwable e) {
            Log.w(TAG, "read " + path + ": " + e);
            return null;
        } finally {
            try {
                if (dec != null) {
                    dec.stop();
                    dec.release();
                }
            } catch (Throwable ignored) {
            }
            ex.release();
        }
    }

    // ------------------------------------------------------------------------------------------------------------ the analysis
    public static BeatMap analyze(float[] x, int n, int sr, long startMs) {
        int hop = Math.round(sr / 100f), nf = n / hop;
        double aL = 1 - Math.exp(-2 * Math.PI * 150 / sr), aH = 1 - Math.exp(-2 * Math.PI * 1500 / sr);
        float[] eL = new float[nf], eH = new float[nf], eA = new float[nf], aL2 = new float[nf];
        double lp = 0, lp2 = 0;
        for (int f = 0; f < nf; f++) {
            double sl = 0, sh = 0, sa = 0;
            for (int i = f * hop, e = i + hop; i < e; i++) {
                double v = x[i];
                lp += aL * (v - lp);
                lp2 += aH * (v - lp2);
                double hi = v - lp2;
                sl += lp * lp;
                sh += hi * hi;
                sa += v * v;
            }
            eL[f] = (float) Math.log(1e-9 + sl);
            aL2[f] = (float) Math.sqrt(sl / hop);
            eH[f] = (float) Math.log(1e-9 + sh);
            eA[f] = (float) (sa / hop);
        }
        float[] on = new float[nf], onL = new float[nf];
        for (int f = 2; f < nf; f++) {
            float l = Math.max(0, eL[f] - Math.max(eL[f - 1], eL[f - 2])), h = Math.max(0, eH[f] - Math.max(eH[f - 1], eH[f - 2]));
            onL[f] = l;
            on[f] = l + .6f * h;
        }
        float[] sm = new float[nf];
        for (int f = 1; f < nf - 1; f++) sm[f] = (on[f - 1] + 2 * on[f] + on[f + 1]) / 4;
        float[] det = new float[nf];
        double acc = 0;
        for (int f = 0; f < nf; f++) {
            acc += sm[f] - (f >= 40 ? sm[f - 40] : 0);
            det[f] = (float) Math.max(0, sm[f] - acc / Math.min(f + 1, 40));
        }
        // tempo: from the low end mostly (the kick says where the beat is; a loud attack counts more than a soft one), the period the
        // onsets repeat at best over 1–4 periods, 54–240 BPM; then into 85–200, a slow reading doubled when the kick is as regular there
        float[] kl = new float[nf];
        for (int f = 2; f < nf; f++) kl[f] = Math.max(0, aL2[f] - Math.max(aL2[f - 1], aL2[f - 2]));
        float km = 1e-9f;
        for (int f = 0; f < nf; f++) km = Math.max(km, kl[f]);
        float[] sl = new float[nf];
        for (int f = 1; f < nf - 1; f++) sl[f] = (kl[f - 1] + 2 * kl[f] + kl[f + 1]) / 4 / km * 4 + .08f * sm[f];
        final float[] dk = new float[nf];
        double a2 = 0;
        for (int f = 0; f < nf; f++) {
            a2 += sl[f] - (f >= 40 ? sl[f - 40] : 0);
            dk[f] = (float) Math.max(0, sl[f] - a2 / Math.min(f + 1, 40));
        }
        final Map<Integer, Double> acs = new HashMap<>();
        final int nff = nf;
        java.util.function.IntToDoubleFunction A = l -> {
            Double c = acs.get(l);
            if (c != null) return c;
            double s = 0;
            for (int f = l; f < nff; f++) s += dk[f] * dk[f - l];
            acs.put(l, s);
            return s;
        };
        double best = -1;
        int bl = 50;
        Map<Integer, Double> sc = new HashMap<>();
        for (int l = 25; l <= 110; l++) {
            double cb = A.applyAsDouble(l) + .5 * A.applyAsDouble(2 * l) + .33 * A.applyAsDouble(3 * l) + .25 * A.applyAsDouble(4 * l);
            double pr = Math.exp(-.5 * Math.pow(Math.log(6000.0 / l / 120) / Math.log(2) / 1.1, 2));
            double v = cb * pr;
            sc.put(l, v);
            if (v > best) {
                best = v;
                bl = l;
            }
        }
        double y0 = sc.containsKey(bl - 1) ? sc.get(bl - 1) : best, y2 = sc.containsKey(bl + 1) ? sc.get(bl + 1) : best, den = y0 - 2 * best + y2;
        double lag = bl + (den < 0 ? .5 * (y0 - y2) / den : 0);
        while (6000 / lag < 60) lag /= 2;
        while (6000 / lag >= 200) lag *= 2;
        if (6000 / lag < 105) {
            int h = (int) Math.round(lag / 2);
            double r = Math.max(A.applyAsDouble(h - 1), Math.max(A.applyAsDouble(h), A.applyAsDouble(h + 1))) / Math.max(1e-9, A.applyAsDouble((int) Math.round(lag)));
            if (r > .8) lag /= 2;
        }
        // a calm song (few strong attacks a second) read at 110+ is most likely at half that (a ballad's eighths are not its beat)
        {
            float dm0 = 1e-9f;
            int c = 0;
            for (int f = 0; f < nf; f++) dm0 = Math.max(dm0, det[f]);
            for (int f = 1; f < nf - 1; f++) if (det[f] > dm0 * .25f && det[f] >= det[f - 1] && det[f] > det[f + 1]) c++;
            if (6000 / lag >= 110 && c / (nf / 100.0) < 2.45 && 6000 / (lag * 2) >= 55) lag *= 2;
        }
        // the beats: stepped by the tempo, each nudged onto the strongest onset nearby
        double ph = 0, pb = -1;
        for (double p = 0; p < lag; p += .25) {
            double s = 0;
            for (double t = p; t < Math.min(nf, 1500); t += lag) s += at(det, t);
            if (s > pb) {
                pb = s;
                ph = p;
            }
        }
        List<Double> beats = new ArrayList<>();
        double t = ph;
        while (t < nf) {
            double bt = t, bs = at(det, t) * 1.15, r = lag * .08;
            for (double q = t - r; q <= t + r; q += .5) {
                double s = at(det, q);
                if (s > bs) {
                    bs = s;
                    bt = q;
                }
            }
            double tt = t + (bt - t) * .5;
            beats.add(tt * 10 + startMs);
            t = tt + lag;
        }
        int db = 0;
        double dbs = -1;
        for (int b = 0; b < 4; b++) {
            double s = 0;
            for (int i = b; i < beats.size(); i += 4) {
                int fi = (int) Math.round((beats.get(i) - startMs) / 10);
                if (fi >= 0 && fi < nf) s += onL[fi];
            }
            if (s > dbs) {
                dbs = s;
                db = b;
            }
        }
        // energy per 100 ms: loudness against the song's own loud parts and against full scale, how busy the beat is, a little tempo
        int ne = (nf + 9) / 10;
        float[] en = new float[ne], dbv = new float[ne];
        for (int i = 0; i < ne; i++) {
            double s = 0;
            int c = 0;
            for (int f = i * 10; f < Math.min(nf, i * 10 + 10); f++) {
                s += eA[f];
                c++;
            }
            dbv[i] = (float) (10 * Math.log10(1e-10 + s / Math.max(1, c)));
        }
        float[] sorted = dbv.clone();
        Arrays.sort(sorted);
        float p90 = sorted.length > 0 ? sorted[(int) (sorted.length * .9)] : -20;
        double bpm = 6000 / lag, tf = Math.max(0, Math.min(1, (bpm - 88) / 40));
        float[] busy = new float[ne];
        float dm = 1e-9f;
        for (int f = 0; f < nf; f++) dm = Math.max(dm, det[f]);
        for (int i = 0; i < ne; i++) {
            int c = 0;
            for (int f = Math.max(1, i * 10 - 150); f < Math.min(nf - 1, i * 10 + 150); f++)
                if (det[f] > dm * .25f && det[f] >= det[f - 1] && det[f] > det[f + 1]) c++;
            busy[i] = Math.min(1, c / 3f / 6f);
        }
        double sml = ne > 0 ? dbv[0] : -30;
        for (int i = 0; i < ne; i++) {
            sml += (dbv[i] - sml) * .08;
            double rel = Math.max(0, Math.min(1, (sml - (p90 - 16)) / 16)), abs = Math.max(0, Math.min(1, (sml + 30) / 16));
            en[i] = (float) Math.min(1, .12 + .42 * rel + .38 * abs + .08 * tf + .15 * busy[i]);
        }
        double[] B = new double[beats.size()];
        for (int i = 0; i < B.length; i++) B[i] = beats.get(i);
        return new BeatMap(bpm, B, db, en, startMs);
    }

    private static double at(float[] det, double t) {
        int i = (int) Math.floor(t);
        return i < 0 || i >= det.length - 1 ? 0 : det[i] + (det[i + 1] - det[i]) * (t - i);
    }
}
