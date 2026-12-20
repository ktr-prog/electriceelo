package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import android.view.TextureView;

import com.liskovsoft.sharedutils.mylogger.Log;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Electric Eel (Oma & Opa), an experiment (see Dancers): a dancer over the start screen. Its video is alpha-packed (the picture in the
 * upper half, its transparency as grey in the lower half), decoded by the hardware and put together on the GPU: only the figure (and
 * its shadow, softly) is drawn, never the background. Silent, looped; a new one fades in when the piece behind changes.
 */
public class DancerView extends TextureView implements TextureView.SurfaceTextureListener {
    private static final String TAG = DancerView.class.getSimpleName();

    private static final String VS =
            "attribute vec2 aPos;\n" +
            "attribute vec2 aUv;\n" +
            "uniform mat4 uSt;\n" +
            "varying vec2 vColor;\n" +
            "varying vec2 vAlpha;\n" +
            "void main() {\n" +
            "  gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "  vColor = (uSt * vec4(aUv.x, 0.5 + aUv.y * 0.5, 0.0, 1.0)).xy;\n" +   // upper half: the picture
            "  vAlpha = (uSt * vec4(aUv.x, aUv.y * 0.5, 0.0, 1.0)).xy;\n" +         // lower half: its transparency
            "}\n";
    private static final String FS =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "uniform samplerExternalOES uTex;\n" +
            "uniform float uFade;\n" +
            "varying vec2 vColor;\n" +
            "varying vec2 vAlpha;\n" +
            "void main() {\n" +
            "  vec3 c = texture2D(uTex, vColor).rgb;\n" +
            "  float a = clamp((texture2D(uTex, vAlpha).r - 0.06) / 0.94, 0.0, 1.0) * uFade;\n" +  // (the codec's near-black isn't drawn)
            "  gl_FragColor = vec4(c * a, a);\n" +                                       // premultiplied, as the view composes
            "}\n";

    private HandlerThread mThread;
    private Handler mGl;
    private EGLDisplay mDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext mContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface mSurface = EGL14.EGL_NO_SURFACE;
    private int mProgram, mTex, mPosLoc, mUvLoc, mStLoc, mFadeLoc;
    private SurfaceTexture mVideoTexture;
    private Surface mVideoSurface;
    private MediaPlayer mPlayer;
    private final float[] mSt = new float[16];
    private FloatBuffer mQuad;
    private volatile File mPending;
    private volatile float mFadeTarget = 1f;
    private float mFade = 0f;
    private long mLastDraw;

    public DancerView(Context context) {
        super(context);
        setOpaque(false);
        setSurfaceTextureListener(this);
    }

    /** this dancer from now on (fades the one there out first); null: none */
    public void play(File video) {
        mPending = video;
        if (mGl != null) mGl.post(this::switchIfPending);
    }

