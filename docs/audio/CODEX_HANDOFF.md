# For the independent review

Please verify only this work. The corrections of D01 and the baseline were reviewed before.

| | |
|---|---|
| Baseline | tag `v1.0.0-working-baseline`, commit `9b1c300` |
| Branch | `feature/audio-enhancements`, not merged |
| Commit to review | `72c75322b146bd25c9c24a12e317a5e541a59697`. Later commits change documents only |
| Difference | `git diff v1.0.0-working-baseline..72c7532 -- android windows` |
| Tests | GitHub, run 53160561295. Smart App Control blocks the Windows tests on the owner's laptop. Please do not work around it |

## Where to look

| File | Claim |
|---|---|
| `windows/PocketMic.Core/Audio/JitterBuffer.cs`, `android/core/…/PlaybackBuffer.kt` | The reserve grows only after a real gap, never above its limit, and shrinks again. Silence after Mute teaches nothing |
| `android/core/…/SoundShaper.kt` | Original changes no bit. No peak above −1 dB. After `reset()` nothing of the old sound is left |
| `android/core/…/SoundPlayer.kt` | A block from the muted time is never written, whatever the filters hold. A change of the output throws away what is waiting. The meter is zero after Mute even if Android answers slowly |
| `android/app/…/PhoneOutput.kt` | The setting for headphones applies before Android is asked to switch to them |
| `DeliveryWatch` on both sides | Counts and lengths only. Nothing is stored or sent |

## Questions worth attacking

1. Mute, Unmute, a new stream, lost connection and a change of the output at the same moment as a full limiter. Can one
   sample from before survive?
2. Can the reserve stay high for ever, or grow although the network is good?
3. Is there a signal that passes the limiter above −1 dB while nothing is being blended?
4. Headphones are plugged in during +12 dB. Up to about 0.04 seconds can already be inside Android. Is the flush early enough?
5. Does the microphone's path for D01 really have no change? `git diff v1.0.0-working-baseline..72c7532 --stat -- protocol android/core/src/main` should show only
   `DeliveryWatch`, `PlaybackBuffer`, `SoundPlayer`, `SoundShaper` and `SpeakerClient`.

## What is not claimed

- Nothing of this was heard on a real phone.
- The cause of the cuts of 1 to 1.5 seconds is not proven.
- It is likely, not proven, that the corrected meter was the only cause of `fastSwitchesKeepBothDirectionsApart` failing twice.
- The network patterns in the tests imitate what was measured on one laptop on one evening.
- CPU was measured on a PC, battery use not at all.

## Measured evidence

- The old code against the same network: branch `experiment/baseline-network`, GitHub run 53155692867. It fails on purpose.
- Start of the sound: run 53157359992. 15 minutes of Speaker mode: runs 53157359896 (green), 53160561285 (one of two red, see
  REGRESSION_RESULTS.md) and 53163104109.
- Numbers in `AUDIO_DIAGNOSIS.md` and `AUDIO_ENHANCEMENT_REPORT.md` are printed by `NetworkTests`, `NetworkTest` and `SoundShaperTest`.
