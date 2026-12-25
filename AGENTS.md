# Guia de manutenção

Contexto para quem continua o desenvolvimento. Visão geral no [README](README.md), arquitetura em
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Regras do dono do projeto

- **Sem referências a ferramentas de IA** em código, comentários, commits ou PRs.
- Comentários de código **em inglês**, curtos e explicativos. Interface em pt-BR (`values-pt/`), `values/` em inglês.
- Código bem estruturado: MVVM no app, engine C++ sem alocação nem trava na thread de áudio.
- CI/CD completo; secrets nunca no código; workflows pulam deploy com aviso quando falta secret.
- Respostas ao dono: em português, breves e diretas.

## Invariantes do engine

- Nada no callback de áudio aloca, trava ou chama JNI. Os testes `AllocationScope` verificam isso — mantenha-os.
- Ids em `LiveParams.h` / `Telemetry.h` espelhados em `LiveParam.kt` / `Telemetry.kt` (`NativeContractTest`).
- Ordem: AEC antes do gate (ver arquitetura). Autotune depois da anti-microfonia (o detector vê a voz sem correção).
- AEC3 desligado por padrão: sem a música no engine ele cancela a própria voz (`default_chain_keeps_the_voice_whole`).
- Nunca descartar ou zerar amostras do microfone de forma seca: toda correção passa pelos fades do `CaptureSync`.
- Pedidos de controle que não são parâmetros (calibração, limpar calibração) usam atômicos próprios, nunca o
  `ParamStore`: o `touchAll()` de um restart reaplicaria o comando.
- Calibração sobrevive a restart na mesma taxa (`FeedbackSuppressor::softReset`).
- Música só pelo Spotify (App Remote): o app nunca recebe o áudio dele. Ducking = foco de áudio; não tente usá-lo
  como referência do AEC nem gravá-lo (é protegido).
- Spotify: Client ID público em `app/build.gradle.kts`; pacote + SHA-1 de cada chave de assinatura registrados no painel.
- Versão do WebRTC APM fixada em `tools/build-webrtc-apm.sh` (tag + commit); mudar invalida o cache do CI.

## Como validar antes de enviar

```bash
./gradlew spotlessApply spotlessCheck testDebugUnitTest lintDebug :app:assembleDebug -Pauravox.requireAec3=true
cmake -S engine/src/test/cpp -B build/native-tests -DAV_SANITIZE=ON && cmake --build build/native-tests && ctest --test-dir build/native-tests
```
