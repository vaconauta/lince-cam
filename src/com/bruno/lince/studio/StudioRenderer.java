package com.bruno.lince.studio;

import android.graphics.Bitmap;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;

import com.bruno.lince.develop.Develop;
import com.bruno.lince.gl.GlRenderer;
import com.bruno.lince.gl.Lut;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Revelação na GPU do Estúdio: LUT de cor + claridade, nitidez, vinheta e grão. Também exporta em resolução cheia. */
public final class StudioRenderer implements GLSurfaceView.Renderer {
    private int prog, aPos, aTex, uSrc, uLut, uSize, uMix, uClar, uSharp, uVig, uGrain, uGSize, uAspect, uLod, uTexel, uOrig, uFlip;
    private int srcTex, lutTex;
    private int texW, texH, viewW, viewH;
    private float lutSize = 2;
    private FloatBuffer quad;
    private volatile Bitmap pendingSrc;
    private volatile Lut pendingLut;
    public volatile boolean original;
    public volatile float clarity, sharpen, vig, grain, grainSize = 25;
    public volatile boolean lutOn;
    /** Área da imagem na tela (px, origem no topo), para o toque e o histograma. */
    public final float[] shown = new float[4];
    public volatile int bg = 0xFF0B0B0E;
    public volatile float padL, padT, padR, padB;

    private volatile Bitmap lastSrc;
    private volatile Lut lastLut;

    public void setSource(Bitmap b) { pendingSrc = b; lastSrc = b; }
    public void setLut(Lut l) { pendingLut = l; lastLut = l; }

    public void setSpatial(Develop d) {
        clarity = d.clarity / 100f;
        sharpen = d.sharpen / 100f;
        vig = d.vignette / 100f;
        grain = d.grain / 100f;
        grainSize = d.grainSize;
    }

