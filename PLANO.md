# Lince Cam — planejamento

> Câmera de cinema para o Galaxy S24 Ultra. Inspirada no Rabbit Cam (Rabbits Films), com o objetivo de ir além dele.

## 1. O que o S24 Ultra libera para apps de terceiros (medido no aparelho, 04/12/2026)

SM-S928B, Snapdragon 8 Gen 3 (SM8650), Android 16 (SDK 36). Fonte: `dumpsys media.camera`.

| Recurso | Câmera 0 (traseira lógica) | Observação |
|---|---|---|
| Lentes | físicas 2 (0.6×), 5 (1×), 6 (3×), 7 (5×) | zoom 0.6–10× pelo `CONTROL_ZOOM_RATIO` |
| Nível | LEVEL_3 | manual completo + RAW + reprocessamento |
| ISO | 12 – 3200 | tag Samsung vai a 30 s de exposição (não pública) |
| Exposição | 1/12000 s – 0,117 s | a lente 1× física chega a 0,25 s |
| Vídeo | 4K60, 1080p 120/240 (alta velocidade) | sem 8K para terceiros |
| 10-bit | HLG10 (sem HDR10/Dolby) | compatível com prévia SDR na mesma sessão |
| Foto | 12 MP (4080×3060), RAW DNG em todas as lentes | 200 MP fica preso ao app da Samsung |
| Curva de tom | contrast curve, 64 pontos | permite LOG real no ISP |
| Relógio do sensor | REALTIME (boottime) | o áudio usa a mesma base |
| Câmeras simultâneas | {0,1} e {0,3} | frontal + traseira juntas |
| Lanterna | 5 níveis | |

## 2. O que pegamos do Rabbit Cam (inspiração)

1. Manual de verdade: ISO, obturador (também em **ângulo**), WB Kelvin + tint, foco, EV.
2. LUT `.cube` importável, aplicada **só no monitor** ou **gravada** no arquivo, com intensidade.
3. LOG próprio do app (eles têm o "RB LOG"; o nosso é o **LINCE LOG**, feito pela curva de tom do ISP).
4. Ferramentas de set: zebra, peaking, histograma, nível, grade, borda vermelha no REC.
5. Visual de câmera física: rodapé com chips, régua de valores, botão REC com animação.
6. Avisos honestos: quando algo não existe naquela lente ou formato, o app diz o motivo e cai para um modo seguro.
7. Botões de volume, gimbal e controle Bluetooth disparam o REC.
8. Monitor/controle remoto por um segundo celular e celular como lapela (fase 2).
9. Guia do sol em AR (fase 3).

## 3. O que fazemos além dele

| Diferencial | Fase |
|---|---|
| **Waveform** + **false color** (o Rabbit só tem histograma, zebra e peaking) | MVP ✅ |
| **Prioridade de obturador/ISO**: um manual e o outro automático por medição própria | MVP ✅ |
| **WB Kelvin calibrado** pela matriz de cor do sensor (DNG), não por tabela aproximada | MVP ✅ |
| LUTs embutidas que **entendem o perfil** (no LOG já convertem LOG→709 antes do look) | MVP ✅ |
| Webcam/stream para o PC (USB/Wi-Fi, câmera virtual, SRT/RTMP/NDI) | 1.3 |
| Multicâmera: frontal + traseira no mesmo take (podcast/reação) | 1.4 |
| Câmera lenta 120/240 fps (sessão de alta velocidade) | 1.1 |
| Foto computacional a partir do RAW: empilhamento noturno, super-resolução, astro | 1.5 |
| Puxada de foco A→B programada e rampas em timelapse | 1.2 |
| Rastreamento de assunto com IA na NPU (Hexagon V75) trocando lente e zoom | 2.0 |
| Timecode compartilhado entre vários celulares | 2.0 |
| Desanamorfização (1.33×/1.55×/2×) | 1.2 |

## 4. MVP (v0.1): o que esta versão entrega

**Vídeo**
- 4K ou 1080p em 24/30/60 fps; HEVC ou H.264; 4 níveis de bitrate (até 150 Mb/s em 4K)
- Perfis: **Rec.709**, **LINCE LOG** (curva log no ISP, nitidez desligada), **HLG 10-bit** (HEVC Main10, BT.2020)
- Estabilização: desligada, óptica, óptica + digital
- Áudio AAC 48 kHz estéreo ou mono, sincronizado pelo relógio do sensor; medidor L/R sempre ativo
- Arquivos em `Filmes/LinceCam`

