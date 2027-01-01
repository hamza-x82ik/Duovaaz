# Status

Last updated: 1 January 2027, version 0.1.0 (unreleased).

What the words mean:

- **Compiled**: builds without errors.
- **Auto-tested**: covered by automated tests that pass.
- **Simulated**: tested with a synthetic tone or a simulated fault, not real hardware.
- **Physically verified**: seen working on a real phone and PC.

**First use on real devices:** on 31 December 2026 the owner used the private Microsoft Store version with a Galaxy A32 and
an HP ZBook. Pairing by QR code, the microphone and Speaker mode worked over Wi-Fi. They also heard short cuts in the sound,
and Speaker mode was too quiet for films. This is the owner's report. The checklists have not been worked through, so the single
points below stay "pending".

**In work on the branch `feature/audio-enhancements`, not merged:** fewer cuts, Volume Boost and Movie. Simulated and
auto-tested, not yet heard on a real phone. See [docs/audio](docs/audio/REGRESSION_RESULTS.md). The version that works is kept as
`v1.0.0-working-baseline`, see [RECOVERY.md](docs/audio/RECOVERY.md).

Everything is on `main` since 29 December 2026: the new name **Duovaaz** (formerly PocketMic, see
[docs/RENAMING.md](docs/RENAMING.md)), the new interface with its own lock-screen page ([UI_REPORT.md](UI_REPORT.md)), and both
directions, **microphone** and **Speaker mode**. One direction runs at a time.

Independent reviews found mistakes in several rounds, above all sound from a muted time that could still be sent or
played. They are corrected, and the reviewer approved the result at `2ba519a`. One point stays open and documented: on a busy
machine, sound can still be lost in the first half second (D07, see KNOWN_ISSUES.md).

Results from GitHub Actions on 29 December 2026 for the merge `a56b9d8`. After it only documents, links and the
description inside the Store package changed. The results of Speaker mode are in "Phase 7" below.

The Store package with the real identity was built and tested on 30 December 2026 at `9b1c300`, branch `feat/store-identity`,
with unchanged app code. In that run one emulator test of the phone app failed: a sound level was reported after Mute in
Speaker mode. The cause is not confirmed, see KNOWN_ISSUES.md. All other tests passed. The run was not repeated to make it green.
On 31 December 2026 the branch was merged into `main` (`1608faf`), again without a change to the apps. All tests passed there,
also the one that had failed. That does not settle the open point.

| What | Result |
|---|---|
| Windows tests, both modes | 200 of 200 pass |
| Phone screens, drawn on a computer | 42 of 42 tests pass |
| Phone core tests, both modes | 150 of 150 pass, some of them are the auditor's own. The auditor's `SharedRestartProbe` runs only on request: no muted sound in all three cases, but two of them also ask for sound that the app refuses on purpose, see tests/independent/README.md |
| End-to-end: phone code to Windows receiver over TCP and TLS | 6 of 6 scenarios pass, every 50 ms judged (simulated sound). **Can still fail now and then** because of D07: 4 of the 28 finished runs up to `65dbc0a` failed. That is rarer now, not gone |
| Start of the sound, one at a time (measured at `c2423db`, not changed since) | 0 of 90 starts lost sound (simulated) |
| Start of the sound, six at a time on one machine (measured at `c2423db`) | Loss in 32 of 720 starts, before the correction 59 of 720. Above the limit: 7, before 22 (simulated) |
| Rules that judge sound and certification | 32 of 32 and 16 of 16 pass |
| Android app | Compiles, lint passes, unsigned release APK built. Debug APKs are no longer offered for download |
| Update from PocketMic to Duovaaz on the emulator | The paired laptop, its key and the settings stay (both builds with the same test key) |
| Signed release app on the emulator | Signed with a throwaway key: starts, updates itself, an update with another key is refused. **The real key does not exist yet** |
| Old name | Not left anywhere by mistake, and every name that protects data is still there |
| App on an Android 13 emulator | 54 of 54 tests of the microphone pass, and 4 more for the update: mute, stop and unlock on a phone locked with a PIN, unmute only with that PIN, hidden details, pairing, rotation, notifications off, TLS, encrypted storage, microphone, screen off, mute at every moment of the start, reconnection, quick restarts (simulated laptop, for the mute tests also a pretend microphone) |
| Windows app | Starts on a GitHub machine, window opens, port answers. Not tested with a sound device |
| Microsoft Store package | Unsigned, with the real identity from Partner Center, version 1.0.0.0. A test-signed copy installs, starts and uninstalls without leftovers on a GitHub machine. Microsoft's certification kit: all required checks pass, one optional check fails, verdict REVIEW, see docs/STORE.md. **Nothing submitted**, the open points are listed there |
| Known flaws in libraries | None found in the NuGet and OSV databases |

The tag `checkpoint-2026-12-22` marks the first version that passed every automated
test. It is not a release and says nothing about real devices.

