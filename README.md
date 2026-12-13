# Auravox Live

Modo ao vivo do Auravox: o celular vira microfone para uma caixa Bluetooth (A2DP), toca música junto e evita
microfonia.

- Voz em tempo real (Oboe/AAudio, baixa latência).
- Player interno (MP3/AAC/FLAC/WAV) mixado no engine — a música é referência do cancelamento de eco.
- Anti-microfonia: detecção por FFT + até 8 notches dinâmicos, AEC3 (WebRTC) com compensação do atraso do BT.
- Gate, compressor, limiter, EQ (graves/médios/agudos), reverb leve e ducking da música pela voz.
- Medidores de nível, alerta de microfonia e latência estimada. Funciona com a tela bloqueada.

Detalhes técnicos: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Instalar a versão de teste

Baixe `auravox-live-latest-debug.apk` na release **apk-latest** (gerada a cada push na `main`). Ela instala como
`com.auravox.live.debug` e se atualiza sozinha.
> Enquanto o repositório for privado, o download automático não funciona (o GitHub exige login); instale manualmente.

## Compilar

Requisitos: JDK 21, Android SDK 37, NDK 29.0.14206865, `pip install meson ninja`.

```bash
tools/build-webrtc-apm.sh android arm64-v8a       # AEC3 (uma vez)
./gradlew spotlessCheck testDebugUnitTest lintDebug :app:assembleDebug -Pauravox.requireAec3=true
```

Testes nativos (host):

```bash
tools/build-webrtc-apm.sh host
cmake -S engine/src/test/cpp -B build/native-tests && cmake --build build/native-tests
ctest --test-dir build/native-tests --output-on-failure      # -DAV_SANITIZE=ON para ASan/UBSan
```

Sem o APM compilado o app ainda builda, mas sem AEC3 (`-Pauravox.requireAec3=true` transforma isso em erro).

## CI/CD (`.github/workflows/android.yml`)

| Evento | O que roda |
|---|---|
| Push / PR | testes nativos (normal + sanitizers), formatação, testes, lint, APK debug |
| Push na `main` | publica APK + `latest.json` na release `apk-latest` |
| Tag `v*` / manual | AAB assinado e envio ao Google Play |

Secrets do release: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, `PLAY_SERVICE_ACCOUNT_JSON`.
Sem eles o job é pulado com aviso.
