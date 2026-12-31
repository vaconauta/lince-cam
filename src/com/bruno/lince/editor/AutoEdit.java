package com.bruno.lince.editor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.MediaMetadataRetriever;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * "Montagem IA": assiste a cada clipe (amostras a cada ~0,5 s), dá nota a cada momento — nitidez, exposição,
 * movimento útil (sem tremedeira), rostos — escolhe os melhores trechos e monta o filme cortando no tempo
 * da música (andamento detectado pela energia dos ataques). Não toca nos arquivos: só gera um projeto novo.
 */
final class AutoEdit {
    interface Progress { void onProgress(String what, float f); }
    static volatile boolean cancel;

    static final class Result {
        Project project;
        String report;
    }

    private static final class Sample { long us; float sharp, expo, motion, faces, aes = -1, score; String what; }
    private static final class Pick { int clip; long in, out; float score; }

    static String describe(Context c) {
        return "IA no aparelho (LiteRT, sem internet): uma rede neural treinada em 250 mil fotos avaliadas por fotógrafos (NIMA/AVA) dá nota estética a cada segundo de cada clipe; "
                + "um detector de objetos (EfficientDet, 80 classes) acha pessoas, animais e veículos. Somado a nitidez, exposição e movimento, escolhe os melhores trechos e corta no tempo da música.";
    }

