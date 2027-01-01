# Recovery: back to the version that works

Nothing here needs GitHub. Commands are for PowerShell, in the main folder of the project.
A copy of this file is in `dist/baseline-1.0.0/`, in case the repository itself is broken.

## First: is anything broken at all?

Your installed apps are not connected to this folder. A broken branch cannot damage the Store app on
the laptop or the app on the phone. If those work, only the source needs care.

## Restore the source of the baseline

    git worktree add ..\Duovaaz-Baseline v1.0.0-working-baseline

This makes a new folder next to this one and leaves everything else alone.

## Recover from the bundle

Use this if the repository is damaged or gone.

    git bundle verify dist\baseline-1.0.0\source\duovaaz-full-history.bundle
    git clone dist\baseline-1.0.0\source\duovaaz-full-history.bundle ..\Duovaaz-Restored
    cd ..\Duovaaz-Restored
    git checkout v1.0.0-working-baseline

The other branches are there as `origin/<name>`. To connect the copy with GitHub again:

    git remote set-url origin https://github.com/hamza-x82ik/Duovaaz.git

`source\duovaaz-source-9b1c300.zip` holds the files without history, if Git itself is the problem.

## Go back to the original branch, or leave a broken one

`main` has its own folder, `Duovaaz-Speaker`. The new work is in `Duovaaz-Audio`. So there is nothing
to switch back: close one folder and open the other.

If the development branch is broken, keep it and begin again from the baseline:

    git switch -c feature/audio-second-try v1.0.0-working-baseline

Never use `git reset --hard`, `git push --force` or `git branch -D` to clean up. An old branch costs nothing.

## Check the archive

    cd dist\baseline-1.0.0
    Get-Content SHA256SUMS.txt | ForEach-Object { $h,$f = $_ -split '  ',2; if ((Get-FileHash $f).Hash -ne $h) { "CHANGED: $f" } }

No output means that every file is as it was.

## Build the original programs again

* **Windows:** `dotnet build windows/PocketMic.App -c Release` compiles it. Smart App Control can
  refuse to start the result, because it is unsigned. Do not switch it off. The Store app is the
  one to use.
* **Phone:** the app is built on GitHub (workflow "Build and test"), because the Android SDK is not
  installed here. `./gradlew :core:test` runs locally.
* A rebuild is not byte for byte the same file. To get exactly the old app, use the archived one.

## Put the old app back on the phone

* Android never installs a lower version code over a higher one. The baseline has version code 1.
* The test apps of this work have **another app ID** and sit beside the working app. Removing one
  brings nothing else with it. Normally there is nothing to restore.
* If the working app itself is gone, install `android\Duovaaz-test-e06ec15.apk`. Then pair again.
* If it is only broken, install the same file over it. It has the same key, so the pairing stays.
* **Uninstalling deletes the pairing and the settings of the phone app.**

## Microsoft Store

* The Store offers only the newest published version. It cannot go back to an older one.
* So a bad update is repaired with a **higher** version number that contains the old code: take the
  tag, raise the version in the package and submit that. Submitting is the owner's decision.
* The archived MSIX is the unsigned upload file. Windows does not install it by a double-click.
* No Store update is part of this work, so the installed 1.0.0.0 stays.

## Keep the pairing and the settings

* **Windows:** they belong to the Store app and are removed when it is uninstalled. Do not uninstall it.
  They are encrypted for this Windows user, so a copy is useless on another computer.
* **Phone:** they belong to the app and its key. An update with the same key keeps them.
* If a pairing is lost: remove the phone on the laptop, press Pair, scan the new code. Nothing else is lost.

## Keys

`dist\baseline-1.0.0\private-key\` holds the key of the phone test app. Keep a second copy offline, for
example on a USB stick. Never upload it, never send it and never put it into Git.
