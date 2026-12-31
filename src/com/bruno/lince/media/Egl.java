package com.bruno.lince.media;

import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES30;
import android.view.Surface;

/** Contexto GLES 3 com config "gravável" (serve para encoder e tela), mais um pbuffer para trabalhar sem janela. */
public final class Egl {
    private static final int EGL_RECORDABLE_ANDROID = 0x3142;
    public final EGLDisplay dpy;
    public final EGLContext ctx;
    private final EGLConfig cfg;
    private final EGLSurface pbuf;

    public Egl() {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        EGL14.eglInitialize(dpy, v, 0, v, 1);
        int[] attr = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE};
        EGLConfig[] cf = new EGLConfig[1];
        int[] n = new int[1];
        EGL14.eglChooseConfig(dpy, attr, 0, cf, 0, 1, n, 0);
        cfg = cf[0];
        ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE}, 0);
        pbuf = EGL14.eglCreatePbufferSurface(dpy, cfg, new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        makeCurrent(pbuf);
    }

    public EGLSurface window(Surface s) {
        return EGL14.eglCreateWindowSurface(dpy, cfg, s, new int[]{EGL14.EGL_NONE}, 0);
    }

    public void makeCurrent(EGLSurface s) { EGL14.eglMakeCurrent(dpy, s, s, ctx); }
    public void makePbuffer() { makeCurrent(pbuf); }

    public void swap(EGLSurface s, long ptsNs) {
        if (ptsNs >= 0) EGLExt.eglPresentationTimeANDROID(dpy, s, ptsNs);
        EGL14.eglSwapBuffers(dpy, s);
    }

    public void destroy(EGLSurface s) {
        if (s == null) return;
        makePbuffer();
        EGL14.eglDestroySurface(dpy, s);
    }

    public void release() {
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        EGL14.eglDestroySurface(dpy, pbuf);
        EGL14.eglDestroyContext(dpy, ctx);
        EGL14.eglTerminate(dpy);
    }

    // ── utilidades GL ──

    public static int compile(int type, String src) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            String log = GLES30.glGetShaderInfoLog(s);
            GLES30.glDeleteShader(s);
            throw new RuntimeException("shader: " + log);
        }
        return s;
    }

    public static int link(String vs, String fs) {
        int p = GLES30.glCreateProgram();
        GLES30.glAttachShader(p, compile(GLES30.GL_VERTEX_SHADER, vs));
        GLES30.glAttachShader(p, compile(GLES30.GL_FRAGMENT_SHADER, fs));
        GLES30.glLinkProgram(p);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("link: " + GLES30.glGetProgramInfoLog(p));
        return p;
    }

    /** Desenha um quadrado de tela cheia com aPos (xy) e aTex (uv) no programa atual. */
    public static void quad(int prog) {
        java.nio.FloatBuffer q = QUAD;
        int aPos = GLES30.glGetAttribLocation(prog, "aPos"), aTex = GLES30.glGetAttribLocation(prog, "aTex");
        q.position(0);
        GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, 16, q);
        GLES30.glEnableVertexAttribArray(aPos);
        if (aTex >= 0) {
            q.position(2);
            GLES30.glVertexAttribPointer(aTex, 2, GLES30.GL_FLOAT, false, 16, q);
            GLES30.glEnableVertexAttribArray(aTex);
        }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    private static final java.nio.FloatBuffer QUAD;

    static {
        float[] q = {-1, -1, 0, 0, 1, -1, 1, 0, -1, 1, 0, 1, 1, 1, 1, 1};
        QUAD = java.nio.ByteBuffer.allocateDirect(q.length * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
        QUAD.put(q).position(0);
    }
}