**Foto**
- JPEG 12 MP (qualidade 95) e **JPEG + RAW (DNG)**, com o manual aplicado
- Arquivos em `Imagens/LinceCam`

**Controles**
- Lentes 0.6× / 1× / 3× / 5× / 10× (equivalentes 13/24/70/115/230 mm), pinça para zoom contínuo
- ISO, obturador (velocidade ou ângulo), WB (Kelvin + tint), foco manual com distância, EV
- Toque para focar e medir; toque longo trava AF/AE; toque duplo volta ao contínuo
- Lanterna, troca de câmera, modo FOTO/VÍDEO

**Monitor**
- Zebra (70–100%), peaking (4 cores, na resolução do sensor), false color
- Histograma ou waveform ao vivo; grade (terços/centro); nível do horizonte
- LUTs: 8 embutidas + importação `.cube` (até 129³), só monitor ou gravada, com intensidade

**Produto**
- Tela de boas-vindas com permissões, ícone adaptativo, sons de obturador e REC (desligáveis)
- Barra superior com timecode, formato, microfone, tempo livre, bateria e temperatura
- Aviso de aquecimento, botões de volume como REC/zoom, galeria pelo botão de miniatura

## 5. Arquitetura

```
Camera2 (CameraEngine) ──► SurfaceTexture (OES) ──► GlRenderer (GLES 3, thread própria)
   │  manual/3A/zoom/curva LOG             │            ├─► monitor (SurfaceView): LUT + zebra/peaking/false color
   │                                       │            ├─► encoder (Surface do MediaCodec): LUT gravada
   │                                       │            └─► análise 160×90 ─► histograma/waveform + medição
   ├─► ImageReader JPEG / RAW ─► MediaStore (DngCreator)
   └─► (HLG) Surface do encoder direto, 10-bit ──► MediaCodec HEVC Main10
AudioInput (AudioRecord 48k) ──► Recorder (AAC) ──► MediaMuxer (MP4) ──► MediaStore
```

- **Rec.709 / LOG**: a GPU renderiza a imagem no encoder, o que permite LUT gravada, sem refazer a sessão ao iniciar o REC.
- **HLG**: a câmera entrega 10-bit direto ao encoder (a GPU não toca), e a prévia segue em SDR na mesma sessão. A sessão é refeita ao iniciar e ao parar o REC, por isso a imagem pisca rapidamente.
- Build **sem Gradle** (aapt2 + javac + d8 + apksigner), igual ao Groove: `./build.sh install`.

### Arquivos
| Arquivo | Papel |
|---|---|
| `MainActivity` | liga tudo: ciclo de vida, gravação, chips/régua, painel de ajustes |
| `Settings` | estado persistido |
| `cam/CamInfo` | capacidades reais da câmera |
| `cam/CameraEngine` | Camera2: sessão, pedidos manuais, foto/RAW, foco por toque, prioridade |
| `cam/ColorMath` | WB Kelvin pela matriz do sensor, curva LINCE LOG |
| `gl/GlRenderer` | pipeline GLES, shaders de monitor, análise |
| `gl/Lut`, `gl/LutStore` | LUTs embutidas, parser `.cube`, biblioteca do usuário |
| `rec/Recorder`, `rec/AudioInput` | MediaCodec + MediaMuxer, microfone |
| `ui/*` | visual: TopBar, LensRail, ShutterRail, ControlStrip, DialView, ScopeView, OverlayView, SettingsPanel |

## 6. Roteiro

