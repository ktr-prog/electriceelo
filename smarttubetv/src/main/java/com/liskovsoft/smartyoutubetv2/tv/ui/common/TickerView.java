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
        } else {
            float span = textWidth + GAP_DP * mDp;
            float x = left - (mOffset % span);
            draw(canvas, text, x, y);
            draw(canvas, text, x + span, y);
        }
        canvas.restore();
        return runs;
    }

    // a "♪" at the start: as high as the letters (the symbol font's note is bigger than the text)
    private static final String NOTE = "\u266A";
    private final Paint mNotePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float mNoteFor = -1;

    private void fitNote() {
        if (mNoteFor == mPaint.getTextSize()) return;
        mNoteFor = mPaint.getTextSize();
        android.graphics.Rect cap = new android.graphics.Rect(), note = new android.graphics.Rect();
        mPaint.getTextBounds("H", 0, 1, cap);
        mNotePaint.set(mPaint);
        mNotePaint.getTextBounds(NOTE, 0, 1, note);
        if (note.height() > 0 && cap.height() > 0) {
            mNotePaint.setTextSize(mPaint.getTextSize() * cap.height() / (float) note.height());
        }
    }

    private float width(String text) {
        if (!text.startsWith(NOTE)) return mPaint.measureText(text);
        fitNote();
        return mNotePaint.measureText(NOTE) + mPaint.measureText(text, 1, text.length());
    }

    private void draw(Canvas canvas, String text, float x, float y) {
        if (!text.startsWith(NOTE)) {
            canvas.drawText(text, x, y, mPaint);
            return;
        }
        fitNote();
        mNotePaint.setColor(mPaint.getColor());
        mNotePaint.setAlpha(mPaint.getAlpha());
        canvas.drawText(NOTE, x, y, mNotePaint);
        canvas.drawText(text, 1, text.length(), x + mNotePaint.measureText(NOTE), y, mPaint);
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
