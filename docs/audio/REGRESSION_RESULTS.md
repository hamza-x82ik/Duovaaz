# Does everything that worked still work?

Compared with the baseline `v1.0.0-working-baseline`. Results of the baseline are from the run on `main` at `1608faf`,
those of the new version from GitHub at `72c7532`, run 53160561295.

**None of this is a test on real devices.** The sound is made up, and the phone is an Android 13 emulator.

| Group | Baseline | Now |
|---|---|---|
| Windows tests | 200 of 200 | 209 of 209 |
| Phone core | 150 of 150 | 203 of 203 |
| Phone screens, drawn on a computer | 42 of 42 | 44 of 44 |
| Emulator: microphone, lock screen with PIN, notifications | 54 of 54 | 54 of 54 |
| Emulator: Speaker mode | 20 of 20 | 21 of 21 |
| Emulator: update keeps pairing and settings | 4 of 4 | 4 of 4 |
| Both programs together, microphone and Speaker mode | all | all 13. One of them had a gap of 0.05 seconds after a restart of the PC program, which the limits allow |
| 15 minutes without a break | no gap | 5 of 6 runs without any gap, memory and handles stable. 1 of 6 with one stall, see below |
| Microsoft Store package, installed and removed again | passes | passes |

No test was removed, loosened or repeated until it was green. Every old test is still there with the same limits.

## Point by point

| Must stay | How it is protected |
|---|---|
| Microphone and Speaker mode, Wi-Fi, reconnection | End-to-end scenarios with real TLS, a lost link and a restart of the PC program |
| Bluetooth | Same buffer limits as before. The simulated radio passes. Never tested with a real radio |
| QR pairing, saved pairing, encryption | Files untouched. `protocol/` has no change at all since the baseline |
| Sound from a muted time is never sent (D01) | The recording and sending code is untouched. All its tests and the auditor's own tests pass |
| Sound from a muted time is never played | All 15 rules run with Original, Volume Boost and Movie. On the emulator, each new sound is muted three times in a real session |
| Nothing old in limiter, filters and clock correction | Exact zeros are demanded after a reset. The reset happens at Mute, Stop, a new stream and a change of the output |
| Lost headphones pause the sound | Unchanged emulator tests, plus: nothing boosted reaches new headphones |
| Lock screen, notification, screen off | Unchanged emulator tests with a PIN |
| Approval, expiry, only one direction at a time | Unchanged tests |
| VB-CABLE, Store identity, app IDs | Not touched. The Store package is compared with the identity from Partner Center in every run |

## Failures on the way

| Where | What | Result |
|---|---|---|
| `8ba47e4`, Windows | The Bluetooth test found more than 200 ms in the buffer | A real mistake of this work. The old limit is back. The test was not touched |
| `8ba47e4`, emulator | `fastSwitchesKeepBothDirectionsApart`: a level after Mute | The known meter issue. It was corrected afterwards, and the unchanged test passes since then |
| `8ba47e4`, list of tests | New tests were missing in the list of expected tests | List completed |
| `0c70b17`, both programs together | The 44.1 kHz stream held 130 ms in reserve, 100 are allowed | A second real mistake of this work: one hiccup right after the start raised the delay for minutes. Corrected, with a new test that fails without the correction. The old test was not touched |
| `72c7532`, 15 minutes with a slower clock | One stall of about 0.2 seconds at second 16, and the PC side left out 0.07 seconds of sound. Then 14 minutes without any error | **Cause not proven.** The code that sends is the same as in the baseline, so a stall of the test machine is likely. The same test passed at `28985a6`. A second measurement of the same commit (run 53163104109) had no gap in both runs. The red run stays in the count |
| Branch `experiment/baseline-network` | Fails on purpose | It runs the new test against the old code and shows that the old code fails. Never merge it |

## Known before, and still open

- **D07:** on a very busy computer, a piece of the first half second can be lost. Measured again: 0 of 180 single starts lost anything. Six starts at once on one machine: 6 of 180 lost something, 2 of them above the limit (simulated, `28985a6` and `72c7532` together). Before this work it was 32 of 720, so about the same.
  The start was not changed.
- **Long cuts of 1 to 1.5 seconds:** not reproduced, see AUDIO_DIAGNOSIS.md.
- The real phone, its loudspeaker, battery use and the delay between picture and sound: not measured.
