# Known issues

- **Smart App Control blocks unsigned builds.** See [docs/SIGNING.md](docs/SIGNING.md).
- **The checklists for real devices have not been worked through yet.** See [STATUS.md](STATUS.md).
- **VB-CABLE before version 3.5.2.0 has a security hole** ([CVE-2026-124019](https://nvd.nist.gov/vuln/detail/CVE-2026-124019)).
  Duovaaz does not check the version. See [docs/STORE.md](docs/STORE.md).
- From 2027, Android will ask more of apps from outside Google Play. See
  [docs/ANDROID_RELEASES.md](docs/ANDROID_RELEASES.md).
- Right after "Live", a few hundredths of a second can be missing when the phone or the network is very
  busy, because the phone keeps at most 0.1 seconds of unsent sound. In measurements with six
  starts at the same time on one overloaded machine, about 4 of 100 starts lost something, at most
  0.2 seconds. A start alone never lost anything. For the same reason, the automatic end-to-end test,
  which also starts six at once, can still fail now and then. Not yet measured on a real phone.
- After 60 seconds without a link, for example after the laptop slept, the phone
  releases the microphone. Press Start again. This is intended.
- Windows Firewall blocks the phone on networks marked *Public* until you allow it.
- Networks that isolate clients cannot work. Use a hotspot or Bluetooth.
- Mute silences everything that Duovaaz still holds. Sound that Windows or the
  sound device already took over, a few hundredths of a second, still plays.
- TCP can pause on bad Wi-Fi. The first pause becomes a short gap, then the apps hold back enough sound for the next ones, at
  most 0.2 seconds on the PC and 0.25 on the phone. Longer pauses stay audible. The owner heard cuts of 1 to 1.5 seconds in
  Speaker mode, and their cause is not proven, see docs/audio/AUDIO_DIAGNOSIS.md.
- The first test APKs were signed with a new throwaway key each time. Android refuses to install
  a version with another key. docs/INSTALL_A32.md says which ones fit together. Uninstalling
  deletes the pairing. Releases with the permanent key will not have this problem.
- After Unmute, the first moment of your voice can be missing: the phone waits until it can prove that
  the sound is new. In simulations this was about 0.02 to 0.07 seconds. Not yet measured on a real phone.
- A phone that never tells when its sound was recorded cannot be used: after about a second the app mutes and says
  "This phone can't tell if the sound is new". That is on purpose. If another app records at the same time, sound from
  before the Unmute can still arrive, and the app has no way to notice it. According to its source,
  Android 13 always tells a time once sound arrives, but only a test on the real phone shows it.
- The age of the sound is as good as what Android says about it. Some phones only tell when the sound reached
  Android's audio system, a little after it was spoken. If your phone does that, the end of a muted word could
  still be heard. Step B4 of docs/A32_CHECKLIST.md checks this.
- Before "Live" appears, nothing you say is sent, and the app does not count it as lost.
- The page on the lock screen opens when Duovaaz is on the screen while the phone is locked. If Android
  closes Duovaaz's screen before the display turns off, the page does not appear, on purpose, because
  the user may have left the app. Mute and Stop are then on the notification.
- If the PC loses its sound output, the phone still says "Live". Only the PC shows the problem.
- Only one phone can be paired at a time.
- Speaker mode:
  - The PC's own speakers stay on. Turn them down in Windows. Whether that also makes the phone quieter depends on
    the sound driver, so try it with yours.
  - It sends everything that the chosen output plays, also calls and notifications. Protected sound of some films may be silent.
  - An invitation from the PC reaches the phone only while Duovaaz is open there in Speaker mode and the phone is unlocked.
  - Picture and sound of films are not brought together. The delay on real devices is not measured yet, and
    Bluetooth headphones add their own.
  - It works over Wi-Fi or a hotspot, not over Bluetooth. Bluetooth headphones on the phone are fine.
  - The app asks Android for the phone speaker or the headphones, but does not check at the start whether Android really
    follows. The independent reviewer noted this. It has to be tried with real headphones, see C9 to C11 in
    docs/A32_CHECKLIST.md.
  - **Corrected on `feature/audio-enhancements`, but the cause of the failed test is not confirmed:** on 30 December 2026 the emulator test `fastSwitchesKeepBothDirectionsApart` failed once.
    The phone still reported a sound level (0.0058 instead of 0) more than 0.03 seconds after Mute. A possible cause: the
    player notes the level only after it asked Android for the volume, so a slow answer brings an old value. An experiment
    with a pretend sound output that delays this answer gives the same late value, and that output stayed silent. This does
    not prove that the failed test had the same cause, and nobody has listened on a real phone. Step C4 of
    docs/A32_CHECKLIST.md checks Mute by ear. The player now asks for the volume first and decides afterwards, and a new test
    with a slow answer proves that. The old test stays as strict as it is.
  - After a lost connection the PC records again by itself for up to 60 seconds, because both users had agreed to this session.
- If Android itself ends the microphone's service in the very moment in which the status changes, the notification
  could stay although the microphone is off. Found by reading the code, not reproduced. In Speaker mode this is corrected.
- Android 17 adds a local network permission for apps that target it. Duovaaz
  targets Android 16, so this is a task for later.

## For developers

- The clock correction shifts the pitch by up to 0.5 % for some seconds after a
  burst of network data. Tests must measure the tone at the corrected pitch.
- A test tone must not fit a whole number of times into one 10 ms frame. With
  1,000 Hz a lost frame cannot be heard or measured. The tests use 1,020 Hz.
- Smart App Control stops unsigned programs from starting. The Bluetooth test is
  different: it needs a Windows network listener, which some restricted accounts
  may not open. Neither says anything about the code. GitHub runs both.

- Java cannot open its internal sockets when the temp folder uses a shortened
  name (`C:\Users\NAME~1`). Gradle then fails with "Unable to establish loopback
  connection". `scripts/env.sh` works around it.
