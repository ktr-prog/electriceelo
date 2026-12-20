package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/**
 * Electric Eel (Oma & Opa), an experiment (see Dancers): a disco ball over the dancer when the piece plays as the whole video: it hangs
 * at the top, turns slowly, its mirrors flash, and spots of coloured light wander over the room.
 */
public class DiscoBall extends View {
    private static final int SPOTS = 46;
    private static final int[] COLORS = {0xFFFFFFFF, 0xFFFF7AD9, 0xFF7AE8FF, 0xFFFFE27A, 0xFFB08CFF, 0xFFFFFFFF};
    private final float mDp;
    private final float[] mLon = new float[SPOTS], mLat = new float[SPOTS], mSize = new float[SPOTS];
    private final PorterDuffColorFilter[] mColor = new PorterDuffColorFilter[SPOTS];
    private final android.graphics.Path mClip = new android.graphics.Path();
    private final Paint mSpot = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint mBall = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTile = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final Bitmap mDot;
    private final long mStart = SystemClock.uptimeMillis();

    public DiscoBall(Context context) {
        super(context);
        setFocusable(false);
        mDp = context.getResources().getDisplayMetrics().density;
        Random r = new Random(7);
        for (int i = 0; i < SPOTS; i++) {
            mLon[i] = r.nextFloat() * 360f;
            mLat[i] = -20f + r.nextFloat() * 75f;     // mostly below the ball (onto the room and the floor)
            mSize[i] = (7 + r.nextFloat() * 12) * mDp;
            mColor[i] = new PorterDuffColorFilter(COLORS[r.nextInt(COLORS.length)], PorterDuff.Mode.MULTIPLY);
        }
        // one soft spot, tinted per colour when drawn
        int d = (int) (48 * mDp);
        mDot = Bitmap.createBitmap(d, d, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new RadialGradient(d / 2f, d / 2f, d / 2f, new int[] {0xFFFFFFFF, 0x99FFFFFF, 0x00FFFFFF},
                new float[] {0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
        new Canvas(mDot).drawCircle(d / 2f, d / 2f, d / 2f, p);
        mLine.setColor(0x99C8C8D0);
        mLine.setStrokeWidth(1.5f * mDp);
    }

    /** the ball's shading, made once for its place */
    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float cx = w / 2f, ballR = 34 * mDp, cy = 86 * mDp;
        mGlow.setShader(new RadialGradient(cx, cy, ballR * 2.4f, new int[] {0x40FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        mBall.setShader(new RadialGradient(cx - ballR * 0.35f, cy - ballR * 0.4f, ballR * 1.3f,
                new int[] {0xFFF4F4F8, 0xFF9A9AA6, 0xFF3A3A44}, new float[] {0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        mClip.reset();
        mClip.addCircle(cx, cy, ballR, android.graphics.Path.Direction.CW);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float t = (SystemClock.uptimeMillis() - mStart) / 1000f;
        float turn = t * 22f;                              // degrees a second
        float cx = w / 2f, ballR = 34 * mDp, cy = 86 * mDp;

        // the spots: around the ball, as on the inside of a dome over the room; the ones facing away fade out
        float reach = Math.max(w, h) * 0.62f;
        for (int i = 0; i < SPOTS; i++) {
            double lon = Math.toRadians(mLon[i] + turn);
            double lat = Math.toRadians(mLat[i]);
            float x = (float) (Math.sin(lon) * Math.cos(lat));
            float z = (float) (Math.cos(lon) * Math.cos(lat));      // toward the viewer: > 0
            float y = (float) Math.sin(lat);
            if (z < -0.2f) continue;
            float a = Math.min(1f, (z + 0.2f) / 0.6f);
            float twinkle = 0.75f + 0.25f * (float) Math.sin(t * 3.1f + i * 1.7f);
            float sx = cx + x * reach, sy = cy + y * reach * 1.05f + ballR;
            float s = mSize[i] * (0.8f + 0.4f * z);
            mSpot.setAlpha((int) (200 * a * twinkle));
            mSpot.setColorFilter(mColor[i]);
            mRect.set(sx - s, sy - s, sx + s, sy + s);
            canvas.drawBitmap(mDot, null, mRect, mSpot);
        }

        // the ball: its cord, a glow, the sphere, its mirrors
        canvas.drawLine(cx, 0, cx, cy - ballR, mLine);
        canvas.drawCircle(cx, cy, ballR * 2.4f, mGlow);
        canvas.drawCircle(cx, cy, ballR, mBall);
        canvas.save();
        canvas.clipPath(mClip);
        int rows = 9, cols = 18;
        for (int row = 0; row < rows; row++) {
            double lat0 = Math.PI * (row / (double) rows - 0.5), lat1 = Math.PI * ((row + 1) / (double) rows - 0.5);
            float y0 = cy + (float) Math.sin(lat0) * ballR, y1 = cy + (float) Math.sin(lat1) * ballR;
            double latM = (lat0 + lat1) / 2;
            for (int col = 0; col < cols; col++) {
                double lon0 = Math.toRadians(col * 360.0 / cols + turn), lon1 = Math.toRadians((col + 1) * 360.0 / cols + turn);
                if (Math.cos((lon0 + lon1) / 2) <= 0) continue;            // the back
                float x0 = cx + (float) (Math.sin(lon0) * Math.cos(latM)) * ballR;
                float x1 = cx + (float) (Math.sin(lon1) * Math.cos(latM)) * ballR;
                // a mirror catches the light now and then
                float flash = (float) Math.pow(Math.max(0, Math.sin(t * 2.3 + row * 1.3 + col * 2.1)), 14);
                int base = 120 + (int) (60 * Math.cos((lon0 + lon1) / 2) * Math.cos(latM));
                int c = Math.min(255, base + (int) (135 * flash));
                mTile.setColor(Color.argb(150, c, c, Math.min(255, c + 12)));
                canvas.drawRect(Math.min(x0, x1) + 0.6f, y0 + 0.6f, Math.max(x0, x1) - 0.6f, y1 - 0.6f, mTile);
            }
        }
        canvas.restore();
        postInvalidateOnAnimation();
    }
}
