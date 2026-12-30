# Store submission: what to enter

Drafts for Partner Center. **Check every sentence before you
submit it.** Delete what has not worked on your own devices. The reasons are in [STORE.md](STORE.md).

## Order

1. Try **both modes** with [A32_CHECKLIST.md](A32_CHECKLIST.md) on a PC that runs the unsigned program. If there is none, the
   private release itself is the first test. Microsoft's testers may then find a mistake before you do.
2. Get the package from a GitHub run in which everything is green: `Duovaaz-store-package-unsigned`. It has the
   identity from `packaging/msix/identity.psd1`. Compare it with *Product identity* in Partner Center:

   | Partner Center | Value |
   |---|---|
   | Package/Identity/Name | `MuhammadHamzaAli.Duovaaz` |
   | Package/Identity/Publisher | `CN=D53159C3-C332-4E25-B57D-347101C60F45` |
   | Package/Properties/PublisherDisplayName | `Muhammad Hamza Ali` |
   | Package Family Name | `MuhammadHamzaAli.Duovaaz_arvtejrkh6b88` |
   | Store ID | `9PN8WZT01QJP` |

3. In *Engage, Customer groups*, create a **known user group** with your own Microsoft account, the one that is signed in to
   the Store on your laptop. It must be a personal account, not one from a school or company. Other testers only with their consent.
   A group cannot be deleted or renamed later, only its members can change.
4. Open the app, *Start submission*, and fill in the pages below. Submit only when every box of the last list is ticked.

## Pricing and availability

| Field | Entry |
|---|---|
| Audience | **Private audience**, your group. Do this first, it cannot be chosen after a public release |
| Make this product public on | **Leave it empty.** After that date every submission is public |
| Discoverability | Leave it as it is. It counts only for your group |
| Markets | All, or only the countries of your testers. Pakistan must be among them |
| Price | Free, no trial |
| Organizational licensing | Untick it, if it is shown |

## Properties

| Field | Entry |
|---|---|
| Category | Utilities & tools |
| Personal information? | **Yes.** The app receives your voice and the name of your phone. In Speaker mode it also handles the sound that your PC plays |
| Privacy policy | `https://github.com/hamza-x82ik/Duovaaz/blob/main/docs/PRIVACY.md` (public, covers both modes) |
| Website | `https://github.com/hamza-x82ik/Duovaaz` |
| Support contact | `https://github.com/hamza-x82ik/Duovaaz/issues` |
| Phone number and address | Optional for a person. Not normally shown in the Store |
| Purchases outside the Store | No |
| Generative AI, pen input, game recording | No |
| Tested for accessibility | **No**, until it has been tried with a screen reader on a real PC |
| Install on other drives | Yes |
| Automatic backup to OneDrive | **Must be unticked.** It is ticked by default. The data contains the PC's identity key and the pairing. See [STORE.md](STORE.md) |
| Needs a driver that is not from Microsoft | **Yes**, if the form asks |
| Minimum hardware | Leave the microphone empty. The PC does not need one |

## Packages

Upload `Duovaaz_1.0.0.0_x64.msix`. It must say *Validated*. Only **Windows 10/11 Desktop** is offered, the other devices stay off.
A warning about `runFullTrust` is normal, its reason comes further down. If the page names a wrong identity, stop: the
three values above must match letter by letter.

## Age rating

Category: utility, not a game. Expected answers, but read each question yourself:

- Violence, fear, sexual content, bad language, drugs, gambling: no.
- Users talk to each other or share content through the app: no. It connects your own phone to
  your own PC. Other programs do the rest.
- Shares the location, sells something, opens the internet freely: no.

Microsoft sends your publisher name and email address to the rating organisation IARC. That is part of the form.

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

**Product features** (one per line, the Store adds the dots)

> Phone as a wireless microphone, over Wi-Fi, a phone hotspot or Bluetooth
>
> Phone as a speaker for the PC, over Wi-Fi or a phone hotspot
>
> Pairing with a QR code, once
>
> Encrypted connection between phone and PC
>
> Consent on both devices before the sound of the PC is shared
>
> No account, no ads, no cloud, no recordings

**Additional system requirements, minimum hardware** (one per line)

> Android phone with Android 8 or newer and the Duovaaz companion app
>
> Private Wi-Fi network or phone hotspot. For the microphone, Bluetooth is enough
>
> Only to use the phone as a microphone in other programs: VB-CABLE by VB-Audio, 3.5.2.0 or newer

**Search terms** (at most seven): `phone microphone`, `wireless mic`, `android microphone`,
`wifi microphone`, `bluetooth microphone`, `phone as speaker`, `wifi speaker`

