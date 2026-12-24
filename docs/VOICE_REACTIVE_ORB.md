# AssistantScreen voice-reactive orb

The `AssistantScreen` orb renders a closed, 96-point Catmull–Rom ferrofluid path in Jetpack Compose Canvas. It consumes the existing `levelDb` value passed through `AssistantApp` and `AssistantScreen`; `AudioCaptureSource` remains the only microphone owner. The orb does not create a recorder or alter speech recognition, intent routing, confirmation, or execution.

The active `VoicePage` in `MainActivity` uses the separate rolling multi-bar waveform in `ui/VoiceWaveform.kt`; this document describes only the `AssistantScreen` orb.

## Final preset

| Parameter | Value |
| --- | ---: |
| Spin multiplier | `2.4f` |
| Direction smoothing | `350 ms` (`TURN_S = 0.35f`) |
| Microphone gain | `1.6f` |
| Attack / release | `12 ms` / `110 ms` |
| Deformation / kick | `0.7f` / `1.0f` |
| Idle motion | `1.0f` |
| Membrane softness | `2.5f` |
| Body group opacity | `72%` (`BODY_ALPHA = 0.72f`) |
| Overall size scale | `1.0f` |
| dB floor / span | `-60 dB` / `48 dB` |
| Path points | `96` |
| Outer membrane layers | `14` |

The input envelope is `clamp((dB + 60) / 48, 0, 1)^0.9`. `NaN` and values at or below `-60 dB` map to zero; `-12 dB` and above map to full scale. Listening energy is multiplied by the configured gain and capped at one. A short-lived kick emphasizes rising energy, while attack and release use the configured exponential time constants.

Listening rotates clockwise at `2.4 × 0.55 rad/s`; responding rotates counter-clockwise at `2.4 × -0.48 rad/s`. Other states use the slow wandering idle drift. Angular velocity eases between directions over 350 ms. Geometry is calculated in the body frame (`a`) and then rotated with `da = a + rotation`; rotation is normalized to `[0, TAU)`.

## Rendering and accessibility

Four broad radial volumes and fixed screen-space highlight/shadow gradients are drawn with the body inside one `saveLayer` at alpha `0.72f`. Fourteen soft membrane paths are drawn before that layer, at `(BODY_ALPHA * SOFT).coerceAtMost(1f) = 1.0f`. The orb uses filled paths only—no `Stroke`, circular modifier clip, or `clipToBounds`. Internal light volumes are clipped to the organic body path, not to a circle or the component bounds.

The existing `AssistantOrb` tag, full-box tap behavior, and 3-second diagnostics hold remain. Semantics identify the current action/state. When the system animator duration scale disables animations, the orb resets its motion state and stays static.

## Active VoicePage waveform

`MainActivity`'s active Voice tab uses a separate 40-bar waveform. It samples the smoothed `listener.audioLevelDb` envelope into a rolling 50 ms history, applies a `-50 dB` gate, and uses a 45 ms attack / 180 ms release. Reduced-motion mode displays an even level snapshot without a frame loop. Tapping the waveform retains the Voice page's start/stop listener action.

## Tests

`VoiceOrbMotionTest` covers dB mapping, tuning values, response and kick behavior, reduced motion, directional spin, path closure, and bounded geometry. `VoiceWaveformMotionTest` covers the Voice page gate, smoothing, rolling buffer, and static reduced-motion snapshot. `AssistantScreenTest` retains its transcript, confirmation, import, teaching, and status assertions, with coverage for orb semantics and the full hit target.

Run the focused UI tests and offline debug APK build with:

```bash
./gradlew :app:testOfflineDebugUnitTest --tests 'com.example.voiceassistant.ui.AssistantScreenTest' --tests 'com.example.voiceassistant.ui.VoiceOrbMotionTest' :app:assembleOfflineDebug
```
