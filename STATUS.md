# Status

Last updated: 27 December 2026, version 0.1.0 (unreleased).

What the words mean:

- **Compiled**: builds without errors.
- **Auto-tested**: covered by automated tests that pass.
- **Simulated**: tested with a synthetic tone or a simulated fault, not real hardware.
- **Physically verified**: seen working on a real phone and PC.

**Nothing has been physically verified yet.**

An independent code review found 13 points. A second review checked the corrections
and found one more privacy fault: Mute was ignored while the phone was still starting.
That is corrected too. Everything is on the branch `fix/codex-audit` and waits for the
next review. `main` does not contain it yet.

The branch `feature/native-ui` builds on that and adds a new interface for both apps, and the new
name **Duovaaz** (formerly PocketMic, see [docs/RENAMING.md](docs/RENAMING.md)). This interface is the
intended Store version if the review confirms it. The branch changes no sound, network or pairing code. The phone app also has a page of its own on the
lock screen and a new card in the notification. Its pictures, tests and open points are in
[UI_REPORT.md](UI_REPORT.md).

An independent audit of `feature/native-ui` at `ab9f324` asked for changes. The corrections are on the branch
`fix/independent-audit`: no sound from the muted time after Unmute, buttons of an old session do nothing,
"Mic off" follows Android, stricter sound rules, less loss at the start, and Unmute stays in one line. The auditor's
second look accepted all but one: muted sound that reached the app very late could still be sent. The third look found
one last way for that: if another app records too, a new start of the recording does not keep old sound out. Now only
the phone's own recording time counts, and without it the app stays muted and says so. The auditor has approved that at commit `c7c091a`. Nothing is merged into `main`.

The branch `feature/speaker-mode` adds **Speaker mode**: the phone plays the sound of the PC. It now contains the approved
`c7c091a` as well, so it is the only branch with both corrected directions. It is only tested with made-up sound, a
pretend laptop and an emulator. Its results are in "Phase 7" below.

Results from GitHub Actions on 27 December 2026 for commit `94c8cd5` of `fix/independent-audit`:

| What | Result |
|---|---|
| Windows tests | 131 of 131 pass |
| Phone screens, drawn on a computer | 26 of 26 tests pass |
| Phone core tests | 96 of 96 pass, nine of them are the auditor's own. The auditor's `SharedRestartProbe` runs only on request: no muted sound in all three cases, but two of them also ask for sound that the app refuses on purpose, see tests/independent/README.md |
| End-to-end: phone code to Windows receiver over TCP and TLS | 6 of 6 scenarios pass, every 50 ms judged (simulated sound). **Can still fail now and then:** 4 of the 28 finished runs up to `65dbc0a` failed, because sound was lost in the first half second. That is rarer now, not gone, see KNOWN_ISSUES.md |
| Start of the sound, one at a time (measured at `c2423db`, not changed since) | 0 of 90 starts lost sound (simulated) |
| Start of the sound, six at a time on one machine (measured at `c2423db`) | Loss in 32 of 720 starts, before the correction 59 of 720. Above the limit: 7, before 22 (simulated) |
| Rules that judge sound and certification | 29 of 29 and 16 of 16 pass |
| Android app | Compiles, lint passes, unsigned release APK built. Debug APKs are no longer offered for download |
| Update from PocketMic to Duovaaz on the emulator | The paired laptop, its key and the settings stay (both builds with the same test key) |
| Signed release app on the emulator | Signed with a throwaway key: starts, updates itself, an update with another key is refused. **The real key does not exist yet** |
| Old name | Not left anywhere by mistake, and every name that protects data is still there |
| App on an Android 13 emulator | 52 of 52 tests pass, and 4 more for the update: mute, stop and unlock on a phone locked with a PIN, unmute only with that PIN, hidden details, pairing, rotation, notifications off, TLS, encrypted storage, microphone, screen off, mute at every moment of the start, reconnection, quick restarts (simulated laptop, for the mute tests also a pretend microphone) |
| Windows app | Starts on a GitHub machine, window opens, port answers. Not tested with a sound device |
| Microsoft Store package | Unsigned, test identity. A test-signed copy installs, starts and uninstalls without leftovers on a GitHub machine. Microsoft's certification kit: all required checks pass, one optional check fails, verdict REVIEW, see docs/STORE.md. **Nothing submitted**, the open points are listed there |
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
- [x] Microsoft Store package and texts: prepared, auto-tested, not submitted
- [ ] Signed Windows build: see docs/SIGNING.md
- [x] Way to a signed release APK: auto-tested with a throwaway key, see docs/ANDROID_RELEASES.md
- [ ] Signed release APK: the owner has to create the permanent key

## Phase 7: Speaker mode (branch `feature/speaker-mode`)

- [x] Protocol version 2 with shared fixtures: auto-tested on both sides
- [x] Recording of one Windows output (WASAPI loopback): compiled. Everything around it is auto-tested with a pretend device
- [x] Consent on both sides, late answers, changed or removed source: auto-tested
- [x] Playback, Mute, headphones, calls, lock screen, notification: auto-tested on an Android 13 emulator
- [x] Both programs together, with Mute, link loss, wrong clocks and a removed source: simulated
- [x] Screens and tray icons of both apps: auto-tested, and compared with the design
- [ ] First real sound from the PC to the phone: pending
- [ ] Delay between picture and sound, measured on real devices: pending
- [ ] Bluetooth and wired headphones, a real call, a real sleep of the PC: pending

Results from GitHub Actions on 27 December 2026 for commit `2ba519a`, which contains both corrected directions. On the way
there, three tests of our own were wrong and were corrected without loosening a limit:

| What | Result |
|---|---|
| Windows tests | 200 of 200 pass |
| Phone core, phone screens on a computer | 150 of 150 and 42 of 42 pass |
| Android 13 emulator, Speaker mode | 20 of 20 pass: consent, Mute, lost headphones (made up), a real call of the emulator, lock screen, restart, no microphone |
| Android 13 emulator, microphone and update | 54 of 54 and 4 of 4 pass, also quick changes between both directions |
| The auditor's own tests, unchanged | Late start of the sound: nothing from the muted time, all 12 pieces of new sound. Answer 50 ms too late: refused. Before the correction, both failed |
| End-to-end, PC code to phone code | 7 of 7 scenarios pass, and 6 of 6 for the microphone (simulated sound) |
| 15 minutes without a break | No gap, no growing delay or memory, also with a wrong clock (simulated, at `f89ba43`; the Windows program and Speaker mode have not changed since) |
| Delay of the software alone | About 115 ms, 40 ms of it from the pretend loudspeaker (simulated). **Says nothing about real devices** |

## Next exact action

First the auditor looks at the two corrections of Speaker mode on `feature/speaker-mode`. Then the owner
chooses how to run the receiver for the first time: on another PC without Smart App
Control, or through a private Store release (docs/STORE.md).
Then follow docs/PHYSICAL_TESTING.md from part 1, and part C of docs/A32_CHECKLIST.md for Speaker mode.
