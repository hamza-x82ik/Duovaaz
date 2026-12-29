# The reviewer's own tests

Written by an independent reviewer for commit `ab9f324`. They showed that sound from a muted time
could be sent after Unmute. `core/DelayProbe.kt` came with the second look, at commit `355026a`. **Do not change these files.** They are here exactly as delivered, so
that everybody can repeat the proof. `probe/SharedRestartProbe.kt` came with the third look, at commit `3a55aed`,
`probe/ExtendedTimeoutProbe.kt` with the approval of `c7c091a`, and `probe/IndependentReverseTest.kt` with the first look
at Speaker mode, at commit `479da0d`.

| Files | Run |
|---|---|
| `core/` | with every `./gradlew :core:test` |
| `probe/` | only on request: `./gradlew :core:test -Pprobe --tests '*Probe' --tests '*IndependentReverseTest'`. See below |
| `screens/` | with every `./gradlew :ui-preview:test`. Draws pictures, for people to look at |
| `measure/` | only on Windows: `./gradlew :sender-cli:installDist :core:test -Pmeasure --tests '*ColdAudit'` |
| `negative.mjs` | `node tests/independent/negative.mjs`. Prints what the sound rules accept |

## Why two cases of SharedRestartProbe fail, on purpose

It asks for two things in each of its three cases: no muted sound arrives (`marked=0`), and new sound does arrive.
At `3a55aed` thousands of muted samples arrived in the case `sharedUnknown`. Now `marked=0` in all three.

In `sharedUnknown` and `exclusiveUnknown` the pretend phone never tells when its sound was recorded. Then nobody can
know which sound is new, so the app sends none and stays muted, and the second wish cannot come true
(`fresh=0`). The test "after a new start, sound from before looks exactly like new sound" in `BufferReaderTest`
shows why. `SharedMicrophoneTest` checks the same three cases, and more, with every run: no muted sound ever, and new
sound exactly if the phone tells the time.

All cases of the other two files in `probe/` pass. At `479da0d`, `IndependentReverseTest` heard ten blocks of muted sound
after Unmute (`mutedBlocks=10`), and an answer 50 ms after its deadline still counted. `SpeakerMuteTest` and
`SpeakerDeadlineTest` check both, and many other orders, with every run.

`SHA256SUMS.txt` has their checksums.
