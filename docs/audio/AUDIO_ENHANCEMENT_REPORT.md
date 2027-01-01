# Volume Boost and Movie

For Speaker mode. Everything happens **on the phone**, in `SoundShaper.kt`. The protocol and the PC program are not
involved, so it also works with the Duovaaz that is installed from the Microsoft Store.

All numbers come from made-up sound and the real code (`SoundShaperTest`). Nobody has listened to it on a phone yet.

## For the user

*Volume and output* has a new part called **Sound**:

| Choice | What it does |
|---|---|
| **Original** | As the laptop sends it. Not one bit is changed. This is the choice after installing |
| **Volume Boost** | Louder than the phone's own maximum. The slider goes from 0 to +12 dB, and to +6 dB with headphones |
| **Movie** | Quiet voices come up, loud effects stay below their old level |

The phone speaker and headphones each remember their own choice, so a boost for the phone speaker never reaches your ears.

## Volume Boost

| Boost | Quiet speech gets louder by | Loud music becomes (Original −14.9) | Highest peak |
|---|---|---|---|
| +3 dB | 3 dB | −11.9 LUFS | 0.891 |
| +6 dB | 6 dB | −9.4 LUFS | 0.891 |
| +9 dB | 9 dB | −7.6 LUFS | 0.891 |
| +12 dB | 12 dB | −7.2 LUFS | 0.891 |
| +15 and +18 dB | | −7.2 and −7.1 LUFS | 0.891 |

- **Why 12 dB is the limit:** above it, loud music gets no louder, only flatter. At 12 dB the distance between its
  peaks and its average has already shrunk from 13.2 to 8.3 dB.
- **No clipping:** a limiter looks 5 ms ahead and lowers the sound before a peak arrives. Nothing ever passes 0.891 (−1 dB).
  Steady tones from 100 Hz to 5 kHz stay below 0.5 % distortion, in most measurements at 0.00 %.
- **No jumps:** the gain rises by 0.2 dB and falls by up to 3 dB per hundredth of a second. Plus 12 dB takes 0.6 seconds.
- **Left and right** are always lowered together.

What a boost **cannot** do: make a small loudspeaker stronger than it is. Films with quiet speech gain the most, loud pop
music gains little. The loudspeaker of the Galaxy A32 itself can distort at high levels. Only listening shows that.

## Movie

A made-up film with quiet speech, an explosion and loud music:

| | Original | Movie | |
|---|---|---|---|
| Quiet speech | −34.3 LUFS | −20.6 LUFS | **13.7 dB louder** |
| Explosion | −15.3 LUFS | −17.3 LUFS | softer |
| Music | −14.9 LUFS | −15.3 LUFS | slightly softer |
| Speech compared with music | 19.4 dB lower | 5.3 dB lower | |
| The voice during an explosion | | **4.0 dB louder** than before | measured alone |

How it works:

1. The sound is split at 300 Hz, so an explosion below cannot push down the voices above. 200 Hz was tried first. Then the voice
   gained only 2.3 dB during an explosion.
2. A slow part lifts quiet scenes, by at most 15 dB. Silence and noise are not lifted.
3. A fast part lowers sudden loud effects.
4. What is the same on both sides, usually the speech, gets 4 dB more around 2.5 kHz, where consonants are. The sides get a little softer.
5. The same limiter as above.

This is **not** voice separation. Music in the same place as the voices is lifted together with them. Speech that is only on one
side gains less. No AI model is used, and nothing is sent anywhere or kept.

## Cost

| | Extra delay | One processor core of the development PC |
|---|---|---|
| Original | 0 ms | 0.00 % |
| Volume Boost | 5 ms | about 0.1 % |
| Movie | 5 ms | about 0.25 % |

A phone is slower, but there is a lot of room. Battery use on the phone is **not measured**.

## Privacy and safety

- The filters and the limiter remember a few milliseconds of sound. Mute, Stop, a new connection and a change of the output erase
  them. The test demands exact zeros afterwards, and that the next sound is bit for bit as if the old one had never existed.
- All 15 rules about Mute in Speaker mode run three times now: with Original, Volume Boost and Movie.
- When the output changes, sound that is already waiting for the loudspeaker is thrown away, so it cannot come out of headphones.
- The app does not touch Android's volume or its hearing warning. But Android does not know of the boost, so its
  warning counts a little too low. That is the reason for the lower limit with headphones.
- Android tells the app whether *some* headphones are used, but not how loud they are.
