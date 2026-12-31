package com.bruno.lince.ai;

import com.bruno.lince.Settings;
import com.bruno.lince.gl.GlRenderer;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Assistente de cena: olha a análise da imagem (exposição, cortes, cor, tom de pele, céu, verde), os rostos
 * detectados e o nível, e sugere UMA coisa por vez, com ação de um toque. Só mostra o que se repete por
 * duas leituras seguidas (sem piscar) e respeita o "dispensar" por um minuto.
 */
public final class SceneAssistant {
    public static final int A_NONE = 0, A_HDR = 1, A_EV_DOWN = 2, A_EV_UP = 3, A_FACE = 4, A_LOOK = 5, A_ND = 6;

    public static final class Tip {
        public final String key, text, action, lookId;
        public final int code;

        Tip(String key, String text, String action, int code, String lookId) {
            this.key = key; this.text = text; this.action = action; this.code = code; this.lookId = lookId;
        }
    }

    private final Map<String, Long> dismissed = new HashMap<>();
    private String pendingKey;
    private int pendingHits, missHits;
    private Tip shown;
    /** Diagnóstico completo da última leitura, para o painel da IA. */
    public String report = "Aponte a câmera para a cena.";
    public String suggestedLook, suggestedName;

    public void dismiss(String key) { dismissed.put(key, System.currentTimeMillis() + 60_000); }

    /** Avalia ~1×/s. Devolve a dica a mostrar (ou null). */
    public Tip evaluate(GlRenderer.Analysis a, int faces, float roll, Settings s, int iso, boolean front, boolean recording) {
        Tip t = rules(a, faces, roll, s, iso, front, recording);
        long now = System.currentTimeMillis();
        if (t != null) {
            Long until = dismissed.get(t.key);
            if (until != null && until > now) t = null;
        }
        if (t == null) {
            if (shown != null && ++missHits >= 2) { shown = null; missHits = 0; }
            pendingKey = null;
            pendingHits = 0;
            return shown;
        }
        missHits = 0;
        if (shown != null && shown.key.equals(t.key)) { shown = t; return shown; }
        if (t.key.equals(pendingKey)) pendingHits++;
        else { pendingKey = t.key; pendingHits = 1; }
        if (pendingHits >= 2) shown = t;
        return shown;
    }

    private Tip rules(GlRenderer.Analysis a, int faces, float roll, Settings s, int iso, boolean front, boolean recording) {
        boolean video = !s.photo;
        boolean autoExp = !(s.mIso && s.mShutter);
        StringBuilder r = new StringBuilder();
        r.append(String.format(Locale.ROOT, "Luz média %d%% · estourado %.1f%% · preto puro %.1f%% · contraste %.2f\n",
                Math.round(a.mean * 100), a.clip * 100, a.crush * 100, a.contrast));
        r.append(String.format(Locale.ROOT, "Rostos %d · pele %.0f%% · céu %.0f%% · verde %.0f%% · ISO %d",
                faces, a.skin * 100, a.topBlue * 100, a.green * 100, iso));
        String cast = colorCast(a);
        if (cast != null) r.append("\n").append(cast);
        // look sugerido pela cena
        suggestedLook = null;
        suggestedName = null;
        if (faces > 0 || a.skin > 0.10f) { suggestedLook = "pele-suave"; suggestedName = "PELE SUAVE"; }
        else if (a.mean < 0.18f) { suggestedLook = "rua-molhada"; suggestedName = "RUA MOLHADA"; }
        else if (a.topBlue > 0.30f) { suggestedLook = "ceu-profundo"; suggestedName = "CÉU PROFUNDO"; }
        else if (a.green > 0.22f) { suggestedLook = "musgo"; suggestedName = "MUSGO"; }
        else if (a.mean > 0.55f && a.contrast < 0.18f) { suggestedLook = "claro"; suggestedName = "CLARO"; }
        else { suggestedLook = "blockbuster"; suggestedName = "BLOCKBUSTER"; }
        r.append("\nLook que combina: ").append(suggestedName);
        report = r.toString();

        if (video && !front && !s.hdrVideo && !s.rawVideo && a.clip > 0.035f && a.crush > 0.02f && a.contrast > 0.25f)
            return new Tip("hdr", "Contraluz: céu estourando e sombras sem detalhe", "LIGAR HDR", A_HDR, null);
        if (a.clip > 0.06f) {
            if (autoExp) return new Tip("clip", "Altas luzes estourando", "EV −1", A_EV_DOWN, null);
            return new Tip("nd", "Luz demais para a exposição manual", "ND / OBTURADOR", A_ND, null);
        }
        if (faces > 0 && !s.aiFace) return new Tip("face", "Rosto na cena", "FOCO NO ROSTO", A_FACE, null);
        if (faces > 0 && a.mean < 0.28f && autoExp) return new Tip("darkface", "Rosto escuro para o fundo", "EV +0,7", A_EV_UP, null);
        if (a.mean < 0.13f && iso >= 1600 && autoExp) return new Tip("dark", "Pouca luz: ISO " + iso + ", vai ter ruído", "EV +1", A_EV_UP, null);
        if (Math.abs(roll) > 2.5f && Math.abs(roll) < 20f && !recording)
            return new Tip("level", String.format(Locale.ROOT, "Horizonte torto (%.0f°)", Math.abs(roll)), null, A_NONE, null);
        if (!recording && "none".equals(s.lut) && suggestedLook != null)
            return new Tip("look-" + suggestedLook, "Cena pede o look " + suggestedName, "APLICAR", A_LOOK, suggestedLook);
        return null;
    }

    private static String colorCast(GlRenderer.Analysis a) {
        float m = (a.mr + a.mg + a.mb) / 3;
        if (m < 0.05f) return null;
        float rb = (a.mr - a.mb) / m, gm = (a.mg - (a.mr + a.mb) / 2) / m;
        if (rb > 0.35f) return "Luz bem quente (tungstênio?) · trave o WB se misturar fontes";
        if (rb < -0.30f) return "Luz fria/azulada · confira o WB";
        if (gm > 0.18f) return "Dominante verde (fluorescente?) · ajuste o tint";
        return null;
    }
}
