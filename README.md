# Device Detector

An Android app that lists the radio devices around you, with an RTL-SDR Blog V4 or V4C dongle and the phone's own radios.
It is made for Europe.

## Design

* It only listens. The dongle cannot transmit.
* Encrypted traffic is never decrypted. You see that it is there, how loud it is, and what it says about itself in the open.
* Nothing is written to disk. A device is forgotten once it has been quiet for a while.
* Tap a group to concentrate on it, and tap a device for its details.
* FM radio and analogue voice channels can be played out loud. What you may listen to differs per country, so check first.

## What the dongle finds

| Group | MHz | What you see |
|---|---|---|
| Aircraft | 1090 | flight, address, altitude, speed, heading |
| Airband | 118 – 137 | channels in use |
| Ships | 162 | name, number, kind, speed, course, destination |
| Marine radio | 156 – 162 | busy channels |
| TETRA | 390 – 395, 420 – 430 | country, network, colour code |
| PMR446 | 446 | channel, privacy tone, or DMR colour code |
| Business radio | 450 – 470 | the same, for shops, taxis and building sites |
| LoRa | 433, 868 | LoRaWAN, Meshtastic or private, spreading factor |
| Smart meters | 868.95 | what it measures, maker, number |
| Z-Wave | 868.4 | home and device number |
| Remotes and sensors | 433, 868 | how it sends, pulse length |
| 4G masts | 758 – 821, 925 – 960 | cell number, band |
| 2G masts | 921 – 960 | channel, colour code |
| FM radio | 87.5 – 108 | station name, programme type, stereo |

Left out: Wi-Fi, Bluetooth, DECT and 5G above 1766 MHz, which the dongle cannot reach; and digital radio and television,
which are broadcasts and not devices.

## What the phone finds

* Wi-Fi: networks and their access points, with maker, channel and security. Android does not show which devices are connected.
* Bluetooth: trackers, smart glasses, drones, headphones, phones, computers and beacons, from what they broadcast. It never
  connects or pairs, but like any scan it asks devices for their name. "Known affected model" is a match with the
  [WhisperPair list](https://whisperpair.eu/vulnerable-devices), not a test.

## Install

1. Get [Obtainium](https://github.com/ImranR98/Obtainium), which installs the app and keeps it up to date.
2. This repository is private, so [make a token](https://github.com/settings/personal-access-tokens/new?name=Obtainium&target_name=bjornjulian00&expires_in=366&contents=read)
   that can read only this repository, and paste it in Obtainium's settings.
3. Add `https://github.com/bjornjulian00/DeviceDetector` in Obtainium.
4. Plug the dongle in and allow the app to use it.

Every change to the app on `main` becomes a [release](https://github.com/bjornjulian00/DeviceDetector/releases). It is signed with
the key in the repository secret `SIGNING_KEY`, because Android only updates an app when the key stays the same.

## Tested

There is no test on a phone or with a real dongle yet.

* The dongle driver sends the same commands as the maker's own.
* Real recordings of TETRA, DMR, FM radio with names, 2G, LoRa, ships, aircraft and smart meters all read right.
* Data and bare carriers from real recordings are not mistaken for speech. One digital kind, narrow NXDN, still passes as
  analogue.
* 4G, Z-Wave and privacy tones are only tested on imitations made by our own tests.
* Remotes and sensors are known by the shape of their signal only, and the app says so.

## Files

`android/core/src/main/kotlin/detector`, plain Kotlin without Android:

| File | Purpose | Lines of code |
|---|---|---|
| `Tuner.kt` | R828D tuner chip | 302 |
| `Dongle.kt` | RTL2832U chip, and reading samples | 183 |
| `Plan.kt` | where to listen, and for what | 62 |
| `Scanner.kt` | goes round the plan | 57 |
| `Devices.kt` | what was heard lately | 67 |
| `Signal.kt` | samples and levels | 34 |
| `Maths.kt` | filters, spectrum and checksums | 290 |
| `Viterbi.kt` | error correction | 40 |
| `Channels.kt` | channel lists, and which are busy | 55 |
| `Player.kt` | sound | 66 |
| `TwoWay.kt` | PMR446, marine and business radio | 139 |
| `Replay.kt` | run the detectors on a recording | 19 |
| `Broadcast.kt` | FM radio | 123 |
| `Bursts.kt` | remotes and sensors | 117 |
| `Meters.kt` | smart meters | 78 |
| `SmartHome.kt` | Z-Wave | 65 |
| `Lora.kt` | LoRa | 121 |
| `Masts4G.kt` | 4G masts | 197 |
| `Masts2G.kt` | 2G masts | 118 |
| `Tetra.kt` | TETRA | 141 |
| `Airband.kt` | airband | 35 |
| `Aircraft.kt` | aircraft | 90 |
| `Ships.kt` | ships | 113 |
| `Bluetooth.kt` | what Bluetooth devices say about themselves | 360 |

`android/app/src/main/kotlin/detector/app`, the app:

| File | Purpose | Lines of code |
|---|---|---|
| `MainActivity.kt` | start, stop and permissions | 31 |
| `Screen.kt` | everything you see | 203 |
| `Source.kt` | what a tab needs | 22 |
| `RadioSource.kt` | the dongle | 126 |
| `AndroidUsb.kt` | USB | 99 |
| `WifiSource.kt` | Wi-Fi | 124 |
| `BluetoothSource.kt` | Bluetooth | 111 |
| `Beacon.kt` | what an access point says about itself | 52 |
| `Makers.kt` | who made an address | 16 |

To run the detectors on a recording: `./gradlew :core:run --args="file.cu8 868900000 1600000"` in `android`.

## Licence

`Tuner.kt` and `Dongle.kt` are based on the [maker's driver](https://github.com/rtlsdrblog/rtl-sdr-blog), which is GPL-2.0. If you
give the app to someone, give them the source under the same licence.
