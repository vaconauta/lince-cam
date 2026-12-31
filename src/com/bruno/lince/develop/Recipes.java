package com.bruno.lince.develop;

/** Receitas: formato + exposição + lente + look prontos para uma situação. */
public final class Recipes {
    public static final int GLYPH_FILM = 0, GLYPH_LOG = 1, GLYPH_VLOG = 2, GLYPH_ACTION = 3, GLYPH_NIGHT = 4, GLYPH_MIC = 5,
            GLYPH_SUN = 6, GLYPH_HDR = 7, GLYPH_BOX = 8, GLYPH_FACE = 9, GLYPH_MOUNT = 10, GLYPH_CITY = 11;

    public static final class Recipe {
        public final String name, use;
        public final int glyph;
        public boolean photo, raw, hevc = true;
        public int res = 2160, fps = 30, profile = 0, stab = 1, zebra = 0, peaking = 0, grid = 1;
        public float angle = 0;     // 0 = obturador automático; senão ângulo (vídeo)
        public float zoom = 1f;
        public String look = "none";
        public boolean baked;

        Recipe(String name, String use, int glyph) {
            this.name = name;
            this.use = use;
            this.glyph = glyph;
        }

        Recipe video(int res, int fps, int profile) { this.res = res; this.fps = fps; this.profile = profile; return this; }
        Recipe photo(boolean raw) { photo = true; this.raw = raw; return this; }
        Recipe angle(float a) { angle = a; return this; }
        Recipe stab(int s) { stab = s; return this; }
        Recipe zoom(float z) { zoom = z; return this; }
        Recipe look(String id, boolean baked) { look = id; this.baked = baked; return this; }
        Recipe zebra(int z) { zebra = z; return this; }
        Recipe peak(int p) { peaking = p; return this; }

        public String spec() {
            StringBuilder b = new StringBuilder();
            if (photo) {
                b.append(raw ? "RAW + JPEG" : "JPEG");
            } else {
                b.append(res == 2160 ? "4K" : "1080p").append(" · ").append(fps).append("p");
                if (angle > 0) b.append(" · ").append(Math.round(angle)).append("°");
                b.append(" · ").append(profile == 1 ? "LOG" : (profile == 2 ? "HLG" : "709"));
            }
            b.append(" · ").append(zoom < 1 ? "0.6×" : Math.round(zoom) + "×");
            return b.toString();
        }
    }

    public static final Recipe[] ALL = {
            new Recipe("CINEMA 24P", "visual de filme pronto para postar", GLYPH_FILM)
                    .video(2160, 24, 0).angle(180).look("p:blockbuster", true).zebra(95),
            new Recipe("CINEMA LOG", "imagem plana para colorir depois", GLYPH_LOG)
                    .video(2160, 24, 1).angle(180).zebra(90),
            new Recipe("VLOG", "grande-angular estabilizada", GLYPH_VLOG)
                    .video(2160, 30, 0).stab(2).zoom(0.6f).look("p:claro", true),
            new Recipe("AÇÃO 60", "movimento rápido e nítido", GLYPH_ACTION)
                    .video(2160, 60, 0).stab(2).zoom(0.6f).look("p:vivido", true),
            new Recipe("POUCA LUZ", "obturador aberto, ISO controlado", GLYPH_NIGHT)
                    .video(2160, 24, 0).angle(360).look("p:rua-molhada", true),
            new Recipe("ENTREVISTA 3×", "rosto em 70 mm com pele suave", GLYPH_MIC)
                    .video(2160, 24, 0).angle(180).zoom(3f).look("p:pele-suave", true).peak(1),
            new Recipe("PÔR DO SOL", "céu sem estourar, tom dourado", GLYPH_SUN)
                    .video(2160, 30, 0).look("p:golden-hour", true).zebra(95),
            new Recipe("HDR YOUTUBE", "HLG 10-bit, brilho de HDR", GLYPH_HDR)
                    .video(2160, 30, 2),
            new Recipe("PRODUTO", "foto de catálogo, fundo limpo", GLYPH_BOX)
                    .photo(true).zoom(3f).look("p:branco-puro", true),
            new Recipe("RETRATO 5×", "compressão de tele, fundo desfocado", GLYPH_FACE)
                    .photo(true).zoom(5f).look("p:pele-suave", true),
            new Recipe("PAISAGEM RAW", "RAW para revelar no Estúdio", GLYPH_MOUNT)
                    .photo(true).look("p:vivido", true),
            new Recipe("NOITE URBANA", "neon e contraste para a cidade", GLYPH_CITY)
                    .video(2160, 24, 0).angle(270).look("p:neon", true),
    };

    private Recipes() {}
}
