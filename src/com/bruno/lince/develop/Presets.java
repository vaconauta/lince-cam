package com.bruno.lince.develop;

import static com.bruno.lince.develop.Develop.AQUA;
import static com.bruno.lince.develop.Develop.BLUE;
import static com.bruno.lince.develop.Develop.GREEN;
import static com.bruno.lince.develop.Develop.MAGENTA;
import static com.bruno.lince.develop.Develop.ORANGE;
import static com.bruno.lince.develop.Develop.PURPLE;
import static com.bruno.lince.develop.Develop.RED;
import static com.bruno.lince.develop.Develop.YELLOW;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Looks profissionais embutidos. Cada um é uma revelação completa (luz, cor, HSL, gradação, curva, efeitos):
 * vale na câmera (LUT ao vivo) e no Estúdio, onde dá para ajustar a partir dele.
 */
public final class Presets {
    public static final String[] CATS = {"CINEMA", "FILME", "RETRATO", "PAISAGEM", "NOITE", "P&B", "PRODUTO"};

    public static final class Look {
        public final String id, name, cat, desc;
        public final Develop dev;

        public Look(String id, String name, String cat, String desc, Develop dev) {
            this.id = id;
            this.name = name;
            this.cat = cat;
            this.desc = desc;
            this.dev = dev;
        }
    }

    public static final Look NATURAL = new Look("none", "NATURAL", "", "sem look", new Develop());

    private static List<Look> all;

    private Presets() {}

    private static Develop d() { return new Develop(); }

