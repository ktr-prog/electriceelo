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
        float textWidth = mPaint.measureText(text);
        Paint.FontMetrics fm = mPaint.getFontMetrics();
        float y = (getHeight() - (fm.descent - fm.ascent)) / 2f - fm.ascent;
        mPaint.setAlpha((int) (255 * alpha));
        canvas.save();
        canvas.clipRect(left, 0, right, getHeight());
        boolean runs = textWidth > width;
        if (!runs) {
            canvas.drawText(text, left + (width - textWidth) / 2f, y, mPaint);
        } else {
            float span = textWidth + GAP_DP * mDp;
            float x = left - (mOffset % span);
            canvas.drawText(text, x, y, mPaint);
            canvas.drawText(text, x + span, y, mPaint);
        }
        canvas.restore();
        return runs;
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
