package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.Nullable;

/**
 * Electric Eel (Oma & Opa): one line of text that runs through without stopping (a long one, again and again, no pause at its
 * start), and a new text takes the place of the one before: it fades in where the old one fades out, the running goes on where it
 * was (no jump to the start). A text that fits stands still, in the middle of the box.
 */
public class TickerView extends View {
    private static final float SPEED_DP_S = 36f;
    private static final float GAP_DP = 9f;      // the end of the title close to the ▶ of the next round: one running band
    private static final long FADE_MS = 700;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float mDp;
    @Nullable private String mText;
    @Nullable private String mOldText;
    private long mFadeStart;
    private float mOffset;              // how far it has run, in px
    private long mLastFrame;

    public TickerView(Context context) {
        super(context);
        mDp = context.getResources().getDisplayMetrics().density;
        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShadowLayer(8 * mDp, 0, 0, 0xCC000000);
        setFocusable(true);
    }

    public void setTextSizeSp(float sp) {
        mPaint.setTextSize(sp * getResources().getDisplayMetrics().scaledDensity);
        invalidate();
    }

    /** a new text (null: the one there fades out); the same again changes nothing */
    public void setTitle(@Nullable String text) {
        if (TextUtils.equals(text, mText)) return;
        mOldText = mText;
        mText = text;
        mFadeStart = SystemClock.uptimeMillis();
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = SystemClock.uptimeMillis();
        float dt = mLastFrame == 0 ? 0 : Math.min(100, now - mLastFrame) / 1000f;
        mLastFrame = now;
        mOffset += SPEED_DP_S * mDp * dt;

        float k = Math.min(1f, (now - mFadeStart) / (float) FADE_MS);
        boolean running = false;
        if (mOldText != null && k < 1f) {
            running |= drawText(canvas, mOldText, 1f - k);
        }
        if (mText != null) {
            running |= drawText(canvas, mText, mOldText != null || k < 1f ? k : 1f);
        }
        if (k >= 1f) mOldText = null;
        if (running || k < 1f) {
            postInvalidateOnAnimation();
        } else {
            mLastFrame = 0;
        }
    }

    /** @return true when it runs (doesn't fit) */
    private boolean drawText(Canvas canvas, String text, float alpha) {
        int left = getPaddingLeft();
        int right = getWidth() - getPaddingRight();
        int width = right - left;
        if (width <= 0) return false;
        float textWidth = width(text);
        Paint.FontMetrics fm = mPaint.getFontMetrics();
        float y = (getHeight() - (fm.descent - fm.ascent)) / 2f - fm.ascent;
        mPaint.setAlpha((int) (255 * alpha));
        canvas.save();
        canvas.clipRect(left, 0, right, getHeight());
        boolean runs = textWidth > width;
        if (!runs) {
            draw(canvas, text, left + (width - textWidth) / 2f, y);
        } else if (text.startsWith(NOTE)) {
            // running: the title round and round, the note in the middle of the gap between its end and its start again
            fitNote();
            String body = text.substring(NOTE.length()).trim();
            float bodyW = mPaint.measureText(body);
            float side = Math.max(GAP_DP * mDp, mPaint.getTextSize() * 0.6f);    // (the same before and after the note)
            float gap = 2 * side + mNoteW;
            float span = bodyW + gap;
            float x = left - (mOffset % span);
            for (int i = -1; i <= 1; i++) {
                float bx = x + i * span;
                canvas.drawText(body, bx, y, mPaint);
                drawNote(canvas, bx + bodyW + (gap - mNoteW) / 2f, y);
            }
        } else {
            float span = textWidth + GAP_DP * mDp;
            float x = left - (mOffset % span);
            draw(canvas, text, x, y);
            draw(canvas, text, x + span, y);
        }
        canvas.restore();
        return runs;
    }

    // a "♫" at the start: a double note drawn here (a font's note is bigger or smaller than the letters, by the font): as high as the
    // capitals, sitting on the line as they do
    private static final String NOTE = "\u266B";
    private final Paint mNotePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path mNotePath = new android.graphics.Path();
    private float mNoteFor = -1, mNoteW, mNoteH;

    private void fitNote() {
        if (mNoteFor == mPaint.getTextSize()) return;
        mNoteFor = mPaint.getTextSize();
        android.graphics.Rect cap = new android.graphics.Rect();
        mPaint.getTextBounds("H", 0, 1, cap);
        mNoteH = cap.height() > 0 ? cap.height() * 1.08f : mPaint.getTextSize() * 0.75f;
        mNoteW = mNoteH * 0.92f;
        float h = mNoteH, w = mNoteW, rx = w * 0.2f, ry = h * 0.145f, st = Math.max(1f, h * 0.085f), bt = h * 0.2f;
        // (in the note's own place: x from 0, y from the baseline 0 up to -h)
        android.graphics.Path p = mNotePath;
        p.reset();
        float lx = rx, ly = -ry * 0.9f, rxc = w - rx, ryc = -ry * 0.9f - h * 0.1f;
        for (float[] head : new float[][] {{lx, ly}, {rxc, ryc}}) {
            android.graphics.RectF o = new android.graphics.RectF(head[0] - rx, head[1] - ry, head[0] + rx, head[1] + ry);
            android.graphics.Path e = new android.graphics.Path();
            e.addOval(o, android.graphics.Path.Direction.CW);
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setRotate(-22, head[0], head[1]);
            e.transform(m);
            p.addPath(e);
        }
        // the stems from the heads' right sides up, the beam across their tops (a little higher on the right)
        float s1 = lx + rx * 0.82f, s2 = rxc + rx * 0.82f, top1 = -h, top2 = -h - h * 0.08f;
        p.addRect(s1 - st, top1 + bt * 0.5f, s1, ly - ry * 0.2f, android.graphics.Path.Direction.CW);
        p.addRect(s2 - st, top2 + bt * 0.5f, s2, ryc - ry * 0.2f, android.graphics.Path.Direction.CW);
        p.moveTo(s1 - st, top1);
        p.lineTo(s2, top2);
        p.lineTo(s2, top2 + bt);
        p.lineTo(s1 - st, top1 + bt);
        p.close();
        // its middle on the middle of the capitals (between the line and their tops), so it stands centred beside the title
        android.graphics.RectF b = new android.graphics.RectF();
        p.computeBounds(b, true);
        float capMid = cap.height() > 0 ? (cap.top + cap.bottom) / 2f : -h / 2f;
        android.graphics.Matrix move = new android.graphics.Matrix();
        move.setTranslate(0, capMid - (b.top + b.bottom) / 2f);
        p.transform(move);
    }

    private void drawNote(Canvas canvas, float x, float y) {
        mNotePaint.set(mPaint);
        mNotePaint.setStyle(Paint.Style.FILL);
        canvas.save();
        canvas.translate(x, y);
        canvas.drawPath(mNotePath, mNotePaint);
        canvas.restore();
    }

        private float noteAdvance() {
        return mNoteW + mPaint.getTextSize() * 0.12f;
    }

    private float width(String text) {
        if (!text.startsWith(NOTE)) return mPaint.measureText(text);
        fitNote();
        return noteAdvance() + mPaint.measureText(text, 1, text.length());
    }

    private void draw(Canvas canvas, String text, float x, float y) {
        if (!text.startsWith(NOTE)) {
            canvas.drawText(text, x, y, mPaint);
            return;
        }
        fitNote();
        drawNote(canvas, x, y);
        canvas.drawText(text, 1, text.length(), x + noteAdvance(), y, mPaint);
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            mLastFrame = 0;
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mLastFrame = 0;
        postInvalidateOnAnimation();
    }
}
