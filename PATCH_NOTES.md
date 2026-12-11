# Lightweight offline KWS patch

Target: `rsv-op/personal-offline-jarvis`  
Branch: `arena/1945cac7-personal-offline-jarvis`  
Base: `b3a0157`  
Archive: `personal-offline-jarvis-kws-patch.zip`

## Merge

This archive is an **overlay onto the target repository**, not a replacement for unrelated repository modules. From the target repository root, copy the archive contents into the root (the archive contains `app/`, `scripts/`, `.github/`, and this file). Keep the existing Gradle wrapper, root Gradle files, resources, native llama.cpp bridge, Room/vault code, and model validators.

The patch replaces `MainActivity.kt`, `AudioCaptureSource.kt`, `ExecutionCoordinator.kt`, `app/build.gradle.kts`, the main manifest and ProGuard rules. All other paths are additive. It does not extract, decompile, or reuse `Heretic.zip`.

## Exact trigger contract

`AcousticWakeWordEngine` defines the 16 kHz mono acoustic contract implemented by `SherpaOnnxKwsEngine`; `wake/WakeWordDispatcher.kt` is the sole trigger-to-operation mapping used by the foreground service.

CI uses `sherpa-onnx-cli text2token` to regenerate the keyword file and diffs it against the bundled asset; `scripts/verify_keywords.py` then independently checks exact vocabulary membership.

`app/src/main/assets/kws/keywords.txt` contains four, and only four, labels:

| Label | BPE | Route |
| --- | --- | --- |
| `BRUV` | `▁B RU V` | Release capture for 4,000 ms and start `ACTION_VOICE_ASSIST`; `ACTION_ASSIST` fallback |
| `ARE_YOU_THERE` | `▁ARE ▁YOU ▁THERE` | Same Device AI Assistant handoff |
| `JARVIS` | `▁JA R VI S` | Earcon, one 5 s command, response, immediate STT teardown |
| `UNDERSTAND` | `▁UNDERSTAND` | Confirm a pending intent, otherwise interrupt active work |

Every source line uses `:1.5 #0.25`. `scripts/verify_keywords.py` verifies the lines using the model's own `bpe.model` and `tokens.txt`. The archive's lines were also checked against the official upstream archive; CI repeats the check and fails on any drift.

### Why there is a runtime keyword file

A per-line `#0.25` takes precedence over sherpa-onnx's global `keywordsThreshold`. To make the 0.10–0.60 slider real, `SherpaOnnxKwsEngine` writes `keywords.runtime.txt` beside the private source file, replacing only each per-line threshold. The bundled asset remains byte-for-byte unchanged. `KeywordThresholdProjectorTest` covers this behavior.

## Runtime lifecycle

1. `WakeWordForegroundService` starts as a `microphone` foreground service.
2. `AudioCaptureSource` opens `MediaRecorder.AudioSource.VOICE_RECOGNITION`, 16 kHz mono PCM, 1,600-sample/100 ms frames.
3. While idle, the only frame consumer is `WakeWordEngine.processPcm`.
4. `BRUV` / `ARE YOU THERE` call `pauseCaptureForAssistantHandoff(4000)`, which stops and releases `AudioRecord` before launching the device assistant. Capture resumes only if the listener was still requested.
5. `JARVIS` stops idle capture, plays a short `ToneGenerator` earcon, and creates the selected one-shot `SpeechInputEngine`. The Sherpa implementation constructs `SherpaOnnxSttEngine` here—not in service `onCreate`—and releases it in `finally`. The Android implementation destroys `SpeechRecognizer` on the main thread.
6. `UNDERSTAND` executes only an already pending deterministic intent. Otherwise it cancels one-shot listening and stops active earcon/initialized playback.
7. `ExecutionCoordinator` takes a `Lazy<TtsEngine>` and a speech-enabled predicate. The new runtime uses silent device actions, so flashlight execution never constructs `TextToSpeech`. The old direct-`TtsEngine` constructor remains for source compatibility.

## Engines and local models

