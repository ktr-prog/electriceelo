package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Electric Eel (Oma & Opa): the dancer at the bottom right of the start screen, a figure drawn here (no pictures), dancing to the piece
 * behind (its beats and loudness from BeatMap, the piece's place from BackdropClips). Ported 1:1 from the preview page: the same
 * moves, springs, body, ponytail, glove trail and notes.
 *
 * Units: her height is about 1, y upwards, the floor at 0, her middle at x 0.
 */
public class NeonDancer extends View {
    // ------------------------------------------------------------------------------------------------------------ the moves
    // channels: hips' place and dip, lean, chest shift, head tilt, arms (shoulder angle, elbow bend), feet (out, lift), shrugs, hip tilt
    private static final String[] NAMES = {"px", "dip", "lean", "chx", "head", "aL", "eL", "aR", "eR", "flx", "fly", "frx", "fry", "shL", "shR", "hip"};
    private static final int N = 16;
    private static final float[] D = {0, 0, 0, 0, 0, .22f, .35f, .22f, .35f, 0, 0, 0, 0, 0, 0, 0};
    private static final Map<String, Integer> CH = new HashMap<>();

    static {
        for (int i = 0; i < N; i++) CH.put(NAMES[i], i);
    }

    /** a pose from "name value name value …" (later names win) */
    private static float[] P(String spec) {
        float[] p = D.clone();
        String[] t = spec.trim().split("\\s+");
        for (int i = 0; i + 1 < t.length; i += 2) p[CH.get(t[i])] = Float.parseFloat(t[i + 1]);
        return p;
    }

    private static float[] mir(float[] p) {
        float[] q = p.clone();
        q[0] = -p[0]; q[2] = -p[2]; q[3] = -p[3]; q[4] = -p[4]; q[15] = -p[15];
        q[5] = p[7]; q[6] = p[8]; q[7] = p[5]; q[8] = p[6];
        q[9] = p[11]; q[10] = p[12]; q[11] = p[9]; q[12] = p[10];
        q[13] = p[14]; q[14] = p[13];
        return q;
    }

    private static final class Move {
        final String name;
        final float len;
        final float[] times;
        final float[][] poses;
        boolean fixedArms, round;

        Move(String name, float len, Object... keys) {
            this.name = name;
            this.len = len;
            int n = keys.length / 2;
            times = new float[n];
            poses = new float[n][];
            for (int i = 0; i < n; i++) {
                times[i] = ((Number) keys[2 * i]).floatValue();
                poses[i] = (float[]) keys[2 * i + 1];
            }
        }
    }

    private static final String HIP = " aL .65 eL -1.9 ", BH = " aL 2.35 eL 2.25 aR 2.35 eR 2.25 ";
    private static final List<Move> MOVES = new ArrayList<>();
    private static final Move IDLE;

    static {
        float[] a, b, c, k;
        a = P("aL 2.7 eL .35 aR 2.95 eR .25 lean .13 px -.035 hip .05 head .1");
        b = P("aL 2.85 eL .3 aR 2.85 eR .3 dip .015");
        MOVES.add(new Move("Arme oben wiegen", 4, 0, a, 1, b, 2, mir(a), 3, b));
        a = P("aR 2.95 eR .1 aL .9 eL 1.9 fly .09 flx -.03 px .03 lean -.04 hip -.05");
        b = P("aR .9 eR 1.9 aL .9 eL 1.9 dip .02");
        MOVES.add(new Move("Faust hoch", 4, 0, a, 1, b, 2, mir(a), 3, b));
        a = P("aL .75 eL 1.5 aR .75 eR 1.5 shL .035 shR -.01 chx -.02 lean -.03 px -.015");
        MOVES.add(new Move("Schulter-Shimmy", 2, 0, a, .5, mir(a), 1, a, 1.5, mir(a)));
        c = P("aL 3.05 eL .75 aR 3.05 eR .75 flx -.03 frx -.03 dip .01");
        k = P("aL 2.1 eL 0 aR 2.1 eR 0 frx .13 fry .12 px -.03 lean -.08 hip .06");
        MOVES.add(new Move("Klatschen & Kick", 4, 0, c, 1, k, 2, c, 3, mir(k)));
        a = P("aL 1.75 eL 2.45 aR 1.75 eR 2.45 chx -.035 head .1 px .02 hip -.03");
        MOVES.add(new Move("Vogue-Rahmen", 4, 0, a, 1, mir(a), 2, a, 3, P("aL 2.4 eL .4 aR 2.4 eR .4 dip .015")));
        MOVES.add(new Move("Arme rollen", 2, 0, P("aL .6 eL -1.5 aR .6 eR -2.3 px -.02 lean -.03"), .5, P("aL .75 eL -2 aR .45 eR -1.8"),
                1, P("aL .6 eL -2.3 aR .6 eR -1.5 px .02 lean .03"), 1.5, P("aL .45 eL -1.8 aR .75 eR -2")));
        MOVES.add(new Move("Body Roll", 2, 0, P("chx .04 lean .06 px -.02 head -.08" + HIP + "aR 1.05 eR -2.15"),
                .5, P("chx .01 px .03 dip .025" + HIP + "aR .85 eR -2.05"),
                1, P("chx -.03 lean -.05 px .04 hip -.1 dip .035 head .06" + HIP + "aR .62 eR -1.9"),
                1.5, P("dip .01" + HIP + "aR .9 eR -2.1")));
        a = P("aL .3 eL .25 aR .3 eR .25 shL .04 shR -.01 chx -.025 px -.02 hip .05 dip .02");
        b = P("aL .3 eL .25 aR .3 eR .25 dip .01");
        MOVES.add(new Move("Schultern rollen", 2, 0, a, .5, b, 1, mir(a), 1.5, b));
        // the hip circle: eight points on a circle, the hands kept behind the head, no landing on each point
        Object[] kc = new Object[16];
        for (int i = 0; i < 8; i++) {
            double th = i / 8.0 * 2 * Math.PI;
            float co = (float) Math.cos(th), si = (float) Math.sin(th);
            kc[2 * i] = i / 4f;
            kc[2 * i + 1] = P(BH + "px " + .06f * co + " hip " + -.1f * co + " dip " + (.02f + .018f * si) + " head " + -.07f * co + " chx " + -.012f * co);
        }
        Move circle = new Move("Hüftkreis", 2, kc);
        circle.fixedArms = true;
        circle.round = true;
        MOVES.add(circle);
        float[] kiss = P("aR 2.0 eR 2.3" + HIP + "head .08 px -.02");
        MOVES.add(new Move("Kuss werfen", 4, 0, kiss, 1, P("aR 2.2 eR .05" + HIP + "head -.06 lean -.06 px .04 hip -.08"),
                2, kiss, 3, P("aR 1.6 eR .1" + HIP + "px .04 hip -.08 dip .025")));
        a = P("aR 1.4 eR .15" + HIP + "px .03 hip -.06 head .06");
        b = P("aR 1.4 eR 1.4" + HIP + "px .01 dip .02");
        MOVES.add(new Move("Lockruf", 2, 0, a, .5, b, 1, a, 1.5, b));
        IDLE = new Move("Wippen", 4, 0, P("px -.02 hip .03 aL .18 eL .3 aR .28 eR .45 head .04"),
                2, P("px .02 hip -.03 aL .28 eL .45 aR .18 eR .3 head -.04"));
    }

    private static void evalMove(Move m, float t, float snap, boolean mirror, float[] out) {
        t = ((t % m.len) + m.len) % m.len;
        int n = m.times.length, i = 0;
        for (int j = 0; j < n; j++) if (m.times[j] <= t) i = j;
        float t1 = m.times[i], t2 = i + 1 < n ? m.times[i + 1] : m.times[0] + m.len;
        float u = (t - t1) / (t2 - t1);
        float sm = u * u * (3 - 2 * u), eo = 1 - (1 - u) * (1 - u) * (1 - u);
        u = sm + (eo - sm) * snap;
        float[] p0 = key(m, i - 1, mirror), p1 = key(m, i, mirror), p2 = key(m, i + 1, mirror), p3 = key(m, i + 2, mirror);
        float u2 = u * u, u3 = u2 * u;
        for (int c = 0; c < N; c++)
            out[c] = .5f * (2 * p1[c] + (-p0[c] + p2[c]) * u + (2 * p0[c] - 5 * p1[c] + 4 * p2[c] - p3[c]) * u2 + (-p0[c] + 3 * p1[c] - 3 * p2[c] + p3[c]) * u3);
    }

    private static float[] key(Move m, int k, boolean mirror) {
        int n = m.times.length;
        float[] p = m.poses[((k % n) + n) % n];
        return mirror ? mir(p) : p;
    }

    // spring speeds per channel (natural frequency, 1/s)
    private static final float[] W = {20, 30, 13, 17, 9, 17, 17, 17, 17, 26, 30, 26, 30, 24, 24, 16};
    /** what the view shows of her: from her hips to above her head (her height is 1) */
    public static final float VIEW_CUT = .38f, VIEW_TOP = 1.35f;
    private static final float STANCE = .085f, HIP_H = .475f, HIPW = .072f, TORSO = .29f, SHW = .105f, UA = .15f, FA = .135f, TH = .23f, SH = .225f, ANK = .035f;

    // ------------------------------------------------------------------------------------------------------------ her state
    private final Random mRandom = new Random();
    private final float[] x = D.clone(), v = new float[N];
    private double beat, cb;
    private float bpm = 104, E = .25f, pres, g, t;
    private Move move = IDLE, prev;
    private boolean mirrored, pmirrored;
    private long phrase = -1, lastBeat;
    private final LinkedList<Move> recent = new LinkedList<>();
    private final float[][] hairP = new float[8][2], hairO = new float[8][2];
    private boolean hairInit;
    private final LinkedList<float[]> trail = new LinkedList<>();
    private final List<float[]> notes = new ArrayList<>();      // x, y, vx, vy, t, life, kind, hue, phase

    // the joints (filled by skeleton)
    private final float[] Pv = new float[2], HL = new float[2], HR = new float[2], C = new float[2], SL = new float[2], SR = new float[2],
            NECK = new float[2], HC = new float[2], BUN = new float[2], EL = new float[2], WL = new float[2], HDL = new float[2],
            ER = new float[2], WR = new float[2], HDR = new float[2], KL = new float[2], AL = new float[2], KR = new float[2], AR = new float[2];
    private float jLean, jHip, jChx, jHl;
    private boolean mHasPose;

    // ------------------------------------------------------------------------------------------------------------ the music
    private BeatMap mMap;
    private long mPosMs, mPosAt;
    private boolean mPlaying;
    private float mPresence;

    public NeonDancer(Context context) {
        super(context);
        setFocusable(false);
    }

    /** the beats of the piece behind (null: none, she just sways) */
    public void setMap(BeatMap map) {
        mMap = map;
    }

    /** where the piece is (asked of its player now and then; in between it's counted on) */
    public void setPosition(long ms, boolean playing) {
        mPosMs = ms;
        mPosAt = SystemClock.uptimeMillis();
        mPlaying = playing;
    }

    /** how much of the piece's sound is up (0..1): the dance follows it in and out */
    public void setPresence(float k) {
        mPresence = Math.max(0f, Math.min(1f, k));
    }

    private Move[] pick() {
        if (pres < .15f) return new Move[] {IDLE};
        List<Move> c = new ArrayList<>();
        for (Move m : MOVES) if (!recent.contains(m)) c.add(m);
        if (c.isEmpty()) c = MOVES;
        Move m = c.get(mRandom.nextInt(c.size()));
        recent.add(m);
        if (recent.size() > 3) recent.removeFirst();
        return new Move[] {m};
    }

    private final float[] ta = new float[N], tb = new float[N], T = new float[N];

    private void update(float dt) {
        t += dt;
        // the music now
        double syncBeat = Double.NaN;
        float syncBpm = 0, energy = .2f, p = 0f;
        BeatMap map = mMap;
        if (map != null && mPresence > 0f) {
            long ms = mPosMs + (mPlaying ? SystemClock.uptimeMillis() - mPosAt : 0);
            double[] s = map.beatAt(ms);
            if (s != null) {
                syncBeat = s[0];
                syncBpm = (float) s[1];
                p = Math.min(1f, mPresence * 1.5f);
                energy = map.energyAt(ms);
            }
        }
        pres += (p - pres) * Math.min(1, dt * 2);
        E += (energy * pres - E) * Math.min(1, dt * .8f);
        // the beat clock: runs on by itself, gently pulled onto the song's beats
        double b0 = beat;
        beat += dt * bpm / 60;
        if (!Double.isNaN(syncBeat)) {
            double e = syncBeat - beat;
            e -= 4 * Math.round(e / 4);
            beat += e * Math.min(1, dt * (Math.abs(e) > .5 ? 4 : 2.2));
            bpm += (syncBpm - bpm) * Math.min(1, dt * 1.5f);
        }
        double db = Math.max(0, beat - b0);
        boolean half = bpm > 200;
        cb += db * (half ? .5 : 1);
        long ph = (long) Math.floor(cb / 8);
        if (ph != phrase) {
            prev = move;
            pmirrored = mirrored;
            move = pick()[0];
            mirrored = move != IDLE && mRandom.nextBoolean();
            phrase = ph;
        }
        float local = (float) (cb - ph * 8);
        float snap = move.round ? 0 : .2f + .55f * E;
        evalMove(move, local, snap, mirrored, ta);
        if (prev != null && local < 1.2f) {
            evalMove(prev, local + 8, snap, pmirrored, tb);
            float w = Math.min(1, local / 1.2f);
            w = w * w * (3 - 2 * w);
            for (int c = 0; c < N; c++) ta[c] = tb[c] + (ta[c] - tb[c]) * w;
        }
        float amp = (.74f + .42f * E) * (.45f + .55f * pres);
        float fr = (float) (beat - Math.floor(beat));
        g = (float) Math.pow(.5 + .5 * Math.cos(2 * Math.PI * fr), 1.6);
        for (int c = 0; c < N; c++) T[c] = D[c] + (ta[c] - D[c]) * (c >= 5 && c <= 8 && move.fixedArms ? 1 : amp);
        T[1] += (.008f + .03f * E) * g * (.3f + .7f * pres);
        T[13] += .006f * g;
        T[14] += .006f * g;
        T[4] += .03f * (float) Math.sin(t * 1.3);
        T[5] += .02f * (float) Math.sin(t * 1.7);
        T[7] += .02f * (float) Math.sin(t * 1.5 + 1);
        // springs: everything follows with a little weight (no hard cuts)
        int steps = Math.max(1, (int) Math.ceil(dt * 240));
        float h = dt / steps, sp = Math.max(1, bpm / 120);
        for (int s = 0; s < steps; s++)
            for (int c = 0; c < N; c++) {
                float w = W[c] * sp;
                v[c] += (w * w * (T[c] - x[c]) - 2 * .72f * w * v[c]) * h;
                x[c] += v[c] * h;
            }
        skeleton(dt);
        // notes float out beside her head on the beats while the music plays
        long bi = (long) Math.floor(beat);
        if (bi != lastBeat) {
            lastBeat = bi;
            if (pres > .5f && mRandom.nextFloat() < .55f) {
                float side = mRandom.nextBoolean() ? -1 : 1;
                notes.add(new float[] {HC[0] + side * .1f, HC[1] + .02f, side * (.12f + mRandom.nextFloat() * .08f), .14f + mRandom.nextFloat() * .05f,
                        0, 2.2f, mRandom.nextFloat() < .4f ? 2 : 1, mRandom.nextFloat() * 360, mRandom.nextFloat() * 6});
            }
        }
        for (int i = notes.size() - 1; i >= 0; i--) {
            float[] n = notes.get(i);
            n[4] += dt;
            n[0] += (n[2] + .03f * (float) Math.sin(n[4] * 4 + n[8])) * dt;
            n[1] += n[3] * dt;
            n[2] *= 1 - dt * .4f;
            if (n[4] >= n[5]) notes.remove(i);
        }
    }

    private static void rot(float x, float y, float t, float[] out) {
        float c = (float) Math.cos(t), s = (float) Math.sin(t);
        out[0] = x * c + y * s;
        out[1] = -x * s + y * c;
    }

    private final float[] r = new float[2];

    private void tf(float a, float b, float[] out) {
        rot(a, b, jLean, r);
        out[0] = Pv[0] + r[0];
        out[1] = Pv[1] + r[1];
    }

    private void hf(float a, float b, float[] out) {
        rot(a, b, jHip, r);
        out[0] = Pv[0] + r[0];
        out[1] = Pv[1] + r[1];
    }

    private void arm(float[] S, float s, float a, float e, float[] E, float[] Wr, float[] Hd) {
        float[] d1 = new float[2], d2 = new float[2];
        rot(s * (float) Math.sin(a), -(float) Math.cos(a), jLean, d1);
        E[0] = S[0] + UA * d1[0];
        E[1] = S[1] + UA * d1[1];
        rot(s * (float) Math.sin(a + e), -(float) Math.cos(a + e), jLean, d2);
        Wr[0] = E[0] + FA * d2[0];
        Wr[1] = E[1] + FA * d2[1];
        Hd[0] = Wr[0] + .022f * d2[0];
        Hd[1] = Wr[1] + .022f * d2[1];
    }

    private static void leg(float[] H, float[] A, float s, float[] K) {
        float dx = A[0] - H[0], dy = A[1] - H[1], d = (float) Math.hypot(dx, dy);
        float mx = TH + SH - .002f;
        if (d > mx) {
            A[0] = H[0] + dx / d * mx;
            A[1] = H[1] + dy / d * mx;
            dx = A[0] - H[0];
            dy = A[1] - H[1];
            d = mx;
        }
        float ca = Math.max(-1, Math.min(1, (TH * TH + d * d - SH * SH) / (2 * TH * d)));
        double an = Math.acos(ca), bs = Math.atan2(dy, dx);
        float k1x = H[0] + TH * (float) Math.cos(bs + an), k1y = H[1] + TH * (float) Math.sin(bs + an);
        float k2x = H[0] + TH * (float) Math.cos(bs - an), k2y = H[1] + TH * (float) Math.sin(bs - an);
        float kx, ky;
        if (s * k1x > s * k2x) {
            kx = k1x;
            ky = k1y;
        } else {
            kx = k2x;
            ky = k2y;
        }
        float tt = ((kx - H[0]) * dx + (ky - H[1]) * dy) / (d * d), prx = H[0] + dx * tt, pry = H[1] + dy * tt;
        K[0] = prx + (kx - prx) * .6f;
        K[1] = pry + (ky - pry) * .6f;
    }

    private void skeleton(float dt) {
        float px = x[0], dip = x[1];
        jLean = x[2];
        jChx = x[3];
        jHip = x[15];
        Pv[0] = px;
        Pv[1] = HIP_H - dip;
        hf(-HIPW, 0, HL);
        hf(HIPW, 0, HR);
        tf(jChx, TORSO, C);
        tf(jChx - SHW, TORSO + x[13], SL);
        tf(jChx + SHW, TORSO + x[14], SR);
        jHl = jLean * 1.3f + x[4];
        rot(0, .05f, jHl, r);
        NECK[0] = C[0] + r[0];
        NECK[1] = C[1] + r[1];
        rot(0, .03f + .075f - .004f * g, jHl, r);
        HC[0] = C[0] + r[0];
        HC[1] = C[1] + r[1];
        arm(SL, -1, x[5], x[6], EL, WL, HDL);
        arm(SR, 1, x[7], x[8], ER, WR, HDR);
        AL[0] = -(STANCE + x[9]);
        AL[1] = ANK + Math.max(0, x[10]) + Math.min(.05f, Math.abs(v[9]) * .06f);
        AR[0] = STANCE + x[11];
        AR[1] = ANK + Math.max(0, x[12]) + Math.min(.05f, Math.abs(v[11]) * .06f);
        leg(HL, AL, -1, KL);
        leg(HR, AR, 1, KR);
        rot(.05f, .07f, jHl, r);
        BUN[0] = HC[0] + r[0];
        BUN[1] = HC[1] + r[1];
        // the ponytail: a little chain that swings with her
        if (!hairInit) {
            for (int i = 0; i < 8; i++) {
                hairP[i][0] = hairO[i][0] = BUN[0];
                hairP[i][1] = hairO[i][1] = BUN[1] - i * .04f;
            }
            hairInit = true;
        }
        int steps = Math.max(1, (int) Math.ceil(dt * 120));
        float h = dt / steps;
        for (int s = 0; s < steps; s++) {
            hairO[0][0] = hairP[0][0];
            hairO[0][1] = hairP[0][1];
            hairP[0][0] = BUN[0];
            hairP[0][1] = BUN[1];
            for (int i = 1; i < 8; i++) {
                float vx = (hairP[i][0] - hairO[i][0]) * .93f, vy = (hairP[i][1] - hairO[i][1]) * .93f;
                hairO[i][0] = hairP[i][0];
                hairO[i][1] = hairP[i][1];
                hairP[i][0] += vx;
                hairP[i][1] += vy - 3.2f * h * h;
            }
            for (int it = 0; it < 3; it++)
                for (int i = 1; i < 8; i++) {
                    float[] a = hairP[i - 1], b = hairP[i];
                    float dx = b[0] - a[0], dy = b[1] - a[1], d = Math.max(1e-6f, (float) Math.hypot(dx, dy)), k = (d - .04f) / d;
                    if (i == 1) {
                        b[0] -= dx * k;
                        b[1] -= dy * k;
                    } else {
                        a[0] += dx * k * .5f;
                        a[1] += dy * k * .5f;
                        b[0] -= dx * k * .5f;
                        b[1] -= dy * k * .5f;
                    }
                }
        }
        trail.add(new float[] {HDR[0], HDR[1]});
        if (trail.size() > 20) trail.removeFirst();
        mHasPose = true;
    }

    // ------------------------------------------------------------------------------------------------------------ drawing
    private static final int SKIN = 0xFFF7F3FF, HAIR = 0xFFFFD23F, TOP = 0xFFFF3FA4, PANTS = 0xFF25E0FF, SHOE = 0xFFFFFFFF, GLOVE = 0xFFFFD23F,
            BELT = 0xFFFFD23F, ARM_EDGE = 0xFFB4A8E2;
    private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG), mStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mPath = new Path();
    private final RectF mOval = new RectF();
    private float mGrow;
    private int mCol;           // 0: own colours
    private long mLastNanos;

    {
        mFill.setStyle(Paint.Style.FILL);
        mStroke.setStyle(Paint.Style.STROKE);
        mStroke.setStrokeCap(Paint.Cap.ROUND);
        mStroke.setStrokeJoin(Paint.Join.ROUND);
    }

    private void paint(int k) {
        mFill.setColor(mCol != 0 ? mCol : k);
    }

    /** a tapered limb: two round ends joined by their tangents */
    private void K(Canvas c, float[] a, float[] b, float ra, float rb, int k) {
        K(c, a[0], a[1], b[0], b[1], ra, rb, k);
    }

    private void K(Canvas c, float ax, float ay, float bx, float by, float ra, float rb, int k) {
        ra += mGrow;
        rb += mGrow;
        float dx = bx - ax, dy = by - ay, d = Math.max(1e-6f, (float) Math.hypot(dx, dy)), nx = -dy / d, ny = dx / d;
        paint(k);
        mPath.rewind();
        mPath.moveTo(ax + nx * ra, ay + ny * ra);
        mPath.lineTo(bx + nx * rb, by + ny * rb);
        mPath.lineTo(bx - nx * rb, by - ny * rb);
        mPath.lineTo(ax - nx * ra, ay - ny * ra);
        mPath.close();
        c.drawPath(mPath, mFill);
        c.drawCircle(ax, ay, ra, mFill);
        c.drawCircle(bx, by, rb, mFill);
    }

    private void O(Canvas c, float px, float py, float rr, int k) {
        paint(k);
        c.drawCircle(px, py, rr + mGrow, mFill);
    }

    private final float[] q1 = new float[2], q2 = new float[2], q3 = new float[2], q4 = new float[2], q5 = new float[2], q6 = new float[2],
            q7 = new float[2], q8 = new float[2];

    private void G(Canvas c, int k, float[]... pts) {
        paint(k);
        mPath.rewind();
        mPath.moveTo(pts[0][0], pts[0][1]);
        for (int i = 1; i < pts.length; i++) mPath.lineTo(pts[i][0], pts[i][1]);
        mPath.close();
        c.drawPath(mPath, mFill);
        if (mGrow > 0) {
            mStroke.setColor(mCol);
            mStroke.setStrokeWidth(2 * mGrow);
            c.drawPath(mPath, mStroke);
        }
    }

    private void figure(Canvas c, float grow, int col) {
        mGrow = grow;
        mCol = col;
        float x = jChx;
        // the side ponytail, behind her
        for (int i = 1; i < 8; i++) K(c, hairP[i - 1], hairP[i], .04f - i * .0045f, .04f - (i + 1) * .0045f, HAIR);
        // legs: flared trousers, chunky trainers
        for (int side = 0; side < 2; side++) {
            float[] H = side == 0 ? HL : HR, Kn = side == 0 ? KL : KR, A = side == 0 ? AL : AR;
            float s = side == 0 ? -1 : 1;
            K(c, A[0], A[1], A[0] + s * .04f, A[1] - .024f, .03f, .026f, SHOE);
            K(c, H, Kn, .054f, .04f, PANTS);
            K(c, Kn[0], Kn[1], A[0], A[1] + .012f, .037f, .054f, PANTS);
        }
        hf(-.1f, -.02f, q1);
        hf(.1f, -.02f, q2);
        tf(x * .3f + .075f, .09f, q3);
        tf(x * .3f - .075f, .09f, q4);
        G(c, PANTS, q1, q2, q3, q4);
        // body: an hourglass, crop top over it
        tf(-.08f, .07f, q1);
        tf(.08f, .07f, q2);
        tf(x * .5f + .064f, .13f, q3);
        tf(x + .096f, .2f, q4);
        tf(x + .104f, .282f, q5);
        tf(x - .104f, .282f, q6);
        tf(x - .096f, .2f, q7);
        tf(x * .5f - .064f, .13f, q8);
        G(c, SKIN, q1, q2, q3, q4, q5, q6, q7, q8);
        tf(x * .6f - .075f, .165f, q1);
        tf(x * .6f + .075f, .165f, q2);
        tf(x + .1f, .2f, q3);
        tf(x + .112f, .292f, q4);
        tf(x - .112f, .292f, q5);
        tf(x - .1f, .2f, q6);
        G(c, TOP, q1, q2, q3, q4, q5, q6);
        tf(-.074f, .085f, q1);
        tf(.074f, .085f, q2);
        K(c, q1, q2, .011f, .011f, BELT);
        K(c, C, NECK, .024f, .022f, SKIN);
        O(c, HC[0], HC[1] + .012f, .084f, HAIR);
        O(c, BUN[0], BUN[1], .034f, HAIR);
        O(c, HC[0], HC[1] - .01f, .068f, SKIN);
        // arms in front, puffed sleeves, the right hand gloved
        for (int side = 0; side < 2; side++) {
            float[] S = side == 0 ? SL : SR, E = side == 0 ? EL : ER, Wr = side == 0 ? WL : WR, Hd = side == 0 ? HDL : HDR;
            int k = side == 0 ? SKIN : GLOVE;
            if (col == 0) {
                K(c, S, E, .037f, .031f, ARM_EDGE);
                K(c, E, Wr, .031f, .026f, ARM_EDGE);
            }
            K(c, S, E, .031f, .025f, SKIN);
            K(c, E, Wr, .025f, .02f, SKIN);
            O(c, S[0], S[1], .04f, TOP);
            O(c, Hd[0], Hd[1], k == GLOVE ? .038f : .031f, k);
        }
    }

    /** a note: an oval head, a stem, a flag (or two heads joined by a beam) */
    private void note(Canvas c, float[] n, int col, float grow) {
        float a = Math.min(1, n[4] * 4) * Math.min(1, (n[5] - n[4]) * 1.5f), s = .45f + .3f * Math.min(1, n[4] * 2);
        if (a <= 0) return;
        c.save();
        c.translate(n[0], n[1]);
        c.rotate((float) Math.toDegrees(-.25 * Math.sin(n[4] * 3 + n[8])));
        c.scale(s, s);
        int al = Math.round(a * 255);
        mFill.setColor(col);
        mFill.setAlpha(al);
        mStroke.setColor(col);
        mStroke.setAlpha(al);
        mStroke.setStrokeWidth(.007f + 2 * grow);
        for (int h = 0; h < (n[6] == 2 ? 2 : 1); h++) {
            float hx = h * .045f;
            c.save();
            c.rotate((float) Math.toDegrees(.45), hx, 0);
            mOval.set(hx - .016f - grow, -.011f - grow, hx + .016f + grow, .011f + grow);
            c.drawOval(mOval, mFill);
            c.restore();
            c.drawLine(hx + .014f, 0, hx + .014f, .06f, mStroke);
        }
        if (n[6] == 2) {
            mStroke.setStrokeWidth(.012f + 2 * grow);
            c.drawLine(.014f, .06f, .059f, .066f, mStroke);
        } else {
            mPath.rewind();
            mPath.moveTo(.014f, .06f);
            mPath.quadTo(.04f, .045f, .034f, .02f);
            c.drawPath(mPath, mStroke);
        }
        c.restore();
    }

    private static int hsl(float h, float s, float l) {
        float c = (1 - Math.abs(2 * l - 1)) * s, hp = (h % 360) / 60f, xx = c * (1 - Math.abs(hp % 2 - 1)), m = l - c / 2;
        float r1, g1, b1;
        if (hp < 1) { r1 = c; g1 = xx; b1 = 0; } else if (hp < 2) { r1 = xx; g1 = c; b1 = 0; } else if (hp < 3) { r1 = 0; g1 = c; b1 = xx; }
        else if (hp < 4) { r1 = 0; g1 = xx; b1 = c; } else if (hp < 5) { r1 = xx; g1 = 0; b1 = c; } else { r1 = c; g1 = 0; b1 = xx; }
        return Color.rgb(Math.round((r1 + m) * 255), Math.round((g1 + m) * 255), Math.round((b1 + m) * 255));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long now = System.nanoTime();
        float dt = mLastNanos == 0 ? 1 / 60f : Math.min(.05f, (now - mLastNanos) / 1e9f);
        mLastNanos = now;
        update(dt);
        if (mHasPose) {
            // the view shows her from the hips (VIEW_CUT) up, with room above for the notes (VIEW_TOP): the floor below the view's bottom
            float S = getHeight() / (VIEW_TOP - VIEW_CUT), cx = getWidth() / 2f, fy = getHeight() + VIEW_CUT * S;
            int glow = hsl(t * 14, .95f, .62f);
            canvas.save();
            canvas.translate(cx, fy);
            canvas.scale(S, -S);
            // floor: shadow and a ring on the beat
            mFill.setColor(0x73000000);
            mOval.set(Pv[0] * .6f - .24f, -.03f, Pv[0] * .6f + .24f, .03f);
            canvas.drawOval(mOval, mFill);
            mStroke.setColor(glow);
            mStroke.setAlpha(Math.round(255 * .55f * g * pres));
            mStroke.setStrokeWidth(.012f);
            float rx = .2f + .12f * (1 - g), ry = .025f + .015f * (1 - g);
            mOval.set(Pv[0] * .6f - rx, -ry, Pv[0] * .6f + rx, ry);
            canvas.drawOval(mOval, mStroke);
            // the glove's trail
            float[] last = null;
            int i = 0, n = trail.size();
            for (float[] pt : trail) {
                if (last != null) {
                    float k = i / (float) n;
                    mStroke.setColor(glow);
                    mStroke.setAlpha(Math.round(255 * .9f * (float) Math.pow(k, 1.4)));
                    mStroke.setStrokeWidth(.07f * k);
                    canvas.drawLine(last[0], last[1], pt[0], pt[1], mStroke);
                }
                last = pt;
                i++;
            }
            // glow: two soft layers, each drawn whole, then laid on
            float[][] layers = {{.05f, .22f + .12f * g}, {.026f, .45f + .15f * g}};
            for (float[] L : layers) {
                int sc = canvas.saveLayerAlpha(null, Math.round(255 * L[1]));
                figure(canvas, L[0], glow);
                canvas.restoreToCount(sc);
            }
            figure(canvas, .009f, 0xFFFFFFFF);
            figure(canvas, 0, 0);
            // the notes, each glowing in its own colour
            for (float[] nt : notes) {
                int nc = hsl(nt[7], .95f, .65f);
                note(canvas, nt, nc, .012f);
                note(canvas, nt, 0xFFFFFFFF, .004f);
                note(canvas, nt, nc, 0);
            }
            canvas.restore();
        }
        if (isAttachedToWindow() && getVisibility() == VISIBLE) postInvalidateOnAnimation();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mLastNanos = 0;
        postInvalidateOnAnimation();
    }
}
