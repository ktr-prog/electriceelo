package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/**
 * Electric Eel (Oma & Opa), an experiment (see Dancers): the stage of the dancer in the middle, over the blurred piece: the room around
 * darker, a cone of light from above onto the dancer, a pool of light on the floor at its feet.
 */
public class Spotlight extends View {
    private final Paint mDark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mBeam = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mPool = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mCone = new Path();
    private float mCx, mFloorY, mDancerH;

    public Spotlight(Context context) {
        super(context);
        setWillNotDraw(false);
        setFocusable(false);
    }

    /** where the dancer stands: the middle, its feet, its height (in this view's pixels) */
    public void setStage(float cx, float floorY, float dancerH) {
        mCx = cx;
        mFloorY = floorY;
        mDancerH = dancerH;
        update(getWidth(), getHeight());
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        update(w, h);
    }

    private void update(int w, int h) {
        if (w <= 0 || h <= 0 || mDancerH <= 0) return;
        float midY = mFloorY - mDancerH * 0.45f;
        float r = Math.max(w, h) * 0.75f;
        // the room darker, the dancer's place lit
        mDark.setShader(new RadialGradient(mCx, midY, r, new int[] {0x00000000, 0x33000000, 0xCC000000},
                new float[] {0f, 0.32f, 1f}, Shader.TileMode.CLAMP));
        // the cone from the top, narrow up there, as wide as the pool down here
        float top = 0f, half = mDancerH * 0.42f;
        mCone.reset();
        mCone.moveTo(mCx - half * 0.18f, top);
        mCone.lineTo(mCx + half * 0.18f, top);
        mCone.lineTo(mCx + half, mFloorY);
        mCone.lineTo(mCx - half, mFloorY);
        mCone.close();
        mBeam.setShader(new LinearGradient(0, top, 0, mFloorY, new int[] {0x30FFFFFF, 0x14FFF6E0, 0x06FFFFFF},
                new float[] {0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        // the pool of light at its feet (an ellipse: a circle squeezed)
        mPool.setShader(new RadialGradient(0, 0, half, new int[] {0x55FFF6E0, 0x22FFF6E0, 0x00FFFFFF},
                new float[] {0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (mDancerH <= 0) return;
        canvas.drawRect(0, 0, getWidth(), getHeight(), mDark);
        canvas.drawPath(mCone, mBeam);
        canvas.save();
        canvas.translate(mCx, mFloorY);
        canvas.scale(1f, 0.22f);
        canvas.drawCircle(0, 0, mDancerH * 0.42f, mPool);
        canvas.restore();
    }
}
