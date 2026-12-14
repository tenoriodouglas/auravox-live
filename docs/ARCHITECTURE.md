# Arquitetura

## Visão geral

```
app (Kotlin/Compose, MVVM)                         engine (biblioteca Android)
┌──────────────────────────────────────┐          ┌────────────────────────────────────────┐
│ LiveScreen ← LiveViewModel           │          │ LiveEngine.kt / NativeBridge (JNI fino)│
│      ↓                               │  params  │        ↓                               │
│ LiveSessionController ───────────────┼─────────►│ C++: LiveEngine (Oboe full-duplex)     │
│  ├ Settings / Playlist / Profiles    │ telemetria│      └ LiveProcessor (DSP, 10 ms)     │
│  ├ MusicPlayer (MediaCodec) ─────────┼─ PCM ───►│        MusicSource (ring SPSC)         │
│  ├ MixRecorder (AAC) ◄───────────────┼─ PCM ────│        RecordTap (ring SPSC)           │
│  ├ AudioRouteMonitor (saídas + mics) │          └────────────────────────────────────────┘
│  └ LiveAudioService (foreground,     │
│     sessão Media3)                   │
│ update/ (auto-atualização, só debug) │
└──────────────────────────────────────┘
```

## Cadeia de áudio (por quadro de 10 ms)

```
mic ─► AEC3 ─► gate ─► anti-microfonia ─► autotune ─► voz encorpada ─► EQ ─► compressor ─► ganho voz ─┐
         ▲                                                                       (+ dobra, reverb)    ├► mixer ─► limiter ─► saída BT
música ─►│ resampler ─► ganho música ─► ducking (VAD da voz) ───────────────────────────────────────────┘    │  └► gravação
         └──── referência do AEC = saída final (voz + música), alinhada ◄────────────────────────────────────┘
```

**Desvio da ordem pedida:** o AEC roda antes do gate. Um gate antes do AEC torna o caminho do eco não linear (corta o
eco de forma intermitente), e o filtro adaptativo do AEC3 diverge. Com o gate depois, ele age sobre o resíduo, que é
o que importa.

## Decisões (e por quê)

| Decisão | Motivo |
|---|---|
| Callback de saída dirige tudo; entrada lida sem bloqueio (`MonoFifo`) | um único relógio; padrão já validado no Auravox |
| Saída Exclusive → Shared; entrada LowLatency Exclusive → Shared → None | menor latência possível, com fallback que sempre abre |
| Processamento em quadros de 10 ms (`FrameAdapter`) | tamanho exigido pelo AEC3; custa um quadro de latência |
| WebRTC APM v2.1 (freedesktop) estático, só AEC3 + HPF | AEC3 aguenta atraso variável; NS/AGC desligados para não colorir a voz |
| `DelayEstimator` próprio (correlação cruzada 0–600 ms) + `DelayLine` | atraso do A2DP (150–300 ms) passa da janela interna do AEC3; pré-alinha com 40 ms de folga |
| Detector de microfonia por STFT (PAPR, PNPR, PHPR + persistência/crescimento) | separa microfonia de vogais cantadas e de tons musicais |
| Banco de 8 notches de 1/12 oitava, profundidade progressiva (9 → 30 dB) | corta só o necessário; libera após 10 s e reaproveita o mais antigo |
| Ducking por VAD (envelope na banda de fala + piso adaptativo) | não depende de nível absoluto do microfone |
| `ParamStore` lock-free e telemetria por atômicos | nenhuma trava nem alocação na thread de áudio |
| Ring de música alocado uma vez (2^19 quadros) | decodificador nunca disputa realocação com o callback |
| `ErrorDisconnected` → reinício em thread separada; `AudioRouteMonitor` reinicia ao trocar rota | conexão/desconexão de BT sem travar o app |
| Serviço foreground `microphone|mediaPlayback` | áudio continua com a tela bloqueada |
| Microfone fixado por id (interno, USB ou com fio; nunca Bluetooth) | mic BT força o perfil de chamada (HFP, 8–16 kHz) e derruba a música |
| Autotune YIN + PSOLA (portado do Auravox), nota com histerese, vibrato preservado | corrige o centro da nota sem soar robótico; ~12 ms de latência, dry atrasado igual para não haver comb |
| Voz encorpada: shelf 180 Hz, presença 3,2 kHz, harmônicos por saturação e de-esser | corpo e brilho sem realçar o "s" |
| Calibração da sala (ring-out): +9 dB em 8 s, recua 3 dB a cada microfonia achada | notches "fixos" (até 5) antes do show; sobrevivem a reconexão BT |
| Gravação do mix final via ring SPSC → AAC/M4A em thread própria | nada de I/O no callback; mesma mixagem que a caixa toca |
| Playlist como fluxo único: crossfade de potência igual ou gapless; taxa diferente → troca de fonte | transição sem buraco; o resampler do engine segue uma taxa por vez |
| Media3 `SimpleBasePlayer` só espelha estado | tela bloqueada, notificação e botões da caixa sem um segundo caminho de áudio |

## Garantias testadas

- Testes nativos (`engine/src/test/cpp`, host, com e sem ASan/UBSan): notch, banco de notches, gate, compressor,
  limiter, EQ, VAD/ducking, FFT, resampler, detector de microfonia (tom crescente, vogais, ruído, malha fechada),
  estimador de atraso, AEC3 com 250 ms de atraso (ERLE), autotune (afinação, escala, bypass limpo), voz encorpada,
  de-esser, dobra, calibração em malha fechada (com e sem), gravação e **zero alocações** com tudo ligado.
- Testes JVM: configurações, presets/perfis, fila e repetição, crossfade/gapless, escolha de microfone, rota de áudio,
  manifesto de atualização e contrato JNI (ids de parâmetros/telemetria iguais em C++ e Kotlin).

## Atualização do app

Mesmo modelo do Trackar/Morpheus: o CI publica `auravox-live-latest-debug.apk` + `latest.json` na release fixa
`apk-latest` a cada push na `main` (`versionCode` = número do run). A build debug (`com.auravox.live.debug`) consulta
o manifesto ao abrir e instala a nova versão. A keystore debug está versionada para todas as builds terem a mesma
assinatura. Release (Play) é assinada por secrets e só sai em tag `v*`.
