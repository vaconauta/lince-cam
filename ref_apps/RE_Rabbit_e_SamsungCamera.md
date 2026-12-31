# RE — Rabbit Cam 1.2.20 × Samsung Camera 17.0.00.43 (SM-S928B, 11/12/2026)

Extraídos via ADB do S24 Ultra: `rabbit_base.apk` (15,4 MB, `com.rabbits.rabbitscam` v1.2.20,
versionCode 24, minSdk 32/targetSdk 37) e `samsung_camera.apk` (65,3 MB, `com.sec.android.app.camera`
17.0.00.43, minSdk/targetSdk 37). Análise estática: manifesto/permissões (aapt2), inventário do APK
(zip), pool de strings dos DEX. O Rabbit abriu no aparelho, mas parou no paywall (assinatura
R$14,90/mês, R$59,90/ano, R$439,90 vitalício) — nada de câmera foi exercitado ao vivo; tudo abaixo
do Rabbit vem do APK.

## Rabbit Cam — como eles fazem

- **Stack:** Kotlin puro, 1 DEX de 5,1 MB, **zero lib nativa própria** (o split arm64 só traz
  `libandroidx.graphics.path.so`). Pacotes próprios: `ui` (284 classes), `camera` (214),
  `remote` (47), `audio` (18), `store`/billing (5). Monetização via Google Play Billing.