**What's new in this version**: leave it empty for the first submission.

Do not write "Bluetooth speaker" anywhere: Speaker mode works over Wi-Fi only.

Do not use the tagline *Audio goes both ways* here yet. Duovaaz can send sound in either direction, but only in
one at a time. Policy 10.1.1 wants a listing that describes the product as it is.

**Pictures**

- Screenshots, at least one: `listing-1-start.png` and `listing-2-pairing.png` from the GitHub run (1920 x 1080). They show the
  real app, installed from this package. Captions: "Set up Duovaaz" and "Pair your phone once with a QR code".
  Microsoft suggests four. Pictures with a connected phone, one for each mode, should follow after your own test. Do not use
  design drawings or windows with invented values.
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

The field takes at most **2,000 characters**. This text fits, with room for the link.

> DRIVER (policy 10.2.4): only to act as a microphone in OTHER programs, the product needs a non-Microsoft driver, VB-CABLE 3.5.2.0 or newer by VB-Audio, https://vb-audio.com/Cable/. The user installs it separately. The product does not contain, download or install it; one button opens that website. The description says so at its beginning. WHCP: [asked VB-Audio, no answer yet]. Please consider it under 10.2.4.
>
> Without the driver everything below works.
>
> YOU NEED an Android phone (8 or newer) with the companion app: [LINK TO THE APK]
> Phone and PC in the same Wi-Fi, set to "Private network" in Windows (the firewall rule covers private networks only).
>
> PAIR: 1. Start the product, choose "Pair phone first". 2. Scan the QR code with the phone app.
>
> SPEAKER: 3. Choose Speaker on both devices, play music on the PC. 4. Tap Start on the phone. On the PC choose "Review request", then "Start sharing". The phone plays the music. 5. Try Mute, Unmute, Stop.
>
> MICROPHONE: 6. Choose Microphone on both devices. On the PC choose "Choose an output" and select headphones. 7. Tap Start, speak. The PC's meter moves and the headphones play your voice. Tap Stop.
>
> BACKGROUND AUDIO: closing the window hides it next to the clock. Quit is in that icon's menu.
>
> RECORDING PC SOUND: only in Speaker mode, only the output the user chose, after consent on both devices for every session. It is visible while it runs, goes only to the paired phone, encrypted with TLS, and is never saved.
>
> microphone capability: only for "Test microphone path" with the cable, about three seconds, in memory only.
>
> No account or server needed. First private release for testing. Source: https://github.com/hamza-x82ik/Duovaaz

## Question to VB-Audio

Send it yourself, through the contact page on vb-audio.com, before you submit.

> Hello, I develop a small, free, open-source app that plays sound into VB-CABLE. It does not
> include or install your driver, it only links to your website. For the Microsoft Store, I have
> to say whether the driver is certified. Is the Windows 10/11 x64 driver of VB-CABLE 3.5.2.0
> certified through the Windows Hardware Compatibility Program (WHCP, with HLK tests), or is
> it attestation signed? May I quote your answer to Microsoft? Thank you!

## Before you press Submit

- [ ] The identity in the package is the one in Partner Center, letter by letter
- [ ] The package has the checksum from the report
- [ ] Both apps, the guides, the privacy policy and the listing say Duovaaz
- [ ] The package passed the GitHub test
- [ ] The notes contain no square brackets any more: the link is filled in, and the words about VB-Audio are true
- [ ] The download link for the phone app works in a private browser window, without signing in
- [ ] The phone app from that link works with exactly this PC version in both modes (protocol versions 1 and 2)
- [ ] Both modes were tried on real devices. A mode that failed is deleted from the texts. If neither was tried, you accept that Microsoft may find a mistake first
- [ ] The listing does not promise both directions at once, Bluetooth for the speaker, or sound in step with the picture
- [ ] The package comes from a commit with all checks green
- [ ] The driver is named in the description **and** in the notes
- [ ] **Private audience** is chosen, your own Microsoft account is in the group, and no date for a public release is set
- [ ] Backup to OneDrive is unticked, accessibility is unticked
- [ ] No page asks for money

## After certification

1. Open the private link from *App identity* on your laptop, signed in with the account from the group. The ordinary link
   shows nothing.
2. Install it from the Store. Write down whether Smart App Control stays quiet.
3. Do [PHYSICAL_TESTING.md](PHYSICAL_TESTING.md). Only then think about a public release.

If Microsoft refuses it, read the policy number in the report first and change nothing in a hurry.
If the reason is 10.2.4, answer with VB-Audio's reply and ask for the case-by-case decision.