    static Result run(Context c, Project src, float targetSecs, Progress prog) {
        int nClips = src.clips.size();
        List<List<Sample>> all = new ArrayList<>();
        int faceTotal = 0;
        com.bruno.lince.ml.Vision vis = new com.bruno.lince.ml.Vision(c);
        for (int i = 0; i < nClips; i++) {
            Project.Clip k = src.clips.get(i);
            final int ci = i;
            if (cancel) break;
            List<Sample> ss = analyze(c, vis, k, f -> prog.onProgress("Assistindo clipe " + (ci + 1) + "/" + nClips, (ci + f) / (nClips + 1f)));
            all.add(ss);
            for (Sample s : ss) if (s.faces > 0) faceTotal++;
        }
        vis.close();
        float aesSum = 0; int aesN = 0;
        java.util.Map<String, Integer> seen = new java.util.HashMap<>();
        for (List<Sample> ss : all) for (Sample s : ss) {
            if (s.aes > 0) { aesSum += s.aes; aesN++; }
            if (s.what != null) seen.merge(s.what, 1, Integer::sum);
        }
        // andamento da música
        prog.onProgress("Ouvindo a música", nClips / (nClips + 1f));
        double beatUs = 0, phaseUs = 0, bpm = 0;
        if (src.music != null) {
            double[] b = beat(c, src);
            bpm = b[0];
            if (bpm > 0) { beatUs = 60e6 / bpm; phaseUs = b[1]; }
        }
        long seg;
        if (beatUs > 0) {
            seg = (long) (beatUs * 4);
            if (seg < 1_600_000) seg = (long) (beatUs * 8);
            if (seg > 4_500_000) seg = (long) (beatUs * 2);
        } else seg = 2_500_000;
        // total disponível
        long avail = 0;
        for (Project.Clip k : src.clips) avail += k.outUs - k.inUs;
        long target = (long) (targetSecs * 1e6);
        if (target <= 0) target = Math.min(60_000_000L, Math.max(10_000_000L, avail * 2 / 5));
        target = Math.min(target, avail);
        int want = (int) Math.max(1, Math.round(target / (double) seg));

        // janelas candidatas
        List<Pick> cands = new ArrayList<>();
        for (int i = 0; i < nClips; i++) {
            Project.Clip k = src.clips.get(i);
            List<Sample> ss = all.get(i);
            long len = k.outUs - k.inUs;
            if (len < seg) {
                if (len >= 800_000) {
                    Pick p = new Pick();
                    p.clip = i; p.in = k.inUs; p.out = k.outUs; p.score = mean(ss, k.inUs, k.outUs) * 0.9f;
                    cands.add(p);
                }
                continue;
            }
            for (long a = k.inUs; a + seg <= k.outUs; a += 250_000) {
                Pick p = new Pick();
                p.clip = i; p.in = a; p.out = a + seg; p.score = mean(ss, a, a + seg);
                cands.add(p);
            }
        }
        Collections.sort(cands, (x, y) -> Float.compare(y.score, x.score));
        List<Pick> chosen = new ArrayList<>();
        int[] perClip = new int[nClips];
        // 1ª passada: o melhor trecho de cada clipe (se for aceitável); 2ª: o resto pela nota, com variedade
        for (Pick p : cands) {
            if (chosen.size() >= want) break;
            if (perClip[p.clip] > 0 || p.score < 0.25f || overlaps(chosen, p)) continue;
            chosen.add(p);
            perClip[p.clip]++;
        }
        for (Pick p : cands) {
            if (chosen.size() >= want) break;
            if (overlaps(chosen, p)) continue;
            if (perClip[p.clip] >= 1 + want / Math.max(1, nClips)) continue;
            chosen.add(p);
            perClip[p.clip]++;
        }
        Collections.sort(chosen, (x, y) -> x.clip != y.clip ? Integer.compare(x.clip, y.clip) : Long.compare(x.in, y.in));

        Project out = src.copy();
        out.clips.clear();
        for (int j = 0; j < chosen.size(); j++) {
            Pick p = chosen.get(j);
            Project.Clip k = src.clips.get(p.clip).copy();
            k.inUs = p.in;
            k.outUs = p.out;
            k.speed = 1f;
            k.transition = Project.T_CUT;
            out.clips.add(k);
        }
        if (beatUs > 0) out.musicInUs = (long) phaseUs;
        Result r = new Result();
        r.project = out;
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "%d trechos de %d clipes · %.1f s", chosen.size(), nClips, out.durationUs() / 1e6));
        if (bpm > 0) sb.append(String.format(Locale.ROOT, " · música a %.0f BPM, corte a cada %.1f s", bpm, seg / 1e6));
        else if (src.music == null) sb.append(" · sem música: cortes de 2,5 s");
        if (aesN > 0) sb.append(String.format(Locale.ROOT, " · nota estética média %.1f/10", aesSum / aesN));
        if (!seen.isEmpty()) {
            List<java.util.Map.Entry<String, Integer>> es = new ArrayList<>(seen.entrySet());
            Collections.sort(es, (x, y) -> y.getValue() - x.getValue());
            sb.append(" · viu: ");
            for (int q = 0; q < Math.min(4, es.size()); q++) sb.append(q > 0 ? ", " : "").append(es.get(q).getKey().toLowerCase(Locale.ROOT));
        }
        r.report = sb.toString();
        prog.onProgress("Pronto", 1f);
        return r;
    }

    private static boolean overlaps(List<Pick> ch, Pick p) {
        for (Pick q : ch) if (q.clip == p.clip && p.in < q.out + 300_000 && p.out > q.in - 300_000) return true;
        return false;
    }

    private static float mean(List<Sample> ss, long a, long b) {
        float s = 0;
        int n = 0;
        for (Sample x : ss) if (x.us >= a && x.us < b) { s += x.score; n++; }
        return n == 0 ? 0.3f : s / n;
    }

    // ── visão ──

    interface F { void on(float f); }

    private static List<Sample> analyze(Context c, com.bruno.lince.ml.Vision vis, Project.Clip k, F prog) {
        List<Sample> out = new ArrayList<>();
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(c, k.uri);
            long len = k.outUs - k.inUs;
            int n = (int) Math.max(2, Math.min(60, len / 1_000_000)); // 1 por segundo, só quadros-chave (rápido)
            int[] prev = null;
            for (int i = 0; i < n; i++) {
                long us = k.inUs + len * i / n + len / (2L * n);
                if (cancel) break;
                Bitmap b = r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320);
                prog.on(i / (float) n);
                if (b == null) continue;
                Sample s = new Sample();
                s.us = us;
                int w = 96, h = Math.max(2, Math.round(96f * b.getHeight() / b.getWidth()));
                Bitmap sm = Bitmap.createScaledBitmap(b, w, h, true);
                int[] px = new int[w * h];
                sm.getPixels(px, 0, w, 0, 0, w, h);
                sm.recycle();
                float[] y = new float[w * h];
                float mean = 0, clip = 0, crush = 0;
                for (int j = 0; j < px.length; j++) {
                    int p = px[j];
                    float v = (0.2126f * ((p >> 16) & 255) + 0.7152f * ((p >> 8) & 255) + 0.0722f * (p & 255)) / 255f;
                    y[j] = v;
                    mean += v;
                    if (v > 0.97f) clip++;
                    if (v < 0.03f) crush++;
                }
                mean /= px.length;
                clip /= px.length;
                crush /= px.length;
                // nitidez: variância do laplaciano
                double lap = 0, lap2 = 0;
                int m = 0;
                for (int yy = 1; yy < h - 1; yy++) for (int xx = 1; xx < w - 1; xx++) {
                    int q = yy * w + xx;
                    float L = 4 * y[q] - y[q - 1] - y[q + 1] - y[q - w] - y[q + w];
                    lap += L; lap2 += L * L; m++;
                }
                double var = lap2 / m - (lap / m) * (lap / m);
                s.sharp = (float) Math.min(1, Math.sqrt(var) / 0.08);
                s.expo = 1f - Math.min(1f, Math.abs(mean - 0.45f) * 1.6f + clip * 3 + crush * 2);
                if (prev != null && prev.length == px.length) {
                    double d = 0;
                    for (int j = 0; j < px.length; j++) d += Math.abs(((px[j] >> 8) & 255) - ((prev[j] >> 8) & 255));
                    d /= px.length * 255.0;
                    // amostras a ~1 s: movimento ideal ~6–20%; parado é chato, acima de ~45% é chicote/tremedeira
                    s.motion = (float) (d < 0.06 ? d / 0.06 * 0.7 : d < 0.20 ? 1 : Math.max(0, 1 - (d - 0.20) / 0.25));
                } else s.motion = 0.6f;
                prev = px;
                // IA de verdade: nota estética (NIMA) + assuntos (EfficientDet) no quadro em 320 px
                int bw = b.getWidth(), bh = b.getHeight();
                int[] full = new int[bw * bh];
                b.getPixels(full, 0, bw, 0, 0, bw, bh);
                s.aes = vis.aesthetic(full, bw, bh);
                com.bruno.lince.ml.Vision.Objects ob = vis.detect(full, bw, bh, 0.45f);
                float subj = 0, bestA = 0;
                if (ob != null) for (int j = 0; j < ob.n; j++) {
                    float ar = (ob.box[j * 4 + 2] - ob.box[j * 4]) * (ob.box[j * 4 + 3] - ob.box[j * 4 + 1]);
                    boolean live = com.bruno.lince.ml.Vision.isSubject(ob.cls[j]);
                    // assunto com tamanho bom no quadro (nem minúsculo nem cortado) vale mais
                    float v = (live ? 1f : 0.45f) * ob.score[j] * Math.min(1f, ar / 0.06f) * (ar > 0.85f ? 0.6f : 1f);
                    subj = Math.max(subj, v);
                    if (ar * ob.score[j] > bestA) { bestA = ar * ob.score[j]; s.what = com.bruno.lince.ml.Vision.label(ob.cls[j]); }
                }
                s.faces = Math.min(1f, subj);
                b.recycle();
                float aesN = s.aes > 0 ? Math.max(0f, Math.min(1f, (s.aes - 3.6f) / 2.4f)) : 0.5f;
                s.score = 0.34f * aesN + 0.20f * s.sharp + 0.16f * s.expo + 0.12f * s.motion + 0.18f * s.faces;
                out.add(s);
            }
        } catch (Exception e) {
            android.util.Log.w("LinceEdit", "análise", e);
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
        // amostras tremidas logo após um chicote também perdem pontos (suaviza com vizinhos)
        for (int i = 1; i < out.size() - 1; i++) {
            Sample a = out.get(i - 1), b = out.get(i), d = out.get(i + 1);
            b.score = b.score * 0.6f + (a.score + d.score) * 0.2f;
        }
        return out;
    }

    // ── ouvido: andamento ──

    /** {bpm, fase em µs da primeira batida forte} pela autocorrelação do fluxo de energia. */
    static double[] beat(Context c, Project p) {
        int rate = 8000;
        float[] m = AudioMix.Source.readMono(c, p.music, rate, 75);
        int hop = 160; // 20 ms
        int nf = m.length / hop;
        if (nf < 200) return new double[]{0, 0};
        double[] e = new double[nf], flux = new double[nf];
        for (int i = 0; i < nf; i++) {
            double s = 0;
            for (int j = 0; j < hop; j++) { float v = m[i * hop + j]; s += v * v; }
            e[i] = Math.log(1e-6 + s / hop);
        }
        for (int i = 1; i < nf; i++) flux[i] = Math.max(0, e[i] - e[i - 1]);
        double mean = 0;
        for (double v : flux) mean += v;
        mean /= nf;
        for (int i = 0; i < nf; i++) flux[i] = Math.max(0, flux[i] - mean);
        // 70–170 BPM → período de 17,6 a 42,9 quadros de 20 ms
        int lo = 17, hi = 43;
        double best = 0;
        int bestLag = 0;
        for (int lag = lo; lag <= hi; lag++) {
            double s = 0;
            for (int i = lag; i < nf; i++) s += flux[i] * flux[i - lag];
            double bpm = 3000.0 / lag;
            s *= Math.exp(-Math.pow(Math.log(bpm / 118.0) / 0.6, 2)); // preferência suave por andamentos comuns
            if (s > best) { best = s; bestLag = lag; }
        }
        if (bestLag == 0) return new double[]{0, 0};
        // refino sub-quadro pela parábola
        double period = bestLag;
        double[] ac = new double[3];
        for (int d = -1; d <= 1; d++) {
            int lag = bestLag + d;
            double s = 0;
            for (int i = lag; i < nf; i++) s += flux[i] * flux[i - lag];
            ac[d + 1] = s;
        }
        double den = ac[0] - 2 * ac[1] + ac[2];
        if (Math.abs(den) > 1e-9) period += 0.5 * (ac[0] - ac[2]) / den;
        // fase: deslocamento que mais cai em ataques
        double bestPh = 0, bestS = -1;
        for (int ph = 0; ph < bestLag; ph++) {
            double s = 0;
            for (double t = ph; t < nf; t += period) s += flux[(int) t];
            if (s > bestS) { bestS = s; bestPh = ph; }
        }
        return new double[]{3000.0 / period, bestPh * 20_000.0};
    }
}
