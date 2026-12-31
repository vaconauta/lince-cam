package com.bruno.lince.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;

import org.tensorflow.lite.DataType;
import org.tensorflow.lite.Interpreter;
import org.tensorflow.lite.Tensor;
import org.tensorflow.lite.gpu.GpuDelegate;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * IA no aparelho (LiteRT / TensorFlow Lite, sem internet):
 * - segmentação de pessoa (MediaPipe Selfie Segmenter, 256×256) → máscara para desfocar o fundo;
 * - detector de objetos (EfficientDet-Lite0, COCO, 320×320) → pessoa, animal, carro... para enquadrar e montar;
 * - nota estética (NIMA MobileNet treinado no AVA, 224×224) → 1 a 10, como fotógrafos avaliariam.
 * Os modelos rodam na GPU quando o delegate aceita; senão na CPU (XNNPACK, 4 threads).
 * Uma instância não é thread-safe: cada thread usa a sua.
 */
public final class Vision {
    private static final String T = "LinceIA";

    public static final class Objects {
        public int n;
        public final float[] box = new float[25 * 4]; // x0,y0,x1,y1 normalizados (y para baixo)
        public final int[] cls = new int[25];
        public final float[] score = new float[25];
    }

    private final Context ctx;
    private Model seg, det, aes;
    public String status = "";

    public Vision(Context c) { ctx = c.getApplicationContext(); }

    // ── modelos ──

    private static final class Model {
        Interpreter it;
        GpuDelegate gpu;
        int inW, inH;
        DataType inType;
        String where;
        ByteBuffer in;

        void close() {
            if (it != null) it.close();
            if (gpu != null) gpu.close();
        }
    }