| Versão | Conteúdo |
|---|---|
| **0.1 MVP** | tudo da seção 4 |
| **0.2 Lightroom + Rabbit** | revelação estilo Lightroom, 31 looks pro, 12 receitas, Estúdio de fotos, redesign (ver seção 7) |
| 0.3 | ajustes finos com uso real: calibração do LOG, zoom/pan no Estúdio, pincel/gradiente local, pré-REC, prefixo de arquivo |
| 1.1 | câmera lenta 120/240 fps, timelapse |
| 1.2 | rampas de foco A→B, desanamorfização, guias de enquadramento (2.39, 9:16) |
| 1.3 | **webcam/stream**: Wi-Fi/USB para o PC (cliente Windows com câmera virtual), SRT/RTMP |
| 1.4 | multicâmera frontal + traseira; monitor/controle remoto por outro celular; celular-lapela |
| 1.5 | foto computacional sobre RAW (empilhamento, super-resolução, astro) |
| 2.0 | IA na NPU (rastreamento, enquadramento automático), timecode compartilhado, guia do sol |

## 7. v0.2: combo Lightroom + Rabbit Cam (04/12/2026)

**Motor de revelação** (`develop/`): `Develop` traz os parâmetros do Lightroom:
- luz: exposição, contraste, realces, sombras, brancos, pretos;
- cor: temperatura, tonalidade, vibração, saturação, P&B;
- HSL de 8 cores;
- gradação de cor (sombras, médios e realces, mais o equilíbrio);
- curva paramétrica e desbotar;
- efeitos: claridade, nitidez, vinheta e grão.

Os parâmetros de cor viram uma LUT 3D de 33³ (`DevelopLut`). Os espaciais vão para o shader (`GlRenderer.FX_GLSL`), igual na câmera e no Estúdio.

**31 looks profissionais** (`Presets`), em 7 categorias, todos com nomes próprios:

| Categoria | Looks |
|---|---|
| CINEMA | Blockbuster, Duna, Indie, Épico Frio, Drama, Western |
| FILME | Âmbar 400, Verde 160, Slide 50, Anos 70, Instantâneo |
| RETRATO | Pele Suave, Editorial, Golden Hour, Claro |
| PAISAGEM | Vívido, Musgo, Neblina, Céu Profundo |
| NOITE | Neon, Rua Molhada, Luar, Fogueira |
| P&B | Prata, Noir, Selênio, Grafite |
| PRODUTO | Branco Puro, Comida, Luxo, Pastel |

Somam-se os presets do usuário ("MEUS", salvos no Estúdio) e as LUTs .cube importadas.

**Na câmera:**
- Faixa de LOOKS com miniaturas da cena ao vivo já reveladas. Elas vêm de uma leitura crua de 128×72 e da LUT 17³ aplicada na CPU.
- Controle de intensidade.
- "Look no arquivo": no vídeo, a LUT vai gravada pela GPU. Na foto, o JPEG é revelado na CPU por `PhotoDev`, mantendo o EXIF.

**12 receitas** (`Recipes` / `RecipeSheet`): Cinema 24p, Cinema LOG, Vlog, Ação 60, Pouca luz, Entrevista 3×, Pôr do sol, HDR YouTube, Produto, Retrato 5×, Paisagem RAW, Noite urbana. Cada uma define formato, fps, ângulo do obturador, estabilização, lente, look, zebra e peaking.

**Estúdio** (`studio/`), em tela deitada:
- Filme com as fotos do Lince Cam, mais a opção de importar JPEG ou DNG.
- Abas PRESETS, LUZ, COR, HSL, GRADAÇÃO, CURVA e EFEITOS. Os sliders são bipolares: toque duplo volta ao padrão e há ímã no zero.
- Histograma RGB.
- Antes/depois: segure na foto ou use o botão.
- Salvar preset: ele vai para a câmera.
- Exportar em resolução cheia pela GPU (FBO), gerando `*_ED.jpg` em Imagens/LinceCam.

**Redesign:**
- Fontes Inter e JetBrains Mono (em `assets/`, licença OFL).
- Fundo da cena desfocado em tela cheia, desenhado pelo GL, e prévia com cantos arredondados (máscara SDF).
- Lentes numa cápsula de vidro adaptativa. Isso corrigiu o 10× que ficava sob a lanterna.
- Formato na 2ª linha da barra superior. Isso corrigiu a sobreposição com o medidor de áudio.
- Coluna direita com AJUSTES, ESTÚDIO, FOTO/VÍDEO, captura, LOOKS, RECEITAS e galeria, com ícones próprios (`ui/Icons`).

**Correção:** o look "LOG→709" aplicado em REC.709 deixava a imagem lavada e roxa. Agora a conversão só existe no perfil LOG, embutida em todo look.
