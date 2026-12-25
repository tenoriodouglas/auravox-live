# Auravox Live

Modo ao vivo do Auravox: o celular vira microfone para uma caixa Bluetooth (A2DP), com música do Spotify junto, e
evita microfonia.

- Voz em tempo real (Oboe/AAudio, baixa latência).
- Música pelo Spotify (App Remote SDK): tocar/pausar, pular, aleatório, repetir, busca na posição, capa, biblioteca e
  "Compartilhar → Auravox Live" a partir do Spotify. Requer o app do Spotify instalado (Premium para escolher faixas).
- Anti-microfonia: detecção por FFT + até 8 notches dinâmicos; AEC3 (WebRTC) opcional, desligado por padrão.
- Captação sem estalos: microfone sincronizado ao relógio da caixa, passa-altas, redução de ruído para fala.
- Calibração da sala antes do show: acha e trava as frequências que microfonariam.
- Eco na voz (curto, karaokê, longo; intensidade, tempo e repetições) que recua enquanto se canta.
- Voz encorpada (calor, presença, harmônicos, de-esser).
- Gate, compressor, limiter, EQ (graves/médios/agudos), reverb leve; o Spotify abaixa quando você canta/fala.
- Presets (Natural, Fala, Karaokê, Canto ao vivo) e perfis salvos pelo usuário.
- Gravação da voz processada em Música/Auravox Live (o áudio do Spotify é protegido e não entra).
- Escolha do microfone (celular, USB ou com fio; nunca Bluetooth).
- Medidores, alerta de microfonia, estado do cancelamento de eco e latência. Funciona com a tela bloqueada.

Detalhes técnicos: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Instalar a versão de teste

Baixe `auravox-live-latest-debug.apk` na release **apk-latest** (gerada a cada push na `main`). Ela instala como
`com.auravox.live.debug` e se atualiza sozinha.
> Enquanto o repositório for privado, o download automático não funciona (o GitHub exige login); instale manualmente.

## Spotify

O app usa o Client ID público `1e6d47dd3cef48e1a453c97d99419e5c` (sobrescrevível por `SPOTIFY_CLIENT_ID` em
`local.properties` ou no ambiente). No painel do Spotify ficam registrados o redirect `auravox-live://spotify-callback`
e os pacotes `com.auravox.live` e `com.auravox.live.debug` com o SHA-1 de `app/debug.keystore`; uma chave de release
diferente precisa ter o SHA-1 adicionado lá. O SDK (`app/libs/spotify-app-remote-release-0.8.0.aar`) só é distribuído
em github.com/spotify/android-sdk.

## Compilar

Requisitos: JDK 21, Android SDK 37, NDK 29.0.14206865, `pip install meson ninja`.

```bash
tools/build-webrtc-apm.sh android arm64-v8a       # AEC3 (uma vez por ABI)
tools/build-webrtc-apm.sh android x86_64          # emulador / ChromeOS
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
