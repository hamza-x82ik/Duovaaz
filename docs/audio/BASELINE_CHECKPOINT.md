# Baseline checkpoint: the version that works

Written on 1 January 2027, before any sound code was changed.
Paths that begin with `dist/` are private and git-ignored. They exist only on the owner's computer.

## The fixed points

| What | Value |
|---|---|
| Tag | `v1.0.0-working-baseline` (annotated, pushed) |
| Commit | `9b1c300ad885458fdc2b091cb746ddb3229b0c1e` |
| `main` when the work began | `9837c60`, unchanged by this work |
| Development branch | `feature/audio-enhancements`, in its own worktree |
| Private archive | `dist/baseline-1.0.0/` with `SHA256SUMS.txt` |

## What was built from which commit

| Artifact | Commit | SHA-256 | How it is known |
|---|---|---|---|
| Installed Store app 1.0.0.0 | `9b1c300` | not one file | its program files carry this commit; 248 files equal the submitted package |
| Submitted `Duovaaz_1.0.0.0_x64.msix` | `9b1c300` | `a060c286…f69989` | build run 52801023276 |
| `Duovaaz-test-e06ec15.apk` | `e06ec15` | `d5ebe768…bf1e` | build run and APK version name |
| `Duovaaz-windows-x64-unsigned.zip` | `e06ec15` | in `SHA256SUMS.txt` | build run |
| Source approved in the audit | `2ba519a` | none | audit record |

**They do not all come from one commit.** But the folders `windows/` (`7a749170ab`), `android/`
(`bb15a2eb4a`) and `protocol/` (`770d4453e0`) are identical in `2ba519a`, `e06ec15`, `9b1c300` and
`9837c60`. Only packaging, documents and one line of a branding test differ. So the program code of
the phone app, of the Store app and of `main` is the same.

Differences between the submitted and the installed package: Microsoft changed `AppxManifest.xml` and
`AppxBlockMap.xml` and added `AppxSignature.p7x` and `CodeIntegrity.cat`. That is the Store signature.

Not inspected: the app that is installed on the phone. The phone was not connected. That it is the
APK above is the owner's statement.

## What is known about the hardware

The owner installed both programs on an HP ZBook and a Galaxy A32, paired them by QR code over Wi-Fi
and used Microphone and Speaker mode (31 December 2026). They reported very short cuts while
speaking, cuts of about 1 to 1.5 seconds now and then in Speaker mode, and too quiet films.
This is a report of first use. It is not a completed run of the physical checklist.

## Automated results of the baseline

GitHub run 52827002416 and previews 52827002419 on `1608faf` (same program code), first attempt:

| Suite | Result |
|---|---|
| Windows tests | 200 of 200 |
| Phone core tests | 150 of 150, repeated from the restored bundle |
| Preview screens | 42 of 42 |
| Phone app on an emulator | 32, plus 1 without notifications, 1 and 20 on the lock screen |
| Speaker mode on an emulator | 14, 3, 1, 1, 1 |
| Update over an older app | 4 |
| Phone program to Windows receiver | 32 of 32 |
| Store package | checks passed, certification kit: required tests passed, optional "Blocked executables" noted |

### Known failures, kept apart

* **Speaker meter:** `fastSwitchesKeepBothDirectionsApart` failed once, in run 52801023276 on
  `9b1c300`, with a meter value of 0.0058 while muted. Cause not confirmed.
* **D07:** on a very busy computer the first moment of a session can be lost (4 of 28 earlier runs).

Both are described in `KNOWN_ISSUES.md`.

## Tools and dependencies

.NET SDK 10.0.405, NAudio 3.4.0, QRCoder 1.10.0, ProtectedData 10.0.16, xunit.v3 4.0.4.
Gradle 9.9.4, Android plugin 9.5.3, Kotlin 2.5.0, serialization 1.13.0, coroutines 1.11.0,
Compose BOM 2026.12.00, activity 1.13.1, zxing-android-embedded 4.3.0, compile SDK 37.1,
target SDK 36, minimum SDK 26. The exact list is in the project files of the tag.

## Keys

* **Store package:** signed by Microsoft. The owner holds no key for it.
* **Phone test app:** a debug key. Its certificate digest begins with `223af318`. It was only in a
  temporary folder and is now also in the private archive. Without it, an update on the phone
  would need an uninstall, and that deletes the pairing.
* **Permanent Android key:** does not exist. The owner creates it when it is needed.

No key, password or credential is in Git.

## Restore test

The bundle was cloned into an empty folder. `git fsck` found no damage, the tag pointed to `9b1c300`,
the folder hashes matched, all 150 phone core tests passed and the Windows app compiled without
errors. The existing worktrees were not touched.