    // ------------------------------------------------------------------------------------------------------------------ GL thread

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        mThread = new HandlerThread("dancer-gl");
        mThread.start();
        mGl = new Handler(mThread.getLooper());
        mGl.post(() -> {
            try {
                setUpGl(st);
                switchIfPending();
            } catch (Throwable t) {
                Log.e(TAG, "gl: " + t);
            }
        });
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        Handler gl = mGl;
        HandlerThread thread = mThread;
        mGl = null;
        if (gl != null) {
            gl.post(() -> {
                releasePlayer();
                tearDownGl();
                st.release();
                if (thread != null) thread.quitSafely();
            });
        } else {
            st.release();
        }
        return false;       // released by tearDownGl (with the EGL surface on it gone first)
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
    }

    private void switchIfPending() {
        File next = mPending;
        if (next == null || mGl == null) return;
        if (mPlayer != null && mFade > 0.02f) {
            // the one there fades out first, then this one
            mFadeTarget = 0f;
            mGl.postDelayed(this::switchIfPending, 60);
            drawFrame(false);
            return;
        }
        mPending = null;
        releasePlayer();
        try {
            MediaPlayer p = new MediaPlayer();
            p.setDataSource(next.getPath());
            p.setSurface(mVideoSurface);
            p.setLooping(true);
            p.setVolume(0f, 0f);
            p.setOnPreparedListener(mp -> {
                mFadeTarget = 1f;
                mp.start();
            });
            p.setOnErrorListener((mp, what, extra) -> {
                Log.w(TAG, "dancer " + next.getName() + ": " + what + "/" + extra);
                return true;
            });
            mPlayer = p;
            p.prepareAsync();
        } catch (Exception e) {
            Log.w(TAG, "dancer " + next.getName() + ": " + e);
        }
    }

    private void releasePlayer() {
        MediaPlayer p = mPlayer;
        mPlayer = null;
        if (p != null) {
            try {
                p.release();
            } catch (Exception ignored) {
            }
        }
    }

    private void setUpGl(SurfaceTexture target) {
        mDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        EGL14.eglInitialize(mDisplay, v, 0, v, 1);
        int[] attrs = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE};
        EGLConfig[] configs = new EGLConfig[1];
        int[] n = new int[1];
        EGL14.eglChooseConfig(mDisplay, attrs, 0, configs, 0, 1, n, 0);
        mContext = EGL14.eglCreateContext(mDisplay, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        mSurface = EGL14.eglCreateWindowSurface(mDisplay, configs[0], target, new int[] {EGL14.EGL_NONE}, 0);
        EGL14.eglMakeCurrent(mDisplay, mSurface, mSurface, mContext);

        mProgram = program(VS, FS);
        mPosLoc = GLES20.glGetAttribLocation(mProgram, "aPos");
        mUvLoc = GLES20.glGetAttribLocation(mProgram, "aUv");
        mStLoc = GLES20.glGetUniformLocation(mProgram, "uSt");
        mFadeLoc = GLES20.glGetUniformLocation(mProgram, "uFade");
        float[] quad = {-1, -1, 0, 0, 1, -1, 1, 0, -1, 1, 0, 1, 1, 1, 1, 1};
        mQuad = ByteBuffer.allocateDirect(quad.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        mQuad.put(quad).position(0);

        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        mTex = t[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, mTex);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        mVideoTexture = new SurfaceTexture(mTex);
        mVideoTexture.setOnFrameAvailableListener(st -> {
            Handler gl = mGl;
            if (gl != null) gl.post(() -> drawFrame(true));
        });
        mVideoSurface = new Surface(mVideoTexture);
        GLES20.glClearColor(0f, 0f, 0f, 0f);
        clear();
    }

    private void clear() {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        EGL14.eglSwapBuffers(mDisplay, mSurface);
    }

    private void drawFrame(boolean newFrame) {
        if (mSurface == EGL14.EGL_NO_SURFACE || mVideoTexture == null) return;
        try {
            if (newFrame) mVideoTexture.updateTexImage();
            mVideoTexture.getTransformMatrix(mSt);
        } catch (Exception e) {
            return;
        }
        // the fade follows the time (0.4 s), whatever the frame rate
        long now = android.os.SystemClock.uptimeMillis();
        float step = mLastDraw == 0 ? 0.1f : Math.min(1f, (now - mLastDraw) / 400f);
        mLastDraw = now;
        mFade = mFade < mFadeTarget ? Math.min(mFadeTarget, mFade + step) : Math.max(mFadeTarget, mFade - step);

        int w = getWidth(), h = getHeight();
        GLES20.glViewport(0, 0, w, h);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(mProgram);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, mTex);
        GLES20.glUniformMatrix4fv(mStLoc, 1, false, mSt, 0);
        GLES20.glUniform1f(mFadeLoc, mFade);
        mQuad.position(0);
        GLES20.glVertexAttribPointer(mPosLoc, 2, GLES20.GL_FLOAT, false, 16, mQuad);
        GLES20.glEnableVertexAttribArray(mPosLoc);
        mQuad.position(2);
        GLES20.glVertexAttribPointer(mUvLoc, 2, GLES20.GL_FLOAT, false, 16, mQuad);
        GLES20.glEnableVertexAttribArray(mUvLoc);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        EGL14.eglSwapBuffers(mDisplay, mSurface);
        // fading while the video stands (paused, between two): drawn on till it's done
        if (Math.abs(mFade - mFadeTarget) > 0.001f && mGl != null) {
            mGl.postDelayed(() -> drawFrame(false), 30);
        }
    }

    private void tearDownGl() {
        if (mVideoSurface != null) mVideoSurface.release();
        if (mVideoTexture != null) mVideoTexture.release();
        mVideoSurface = null;
        mVideoTexture = null;
        if (mDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(mDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (mSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(mDisplay, mSurface);
            if (mContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(mDisplay, mContext);
            EGL14.eglTerminate(mDisplay);
        }
        mSurface = EGL14.EGL_NO_SURFACE;
        mContext = EGL14.EGL_NO_CONTEXT;
        mDisplay = EGL14.EGL_NO_DISPLAY;
    }

    private static int program(String vs, String fs) {
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs));
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs));
        GLES20.glLinkProgram(p);
        return p;
    }

    private static int shader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) Log.e(TAG, "shader: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }
}
