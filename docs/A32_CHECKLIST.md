# Checklist: Duovaaz on a Samsung Galaxy A32

First install the app with [INSTALL_A32.md](INSTALL_A32.md). Then go from top to bottom.
Write **pass**, **fail** or **skipped** behind each number. A fail is a useful result: write
down the exact words on the screen and take a screenshot.

App: commit `COMMIT`. Date: __________ Android: ______ One UI: ______

**Rules**

- Never share a photo of the QR code or the six-digit code.
- Do not switch off Play Protect, Defender or Smart App Control.
- A screenshot can show the name of your laptop. Look at it before you share it.

## Part A: only the phone (15 minutes)

### Screens

| Nr. | Do this | Pass if | Result |
|---|---|---|---|
| A1 | Open Duovaaz | You see "Use this phone as your laptop’s microphone or speaker". Nothing is cut off | |
| A2 | Switch the phone between light and dark mode | The app follows, all words are easy to read | |
| A3 | Settings, Display, Font size and style: largest size. Open Duovaaz | All buttons can still be reached, if needed by scrolling. Set the size back | |
| A3b | Settings, Display, Screen zoom: largest, and the largest font size together. Open Duovaaz | No word is broken in the middle. Set both back | |
| A4 | Tap **Enter details by hand**, then use Back | It opens and closes. Nothing is stuck | |

### Permissions

| Nr. | Do this | Pass if | Result |
|---|---|---|---|
| A5 | Open the app for the first time | Android asks for nothing yet | |
| A6 | Tap **Scan QR code** and refuse the camera | "Camera access is off" with a way to type the details | |
| A7 | Allow the camera in the app settings, scan any other QR code, for example from a package | The app refuses it and does not pair | |

### Rotation

| Nr. | Do this | Pass if | Result |
|---|---|---|---|
| A8 | Switch on Auto rotate. Turn the phone on its side and back, on the first screen and while you type details | No crash, typed words stay, buttons can be reached | |

## Part B: with a Windows PC (45 minutes)

Without a paired PC no session can start. Then there is no microphone, no card and no
lock-screen page to test.

**You need a PC on which the Duovaaz receiver runs.** Smart App Control blocks the current
unsigned receiver on the development laptop. Do not switch it off for this test. A second PC
without Smart App Control works, for example one with Windows 10. Set the PC up with parts 1, 2
and 4 of [PHYSICAL_TESTING.md](PHYSICAL_TESTING.md). VB-CABLE is only needed for the tests marked
with a star (*), because they record the sound on the PC.

Set a PIN and add your fingerprint on the phone before you start.

### Microphone

| Nr. | Do this | Pass if | Result |
|---|---|---|---|
| B1 | Pair, then tap **Start** and refuse the microphone | "Microphone access is off". No session starts | |
| B2 | Tap **Start** again. Allow the microphone and notifications | "Live", and the level moves when you speak | |
| B3* | Record 30 seconds of speech on the PC | Every word is clear, no gaps | |
| B4* | Tap **Mute**, count aloud without a pause, tap **Unmute** while you count | Silence, then sound. **No number from the muted time appears**, also not the end of one. Repeat it five times | |
| B5* | Tap **Stop**. Tap **Start** and at once **Mute**, then speak | Nothing is recorded until you unmute | |
| B6 | Tap **Stop** | "Mic off." after a moment, and Android's green microphone dot goes away | |
| B6b* | Tap **Start** and speak at once. Repeat it five times | Write down how much of the beginning is missing | |

### Lock-screen page and fingerprint

Start a session, leave Duovaaz open and lock the phone with the side button. Press the side
button again to see the page. **Do not rest your finger on the sensor**, or the phone unlocks at
once.

| Nr. | Do this | Pass if | Result |
|---|---|---|---|
| B7 | Look at the page | Clock, date, status, **Mute**, **Stop**, **Unlock**. Nothing else can be opened | |
| B8 | Tap **Mute** | "Muted" at once, without fingerprint or PIN | |
| B9 | Tap **Unmute**, use a finger that is **not** registered | The phone stays locked and **stays muted** | |
| B10 | Tap **Unmute**, then cancel | Still locked and **still muted** | |
| B11 | Tap **Unmute**, use your own finger | The phone unlocks and the sound is back | |
| B12 | Lock again, mute, tap **Unmute** and type your PIN instead | Same as B11 | |
| B13 | Lock again, mute, then unlock the phone in the normal way | The phone unlocks and is **still muted** | |
| B14 | Lock again, tap **Unlock**, use your finger | Duovaaz opens, the session goes on | |
| B15 | Lock again, tap **Stop** | The session ends without a PIN. The page closes, the phone stays locked | |
| B16 | Start and lock again, touch nothing | The screen turns off by itself after the usual time | |
| B16b | Start a session, press Home and lock the phone at once. Press the side button. Five times | You see Samsung's own lock screen, not the page of Duovaaz | |
| B16c | Leave Duovaaz open and lock the phone. Ten times | The page appears each time. If not, write down how often. Mute and Stop must then work on the notification card | |
| B16d | On the page, mute, tap **Unmute** and leave the PIN question open. On the PC, choose **Disconnect phone**. Then type the PIN | The microphone stays off. Nothing starts by itself | |

### Notification card

Start a session, go to the home screen, then lock the phone. Now Android's normal lock screen
appears. Samsung may show only small icons: tap the icon or swipe down to see the card.

