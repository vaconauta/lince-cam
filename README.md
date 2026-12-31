# Lince Cam

Câmera de cinema para Android (feita para o Galaxy S24 Ultra): Java + Camera2 + GLES, com LUT 3D, zebra, peaking, false color, histograma/waveform, HLG 10-bit, LINCE LOG e WB em Kelvin. Planejamento em [PLANO.md](PLANO.md).

## Build (sem Gradle)

```bash
./build.sh          # gera LinceCam.apk
./build.sh install  # + adb install (ADB_SERIAL= para escolher o aparelho)
```

Requisitos: Android SDK (build-tools 36.1.0, platform android-36) e JDK 17+ (`JAVA_HOME`, padrão o jbr do Android Studio). LiteRT (TensorFlow Lite) já vem em `libs/`.