    private Model load(String asset, boolean tryGpu) {
        long t0 = System.nanoTime();
        Model m = new Model();
        ByteBuffer buf;
        try (InputStream is = ctx.getAssets().open("ml_" + asset)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(1 << 20);
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = is.read(b)) > 0) bo.write(b, 0, n);
            byte[] all = bo.toByteArray();
            buf = ByteBuffer.allocateDirect(all.length).order(ByteOrder.nativeOrder());
            buf.put(all).rewind();
        } catch (Exception e) {
            Log.e(T, "modelo " + asset, e);
            return null;
        }
        if (tryGpu) {
            try {
                GpuDelegate g = new GpuDelegate();
                Interpreter.Options o = new Interpreter.Options().addDelegate(g);
                m.it = new Interpreter(buf, o);
                m.gpu = g;
                m.where = "GPU";
            } catch (Throwable e) {
                Log.w(T, asset + ": GPU recusou (" + e.getMessage() + "), indo para CPU");
                m.it = null;
            }
        }
        if (m.it == null) {
            Interpreter.Options o = new Interpreter.Options().setNumThreads(4).setUseXNNPACK(true);
            m.it = new Interpreter(buf, o);
            m.where = "CPU";
        }
        Tensor in = m.it.getInputTensor(0);
        int[] s = in.shape();
        m.inH = s[1];
        m.inW = s[2];
        m.inType = in.dataType();
        m.in = ByteBuffer.allocateDirect(in.numBytes()).order(ByteOrder.nativeOrder());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < m.it.getOutputTensorCount(); i++) {
            Tensor o = m.it.getOutputTensor(i);
            sb.append(" out").append(i).append('=').append(o.name()).append(java.util.Arrays.toString(o.shape())).append(o.dataType());
        }
        Log.i(T, String.format(Locale.ROOT, "%s carregado em %s (%d ms) entrada %dx%d %s%s", asset, m.where,
                (System.nanoTime() - t0) / 1_000_000, m.inW, m.inH, m.inType, sb));
        return m;
    }

    private Model seg() { if (seg == null) seg = load("deeplab_v3.tflite", true); return seg; }
    private Model det() { if (det == null) det = load("efficientdet_lite0.tflite", false); return det; }
    private Model aes() { if (aes == null) aes = load("nima_aesthetic_fp16.tflite", true); return aes; }

    public void close() {
        if (seg != null) seg.close();
        if (det != null) det.close();
        if (aes != null) aes.close();
        seg = det = aes = null;
    }

    // ── entrada: imagem ARGB de cima para baixo, qualquer tamanho → tensor do modelo ──

    /** mode 0 = float 0..1, 1 = float −1..1, 2 = uint8. */
    private static void fill(Model m, int[] px, int w, int h, int mode) {
        ByteBuffer b = m.in;
        b.rewind();
        for (int y = 0; y < m.inH; y++) {
            int sy = Math.min(h - 1, (int) ((y + 0.5f) * h / m.inH));
            for (int x = 0; x < m.inW; x++) {
                int sx = Math.min(w - 1, (int) ((x + 0.5f) * w / m.inW));
                int p = px[sy * w + sx];
                int r = (p >> 16) & 255, g = (p >> 8) & 255, bl = p & 255;
                if (mode == 2) { b.put((byte) r); b.put((byte) g); b.put((byte) bl); }
                else if (mode == 1) { b.putFloat(r / 127.5f - 1f); b.putFloat(g / 127.5f - 1f); b.putFloat(bl / 127.5f - 1f); }
                else { b.putFloat(r / 255f); b.putFloat(g / 255f); b.putFloat(bl / 255f); }
            }
        }
        b.rewind();
    }

    // ── segmentação ──

    private float[] segOut;
    private ByteBuffer segBuf;
    private static final int PERSON_VOC = 15; // DeepLab v3 (Pascal VOC): 15 = pessoa

    /** Máscara de pessoa (0..255), size×size, de cima para baixo. Devolve null se o modelo não carregou. */
    public byte[] segment(int[] px, int w, int h, int size) {
        Model m = seg();
        if (m == null) return null;
        fill(m, px, w, h, 1);
        int[] os = m.it.getOutputTensor(0).shape();
        int oh = os[1], ow = os[2], nc = os.length > 3 ? os[3] : 1;
        int n = oh * ow * nc;
        if (segOut == null || segOut.length != n) {
            segOut = new float[n];
            segBuf = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder());
        }
        segBuf.rewind();
        m.it.run(m.in, segBuf);
        segBuf.rewind();
        segBuf.asFloatBuffer().get(segOut);
        byte[] out = new byte[size * size];
        for (int y = 0; y < size; y++) {
            int sy = Math.min(oh - 1, (int) ((y + 0.5f) * oh / size));
            for (int x = 0; x < size; x++) {
                int sx = Math.min(ow - 1, (int) ((x + 0.5f) * ow / size));
                int base = (sy * ow + sx) * nc;
                float p;
                if (nc == 1) p = segOut[base];
                else {
                    // softmax só na classe pessoa
                    float mx = -1e9f;
                    for (int k = 0; k < nc; k++) mx = Math.max(mx, segOut[base + k]);
                    float s = 0;
                    for (int k = 0; k < nc; k++) s += (float) Math.exp(segOut[base + k] - mx);
                    p = (float) Math.exp(segOut[base + PERSON_VOC] - mx) / s;
                }
                out[y * size + x] = (byte) Math.max(0, Math.min(255, Math.round(p * 255)));
            }
        }
        return out;
    }

    // ── detector ──

    private int oBox = -1, oCls = -1, oScore = -1, oNum = -1;
    private boolean checked;
    private float[][][] boxes;
    private float[][] classes, scores;
    private float[] num;

    public Objects detect(int[] px, int w, int h, float minScore) {
        Model m = det();
        if (m == null) return null;
        fill(m, px, w, h, m.inType == DataType.UINT8 ? 2 : 0);
        if (oBox < 0) {
            for (int i = 0; i < m.it.getOutputTensorCount(); i++) {
                Tensor o = m.it.getOutputTensor(i);
                String nm = o.name().toLowerCase(Locale.ROOT);
                int[] s = o.shape();
                if (s.length == 3 && s[2] == 4) oBox = i;
                else if (s.length == 1) oNum = i;
                else if (nm.contains("score")) oScore = i;
                else if (nm.contains("categor") || nm.contains("class")) oCls = i;
                else if (oCls < 0) oCls = i; // ordem padrão: caixas, classes, notas, contagem
                else oScore = i;
            }
            int n = m.it.getOutputTensor(oBox).shape()[1];
            boxes = new float[1][n][4];
            classes = new float[1][n];
            scores = new float[1][n];
            num = new float[1];
        }
        Map<Integer, Object> outs = new HashMap<>();
        outs.put(oBox, boxes);
        outs.put(oCls, classes);
        outs.put(oScore, scores);
        outs.put(oNum, num);
        m.it.runForMultipleInputsOutputs(new Object[]{m.in}, outs);
        if (!checked) {
            // confere pelos valores: notas ficam em 0..1, classes são inteiros (troca se vieram invertidas)
            checked = true;
            float mc = 0, ms = 0;
            for (int i = 0; i < classes[0].length; i++) { mc = Math.max(mc, classes[0][i]); ms = Math.max(ms, scores[0][i]); }
            if (ms > 1.001f && mc <= 1.001f) {
                float[][] t = classes; classes = scores; scores = t;
                int ti = oCls; oCls = oScore; oScore = ti;
                Log.i(T, "detector: classes/notas trocadas");
            }
        }
        Objects r = new Objects();
        int n = Math.min(25, Math.min((int) num[0], boxes[0].length));
        for (int i = 0; i < n; i++) {
            if (scores[0][i] < minScore) continue;
            int k = r.n++;
            float[] b = boxes[0][i]; // ymin, xmin, ymax, xmax
            r.box[k * 4] = clamp(b[1]);
            r.box[k * 4 + 1] = clamp(b[0]);
            r.box[k * 4 + 2] = clamp(b[3]);
            r.box[k * 4 + 3] = clamp(b[2]);
            r.cls[k] = Math.round(classes[0][i]);
            r.score[k] = scores[0][i];
        }
        return r;
    }

    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }

    // ── nota estética ──

    private final float[][] aesOut = new float[1][10];

    /** NIMA: média da distribuição de notas 1..10 (≈5 é mediano, >6 é bom). −1 se indisponível. */
    public float aesthetic(int[] px, int w, int h) {
        Model m = aes();
        if (m == null) return -1;
        fill(m, px, w, h, 1);
        m.it.run(m.in, aesOut);
        float s = 0, tot = 0;
        for (int i = 0; i < 10; i++) { s += (i + 1) * aesOut[0][i]; tot += aesOut[0][i]; }
        return tot > 0 ? s / tot : -1;
    }

    public float aesthetic(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        return aesthetic(px, w, h);
    }

    // ── rótulos COCO (os que importam em pt-BR) ──

    private static final String[] COCO = ("person,bicycle,car,motorcycle,airplane,bus,train,truck,boat,traffic light,fire hydrant,???,stop sign,parking meter,bench,bird,cat,dog,horse,sheep,cow,elephant,bear,zebra,giraffe,???,backpack,umbrella,???,???,handbag,tie,suitcase,frisbee,skis,snowboard,sports ball,kite,baseball bat,baseball glove,skateboard,surfboard,tennis racket,bottle,???,wine glass,cup,fork,knife,spoon,bowl,banana,apple,sandwich,orange,broccoli,carrot,hot dog,pizza,donut,cake,chair,couch,potted plant,bed,???,dining table,???,???,toilet,???,tv,laptop,mouse,remote,keyboard,cell phone,microwave,oven,toaster,sink,refrigerator,???,book,clock,vase,scissors,teddy bear,hair drier,toothbrush").split(",");
    private static final Map<String, String> PT = new HashMap<>();

    static {
        String[] kv = {"person", "PESSOA", "bicycle", "BICICLETA", "car", "CARRO", "motorcycle", "MOTO", "airplane", "AVIÃO", "bus", "ÔNIBUS",
                "train", "TREM", "truck", "CAMINHÃO", "boat", "BARCO", "bird", "PÁSSARO", "cat", "GATO", "dog", "CACHORRO", "horse", "CAVALO",
                "sheep", "OVELHA", "cow", "VACA", "bottle", "GARRAFA", "cup", "COPO", "wine glass", "TAÇA", "banana", "BANANA", "apple", "MAÇÃ",
                "orange", "LARANJA", "pizza", "PIZZA", "cake", "BOLO", "chair", "CADEIRA", "couch", "SOFÁ", "potted plant", "PLANTA", "tv", "TV",
                "laptop", "NOTEBOOK", "keyboard", "TECLADO", "cell phone", "CELULAR", "book", "LIVRO", "clock", "RELÓGIO", "teddy bear", "PELÚCIA",
                "sports ball", "BOLA", "skateboard", "SKATE", "umbrella", "GUARDA-CHUVA", "backpack", "MOCHILA", "dining table", "MESA", "bed", "CAMA",
                "mouse", "MOUSE", "remote", "CONTROLE", "vase", "VASO", "sink", "PIA", "refrigerator", "GELADEIRA", "microwave", "MICRO-ONDAS"};
        for (int i = 0; i < kv.length; i += 2) PT.put(kv[i], kv[i + 1]);
    }

    public static String label(int cls) {
        if (cls < 0 || cls >= COCO.length) return "OBJETO";
        String en = COCO[cls];
        String pt = PT.get(en);
        return pt != null ? pt : en.toUpperCase(Locale.ROOT);
    }

    /** Assunto "vivo" ou que o olho segue: pessoa, animais, veículos. */
    public static boolean isSubject(int cls) {
        return cls == 0 || (cls >= 15 && cls <= 24) || (cls >= 1 && cls <= 8);
    }
}
