# Device Detector

An Android app that lists the radio devices around you, with an RTL-SDR Blog V4 or V4C dongle and the phone's own radios.
It is made for Europe and needs Android 17.

## Design

* It listens. The dongle cannot transmit, and Bluetooth stays silent unless you tap "Active scan". There are two exceptions. When
  Android looks for Wi-Fi networks it also calls out to them, from a random address. And a badge has no power of its own, so on the
  NFC tab the phone gives it some and asks what it is.
* It cannot go online, because it does not have the internet permission. A test guards the list of permissions.
* It logs nothing and writes nothing to disk. A device is forgotten once it has been quiet for a while.
* Only the tab on the screen listens. Leave the app and every radio stops.
* Encrypted traffic is never decrypted. You see that it is there, how loud it is, and what it says about itself in the open.
* What pager messages say is not shown, even when they are not encrypted.
* The colour of a card says how safe a device is: red is open or broken, amber is weak, green is strong, and blue is a Wi-Fi network
  with company logins (WPA-Enterprise). A group takes the loudest colour of what is in it. WPS, a second way into a Wi-Fi network,
  has an orange label of its own.
* Tap a group to fold it out, and tap a device for its details. The dongle stays with what you open, so the signal graph is quick
  enough to walk towards a device.
* "Only new" hides everything found so far, so that whatever turns up next stands out.
* FM radio, analogue voice channels and analogue microphones can be played out loud. What you may listen to differs per country, so check first.

## What the dongle finds

On the Radio tab:

| Group | MHz | What you see |
|---|---|---|
| Aircraft | 1090 | flight, address, altitude, speed, heading |
| Airband | 118 – 137 | channels in use |
| Ships | 162 | name, number, type, speed, course, destination |
| Marine radio | 156 – 162 | busy channels |
| TETRA | 390 – 395, 420 – 430 | country, network, area, colour code, and whether the network is encrypted |
| PMR446 | 446 | channel and privacy tone, or for DMR who calls whom, colour code, and whether the call is encrypted |
| Business radio | 450 – 470 | the same, for shops, taxis and building sites |
| Pagers | 169.4 – 169.8, 448 – 470 | P2000 and other networks: the numbers called, and whether anyone can read along |
| Wireless microphones | 470 – 694, 823 – 832, 863 – 865 | analogue or digital, pilot tone |
| LoRa | 433, 868 | LoRaWAN, Meshtastic or private, spreading factor |
| Smart meters | 868.95 | what it measures, maker, number, and whether anyone can read along |
| Building controls | 868 | Z-Wave, EnOcean, KNX, io-homecontrol (Somfy, Velux) and Evohome: who talks to whom, what they say, and whether it is encrypted |
| Remotes and sensors | 433, 868 | weather, tyre pressure, alarm sensors, and which remotes always send the same code |
| Jammers | 433, 868, 1575 | something that drowns out GPS, or alarm sensors and remotes |
| FM radio | 87.5 – 108 | station name, programme type, stereo |

On the Cellular tab, the masts of phone networks:

| Group | MHz | What you see |
|---|---|---|
| 5G | 758 – 821, 925 – 960 | cell number, band |
| 4G | 758 – 821, 925 – 960 | cell number, band |
| 3G | 925 – 960 | cell number, band |
| 2G | 921 – 960 | channel, colour code |

Left out: DECT and the faster 5G bands, which the dongle cannot reach (it stops at 1766 MHz); and digital radio and television,
which are broadcasts and not devices.

## What the phone finds

| Tab | What you see |
|---|---|
| Wi-Fi | networks and their access points, with maker, channel, security and how many clients the access point reports |
| Bluetooth | trackers, smart glasses, drones, headphones, phones, computers and beacons, from what they broadcast |
| NFC | what kind of badge you hold against the phone, how it is encrypted, and whether it can be copied |

