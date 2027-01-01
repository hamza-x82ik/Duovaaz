# Changelog

This project follows [Semantic Versioning](https://semver.org/).

## Unreleased

### Added: better sound (branch `feature/audio-enhancements`)

- **Fewer cuts:** both apps learn how long the pauses of your Wi-Fi are, and hold back only as much sound as that needs. On a
  good network the delay stays the same.
- **Volume Boost** in Speaker mode: up to 12 dB louder than the phone's own volume, up to 6 dB with headphones, without clipping.
- **Movie** in Speaker mode: quiet voices louder, loud effects softer.
- The details of the connection tell whether a cut came from the network, the other device or the sound device.
- Corrected: the level meter of Speaker mode could show a value for a moment after Mute. The sound was already silent.

### Added: Speaker mode

- **The phone can be a wireless speaker for the PC**, over Wi-Fi or a hotspot. Both apps ask how the phone should be
  used, remember the answer, and change it with a switch while nothing runs. The pairing stays the same.
- Every session needs a yes on both devices. The PC names the output it will share and warns that calls and
  notifications are included. Another output needs a new yes.
- Mute on the phone, Stop on both sides, volume, choice between phone speaker and headphones, notification and
  lock-screen controls. Lost headphones pause the sound until the user chooses.
- Protocol version 2 beside version 1. Phones with the older app keep working as microphones.
- Pairing on the PC no longer needs VB-CABLE first.
- An independent review of this mode found two mistakes, which are corrected: if the start of the sound was late, up to
  0.1 seconds from a muted time could be heard after Unmute, and a question could still be answered a moment after its
  60 seconds.

### Microsoft Store

- The Store package has the real identity from Partner Center. The build compares the finished package with it.
- The build takes the pictures for the Store page from the real installed app.
- The texts describe a private submission, and which functions need VB-CABLE.

### Renamed

- **PocketMic is now called Duovaaz**, in both apps, the console program, the Store package and
  the documents. Pairings, settings and the protocol stay as they were. See docs/RENAMING.md.
- The project's address is now https://github.com/hamza-x82ik/Duovaaz. Old links lead there.
- The texts for the Microsoft Store describe both modes.
- On the PC, `Install the cable` is now called `Open VB-Audio's website`, because it does only that.
- GitHub no longer offers debug APKs, only an unsigned release APK that the owner has to sign.

### Fixed

- **Sound recorded while muted is never sent.** Up to 0.01 seconds could reach the PC right after
  Unmute, because a finished piece of sound had no age. An independent review found this. Its second look
  found that sound which reached the app very late could still slip through, because its age was partly guessed.
  Now only a proven age counts, and only the phone's own recording time is a proof. The third look showed that a new
  start of the recording is none: if another app records too, old sound can arrive after it. If the phone does not
  tell the time, the app now mutes again, says why on the phone, and the PC shows it as muted too. Unmute tries again.
- Buttons of an old notification, and a PIN that is typed too late, no longer reach a newer session.
- "Mic off" now appears when Android has really released the microphone, not after an estimated time.
- Less sound is lost at the start on a busy machine: the phone prepares its first messages while it still
  waits for the PC. Not every loss is gone, see KNOWN_ISSUES.md.
- On narrow phones with large text, Unmute was broken into two lines.
- The sound tests accepted some impossible measurements, for example a sample rate of 0.
- On a slow phone, the page on the lock screen could appear although the user had left the app
  with Home just before locking the phone.

### Added

- A program that signs a phone release with the owner's key without the Android SDK, and a plan
  for the releases (docs/ANDROID_RELEASES.md). A roadmap (docs/ROADMAP.md).
- Tests: an update from PocketMic keeps the paired laptop, a signed release starts and updates,
  another key is refused, and the old name is not left anywhere by mistake.

- Protocol version 1 with shared test fixtures.
- Windows receiver: TLS server, pairing, jitter buffer, clock-drift correction,
  WASAPI output, Wi-Fi and Bluetooth transports, tray app and console program.
- Android app: microphone service, pairing by QR code or by hand, reconnection,
  Wi-Fi and Bluetooth modes, level meter, sensitivity.
- Automated tests on both sides, end-to-end scenarios, and tests of the real app
  on an Android 13 emulator.
- An unsigned Microsoft Store package with an automatic test on GitHub. Nothing is
  submitted.
- Guides: testing on real devices, Store preparation, privacy policy, risk review.

- A new interface for both apps with one design: light and dark, large text, contrast
  themes, screen readers, keyboard, and reduced motion. See UI_REPORT.md.
- A page on the phone's lock screen with the status, Mute, Stop and Unlock, if PocketMic was
  open when the phone was locked. The notification has a new card with the same buttons.
- Guide and checklist for the first test on a Samsung Galaxy A32.
- Store preparation: texts for every page of the form, an app tile, a picture of the real
  installed app, and a test that uninstalling removes settings and identity.
- The PC can cancel the test of the microphone path and says for a minute that a
  connection was lost.

### Changed

- The guides ask for VB-CABLE 3.5.2.0 or newer, because older versions have a security hole.
- The Windows program also declares in its file that it supports every screen scale.
- The PC window explains the setup in order: first the sound output, then the phone.
  It notices a new sound device by itself.
- A chosen sound device that is missing is never replaced by another one. The console
  program follows the same rules.
- The window and the console program can no longer run at the same time.
- The phone app says when its notification, and with it the Stop button, is hidden.
- On a locked phone, Unmute needs the PIN or fingerprint. Mute and Stop do not.
- The lock screen does not name the laptop if the user hides the contents of notifications there.
- Automatic tests judge every 50 ms of the sound and every required certification check.
  A missing or impossible measurement is a failure.

### Fixed

- The phone releases the microphone 60 seconds after losing the link, even if an
  attempt is still running. Stop works at once at any moment.
- Turning the phone during pairing no longer interrupts it.
- Mute pressed while the phone was still starting was ignored, and the microphone went
  live. Mute now counts from the first moment. Tapping Mute twice no longer unmutes.
- An old connection can no longer silence or stop a newer one.
- *Test microphone path* can no longer mix its tone into a call or switch the sound off.
- *Forget phone* also stops a phone that is just connecting, survives a restart if the
  file is locked, and reports when it could not be stored.
- A failed save no longer changes the settings or the pairing in use.
- Nothing of the old sound is heard after mute or unmute.
- Pressing Start right after Stop could end the new session.
- Settings and pairing now survive a power cut during saving.
- The sound could stay off after a very quick reconnect.
