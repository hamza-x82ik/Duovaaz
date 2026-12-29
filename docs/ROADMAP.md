# Roadmap

**Duovaaz** = *duo* + *awaaz* (آواز, Urdu for voice or sound).
Tagline: *Audio goes both ways.* That is the goal. **Today, sound goes one way at a time.**

| Direction | State |
|---|---|
| Phone as a wireless microphone for the PC, over Wi-Fi or a hotspot | Built and tested automatically. Not yet tried on real devices |
| The same over Bluetooth | Built. Not yet tried on real devices |
| Phone as a wireless speaker for the PC, over Wi-Fi | Built and tested automatically. Not yet tried on real devices |
| Both at the same time | **Does not exist.** Planned |

The Store listing is prepared for microphone and speaker. Before it is submitted, a row must have worked on real
devices, or its sentences have to be deleted. The tagline does not appear in the apps or in the listing yet, because it
sounds like both directions at the same time.

## Order

1. Try the microphone on real devices, including the next-day test and Bluetooth.
2. First signed releases, see [STORE.md](STORE.md) and [ANDROID_RELEASES.md](ANDROID_RELEASES.md).
3. Try the speaker over Wi-Fi on real devices.
4. Both directions over Wi-Fi.
5. Speaker and both directions over Bluetooth, if there is enough room for the sound.

## Answers that Speaker mode gave

- **Protocol.** [protocol/v2.md](../protocol/v2.md) runs beside version 1. Older phones keep working as microphones.
- **Choice of sound on Windows.** Everything that one chosen output plays. No virtual cable is needed.
- **Permission.** A yes on both devices for every session, a sign while it runs, and Stop on both sides.

## Questions that stay open

- **A shorter delay, to be tried on the real phone.** With a pretend loudspeaker that holds 40 ms, the software needs
  about 93 to 115 ms. The independent reviewer measured about 62 ms (median of one run) with a pretend one that holds 20 ms.
  The app keeps 40 ms until real devices show that less is reliable. Then: first compare 20 and 30 ms in the audio system,
  afterwards, separately, a start of 30 or 40 ms instead of 50 ms in `PlaybackBuffer`. Compare the slowest 5 %, the
  gaps and the losses, not only the median. Both must still be allowed to grow by themselves.
- **Delay.** Films need picture and sound at the same time, games and calls need a short delay. The phone's
  buffer, its audio system and above all Bluetooth headphones add delay that must be measured on real devices.
  Windows has no setting that delays the picture of every program. Some players, for example VLC, can shift
  their own sound. A shorter buffer means more gaps on bad Wi-Fi.
- **Echo.** With both directions, the phone's microphone hears the phone's own speaker.
- **Bluetooth.** Whether one connection has room for two directions must be measured. Stereo at 48 kHz needs
  1.5 Mbit/s without compression, more than Bluetooth Classic reliably carries.