- **Pipeline de cor (o ouro do APK):** GLSL ES 3.0 com `#extension GL_OES_EGL_image_external_essl3`
  e também variant `GL_EXT_YUV_target`. EGL com configs **RGBA1010102 recordable** e
  `EGL_EXT_gl_colorspace_bt2020_hlg` — pipeline 10 bits de verdade na GPU, não só no encoder.
  Funções próprias em shader: `hlgInv` (HLG→linear), `appleLog`, ombro/knee (`uNatKnee`) para
  gerar REC.709 a partir do sinal HLG10 ("o REC.709 sai do sinal HLG de 10 bits: céu e janela
  não estouram"), modos `HLG10 → RB LOG` e `HLG10 → REC.709`. Fallback honesto: "A GPU deste
  celular não abriu: LUT, RB LOG, HLG, zebra e peaking ficam desligados".
- **Codecs/formatos:** HEVC (padrão), H.264 (compatibilidade, sempre 8 bits), **APV 422 HQ da
  Samsung** (~880 Mb/s em 4K30, "qualidade de master para colorir"), HLG10 em HEVC Main10.
  Afirmações de UI: 8K30 HEVC / 8K24 H.264 "grava direto da câmera", 4K120 "grava direto da
  câmera" — nos dois casos **sem LUT gravada, sem LOG/HLG e sem lapela** (bypass da GPU) e com
  aviso de aquecimento. 60 fps em alguns aparelhos = câmera a 120 descartando 1 a cada 2 quadros.
- **Open gate 4:3 real:** usa o sensor inteiro (4080×3060) e grava 4:3; DNG sai sempre 4:3.
- **Chaves vendor Samsung que eles usam** (strings no dex): `samsung.android.control.liveHdrLevel/Mode/State`,
  `recordingMaxFps/MinFps`, `shootingMode`, `samsung.android.scaler.availableSpecialVideoConfigurations`
  e `availableVideoConfigurations`, `vendor.qti-ext-enc-low-latency.enable`. Ou seja: eles sondam
  as configs especiais (8K/4K120/APV) em vez de chutar.
- **Monitor remoto + lapela:** permissões `ACCESS_LOCAL_NETWORK` + `CHANGE_WIFI_MULTICAST_STATE`;
  classes com `NsdManager` (mDNS), `DatagramSocket`/`MulticastSocket` (descoberta UDP) e
  `ServerSocket`/`Socket` (stream). O "outro celular como monitor" recebe imagem ao vivo + REC/
  lentes/zoom/exposição à distância; o "celular lapela" manda áudio sincronizado (mono) pelo
  mesmo canal, funciona com tela bloqueada. RTMP só aparece no Media3 (playback) — **não é
  saída de streaming**.
- **PRÉ-REC de verdade:** classe `PreRoll` com `Pkt`/`Pcm`/`Take` — buffer circular de pacotes
  codificados + PCM, com `ensurePreRoll/dropPreRoll/retirePreRoll`. Limitação declarada: não
  grava em RB LOG/HLG e não funciona com microfone remoto.
- **Coisas que o plano do LinceCam não tinha:** DUAL CAM (2 lentes, 2 arquivos vertical+horizontal,
  1080p automático; ou frente+selfie em 1 arquivo com janela arrastável), saída HDMI via USB-C
  ("saída limpa", monitor externo como segunda tela/presentation), SSD USB-C como destino de
  gravação, comando de voz ("câmera on/off", Android 13+), guia do sol 3D com bússola/localização
  ("Trajeto do sol sobre a imagem"), calibração de WB por alvo branco/cinza ("Kelvin e tom ao vivo
  pelo alvo", memórias de WB 1/2), DJI Mic/receptores USB-C tratados por canal (estéreo/mono/
  seguro −6 dB), listener de status térmico (`PowerManager.OnThermalStatusChangedListener`)
  com degradação automática, slow shutter, face tracking no DUAL, flash OFF/ON/AUTO no visor.
- **Looks:** 8 `.cube` de ~970 KB (33³) em `assets/Filtros/` (rc_hawaii1, rc_luck_*, rc_rabbits1)
  com `.xmp` (preset Lightroom de origem) e `.jpg` de referência lado a lado; mais
  `RB LOG to REC709.cube` de 7,4 MB (64³) em `assets/luts/`. Assinatura de APK da Play Store.

## Samsung Camera — o que é inalcançável (e o que dá pra sondar)

- 4 DEX (~35 MB), 6.067 recursos, 21 libs nativas: `libpost_processor_jni` (0,42 MB),
  `libcamera_effect_processor_jni` (1,33 MB), `libnode-jni` (1,25 MB — grafo de nós de
  processamento), `libSceneDetectorJNI`, `libhandgesture.arcsoft`, `libpanorama.arcsoft` +
  encoder Quram, `librenderscript-toolkit`. Pacote `com.samsung.android.camera.core2.processor`
  (4.048 classes) com `REQUEST_WORK` — pipeline de pós-processamento multi-frame próprio:
  tags `ARC_SUPER_RESOLUTION_RAW_V1/V2`, `BACK_CAMERA_CAPTURE_SCENE_OPTIMIZER`,
  `CAMERA_POST_PROCESS_BOOST_AI_HIRES_HINT`, `SUPPORT_POST_PROCESSING_MOTION_PHOTO`.
- Permissões de **priv-app** (`SYSTEM_CAMERA`, `BLUETOOTH_PRIVILEGED`, `WRITE_SECURE_SETTINGS`,
  `DEVICE_POWER`, `MANAGE_EXTERNAL_STORAGE`, dezenas de providers Samsung/AI) → os modos 8K,
  200 MP, Expert RAW, Director's view, Single Take, Motion Photo/HDR10+/AI scene optimizer
  rodam com privilégio de sistema e stack vendor (HAL + post-processor). **Terceiro não reproduz
  isso**: o teto público é o que o `dumpsys media.camera` expõe.
- O que o aparelho expõe a terceiros (request keys vendor visíveis no dumpsys, além das que o
  Rabbit usa): `liveHdrMode/Level/State` (já usamos o Mode=4), `shootingMode`, `enableAIDenoiser`,
  `burstShotFps`, `colorTemperature`, `wbLevel`, `adaptiveLensModeState`, `multiviewCropRoi`,
  `zoomJumpTargetRatio`, `superSlowMotionMode/Trigger`, `pafMode`. Sondar a lista de request
  keys disponíveis por câmera e ligar features com fallback é o caminho público — o Rabbit faz
  exatamente isso.

## O que roubar para o LinceCam (prioridade)

1. **Prévia 10 bits de verdade:** tentar config EGL RGBA1010102 + colorspace BT2020/HLG e gerar
   REC.709 a partir do HLG10 no shader (melhor highlight roll-off que o nosso 709 direto do ISP).
2. **Sondar `availableSpecialVideoConfigurations`** e o encoder APV (`video/apv`) — o aparelho
   tem; o Rabbit já expõe APV 422 HQ no menu.
3. **PRÉ-REC no desenho deles:** buffer circular de pacotes do MediaCodec + PCM de áudio (não de
   quadros), desligando em LOG/HLG no início.
4. **Monitor remoto simples:** mDNS (NsdManager) para descoberta + socket TCP com JPEG/H.264
   do monitor — sem RTMP. Lapela depois, reusando o canal.
5. **WB por alvo:** tocar num cartão branco/cinza e derivar ganho Kelvin das estatísticas —
   barato e diferenciador frente ao Rabbit (que eles já têm).
6. **Térmico reativo:** `OnThermalStatusChangedListener` para baixar bitrate/resolução antes
   do SO matar o take.
