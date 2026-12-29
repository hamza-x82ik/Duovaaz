# Store submission: what to enter

Drafts for Partner Center. **Check every sentence before you
submit it.** Delete what has not worked on your own devices. The reasons are in [STORE.md](STORE.md).

## Order

1. Try **both modes** on real devices with [A32_CHECKLIST.md](A32_CHECKLIST.md). If one of them does not work, delete
   its sentences here.
2. Register, reserve the name **Duovaaz**, open *Product identity* and copy the three values. They are not secret.
3. Build the package on a PC with the Windows SDK, or ask for a GitHub build with these values:

   ```powershell
   .\scripts\build-msix.ps1 -DisplayName "Duovaaz" -IdentityName "..." -Publisher "CN=..." -PublisherDisplayName "..."
   ```

4. In *Engage, Customer groups*, create a **known user group** with the Microsoft accounts of
   the testers, your own included. Ask them first.
5. Fill in the pages below. Submit only when every box of the last list is ticked.

## Pricing and availability

| Field | Entry |
|---|---|
| Audience | **Private audience**, your group. Do this first, it cannot be chosen after a public release |
| Markets | All, or only the countries of your testers |
| Price | Free, no trial |

## Properties

| Field | Entry |
|---|---|
| Category | Utilities & tools |
| Personal information? | **Yes.** The app receives your voice and the name of your phone. In Speaker mode it also handles the sound that your PC plays |
| Privacy policy | `https://github.com/hamza-x82ik/Duovaaz/blob/main/docs/PRIVACY.md` (public, covers both modes) |
| Website | `https://github.com/hamza-x82ik/Duovaaz` |
| Support contact | `https://github.com/hamza-x82ik/Duovaaz/issues` |
| Purchases outside the Store | No |
| Tested for accessibility | **No**, until it has been tried with a screen reader on a real PC |
| Install on other drives | Yes |
| Automatic backup to OneDrive | **Must be unticked.** It is ticked by default. The data contains the PC's identity key and the pairing. See [STORE.md](STORE.md) |
| Needs a driver that is not from Microsoft | **Yes**, if the form asks |
| Minimum hardware | Leave the microphone empty. The PC does not need one |

## Age rating

Category: utility, not a game. Expected answers, but read each question yourself:

- Violence, fear, sexual content, bad language, drugs, gambling: no.
- Users talk to each other or share content through the app: no. It connects your own phone to
  your own PC. Other programs do the rest.
- Shares the location, sells something, opens the internet freely: no.

## Store listing (English, United States)

**Description**

> Requires the free companion app on an Android phone. To use the phone as a microphone in
> other programs, the free VB-CABLE virtual audio driver by VB-Audio (donationware, not
> included, version 3.5.2.0 or newer) must also be installed.
>
> Duovaaz connects your Android phone and your Windows PC without a cable. Choose one of two modes:
>
> MICROPHONE. Your PC uses the phone as a wireless microphone, over your own Wi-Fi, a phone
> hotspot or Bluetooth.
>
> SPEAKER. Your phone plays the sound of your PC, also through headphones that are connected to
> the phone, over Wi-Fi or a phone hotspot. No virtual audio driver is needed. The phone plays everything
> that the chosen output of the PC plays, also calls and notifications. Every session has to be
> allowed on both devices. The PC's own speakers stay on, and the sound arrives a little later than the picture.
>
> One mode runs at a time.
>
> - Pair once with a QR code
> - Encrypted connection between phone and PC
> - Mute, unmute and stop on the phone
> - Level meter, volume and a test of the microphone path
> - No account, no ads, no cloud, no recordings
> - Open source (MIT License)
>
> Early test version. Phone and PC must be near each other or in the same network.
>
> VB-CABLE is a product of VB-Audio Software. Duovaaz is not connected with VB-Audio.

**Short description**

> Use your Android phone as a wireless microphone or speaker for your PC. Encrypted, without an account.
> Needs the companion app. As a microphone for other programs, it also needs the free VB-CABLE driver.

**Search terms** (at most seven): `phone microphone`, `wireless mic`, `android microphone`,
`wifi microphone`, `bluetooth microphone`, `phone as speaker`, `wifi speaker`

Do not write "Bluetooth speaker" anywhere: Speaker mode works over Wi-Fi only.

Do not use the tagline *Audio goes both ways* here yet. Duovaaz can send sound in either direction, but only in
one at a time. Policy 10.1.1 wants a listing that describes the product as it is.

**Pictures**

- Screenshot, at least one, 1366 x 768 or larger: `listing-picture.png` from the GitHub build
  is a photograph of the real installed app. Better
  ones with a connected phone, one for each mode, can follow after your own test. Do not use design drawings or
  windows with invented values.
- App tile, 300 x 300: `packaging/store/tile-300.png`, scaled from the supplied logo.

**Copyright**: Copyright (c) 2026 Muhammad Hamza Ali