- `sherpa-kws`: real file-backed `com.k2fsa.sherpa.onnx.KeywordSpotter` with INT8 preference, stream reset after each match, and allow-list validation.
- `sherpa-command`: real on-demand wrapper around the existing `SherpaOnnxSttEngine` and its model store/validator/memory budget.
- `android-system`: `createOnDeviceSpeechRecognizer` on API 31+, system recognizer fallback, `EXTRA_PREFER_OFFLINE`, timeout and cancellation cleanup.
- `rules`: `FlashlightPhraseNormalizer` then the existing `IntentRouter` and `ExecutionCoordinator`. The parser uses bounded Damerau-Levenshtein distance and covers `flaslighr`, `flashlight on`, and `torch off` without fuzzy on/off decisions.
- `local-model`: actions still use deterministic routing. Only open-ended text reaches the repository's real llama.cpp/GGUF backend. `.litertlm` and `.tflite` files can be imported and activated, but return an explicit backend-unavailable result until a `LocalTextBackend` is registered; no response is fabricated.
- `lan-bridge`: exists only under `app/src/bridge/`. It accepts loopback/private/`.local` endpoints and performs a real JSON HTTP POST with connection/read timeouts and optional bearer authentication.

## Folder and activation behavior

`OpenDocumentTree` access is persisted with read/write permission where offered (read-only providers fall back to durable read access). The scanner walks three levels and lists `.onnx`, `.litertlm`, `.tflite`, `.gguf`, and `keywords.txt`.

`OpenDocument` pulls a file into the linked tree with a unique name, streamed I/O, a 4 GB limit, and partial-file deletion on failure. Activate copies native inputs into private storage so sherpa-onnx and llama.cpp receive stable paths. Sherpa activation requires non-empty tokens plus encoder, decoder, and joiner files. KWS activation additionally validates the four-label keyword file. GGUF activation uses the existing `LlamaModelStore` atomic importer.

## Product flavors

- `offline`: default product. Its overlay manifest removes `INTERNET` and `ACCESS_NETWORK_STATE` even if a future dependency attempts to add them. It has no `CAMERA` runtime request.
- `bridge`: adds `INTERNET` and `ACCESS_LOCAL_NETWORK` and compiles `LanBridgeResponseEngine.kt`.

## CI and signing

`.github/workflows/build-apk.yml`:

1. Sets up JDK 17 and Android/native tooling.
2. Downloads `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2` from `k2-fsa/sherpa-onnx` and checks SHA-256 `f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a`.
3. Copies only required model files into `app/src/main/assets/kws/`; the patch's keywords are not overwritten by the upstream example keyword file.
4. Runs exact BPE verification and `./gradlew testDebugUnitTest assembleOfflineDebug assembleOfflineRelease`.
5. Uses `zipalign` and `apksigner`. Provide `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, optionally `KEY_PASSWORD` and `KEY_ALIAS`; without them CI generates a temporary release identity.
6. Runs `apksigner verify --verbose --print-certs`, checks that offline APK permissions contain neither `INTERNET` nor `CAMERA`, and uploads with `actions/upload-artifact@v4`.

No Python ZIP operation or binary `AndroidManifest.xml` patch is used. Python is limited to the official SentencePiece text-token verification step.

## On-device acceptance pass

1. Build/install the offline debug APK from Actions. Confirm its permission display has no network or camera entry.
2. Grant microphone and notification access. Start Far-Field Listener and confirm the persistent microphone notification.
3. With logcat or an on-device RAM profiler, confirm idle startup loads KWS but no `OnlineRecognizer`, llama model, or `TextToSpeech`.
4. Say `BRUV` and `ARE YOU THERE`. The selected device assistant must open and the app's microphone must yield for four seconds.
5. Say `JARVIS`, wait for the earcon, then say `turn the flaslighr on`. Confirm the pending flashlight-on intent and say `UNDERSTAND`; the torch should turn on without a camera permission request.
6. Say `JARVIS`, then `torch off`, then `UNDERSTAND`. Confirm torch-off and STT release.
7. Start a command and say `UNDERSTAND` with no pending intent; one-shot listening should stop and KWS should resume.
8. Move the sensitivity slider across 0.10 and 0.60 and verify the private runtime keyword projection changes after slider release.
9. On Page 2, link an extracted folder, pull a model file, and activate it. Revoke the original document permission if desired; the activated private copy remains usable.
10. Select Android on-device STT and repeat a command. Select the local GGUF engine for an open-ended question and confirm actionable text still requires deterministic confirmation.

The web console is only a documentation/routing preview. It does not emulate native inference, access a microphone, or claim to control Android hardware.
