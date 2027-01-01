# Later: several phones, party mode and more sounds

A plan only. **Nothing here is built**, and nothing in today's network code was changed for it.

## What is easy, and what is hard

| Idea | Possible? | What it needs |
|---|---|---|
| Presets Music, Voice, Night and Custom | Easy | Other numbers in `SoundShaper`. Night is Movie with a stronger compression |
| Equalizer with sliders | Easy | Five `Peaking` filters in front of the limiter, and a place in the Sound panel |
| Two phones, left and right | Medium | Several paired phones, and one common clock |
| Five or six phones | Hard | The same, plus a good Wi-Fi |
| Sound that moves around the room | Medium, once the clock works | A volume per phone that changes slowly, calculated on the PC |
| One phone for bass, one for voices | Experiment | The `Split` filter. Phones hardly play bass, so do not expect much |

## The hard part: everybody plays at the same moment

Today each phone decides by itself how much reserve it keeps. Two phones would play 20 to 150 ms apart, which sounds like an echo.

- **Goal:** less than 5 ms apart for left and right, and less than about 20 ms for a party. These are rules of thumb
  from hearing research and have to be confirmed by listening.
- **Common clock:** the connection already measures the round trip. The quickest of many answers gives the difference
  between the clocks of PC and phone to about a millisecond on good Wi-Fi.
- **Play at a time, not when it arrives:** every block of sound gets a time to be played. The PC chooses one reserve
  for the whole group, which is the largest that any phone needs.
- **Keeping pace:** the existing `SpeedFilter` then follows that time instead of the fill level of the buffer.
- **The phone's own delay:** Android tells through `AudioTrack` when a sample really leaves. Models differ, so add a
  correction by hand, and later one that is measured with a click. Measuring needs a microphone, so it must be a separate step
  with the user's agreement.
- **Bluetooth headphones and speakers** add 100 to 300 ms that Android reports badly. Leave them out of groups.

## Changes that would be needed

1. **Pairing:** `DeviceStore` keeps one phone. It would need a list, a name and a Forget for each. Every phone keeps its own
   secret. Never one shared secret for a group.
2. **Server:** one sharing session has one phone. A group needs one source and a queue per phone, so a slow phone can
   never hold up the others.
3. **Protocol version 3:** the time to play, the role (left, right, both), and clock messages. Versions 1 and 2 stay as they are.
4. **Approval:** every phone is asked. Stop on the PC ends all of them. Mute on one phone silences only that phone.
5. **Network load:** 1.5 Mbit/s per phone. Six phones need about 9 Mbit/s from the PC to the router and again from
   the router to the phones. Good Wi-Fi can do that, but pauses become more likely. Compression (Opus, BSD license) would
   need a tenth and add about 10 to 20 ms. Decide that only after measuring.

Multicast looks tempting, but Wi-Fi sends it slowly and without repeating lost packets. Many routers block it.

## Order

1. Presets and equalizer. No risk for the connection.
2. An experiment with two phones and a click: how far apart are they really? **If that does not stay below 5 ms, stop here.**
3. Several paired phones, still with one playing.
4. Left and right.
5. Party mode, then movement.

## What today's code already prepares

- `SoundShaper` works on the phone and knows nothing about the network, so each phone in a group can have its own sound.
- `SoundSetting` is a small value. A new preset needs no change in the player.
- `DeliveryWatch` shows which phone has a bad connection.
- All of it has one `reset()`. Every new filter must keep the rule: after Mute, Stop, or a change of the output, nothing old remains.
