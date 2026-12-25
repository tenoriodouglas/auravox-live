# Arquitetura

## Visão geral

```
app (Kotlin/Compose, MVVM)                         engine (biblioteca Android)
┌──────────────────────────────────────┐          ┌────────────────────────────────────────┐
│ LiveScreen ← LiveViewModel           │          │ LiveEngine.kt / NativeBridge (JNI fino)│
│      ↓                               │  params  │        ↓                               │
│ LiveSessionController ───────────────┼─────────►│ C++: LiveEngine (Oboe full-duplex)     │
│  ├ Settings / Profiles               │ telemetria│      └ LiveProcessor (DSP, 10 ms)     │
│  ├ MusicDucker (foco de áudio) ◄ VAD │          │                                        │
│  ├ MixRecorder (AAC) ◄───────────────┼─ PCM ────│        RecordTap (ring SPSC)           │
│  ├ AudioRouteMonitor (saídas + mics) │          └────────────────────────────────────────┘
│  └ LiveAudioService (foreground)     │
│ SpotifyRemote (App Remote SDK) ──────┼── comandos/estado ──► app do Spotify (toca sozinho na caixa)
│ update/ (auto-atualização, só debug) │
└──────────────────────────────────────┘
```

A música vem do app do Spotify, que toca no próprio fluxo de áudio; o Android mistura os dois na caixa. O áudio do
Spotify é protegido (sem captura), então:

- **não é referência do AEC**: o vazamento da música no microfone não é cancelado (só a voz que volta da caixa é).
  Mitigação: microfone perto da boca e longe da caixa; o gate fecha nas pausas.
- **ducking por foco de áudio**: com voz detectada (VAD do engine), o app pede foco `GAIN_TRANSIENT_MAY_DUCK` e o
  Android abaixa o Spotify; devolve após o tempo de retorno sem voz (`DuckHold`).
- **gravação só da voz**.
- A calibração pausa o Spotify para a sala ficar em silêncio.

O caminho de música do engine (`MusicSource`, ducking interno) continua no engine e nos testes nativos, mas o app não
o usa.

## Cadeia de áudio (por quadro de 10 ms)

```
mic ─► passa-altas 75 Hz ─► AEC3 (opcional) ─► redução de ruído (opcional) ─► gate ─► anti-microfonia ─► voz encorpada ─► EQ ─► compressor ─► ganho voz
         ▲                                                    └─► reverb ─► limiter ─► saída BT ─┬─► gravação
         └──── referência do AEC = saída do engine, alinhada ◄──────────────────────────────────────────┘
Spotify ─► fluxo próprio do Android (abaixado por foco de áudio quando há voz) ─► saída BT
```

**Desvio da ordem pedida:** o AEC roda antes do gate. Um gate antes do AEC torna o caminho do eco não linear (corta o
eco de forma intermitente), e o filtro adaptativo do AEC3 diverge. Com o gate depois, ele age sobre o resíduo, que é
o que importa.

## Decisões (e por quê)

| Decisão | Motivo |
|---|---|
| Callback de saída dirige tudo; entrada lida sem bloqueio | um único dono do tempo real |
| `CaptureSync`: reamostrador que acompanha o relógio do microfone (até 0,1%), folga adaptativa, fades em falhas | mic e caixa têm relógios diferentes e o BT chama em blocos irregulares; FIFO simples pulava ou zerava amostras (estalos) |
| Limiter com 1,5 ms de antecipação | o ganho já está em rampa quando o pico sai; cortar no próprio pico distorce |
| AEC3 desligado por padrão | com o Spotify fora do engine, a única referência é a própria voz: em simulação o AEC3 a derrubava até 30 dB |
| Redução de ruído (WebRTC NS) só no preset Fala | derruba notas longas em ~13 dB |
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
| Reverb FDN de 8 linhas (Householder), pré-atraso, difusores e modulação lenta | cauda lisa, sem repetições audíveis nem anel metálico; nível independe da duração |
| Sem autotune nem dobra | custavam os maiores picos de CPU e ~12 ms, e degradavam a voz |
| Anti-microfonia exige ausência de parceiro harmônico também em nível alto | notas fortes eram cortadas como se fossem microfonia |
| Saída compartilhada (Bluetooth): 3 blocos de folga, 12 ms no microfone, sem captura exclusiva | o BT já atrasa 150 ms ou mais; robustez vale mais que alguns ms |
| Voz encorpada: shelf 180 Hz, presença 3,2 kHz, harmônicos por saturação e de-esser | corpo e brilho sem realçar o "s" |
| Calibração da sala (ring-out): +9 dB em 8 s, recua 3 dB a cada microfonia achada | notches "fixos" (até 5) antes do show; sobrevivem a reconexão BT |
| Gravação do mix final via ring SPSC → AAC/M4A em thread própria | nada de I/O no callback; mesma mixagem que a caixa toca |
| Spotify via App Remote SDK (o app do Spotify toca), tipos próprios (`SpotifyPlayback`, `SpotifyItem`) na UI | única forma oficial de tocar catálogo do Spotify; UI e testes não dependem do SDK |
| Consentimento via biblioteca de login do Spotify (`SpotifyAuth`) antes do App Remote; conexão com tempo limite de 15 s | a tela de consentimento do próprio App Remote sai do serviço do Spotify em segundo plano e o Android pode bloqueá-la, deixando a conexão parada |
| Conexão com o Spotify por contagem (`retain`/`release`): tela visível ou show ativo | não segura o Spotify sem necessidade; reconecta sozinho em falhas transitórias |
| Ducking do Spotify por foco de áudio + `DuckHold` | o áudio dele não passa pelo engine; o sistema faz o fade |
| Sem MediaSession própria | tela bloqueada e botões da caixa já controlam o Spotify; uma segunda sessão roubaria os botões |

## Garantias testadas

- Testes nativos (`engine/src/test/cpp`, host, com e sem ASan/UBSan): notch, banco de notches, gate, compressor,
  limiter, EQ, VAD/ducking, FFT, resampler, detector de microfonia (tom crescente, vogais, ruído, malha fechada),
  estimador de atraso, AEC3 com 250 ms de atraso (ERLE), reverb (duração, nível, densidade, sem estalos), voz encorpada,
  de-esser, calibração em malha fechada (com e sem), gravação e **zero alocações** com tudo ligado.
- Testes JVM: configurações, presets/perfis, links do Spotify, posição extrapolada, retenção do ducking, escolha de
  microfone, rota de áudio,
  manifesto de atualização e contrato JNI (ids de parâmetros/telemetria iguais em C++ e Kotlin).

## Atualização do app

Mesmo modelo do Trackar/Morpheus: o CI publica `auravox-live-latest-debug.apk` + `latest.json` na release fixa
`apk-latest` a cada push na `main` (`versionCode` = número do run). A build debug (`com.auravox.live.debug`) consulta
o manifesto ao abrir e instala a nova versão. A keystore debug está versionada para todas as builds terem a mesma
assinatura. Release (Play) é assinada por secrets e só sai em tag `v*`.