On the development laptop, Smart App Control blocks new builds, so the Windows
programs are tested only on GitHub's machines for now.

## Phase 0: environment

- [x] Hardware and tools inspected
- [x] Project-local .NET SDK, JDK, Gradle and GitHub CLI
- [x] Protocol and shared fixtures frozen before coding
- [ ] Local Android SDK (optional, the owner has to accept Google's license)
- [ ] VB-CABLE installed (the owner has to install it)
- [ ] Windows allows the receiver to run (blocked by Smart App Control, see docs/SIGNING.md)
- [x] Public GitHub repository with automated builds

## Phase 1: Windows receiver

- [x] Jitter buffer, resampler, drift correction, gain, limiter: auto-tested, simulated
- [x] Device list and choice, never silently the speakers: compiled
- [x] WASAPI output with recovery: compiled
- [x] Self-test with a synthetic tone: its rules are auto-tested with a pretend device, the Windows part is compiled
- [ ] Tone recorded from CABLE Output: pending

## Phase 2: Android app

- [x] Frame assembly, queue, gain, meter maths: auto-tested
- [x] Capture, foreground service, notification, screen: auto-tested on an emulator
- [x] Debug and unsigned release APK: built by GitHub Actions
- [x] Lock-screen page and notification card: auto-tested on an emulator with a PIN
- [ ] Screen lock on the real phone, calls, permission changes: pending phone

## Phase 3: Wi-Fi

- [x] Receiver protocol, TLS, pairing, one phone at a time: auto-tested
- [x] Phone protocol, pinning, reconnection: auto-tested against a simulated laptop
- [x] End-to-end scenarios (three sample rates, mute, 10 s link loss, receiver restart): simulated
- [ ] 30 seconds of speech recorded offline: pending
- [ ] One real voice app: pending

## Phase 4: reliability

- [x] One simulated hour with 300 ppm clock drift: simulated
- [ ] Every row of the table in TESTING.md: pending

## Phase 5: Bluetooth

- [x] Windows RFCOMM service: compiled. Its stream handling is auto-tested over a simulated radio
- [x] Phone RFCOMM client, paired-device list, 16 kHz mode: compiled
- [ ] First Bluetooth connection: pending
- [ ] 30-minute recording without a router: pending

## Phase 6: packaging

- [x] Windows window and tray icon: starts on a GitHub machine (auto-tested)
- [x] Self-contained Windows build: built by GitHub Actions, unsigned
- [x] Microsoft Store package and texts: real identity, auto-tested, ready for a private submission, not submitted
- [ ] Signed Windows build: see docs/SIGNING.md
- [x] Way to a signed release APK: auto-tested with a throwaway key, see docs/ANDROID_RELEASES.md
- [ ] Signed release APK: the owner has to create the permanent key

## Phase 7: Speaker mode

- [x] Protocol version 2 with shared fixtures: auto-tested on both sides
- [x] Recording of one Windows output (WASAPI loopback): compiled. Everything around it is auto-tested with a pretend device
- [x] Consent on both sides, late answers, changed or removed source: auto-tested
- [x] Playback, Mute, headphones, calls, lock screen, notification: auto-tested on an Android 13 emulator
- [x] Both programs together, with Mute, link loss, wrong clocks and a removed source: simulated
- [x] Screens and tray icons of both apps: auto-tested, and compared with the design
- [ ] First real sound from the PC to the phone: pending
- [ ] Delay between picture and sound, measured on real devices: pending
- [ ] Bluetooth and wired headphones, a real call, a real sleep of the PC: pending

Results from GitHub Actions on 29 December 2026 for the merge `a56b9d8`:

| What | Result |
|---|---|
| Windows tests | 200 of 200 pass |
| Phone core, phone screens on a computer | 150 of 150 and 42 of 42 pass |
| Android 13 emulator, Speaker mode | 20 of 20 pass: consent, Mute, lost headphones (made up), a real call of the emulator, lock screen, restart, no microphone |
| Android 13 emulator, microphone and update | 54 of 54 and 4 of 4 pass, also quick changes between both directions |
| The auditor's own tests, unchanged | Late start of the sound: nothing from the muted time, all 12 pieces of new sound. Answer 50 ms too late: refused. Before the correction, both failed |
| End-to-end, PC code to phone code | 7 of 7 scenarios pass, and 6 of 6 for the microphone (simulated sound) |
| 15 minutes without a break | No gap, no growing delay or memory, also with a wrong clock (simulated) |
| Delay of the software alone | About 115 ms, 40 ms of it from the pretend loudspeaker (simulated). **Says nothing about real devices** |

## Next exact action

The owner chooses how to run the Windows program for the first time: on another PC without Smart App
Control, or through a private Store release (docs/STORE.md).
Then follow docs/PHYSICAL_TESTING.md from part 1, and part C of docs/A32_CHECKLIST.md for Speaker mode.