| Nr. | Do this | Pass if | Result |
|---|---|---|---|
| B17 | Open the card with its small arrow | Status, **Mute** and **Stop** | |
| B18 | Tap **Mute** | "Muted" at once, without fingerprint or PIN | |
| B19 | Tap **Unmute** | The phone asks for your finger or PIN **first**. Only then the sound comes back | |
| B20 | Lock again, tap **Stop** | The session ends, the card goes away, the phone stays locked | |
| B21 | Settings, Notifications, Lock screen notifications: **hide content**. Repeat B17 to B20 | The name of the PC is **nowhere** on the lock screen, also not on the page of B7. Mute and Stop still work | |
| B22 | Set it back to **show content** | The name is shown again | |
| B23 | Switch Duovaaz's notifications off, start a session | "Notifications are off" with a correct explanation. With Duovaaz open, the page of B7 still appears | |
| B24 | Switch them on again | The warning goes away | |

### Rotation during a session

| Nr. | Do this | Pass if | Result |
|---|---|---|---|
| B25 | Turn the phone while live and while muted | The session goes on, muted stays muted | |
| B26 | Turn the phone on the lock-screen page, if it turns there | Mute and Stop can still be reached. You may have to scroll down to **Unlock** | |

### In the background

| Nr. | Do this | Pass if | Result |
|---|---|---|---|
| B27* | Lock the phone for 10 minutes while you record | No gaps, still live | |
| B28 | Use another app for 5 minutes | Still live, the card is there | |
| B29 | Swipe Duovaaz away from the recent apps | Write down what happens. The card must tell the truth: either still live, or gone together with the microphone | |
| B30 | Mute, then switch Wi-Fi off for 10 seconds and on again | "Reconnecting, still muted", then "Muted". Never live by itself | |
| B31 | Have someone call you, then hang up | The microphone pauses, live again afterwards. If you were muted, still muted | |

If B27 fails: Settings, Apps, Duovaaz, Battery, **Unrestricted**. Try again and write down both
results.

## Part C: Speaker mode, the phone plays the sound of the PC (30 minutes)

VB-CABLE is not needed here. Both devices are in the same Wi-Fi, or the PC uses the phone's hotspot. Turn the PC's own
speakers down in Windows. Choose **Speaker** in both programs. Set a low volume on the phone first.

| Nr. | Do this | Pass if | Result |
|---|---|---|---|
| C1 | Choose **Speaker** on the phone and on the PC | Nothing plays, nothing starts by itself. Both say "Ready" | |
| C2 | Play music on the PC. Tap **Start** on the phone and wait 10 seconds | "Waiting". You hear **nothing** before somebody agrees on the PC | |
| C3 | On the PC: **Review request**, read the question, **Start sharing** | Music on the phone, "Playing" there and "Sharing" on the PC | |
| C4 | Play a video in which somebody counts aloud. Tap **Mute**, wait 5 seconds, tap **Unmute**. Repeat it ten times | Silence at once. After Unmute the counting goes on **now**. No number from the muted time is heard | |
| C5 | Stop. Tap **Start**, tap **Mute** at once, agree on the PC, then tap **Unmute** | Silence until you unmute, and nothing from before it | |
| C6 | Stop. On the PC press **Start sharing**. On the phone wait until the question goes away by itself (one minute) | Nothing plays. The PC says that the invitation was not accepted | |
| C7 | The same again, but tap **Play** on the phone in time | Music on the phone | |
| C8 | Tap **Stop** on the phone. Start again and press **Stop sharing** on the PC | Silence at once, both times. The notification goes away | |
| C9 | While music plays, connect wired headphones, then Bluetooth headphones, and choose them in **Volume and output** | The sound comes out where the app says it does. Write down each pair | |
| C10 | Start a new session while the headphones are already connected | Not even a short sound from the phone's own speaker | |
| C11 | Pull the headphones out during music | "Paused". The phone's speaker stays silent until you choose it | |
| C12 | Have someone call you, then hang up | The music pauses and comes back. The caller does not hear it | |
| C13 | Lock the phone during music. Tap **Mute**, then **Unmute** | Mute works without a PIN, Unmute asks for it | |
| C14 | Mute, switch the phone's Wi-Fi off for 10 seconds and on again, then unmute | "Reconnecting", then still muted. After Unmute only new sound | |
| C15 | Play for 15 minutes with the screen off | No gaps, no crackling. If not, write down when | |
| C16 | Stop. Choose **Microphone** in both programs, tap **Start** and speak. Then change back to **Speaker** at once. Three times | Never both at the same time. The green microphone dot is gone in Speaker mode | |
| C17 | Play a video and watch the lips | Write down whether the sound is late, once with the phone's speaker, once with each headphone. There is no pass or fail | |

## Most important

If **C2, C4, C5, C6, C10 or C11** fails, stop using Speaker mode and report it first.
If **B4, B9, B10, B13, B16d, B19 or B21** fails, stop using the app and report it first. These points
protect your microphone and your privacy.

## What the automatic tests already cover

On an Android 13 emulator with a PIN and a simulated laptop: muting and stopping without a PIN,
unmuting only with the right PIN, hidden details, rotation, large text, reconnection while muted
and the screen turning off. For Speaker mode also consent, late answers, muted sound that arrives late, a call of the
emulator and quick changes between the two directions. Not covered: a fingerprint, Samsung's lock screen, a real microphone,
real headphones, a real PC and long times in the background.