**Licence terms**: `https://github.com/hamza-x82ik/Duovaaz/blob/main/LICENSE`

## Restricted capability: runFullTrust

> This is an ordinary Windows Forms (.NET) desktop program in an MSIX package. It needs full
> trust to play sound through WASAPI, to copy the sound of one output that the user has chosen
> (WASAPI loopback, only in Speaker mode), to receive the paired phone's connection on the local
> network and Bluetooth, and to show an icon next to the clock. It runs as the normal user. It never asks
> for administrator rights and installs no driver and no service.

## Notes for certification

> DRIVER DEPENDENCY (policy 10.2.4). To act as a microphone in OTHER programs, the product
> depends on a non-Microsoft driver: VB-CABLE by VB-Audio Software, https://vb-audio.com/Cable/
> (version 3.5.2.0 or newer). The user installs it separately and by choice. The product does
> not contain, download or install it. One button opens the website of its maker, nothing else. This
> dependency is stated at the beginning of the description. We ask you to consider it under 10.2.4.
> VB-Audio's answer about WHCP: [ENTER THE ANSWER, OR WRITE "asked, no answer yet"].
>
> WITHOUT THE DRIVER the product starts and works: choose any other output, for example
> headphones, and the phone's sound is played there. Speaker mode never needs the driver.
>
> HOW TO TEST THE MICROPHONE MODE
> 1. Install the companion app on an Android phone (Android 8 or newer): [LINK TO THE APK]
> 2. Connect the phone and the PC to the same private Wi-Fi.
> 3. On the PC, start the product. Without the driver it says "Set up sound output". Choose
>    "Choose an output" and select headphones. No driver is needed for this test.
> 4. Choose "Pair phone" and scan the QR code with the phone app.
> 5. On both devices choose Microphone. Tap Start on the phone and speak. The meter on the PC moves and
>    the sound is played. Tap Stop.
>
> HOW TO TEST THE SPEAKER MODE (same pairing)
> 6. Choose Speaker on both devices. Play any music on the PC.
> 7. Tap Start on the phone. On the PC choose "Review request", then "Start sharing". The phone plays the music.
> 8. Tap Mute, Unmute and Stop on the phone.
>
> No account or server is needed. A video of these steps: [LINK, IF THERE IS ONE]
>
> RECORDING THE SOUND OF THE PC. Speaker mode copies what one chosen output plays. It starts only after
> the user has read which output will be shared and with which phone, and has agreed on the PC and on the phone, for
> every session. While it runs, the window and the icon next to the clock show it. Stop on either device ends it. The sound
> goes only to the paired phone, encrypted with TLS, and is never saved.
>
> microphone capability: used only when the user starts "Test microphone path". It plays a tone
> into the chosen output and records it again for about three seconds, in memory only.
>
> Firewall rule: TCP and UDP port 8765, incoming, private networks only. The rule itself is not limited
> to one phone. The product exchanges sound only with the paired phone, after TLS and its credential.
>
> This is a first private release for a small group of testers. Source code:
> https://github.com/hamza-x82ik/Duovaaz

## Question to VB-Audio

Send it yourself, through the contact page on vb-audio.com, before you submit.

> Hello, I develop a small, free, open-source app that plays sound into VB-CABLE. It does not
> include or install your driver, it only links to your website. For the Microsoft Store, I have
> to say whether the driver is certified. Is the Windows 10/11 x64 driver of VB-CABLE 3.5.2.0
> certified through the Windows Hardware Compatibility Program (WHCP, with HLK tests), or is
> it attestation signed? May I quote your answer to Microsoft? Thank you!

## Before you press Submit

- [ ] The name Duovaaz is reserved, and both apps, the guides, the privacy policy and the listing use it
- [ ] The package was built with the real identity values and passed the GitHub test
- [ ] The testers' download link for the phone app works in a private browser window
- [ ] The phone app from that link works with exactly this PC version in both modes (protocol versions 1 and 2)
- [ ] Microphone and Speaker have both worked on real devices, or the sentences about the missing one are deleted
- [ ] The listing does not promise both directions at once, Bluetooth for the speaker, or sound in step with the picture
- [ ] The package is built from `main`, from a commit with all checks green
- [ ] The driver is named in the description **and** in the notes
- [ ] Private audience is chosen, and your own Microsoft account is in the group
- [ ] Backup to OneDrive is unticked, accessibility is unticked
- [ ] No page asks for money

## After certification

1. Add the testers, send them the private link. They open it with their Microsoft account.
2. Install it on both laptops from the Store. Write down whether Smart App Control stays quiet.
3. Do [PHYSICAL_TESTING.md](PHYSICAL_TESTING.md). Only then think about a public release.

If Microsoft refuses it, read the policy number in the report first and change nothing in a hurry.
If the reason is 10.2.4, answer with VB-Audio's reply and ask for the case-by-case decision.
