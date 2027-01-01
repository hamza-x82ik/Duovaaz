# Why the sound cuts out

Reported by the owner on 31 December 2026, on a Galaxy A32 and an HP ZBook over Wi-Fi: very short cuts in the
microphone while speaking, and now and then a cut of about 1 to 1.5 seconds in Speaker mode.

## Result in short

| Cut | Cause | State |
|---|---|---|
| Short cuts in the microphone | Wi-Fi pauses of 60 to 120 ms, and the PC kept only 40 ms in reserve. Shown on the owner's laptop, and repeated with the real code | **Corrected** in the code. Simulated, not yet heard on the real devices |
| Short cuts in Speaker mode | The same pauses. The phone forgot them too quickly and was surprised again | **Corrected** in the code. Simulated, not yet heard on the real devices |
| Cuts of 1 to 1.5 seconds | **Not proven.** Most likely the link stops completely for that long. No reasonable reserve can hide it | New counters on both devices will show it the next time |
| First moment after "Live" (D07) | Separate and known. Happens only once, at the start | Unchanged |

## What was measured on the real laptop

The laptop asked its own Wi-Fi router for an answer every 20 ms. No sound, no names and no addresses were kept.

- **Quiet minutes:** the answer needs 2.6 ms, at most 12 ms.
- **Seven minutes:** 20,906 answers, none lost. 99 of 100 came within 11.8 ms. But in two bursts of about 3 seconds
  the link paused for 60 to 123 ms, again and again, every 0.2 to 0.4 seconds.
- **Starting a search for Wi-Fi networks in Windows causes exactly this pattern at once:** 17 pauses over 40 ms in the
  first search, the longest 119 ms. Later searches caused 5 to 9 pauses of about 45 ms.

Windows searches by itself from time to time. That fits cuts that come in small groups, with minutes of silence between.
It is shown that such pauses happen and that the old program could not hide them. It is *not* shown that every cut
the owner heard had this cause.

## Repeated with the real code

`NetworkTests` (PC) and `NetworkTest` (phone) play ten made-up minutes through the real buffer, with the same pauses each
time. The old PC code was measured the same way in GitHub run 53155692867 on the branch `experiment/baseline-network`.

**Microphone, buffer on the PC**

| Network | | Cuts | Silence | Delay in the buffer |
|---|---|---|---|---|
| Good | before | 0 | 0 ms | 30 ms |
| | now | 0 | 0 ms | 30 ms |
| A search every minute | before | 60 | 760 ms, and 1280 ms of speech thrown away | 69 ms |
| | now | **1** | 80 ms, nothing thrown away | 108 ms |
| Weak | before | 61 | 3220 ms, and 3370 ms thrown away | 72 ms |
| | now | **5** | 110 ms, nothing thrown away | 174 ms |

**Speaker mode, buffer on the phone**

| Network | | Cuts | Silence | Delay in the buffer |
|---|---|---|---|---|
| Good | before and now | 0 | 0 ms | 40 ms |
| A search every minute | before | 9 | 100 ms | |
| | now | 2 | 50 to 60 ms | about 105 ms |
| Weak | before | 27 | 960 ms | |
| | now | 4 to 5 | 120 to 160 ms | about 200 ms |

## The correction

Nobody knows beforehand how long the pauses of a network are, so the buffer now **learns** them:

1. After a pause it measures how much was missing, and keeps that much in reserve.
2. It remembers the last minutes. Only when they were calm does the reserve shrink again, slowly.
3. There is a limit. A pause that is too long to hide does not raise the delay for nothing.
4. Silence after Mute is not a pause. Mute, Unmute and a new connection leave nothing behind.
5. A hiccup in the first two seconds is not learned, because both programs are still warming up then.

A large buffer for everybody was tried and **rejected**: 200 ms would hide the same pauses, but cost 189 ms all the time,
also on a good network. Bluetooth keeps its old limit of 200 ms, because a test protects it.

## What else was checked

| Suspect | Finding |
|---|---|
| Different clocks of phone and PC | Corrected by the existing speed filter, tested |
| Sample rates, VB-CABLE | Everything is 48 kHz, nothing is converted. VB-CABLE 3.5.2.0. Windows also lists a second, broken entry of VB-CABLE, which looks left over from an installation. Nothing was touched |
| Lost packets | TCP loses nothing, it waits and repeats. Lost packets therefore look like pauses |
| Windows slows down a program in the background | Possible, not proven. The new "Longest wait of the sound device" would show it |
| Android's player runs empty | Possible, not proven. "This phone was too slow" counts it now |
| Memory cleaning of Android or .NET | Only ever noticed as a long wait, so the same two counters show it |
| A special streaming mode of Windows Wi-Fi | Tried. No reliable improvement, so it is not used |
| The Speaker meter shows a level after Mute | Reproduced with a slow answer from Android, and corrected. The sound itself was already silent. The strict test stays. Whether the failures on GitHub had only this cause is likely, but not proven |

## New counters

They hold numbers only, never sound, are not stored, and disappear at the end of the session. A late block of sound that
is followed by many blocks at once was held up by the **network**. A late block that is never made up for was
never sent in time by the **other device**.

| Where | Row | If it grows together with a cut |
|---|---|---|
| Phone, Connection | Pauses of the network, longest | Wi-Fi |
| | Pauses of the laptop, longest | The PC was busy or its sound source paused |
| | This phone was too slow | Android's player on the phone |
| PC, details of the connection | Pauses of the network, longest | Wi-Fi |
| | Pauses of the phone, longest | The phone: recording, battery saving, or another app |
| | Longest wait of the sound device | Windows, the sound driver or VB-CABLE |

If there is a cut and **no** number grows, the fault is behind Duovaaz: in the program that uses the microphone, in
VB-CABLE, or in the headphones.

## Three different things, measured separately

| | What | Value |
|---|---|---|
| Start | Sound lost once, right after "Live" (D07) | 0 of 180 single starts lost anything. Six starts at once on one machine: 6 of 180 lost something, 2 of them above the limit (simulated, `28985a6` and `72c7532` together). Before this work it was 32 of 720, so about the same |
| Running | Cuts later in the session | the tables above |
| Delay | From the phone's code to the PC's sound output, without the hardware at both ends | Speaker mode: 111 to 117 ms in three runs, of which 40 ms are the pretend loudspeaker. Before: about 115 ms. Volume Boost and Movie add 5 ms. Microphone: 30 ms of it are the buffer, as before. Simulated |

The delay of the real microphone, loudspeaker and sound drivers is not part of any number here. Nobody has measured it.