    public static synchronized List<Look> builtin() {
        if (all != null) return all;
        List<Look> l = new ArrayList<>();

        // ── CINEMA ──
        add(l, "blockbuster", "BLOCKBUSTER", "CINEMA", "pele quente, sombras petróleo",
                d().con(22).hi(-28).sh(8).bl(-8).vib(12).sat(-6)
                        .hsl(ORANGE, 0, 10, 4).hsl(BLUE, -12, 12, -10).hsl(AQUA, 18, 10, -6).hsl(GREEN, 25, -25, -5)
                        .shadowTone(198, 48).highTone(36, 34).bal(-10).curve(-6, 0, 2, -6).vig(-12));
        add(l, "duna", "DUNA", "CINEMA", "deserto quente e seco",
                d().temp(22).tint(5).con(16).hi(-20).fade(10).sat(-12)
                        .hsl(BLUE, -10, -35, -5).hsl(GREEN, -25, -40, -5).hsl(ORANGE, 0, 8, 6)
                        .highTone(40, 28).shadowTone(28, 18).vig(-15).grain(8, 20));
        add(l, "indie", "INDIE", "CINEMA", "lavado, verde nas sombras",
                d().con(-10).fade(26).sat(-16).temp(5).hi(-12)
                        .shadowTone(172, 26).highTone(52, 16).hsl(GREEN, -8, -15, 0).vig(-16).grain(14, 25));
        add(l, "epico-frio", "ÉPICO FRIO", "CINEMA", "azul aço, contraste alto",
                d().temp(-16).con(26).hi(-32).bl(-12).sat(-18)
                        .shadowTone(214, 38).highTone(200, 10).hsl(ORANGE, 0, -10, 0).clarity(15).vig(-18));
        add(l, "drama", "DRAMA", "CINEMA", "denso, dessaturado",
                d().con(34).hi(-40).sh(-8).bl(-16).sat(-22)
                        .shadowTone(220, 14).highTone(42, 10).curve(-8, -4, 2, -4).clarity(20).vig(-28));
        add(l, "western", "WESTERN", "CINEMA", "âmbar sujo, pretos lavados",
                d().temp(18).tint(4).con(12).fade(16).sat(-20)
                        .hsl(BLUE, 0, -45, 0).hsl(GREEN, -20, -40, 0).hsl(ORANGE, -4, 6, 2)
                        .highTone(42, 30).shadowTone(30, 22).vig(-22).grain(18, 35));

        // ── FILME ──
        add(l, "ambar400", "ÂMBAR 400", "FILME", "negativo quente de rua",
                d().temp(12).con(10).fade(18).sat(-6)
                        .hsl(GREEN, -25, -22, 0).hsl(BLUE, -14, -10, 0).hsl(ORANGE, 0, 4, 4)
                        .highTone(44, 24).shadowTone(190, 16).curve(4, 0, 0, -6).grain(24, 30));
        add(l, "verde160", "VERDE 160", "FILME", "retrato com verdes frios",
                d().temp(-3).tint(-6).con(-4).fade(12)
                        .hsl(GREEN, 16, -10, 0).hsl(RED, 0, -6, 0).hsl(ORANGE, 0, -4, 6).hsl(BLUE, -6, -8, 0)
                        .shadowTone(160, 20).highTone(60, 8).grain(14, 20));
        add(l, "slide50", "SLIDE 50", "FILME", "cromo saturado, pretos fundos",
                d().con(30).sat(18).vib(10).bl(-22).hi(-12)
                        .hsl(BLUE, 0, 20, -16).hsl(RED, 0, 10, 0).hsl(GREEN, -6, 6, -6)
                        .shadowTone(232, 16).grain(10, 15).vig(-12));
        add(l, "anos70", "ANOS 70", "FILME", "desbotado e quente",
                d().fade(34).temp(18).tint(8).sat(-24).con(-8)
                        .highTone(40, 30).shadowTone(28, 22).hsl(BLUE, 10, -20, 0).grain(30, 40).vig(-22));
        add(l, "instantaneo", "INSTANTÂNEO", "FILME", "foto instantânea antiga",
                d().fade(30).con(-14).temp(8).tint(-8).hi(-22).sat(-10)
                        .shadowTone(170, 30).highTone(50, 22).clarity(-10).vig(-26).grain(16, 30));

        // ── RETRATO ──
        add(l, "pele-suave", "PELE SUAVE", "RETRATO", "pele limpa e luminosa",
                d().exp(0.1f).con(-10).hi(-22).sh(14).vib(14).temp(5)
                        .hsl(ORANGE, 0, -10, 12).hsl(RED, 0, -10, 5).highTone(40, 10).clarity(-20));
        add(l, "editorial", "EDITORIAL", "RETRATO", "revista, fundo neutro",
                d().con(16).sat(-20).fade(8)
                        .hsl(ORANGE, 0, -4, 8).hsl(BLUE, 0, -40, 0).hsl(GREEN, 0, -40, 0)
                        .shadowTone(210, 12).highTone(40, 12).clarity(10));
        add(l, "golden-hour", "GOLDEN HOUR", "RETRATO", "fim de tarde dourado",
                d().temp(24).tint(5).hi(-16).sh(10).vib(14)
                        .highTone(40, 36).midTone(30, 10).hsl(ORANGE, 0, 6, 4).vig(-16));
        add(l, "claro", "CLARO", "RETRATO", "leve, arejado, sem sombras",
                d().exp(0.18f).hi(-32).sh(22).wh(10).bl(6).con(4).vib(10).sat(-6).temp(-3)
                        .hsl(ORANGE, 0, -6, 8));

        // ── PAISAGEM ──
        add(l, "vivido", "VÍVIDO", "PAISAGEM", "cor forte, sem estourar o céu",
                d().vib(34).con(14).hi(-46).sh(24).wh(10).bl(-10)
                        .hsl(BLUE, 0, 14, -16).hsl(GREEN, 0, 10, 0).hsl(AQUA, 0, 10, 0).clarity(24));
        add(l, "musgo", "MUSGO", "PAISAGEM", "floresta escura e úmida",
                d().temp(-5).con(10).fade(10)
                        .hsl(GREEN, -20, -26, -16).hsl(YELLOW, -24, -12, 0).hsl(BLUE, 0, -20, 0)
                        .shadowTone(150, 16).clarity(10).vig(-15));
        add(l, "neblina", "NEBLINA", "PAISAGEM", "atmosfera suave e fria",
                d().fade(30).con(-24).hi(-20).sat(-20).temp(-8).wh(-14)
                        .shadowTone(210, 20).clarity(-15));
        add(l, "ceu-profundo", "CÉU PROFUNDO", "PAISAGEM", "azul denso, nuvens com volume",
                d().hi(-40).con(14).vib(20).temp(-4)
                        .hsl(BLUE, 0, 20, -30).hsl(AQUA, 0, 10, -15).clarity(22));

        // ── NOITE ──
        add(l, "neon", "NEON", "NOITE", "cidade cyber, magenta e azul",
                d().temp(-14).tint(14).con(20).bl(-16).vib(20)
                        .hsl(RED, 10, 20, 0).hsl(PURPLE, 0, 30, 0).hsl(MAGENTA, 0, 30, 0).hsl(BLUE, -10, 25, 0)
                        .shadowTone(240, 40).highTone(320, 16));
        add(l, "rua-molhada", "RUA MOLHADA", "NOITE", "sódio contra ciano",
                d().con(20).hi(-30).temp(5).bl(-10)
                        .hsl(ORANGE, 0, 15, 0).hsl(AQUA, 0, 15, 0)
                        .shadowTone(195, 40).highTone(35, 36).clarity(10));
        add(l, "luar", "LUAR", "NOITE", "noite americana azulada",
                d().exp(-0.2f).temp(-30).tint(-5).sat(-34).con(10).hi(-10)
                        .shadowTone(220, 40).vig(-30));
        add(l, "fogueira", "FOGUEIRA", "NOITE", "luz quente de tungstênio",
                d().temp(20).con(15).bl(-10)
                        .hsl(ORANGE, 0, 15, 5).hsl(RED, 0, 10, 0).shadowTone(15, 20).vig(-25));

        // ── P&B ──
        add(l, "prata", "PRATA", "P&B", "preto e branco clássico",
                d().bw().con(20).hsl(RED, 0, 0, 10).hsl(ORANGE, 0, 0, 12).hsl(BLUE, 0, 0, -22).clarity(15).grain(10, 20));
        add(l, "noir", "NOIR", "P&B", "contraste duro, policial",
                d().bw().con(45).hi(-20).bl(-26).curve(-10, -10, 5, 10).hsl(BLUE, 0, 0, -30)
                        .clarity(20).vig(-36).grain(20, 25));
        add(l, "selenio", "SELÊNIO", "P&B", "virado frio, ar de galeria",
                d().bw().con(15).fade(10).shadowTone(230, 30).highTone(45, 14).grain(10, 18));
        add(l, "grafite", "GRAFITE", "P&B", "suave, granulado",
                d().bw().con(-15).fade(25).hi(-10).clarity(-5).grain(34, 45));

        // ── PRODUTO ──
        add(l, "branco-puro", "BRANCO PURO", "PRODUTO", "fundo branco de loja",
                d().exp(0.2f).wh(25).hi(-15).sh(15).con(10).vib(10).bl(5).temp(-5).clarity(10));
        add(l, "comida", "COMIDA", "PRODUTO", "apetitoso, quente e vivo",
                d().temp(10).vib(25).sat(5).con(15).sh(10)
                        .hsl(RED, 3, 10, 0).hsl(ORANGE, 0, 15, 5).hsl(YELLOW, 0, 10, 0).hsl(GREEN, 0, 15, 0).clarity(15));
        add(l, "luxo", "LUXO", "PRODUTO", "escuro, dourado, premium",
                d().exp(-0.15f).con(25).bl(-20).hi(-20).sat(-15)
                        .highTone(45, 20).shadowTone(220, 10).clarity(15).vig(-30));
        add(l, "pastel", "PASTEL", "PRODUTO", "tons suaves, rosa e menta",
                d().exp(0.15f).fade(25).con(-20).sat(-20).vib(15).temp(3).tint(5)
                        .highTone(330, 10).shadowTone(190, 15));

        all = Collections.unmodifiableList(l);
        return all;
    }

    private static void add(List<Look> l, String id, String name, String cat, String desc, Develop d) {
        l.add(new Look("p:" + id, name, cat, desc, d));
    }

    public static Look find(String id) {
        if (id == null || "none".equals(id)) return NATURAL;
        for (Look k : builtin()) if (k.id.equals(id)) return k;
        return null;
    }
}