Android allows a Wi-Fi scan every 31 seconds. Turn off "Wi-Fi scan throttling" in its developer options to get one every 5 seconds.
It does not show which devices are connected to a network. The app never connects or pairs. It only has the permission to connect
over Bluetooth because Android wants that before an app may ask to turn Bluetooth on or off. "Vulnerable unless patched" is a match
with the [WhisperPair list](https://whisperpair.eu/vulnerable-devices), not a test. A phone cannot see HID iCLASS badges, nor any
that work at 125 kHz, such as HID Prox and EM4100.

## Install

1. Get [Obtainium](https://github.com/ImranR98/Obtainium), which installs the app and keeps it up to date.
2. Add `https://github.com/bjornjulian00/device-detector` in it.
3. Plug the dongle in and allow the app to use it.

Every change to the app on `main` becomes a [release](https://github.com/bjornjulian00/device-detector/releases), signed with the
keystore in the `release` environment of this repository.

## Tested

The Wi-Fi and Bluetooth tabs have run on a real phone. The Radio and Cellular tabs have not met a real dongle yet,
nor the NFC tab a real badge.

* The dongle driver sends the same commands as the maker's own.
* Real recordings of TETRA, DMR, FM radio with names, 2G, LoRa, ships, aircraft and smart meters all read right.
* Data and bare carriers from real recordings are not mistaken for speech. One digital kind, narrow NXDN, still passes as
  analogue.
* 5G reads right on signals made by [another 5G library](https://pypi.org/project/py3gpp/), and pagers read the same as in
  [multimon-ng](https://github.com/EliasOenal/multimon-ng) on signals we made. Neither has met a real mast yet.
* Who calls whom on DMR reads the same as in [DSDcc](https://github.com/f4exb/dsdcc) on signals we made.
* 3G, 4G, Z-Wave, privacy tones, wireless microphones, jammers and the encryption of TETRA are only tested on imitations we made
  ourselves.
* Badges are only tested on the answers in their maker's data sheets.
* Building controls and 34 kinds of remotes and sensors read the same as in [rtl_433](https://github.com/merbanan/rtl_433), on signals
  we made and not yet on real ones. Any other remote or sensor is known by the shape of its signal only, and the app says so.

## Files

`android/core/src/main/kotlin/detector`, plain Kotlin without Android:

| File | Purpose | Lines of code |
|---|---|---|
| `Dongle.kt` | the tuner and USB chip in the dongle | 314 |
| `Scanner.kt` | where to listen, for what, and going round | 179 |
| `Devices.kt` | what was heard lately | 57 |
| `Maths.kt` | samples, filters, spectrum, checksums and error correction | 379 |
| `Dmr.kt` | digital walkie-talkies | 74 |
| `Voice.kt` | walkie-talkies, airband, wireless microphones and sound | 216 |
| `Pagers.kt` | pager networks | 91 |
| `Broadcast.kt` | FM radio | 85 |
| `Traffic.kt` | aircraft and ships | 164 |
| `ShortRange.kt` | smart meters, building controls and LoRa | 313 |
| `Remotes.kt` | finds the bursts of remotes and sensors, and their bits | 194 |
| `Formats.kt` | what those bits mean, per kind of remote or sensor | 221 |
| `Jammers.kt` | GPS and alarm jammers | 35 |
| `Masts.kt` | 5G, 4G, 3G, 2G and TETRA | 450 |
| `Badges.kt` | what a badge tells a reader | 85 |
| `Bluetooth.kt` | what Bluetooth devices say about themselves | 291 |
| `Glance.kt` | what goes on a card, and in which colour | 45 |

`android/app/src/main/kotlin/detector/app`, the app:

| File | Purpose | Lines of code |
|---|---|---|
| `Screen.kt` | everything you see | 278 |
| `Source.kt` | what the tabs share | 132 |
| `RadioSource.kt` | the dongle, over USB | 178 |
| `WifiSource.kt` | Wi-Fi | 116 |
| `BluetoothSource.kt` | Bluetooth | 97 |
| `NfcSource.kt` | NFC | 72 |
| **Total** | | **4,066** |

To run the detectors on a recording: `./gradlew :core:run --args="recording.cu8 868900000 1600000"` in `android`.

## Licence

[GPL-3.0](LICENSE). `Dongle.kt` is based on the [maker's driver](https://github.com/rtlsdrblog/rtl-sdr-blog), and `Formats.kt` and
part of `ShortRange.kt` on what the people behind [rtl_433](https://github.com/merbanan/rtl_433) worked out. Both are GPL too, so if
you give the app to someone, give them the source under the same licence.
