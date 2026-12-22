package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.marqueetextviewcompat;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Layout;
import android.text.TextUtils.TruncateAt;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.Choreographer.FrameCallback;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.liskovsoft.smartyoutubetv2.common.misc.ScreensaverManager;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

@SuppressLint("AppCompatCustomView")
public class MarqueeTextViewCompat extends TextView implements ScreensaverManager.DimListener {
    /**
     * Unit: PX
     */
    private static final int DEFAULT_SPACE = 100;

    /**
     * Unit: DP
     */
    private static final float ORIGINAL_SPEED = 0.5f; // Don't change. The original marquee speed.
    private static final float DEFAULT_SPEED = ORIGINAL_SPEED * 2;
    private static final float BASE_FPS = 60f;
    /**
     * The most a step moves, in frames of BASE_FPS: after a stall the text doesn't jump
     */
    private static final float MAX_FRAMES_PER_STEP = 4f;

    /**
     * Of the previous step (Choreographer's frame time), 0 for none since the scrolling started
     */
    private long mLastFrameTimeNanos;

    private boolean mIsTextFullyVisible = true;

    /*
     * Create an internal TextView to ensure the actual text occupies the same space
     * as displayed in TextView. Calculating text length using paint may not match
     * the actual width when rendered in TextView, which can cause the text to be
     * truncated by a few pixels and stop scrolling.
     */
    private TextView mTextView;

    private final FrameCallback mFrameCallback = new FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            // Electric Eel: not seen (hidden, or faded out with the player's controls): no step each frame (60 a second on the
            // screen's thread for nothing, measured over a playing video); looked at again twice a second
            if (!isSeen()) {
                mLastFrameTimeNanos = 0;
                removeCallbacks(mResume);
                postDelayed(mResume, 500);
                return;
            }
            // By the time since the previous step (mSpeed is a step of 1/60 s), not by the refresh rate read at layout: Auto Frame Rate
            // runs the display at the video's rate (e.g. 30 Hz), and a card laid out then scrolled twice as fast back at 60 Hz
            float frames = getFrames(mLastFrameTimeNanos, frameTimeNanos);
            mLastFrameTimeNanos = frameTimeNanos;

            if (mScrollRtl) {
                mLeftX += frames * mSpeed;
            } else {
                mLeftX -= frames * mSpeed;
            }

            //invalidate();
            postInvalidateOnAnimation();
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private float mLeftX = 0f;

    /**
     * The text scrolls in its own direction, not the view's (see updateScrollDirection)
     */
    private boolean mScrollRtl;

    /**
     * The offset of the first scrolling frame, which puts its first letter where the still text has it (see updateScrollDirection)
     */
    private float mStartShift;

    /**
     * Minimum spacing distance between head and tail when scrolling text
     */
    private int mSpace = DEFAULT_SPACE;

    /**
     * Text scrolling speed
     */
    private float mSpeed = ORIGINAL_SPEED * 2;

    // Focus handling vars
    private boolean mAttached;
    private boolean mLaidOut;
    private boolean mIsMarqueeEnabled;
    /**
     * The dim of an idle screen covers the view (see ScreensaverManager#isDimmed)
     */
    private boolean mIsDimmed;

    public MarqueeTextViewCompat(Context context) {
        super(context);
        init(null);
    }

    public MarqueeTextViewCompat(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(attrs);
    }

    public MarqueeTextViewCompat(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(attrs);
    }

    private void init(@Nullable AttributeSet attrs) {
        if (Build.VERSION.SDK_INT <= 19) {
            //super.setHorizontallyScrolling(true); // Android 4: Broken grid layout fix
            super.setEllipsize(TruncateAt.END);
            return;
        }

        if (attrs != null) {
            TypedArray typedArray = getContext().obtainStyledAttributes(attrs, R.styleable.MarqueeTextViewCompat);
            mSpace = typedArray.getDimensionPixelSize(
                    R.styleable.MarqueeTextViewCompat_space,
                    DEFAULT_SPACE
            );
            float speedDp = typedArray.getFloat(
                    R.styleable.MarqueeTextViewCompat_speed, DEFAULT_SPEED
            );
            mSpeed = dpToPx(speedDp, getContext());
            typedArray.recycle();
        } else {
            mSpeed = dpToPx(DEFAULT_SPEED, getContext());
        }

        mTextView = new TextView(getContext(), attrs);
        mTextView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        mTextView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        mTextView.setMaxLines(1);
        mTextView.setMaxWidth(Integer.MAX_VALUE);
        mTextView.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        mTextView.setEllipsize(TruncateAt.END);

        super.setEllipsize(TruncateAt.END); // Important: disable marquee on the container view

        ViewUtil.fixApi28BrokenGridNavigation(this);
    }

