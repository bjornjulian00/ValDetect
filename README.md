# ValDetect

An Android app that lists the radio devices around you, with an RTL-SDR Blog V4 or V4C dongle and the phone's own Bluetooth.
It needs Android 17. The dongle listens where these devices send in Europe.

For Wi-Fi and phone masts, use [Network Survey](https://github.com/christianrowlands/android-network-survey). The lists here are
modelled on its own.

To install it, add `https://github.com/bjornjulian00/ValDetect` in [Obtainium](https://github.com/ImranR98/Obtainium), which also
keeps it up to date. Then plug the dongle in and allow the app to use it.

## What it finds

| | MHz | What you see |
|---|---|---|
| Aircraft | 1090 | flight, address, altitude, speed, heading |
| Airband | 118 – 137 | channels in use |
| Ships | 162 | name, number, type, speed, course, destination |
| Marine radio | 156 – 162 | busy channels |
| TETRA | 390 – 395, 420 – 430 | country, network, area, colour code, and whether the network is encrypted |
| PMR446 | 446 | channel and privacy tone, or for DMR who calls whom, colour code, and whether the call is encrypted |
| Business radio | 450 – 470 | the same, for shops, taxis and building sites |
| Pagers | 169.4 – 169.8, 448 – 470 | P2000 and other networks: the numbers called, and whether anyone can read along |
| Microphones | 470 – 694, 823 – 832, 863 – 865 | analogue or digital, pilot tone |
| LoRa | 433, 868 | LoRaWAN, Meshtastic or private, spreading factor |
| Smart meters | 868.95 | what it measures, maker, number, and whether anyone can read along |
| Building controls | 868 | Z-Wave, EnOcean, KNX, io-homecontrol (Somfy, Velux) and Evohome: who talks to whom, what they say, and whether it is encrypted |
| Remotes & sensors | 433, 868 | weather, tyre pressure, alarm sensors, and which remotes always send the same code |
| Jammers | 433, 868, 1575 | something that drowns out GPS, or alarm sensors and remotes |
| FM radio | 87.5 – 108 | station name, programme type, stereo |
| Bluetooth, with the phone | 2402 – 2480 | trackers, cameras and smart glasses, headphones, watches, phones, computers, cars and more, and what they are doing right now. Classic Bluetooth shows up too, for devices in pairing mode and with "Active scanning" on |

## Good to know

* It listens. The dongle can't transmit, and Bluetooth stays silent unless you turn on "Active scanning". That asks devices for more
  and calls out for classic ones, without giving away the phone's own address.
* Only the buttons on a Bluetooth device's page connect to it: one lists its services, the other tries to pair and says how well that
  is protected. Both ask first and show the device the phone's own address. Use them on devices you may test.
* What the app paired, it unpairs when you swipe it away. If you force it to stop, that happens the next time you open the Bluetooth tab.
  Devices you paired yourself stay paired.
* The dongle needs no permissions. Bluetooth needs location too, as Android otherwise hides some trackers and beacons. The app never
  asks where you are.
* It can't go online, because it does not have the internet permission. It logs nothing and writes nothing to disk. The only libraries
  in it are Google's Compose and Material 3, for the screen, and what those need.
* Only the tab on the screen listens. The dongle stays with the kind you pick or the device you open, so the signal graph is quick
  enough to walk towards a device.
* Encrypted traffic is never decrypted, and what pager messages say is not shown.
* A red label means open or broken, amber means weak and green means strong. The colour of a signal only says how strong that is.
* For an audit, put the list in the order "Needs attention". The page of a device says what it offers and what you can do about it.
* "Vulnerable unless patched" is a match with the [WhisperPair list](https://whisperpair.eu/vulnerable-devices), not a test.
* "Used in skimmers" is said of small Bluetooth boards that
  [card thieves like to use](https://www.usenix.org/conference/usenixsecurity19/presentation/bhaskar), but so do hobbyists.
* The dongle goes up to 1766 MHz, which rules out DECT.
* Analogue radio can be played out loud. What you may listen to differs per country, so check first.

## How sure it is

The Bluetooth tab has run on a real phone, but the app has not met a real dongle yet.

* Right on real recordings: TETRA, DMR, FM radio, LoRa, ships, aircraft and smart meters.
* The same as another decoder on signals we made: remotes, sensors and building controls ([rtl_433](https://github.com/merbanan/rtl_433)),
  pagers ([multimon-ng](https://github.com/EliasOenal/multimon-ng)) and who calls whom on DMR
  ([DSDcc](https://github.com/f4exb/dsdcc)).
* Only on our own imitations: Z-Wave, privacy tones, microphones, jammers, and whether TETRA is encrypted.

## Files

| In `src/main/kotlin` | Purpose | Lines of code |
|---|---|---|
| `Screen.kt` | everything you see | 366 |
| `Glance.kt` | what goes in a row of the list, and in which colour | 81 |
| `Source.kt` | what the tabs share | 67 |
| `DongleSource.kt` | the dongle, over USB | 157 |
| `BluetoothSource.kt` | Bluetooth | 224 |
| `BluetoothCheck.kt` | connects to one Bluetooth device to check it | 143 |
| `BluetoothPairings.kt` | undoes the pairings the app made | 79 |
| `Bluetooth.kt` | what Bluetooth devices say about themselves | 453 |
| `Devices.kt` | what was heard lately | 76 |
| `Dongle.kt` | the tuner and USB chip in the dongle | 314 |
| `Scanner.kt` | where to listen, for what, and going round | 156 |
| `Maths.kt` | samples, filters, spectrum, checksums and error correction | 363 |
| `Tetra.kt` | TETRA | 103 |
| `Voice.kt` | walkie-talkies, airband, wireless microphones and sound | 218 |
| `Dmr.kt` | digital walkie-talkies | 74 |
| `Pagers.kt` | pager networks | 92 |
| `Broadcast.kt` | FM radio | 85 |
| `Traffic.kt` | aircraft and ships | 163 |
| `ShortRange.kt` | smart meters, building controls and LoRa | 317 |
| `Remotes.kt` | finds the bursts of remotes and sensors, and their bits | 195 |
| `Formats.kt` | what those bits mean, per kind of remote or sensor | 224 |
| `Jammers.kt` | GPS and alarm jammers | 36 |
| **Total** | | **3,986** |

Build it with Gradle: `gradle testDebugUnitTest assembleRelease`.

## Licence

[GPL-3.0](LICENSE). `Dongle.kt` is based on the [maker's driver](https://github.com/rtlsdrblog/rtl-sdr-blog), and `Formats.kt` and
part of `ShortRange.kt` on what the people behind rtl_433 worked out. Both are GPL too, so if you give the app to someone, give them
the source under the same licence.