    public boolean hasImage() { return texW > 0; }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig cfg) {
        prog = GlRenderer.link(VS, FS);
        aPos = GLES30.glGetAttribLocation(prog, "aPos");
        aTex = GLES30.glGetAttribLocation(prog, "aTex");
        uSrc = GLES30.glGetUniformLocation(prog, "uSrc");
        uLut = GLES30.glGetUniformLocation(prog, "uLut");
        uSize = GLES30.glGetUniformLocation(prog, "uSize");
        uMix = GLES30.glGetUniformLocation(prog, "uMix");
        uClar = GLES30.glGetUniformLocation(prog, "uClarity");
        uSharp = GLES30.glGetUniformLocation(prog, "uSharpen");
        uVig = GLES30.glGetUniformLocation(prog, "uVig");
        uGrain = GLES30.glGetUniformLocation(prog, "uGrain");
        uGSize = GLES30.glGetUniformLocation(prog, "uGrainSize");
        uAspect = GLES30.glGetUniformLocation(prog, "uAspect");
        uLod = GLES30.glGetUniformLocation(prog, "uLod");
        uTexel = GLES30.glGetUniformLocation(prog, "uTexel");
        uOrig = GLES30.glGetUniformLocation(prog, "uOriginal");
        uFlip = GLES30.glGetUniformLocation(prog, "uFlip");
        float[] q = {-1, -1, 0, 0, 1, -1, 1, 0, -1, 1, 0, 1, 1, 1, 1, 1};
        quad = ByteBuffer.allocateDirect(q.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(q).position(0);
        int[] t = new int[2];
        GLES30.glGenTextures(2, t, 0);
        srcTex = t[0];
        lutTex = t[1];
        uploadLut(Lut.identity(2));
        texW = texH = 0;
        // contexto recriado: sobe de novo a imagem e a LUT atuais
        if (lastSrc != null && !lastSrc.isRecycled()) pendingSrc = lastSrc;
        if (lastLut != null) pendingLut = lastLut;
    }

    @Override public void onSurfaceChanged(GL10 gl, int w, int h) {
        viewW = w;
        viewH = h;
    }

    @Override public void onDrawFrame(GL10 gl) {
        Bitmap b = pendingSrc;
        if (b != null) {
            pendingSrc = null;
            texW = b.getWidth();
            texH = b.getHeight();
            uploadSrc(b);
        }
        Lut l = pendingLut;
        if (l != null) {
            pendingLut = null;
            uploadLut(l);
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glViewport(0, 0, viewW, viewH);
        GLES30.glClearColor(((bg >> 16) & 255) / 255f, ((bg >> 8) & 255) / 255f, (bg & 255) / 255f, 1f);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
        if (texW == 0) return;
        float aw = viewW - padL - padR, ah = viewH - padT - padB;
        float ia = texW / (float) texH;
        float w = Math.min(aw, ah * ia), h = w / ia;
        float x = padL + (aw - w) / 2f, y = padT + (ah - h) / 2f;
        shown[0] = x;
        shown[1] = y;
        shown[2] = x + w;
        shown[3] = y + h;
        GLES30.glViewport(Math.round(x), Math.round(viewH - y - h), Math.round(w), Math.round(h));
        draw(true, Math.max(texW, texH));
    }

    private void draw(boolean flip, int fullLong) {
        GLES30.glUseProgram(prog);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex);
        GLES30.glUniform1i(uSrc, 0);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex);
        GLES30.glUniform1i(uLut, 1);
        GLES30.glUniform1f(uSize, lutSize);
        GLES30.glUniform1f(uMix, lutOn ? 1f : 0f);
        GLES30.glUniform1f(uClar, clarity);
        GLES30.glUniform1f(uSharp, sharpen);
        GLES30.glUniform1f(uVig, vig);
        GLES30.glUniform1f(uGrain, grain);
        GLES30.glUniform1f(uGSize, grainSize);
        GLES30.glUniform1f(uAspect, texW / (float) texH);
        GLES30.glUniform1f(uLod, (float) Math.max(1.0, Math.log(Math.max(texW, texH) / 40.0) / Math.log(2)));
        GLES30.glUniform2f(uTexel, 1f / texW, 1f / texH);
        GLES30.glUniform1f(uOrig, original ? 1f : 0f);
        GLES30.glUniform1f(uFlip, flip ? 1f : 0f);
        quad.position(0);
        GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, 16, quad);
        GLES30.glEnableVertexAttribArray(aPos);
        quad.position(2);
        GLES30.glVertexAttribPointer(aTex, 2, GLES30.GL_FLOAT, false, 16, quad);
        GLES30.glEnableVertexAttribArray(aTex);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    private void uploadSrc(Bitmap b) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex);
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0);
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
    }

    private void uploadLut(Lut l) {
        ShortBuffer data = l.half();
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 2);
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGB16F, l.n, l.n, l.n, 0, GLES30.GL_RGB, GLES30.GL_HALF_FLOAT, data);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4);
        lutSize = l.n;
    }

    /**
     * Exporta na resolução cheia (chamar na thread do GL). A imagem cheia sobe no lugar da prévia
     * e a prévia volta no fim. Retorna o bitmap revelado (ou null se não couber).
     */
    public Bitmap export(Bitmap full, Bitmap preview) {
        int[] max = new int[1];
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, max, 0);
        int w = full.getWidth(), h = full.getHeight();
        if (w > max[0] || h > max[0]) return null;
        int pw = texW, ph = texH;
        texW = w;
        texH = h;
        uploadSrc(full);
        int[] f = new int[1], t = new int[1];
        GLES30.glGenTextures(1, t, 0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[0]);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
        GLES30.glGenFramebuffers(1, f, 0);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, f[0]);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, t[0], 0);
        GLES30.glViewport(0, 0, w, h);
        boolean orig = original;
        original = false;
        draw(false, Math.max(w, h));
        original = orig;
        ByteBuffer buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 4);
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glDeleteFramebuffers(1, f, 0);
        GLES30.glDeleteTextures(1, t, 0);
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        buf.position(0);
        out.copyPixelsFromBuffer(buf);
        // volta a prévia
        texW = pw;
        texH = ph;
        if (preview != null) uploadSrc(preview);
        return out;
    }

    private static final String VS =
            "#version 300 es\n" +
            "in vec4 aPos; in vec2 aTex; uniform float uFlip; out vec2 vTex;\n" +
            "void main(){ gl_Position = aPos; vTex = vec2(aTex.x, uFlip > 0.5 ? 1.0 - aTex.y : aTex.y); }\n";

    private static final String FS =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "precision highp sampler3D;\n" +
            "uniform sampler2D uSrc; uniform sampler3D uLut; uniform float uSize; uniform float uMix;\n" +
            "uniform float uClarity; uniform float uSharpen; uniform float uVig; uniform float uGrain; uniform float uGrainSize;\n" +
            "uniform float uAspect; uniform float uLod; uniform vec2 uTexel; uniform float uOriginal;\n" +
            "in vec2 vTex; out vec4 o;\n" +
            GlRenderer.FX_GLSL +
            "float luma(vec3 c){ return dot(c, vec3(0.2126, 0.7152, 0.0722)); }\n" +
            "vec3 lut(vec3 c){ return texture(uLut, clamp(c, 0.0, 1.0) * ((uSize - 1.0) / uSize) + 0.5 / uSize).rgb; }\n" +
            "void main(){\n" +
            "  vec3 c = texture(uSrc, vTex).rgb;\n" +
            "  if (uOriginal > 0.5) { o = vec4(c, 1.0); return; }\n" +
            "  if (uSharpen > 0.0) {\n" +
            "    vec3 n = texture(uSrc, vTex + vec2(uTexel.x, 0.0)).rgb + texture(uSrc, vTex - vec2(uTexel.x, 0.0)).rgb\n" +
            "           + texture(uSrc, vTex + vec2(0.0, uTexel.y)).rgb + texture(uSrc, vTex - vec2(0.0, uTexel.y)).rgb;\n" +
            "    vec3 d = c - n * 0.25;\n" +
            "    c += clamp(d, -0.12, 0.12) * uSharpen * 2.2;\n" +
            "  }\n" +
            "  if (uClarity != 0.0) {\n" +
            "    vec2 s = uTexel * exp2(uLod) * 0.6;\n" +
            "    vec3 b = textureLod(uSrc, vTex, uLod).rgb * 0.4\n" +
            "           + (textureLod(uSrc, vTex + vec2(s.x, s.y), uLod).rgb + textureLod(uSrc, vTex + vec2(-s.x, s.y), uLod).rgb\n" +
            "           +  textureLod(uSrc, vTex + vec2(s.x, -s.y), uLod).rgb + textureLod(uSrc, vTex + vec2(-s.x, -s.y), uLod).rgb) * 0.15;\n" +
            "    float y = luma(c), yb = luma(b);\n" +
            "    float m = 1.0 - pow(abs(2.0 * y - 1.0), 2.0);\n" +
            "    float k = (y - yb) * uClarity * 1.3 * m;\n" +
            "    c = c + k;\n" +
            "  }\n" +
            "  c = clamp(c, 0.0, 1.0);\n" +
            "  if (uMix > 0.001) c = mix(c, lut(c), uMix);\n" +
            "  c = fx(c, vTex, uVig, uGrain, uGrainSize, uAspect, 0.0);\n" +
            "  o = vec4(c, 1.0);\n" +
            "}\n";
}