    @Override
    public void setText(CharSequence text, BufferType type) {
        super.setText(text, type);
        // When executing the parent constructor, if AttributeSet contains text,
        // setText will be called first, and mTextView is not initialized yet
        if (mTextView != null) {
            mTextView.setText(text);
            if (!isLayoutRequested()) {
                requestLayout();
            }
        }
    }

    @Override
    public void setTextSize(int unit, float size) {
        super.setTextSize(unit, size);
        // When executing the parent constructor, if AttributeSet contains textSize,
        // setTextSize will be called first, and mTextView is not initialized yet
        if (mTextView != null) {
            // In the unit given (setTextSize(float) would read a pixel size as sp: the scrolling text far bigger)
            mTextView.setTextSize(unit, size);
            if (!isLayoutRequested()) {
                requestLayout();
            }
        }
    }

    /**
     * The scrolling text in the same font (e.g. not bold when the title isn't)
     */
    @Override
    public void setTypeface(@Nullable Typeface tf) {
        super.setTypeface(tf);
        // The parent constructor sets it before mTextView exists
        if (mTextView != null) {
            mTextView.setTypeface(tf);
            if (!isLayoutRequested()) {
                requestLayout();
            }
        }
    }

    @Override
    public void setTypeface(@Nullable Typeface tf, int style) {
        super.setTypeface(tf, style);
        if (mTextView != null) {
            mTextView.setTypeface(tf, style);
            if (!isLayoutRequested()) {
                requestLayout();
            }
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        if (mTextView != null) {
            // The scrolling text in the directions of the still one: it has no parent to inherit them from
            // (e.g. a title without letters takes the direction of the app language in both)
            if (mTextView.getLayoutDirection() != getLayoutDirection()) {
                mTextView.setLayoutDirection(getLayoutDirection());
            }
            if (mTextView.getTextDirection() != getTextDirection()) {
                mTextView.setTextDirection(getTextDirection());
            }
            mTextView.measure(MeasureSpec.UNSPECIFIED, heightMeasureSpec);
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (mTextView != null) {
            mTextView.layout(left, top, left + mTextView.getMeasuredWidth(), bottom);

            mLaidOut = true;

            updateTextFullyVisible();
            updateScrollDirection();
            updateMarquee();
        }
    }

    /**
     * The text scrolls in its own direction, whatever the direction of the view (of the app language): toward the right for
     * an Arabic title in English, toward the left for an English one in Arabic.<br/>
     * Where the two differ, the still text is aligned at the start of the view and its first letter is at the other end of its
     * line, short of the edge: the scrolling starts from that letter. Where they're the same, it starts from the view's edge.
     */
    private void updateScrollDirection() {
        boolean viewRtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        Layout textLayout = mTextView.getLayout();
        boolean scrollRtl = textLayout != null ? textLayout.getParagraphDirection(0) == Layout.DIR_RIGHT_TO_LEFT : viewRtl;

        if (scrollRtl != mScrollRtl) {
            // A step already taken the other way (e.g. a reused card, its new title in the other direction)
            mLeftX = 0f;
        }

        mScrollRtl = scrollRtl;
        mStartShift = 0f;

        Layout layout = getLayout();

        if (layout == null || textLayout == null || scrollRtl == viewRtl) {
            return;
        }

        // The first letter where the still text has it, not where the scrolling one would have it from the view's edge
        float stillX = getCompoundPaddingLeft() + layout.getPrimaryHorizontal(0);
        float scrollX = mTextView.getCompoundPaddingLeft() + textLayout.getPrimaryHorizontal(0)
                - (scrollRtl ? mTextView.getMeasuredWidth() - getWidth() : 0);
        mStartShift = stillX - scrollX;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (isStaticMode()) {
            // When text width is smaller than view width, do not scroll
            super.onDraw(canvas);
        } else if (mScrollRtl) {
            onDrawRTL(canvas);
        } else {
            onDrawLTR(canvas);
        }
    }

    private void onDrawLTR(Canvas canvas) {
        // When left shift exceeds actual text length + space, reset mLeftX to create loop scrolling.
        // Modulo, not a single step: frames that weren't drawn may have left it many loops behind,
        // and the text stays off-screen (an empty title) until it catches up.
        int loopWidth = mTextView.getMeasuredWidth() + mSpace;
        if (loopWidth > 0 && mLeftX < -loopWidth) {
            mLeftX %= loopWidth;
        }

        float textLeft = mLeftX + mStartShift;

        int save = canvas.save();
        canvas.translate(textLeft, 0f);
        mTextView.draw(canvas);
        canvas.restoreToCount(save);

        // When text is fully displayed, draw second copy on the right side of visible area
        // to create continuous scrolling effect
        if (textLeft + (mTextView.getMeasuredWidth() - getWidth()) < 0) {
            int save2 = canvas.save();
            canvas.translate(textLeft + mTextView.getMeasuredWidth() + mSpace, 0f);
            mTextView.draw(canvas);
            canvas.restoreToCount(save2);
        }
    }

    private void onDrawRTL(Canvas canvas) {
        // When right shift exceeds actual text length + space, reset mLeftX to create loop scrolling (modulo, see onDrawLTR)
        int loopWidth = mTextView.getMeasuredWidth() + mSpace;
        if (loopWidth > 0 && mLeftX > loopWidth) {
            mLeftX %= loopWidth;
        }

        float textLeft = -(mTextView.getMeasuredWidth() - getWidth()) + mLeftX + mStartShift;

        int save = canvas.save();
        canvas.translate(textLeft, 0f);
        mTextView.draw(canvas);
        canvas.restoreToCount(save);

        // When text is fully displayed, draw second copy on the left side of visible area
        // to create continuous scrolling effect
        if (textLeft > 0) {
            int save2 = canvas.save();
            canvas.translate(textLeft - mTextView.getMeasuredWidth() - mSpace, 0f);
            mTextView.draw(canvas);
            canvas.restoreToCount(save2);
        }
    }

    /**
     * How many frames of BASE_FPS a step moves: the time since the previous one, a frame for the first, at most MAX_FRAMES_PER_STEP
     *
     * @param lastFrameTimeNanos of the previous step, 0 for none
     */
    static float getFrames(long lastFrameTimeNanos, long frameTimeNanos) {
        if (lastFrameTimeNanos == 0) {
            return 1;
        }

        float frames = (frameTimeNanos - lastFrameTimeNanos) * BASE_FPS / 1_000_000_000f;

        return Math.max(0, Math.min(frames, MAX_FRAMES_PER_STEP));
    }

    private void updateTextFullyVisible() {
        mIsTextFullyVisible = true;

        // Android 4: Broken grid layout fix
        if (Build.VERSION.SDK_INT <= 19) return;

        Layout layout = getLayout();
        if (layout == null) return;

        int lines = layout.getLineCount();
        for (int i = 0; i < lines; i++) {
            if (layout.getEllipsisCount(i) > 0) {
                mIsTextFullyVisible = false;
                break;
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();

        mAttached = false;
        stopScroll();
    }
    
    @Override
    public void setBackgroundColor(int color) {
        super.setBackgroundColor(color);
        if (mTextView != null) {
            mTextView.setBackgroundColor(color);
        }
    }

    @Override
    public void setTextColor(int color) {
        super.setTextColor(color);
        if (mTextView != null) {
            mTextView.setTextColor(color);
        }
    }

    @Override
    public void setLayoutDirection(int layoutDirection) {
        super.setLayoutDirection(layoutDirection);
        if (mTextView != null) {
            mTextView.setLayoutDirection(layoutDirection);
        }
    }

    @Override
    public void setTextDirection(int textDirection) {
        super.setTextDirection(textDirection);
        if (mTextView != null) {
            mTextView.setTextDirection(textDirection);
        }
    }

    @Override
    public void setTextAlignment(int textAlignment) {
        super.setTextAlignment(textAlignment);
        if (mTextView != null) {
            mTextView.setTextAlignment(textAlignment);
        }
    }

    @Override
    public void setGravity(int gravity) {
        super.setGravity(gravity);
        if (mTextView != null) {
            mTextView.setGravity(gravity);
        }
    }

    @RequiresApi(28)
    @Override
    public void setFallbackLineSpacing(boolean enabled) {
        super.setFallbackLineSpacing(enabled);
        if (mTextView != null) {
            mTextView.setFallbackLineSpacing(enabled);
        }
    }

    @Override
    public void setIncludeFontPadding(boolean includepad) {
        super.setIncludeFontPadding(includepad);
        if (mTextView != null) {
            mTextView.setIncludeFontPadding(includepad);
        }
    }

    @Override
    public void setPadding(int left, int top, int right, int bottom) {
        super.setPadding(left, top, right, bottom);
        if (mTextView != null) {
            mTextView.setPadding(left, top, right, bottom);
        }
    }

    @Override
    public void setEllipsize(TruncateAt where) {
        if (Build.VERSION.SDK_INT <= 19)
            return;

        mIsMarqueeEnabled = where == TruncateAt.MARQUEE;

        updateMarquee();
    }

    @Override
    public void setMarqueeRepeatLimit(int marqueeLimit) {
        // NOP
    }
    
    @Override
    public void setHorizontallyScrolling(boolean whether) {
        // Android 4: Broken grid layout fix
        if (Build.VERSION.SDK_INT <= 19)
            super.setHorizontallyScrolling(whether);
        // NOP
    }

    public void setMarqueeSpeedFactor(float factor) {
        mSpeed = dpToPx(ORIGINAL_SPEED * factor, getContext());
    }

    private boolean mScrolling;
    private final Runnable mResume = () -> {
        if (mScrolling) {
            Choreographer.getInstance().removeFrameCallback(mFrameCallback);
            Choreographer.getInstance().postFrameCallback(mFrameCallback);
        }
    };

    /** on the screen and not faded out (its own alpha and its parents') */
    private boolean isSeen() {
        if (!isShown() || !isAttachedToWindow()) return false;
        float a = getAlpha();
        for (android.view.ViewParent p = getParent(); p instanceof View && a > 0.01f; p = p.getParent()) {
            a *= ((View) p).getAlpha();
        }
        return a > 0.01f;
    }

    private void stopScroll() {
        mScrolling = false;
        removeCallbacks(mResume);
        if (mFrameCallback != null) {
            Choreographer.getInstance().removeFrameCallback(mFrameCallback);
        }

        // Started again, its first step is a frame, not the time it was stopped
        mLastFrameTimeNanos = 0;
    }

    private void startScroll() {
        mScrolling = true;
        if (mFrameCallback != null) {
            Choreographer.getInstance().postFrameCallback(mFrameCallback);
        }
    }

    private void restartScroll() {
        stopScroll();
        startScroll();
    }

    // Convert px value to sp value
    private float dpToPx(float dp, Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        return dp * density;
    }

    private boolean isStaticMode() {
        return !mIsMarqueeEnabled
                || isTextFullyVisible()
                || !(isFocused() || isSelected())
                || (!mAttached || !mLaidOut || !isShown())
                // E.g. the player is open: nothing draws the text, so it shouldn't keep scrolling
                || getWindowVisibility() != VISIBLE
                // Under the dim: the still text, as on the other cards, not one stopped mid-scroll (#203). It starts again from its
                // first letter once the dim is gone, and nothing redraws the screen for it till then (#201).
                || mIsDimmed;
    }

    private boolean isTextFullyVisible() {
        return mIsTextFullyVisible;
    }

    protected void updateMarquee() {
        applyMarquee();
    }

    private void applyMarquee() {
        if (isStaticMode()) {
            mLeftX = 0f;
            stopScroll();
        } else {
            restartScroll();
        }
    }

    /**
     * Right away, not after the delay of a subclass's update (see TitleMarqueeTextViewCompat)
     */
    @Override
    public void onDimChanged(boolean isDimmed) {
        if (mIsDimmed == isDimmed) {
            return;
        }

        boolean wasScrolling = !isStaticMode();
        mIsDimmed = isDimmed;
        applyMarquee();

        if (wasScrolling) {
            // The still text in place of the scrolling one. Back from the dim, the scrolling redraws it.
            invalidate();
        }
    }
    
    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mAttached = true;
        // Not told of a dim that already shows (see ScreensaverManager.DimListener)
        mIsDimmed = ScreensaverManager.isDimmed();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        // Stops the scrolling while the screen is hidden, restarts it from the start when the screen comes back
        updateMarquee();
    }

    @Override
    public void setSelected(boolean selected) {
        boolean old = isSelected();
        super.setSelected(selected);
        if (old != selected) {
            updateMarquee();
        }
    }
}