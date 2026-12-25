# ValDetect

An Android app that lists the radio devices around you, with an RTL-SDR Blog V4 or V4C dongle and the phone's own radios.
It needs Android 17. The dongle listens where these devices send in Europe.

To install it, add `https://github.com/bjornjulian00/ValDetect` in [Obtainium](https://github.com/ImranR98/Obtainium), which also
keeps it up to date. Then plug the dongle in and allow the app to use it.

## What it finds

| With the dongle | MHz | What you see |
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
| 5G, 4G and 3G masts | 758 – 821, 925 – 960 | cell number, band |
| 2G masts | 921 – 960 | channel, colour code |

| With the phone | What you see |
|---|---|
| Cellular | the mast the phone is on and those around it: operator, cell number, band, distance |
| Wi-Fi | networks and their access points, with maker, channel, security and how many clients the access point reports |
| Bluetooth | trackers, cameras and smart glasses, headphones, watches, phones, computers, cars and more, and what they are doing right now. Classic Bluetooth shows up too, for devices in pairing mode and with "Active scanning" on |
| NFC | what kind of badge you hold against the phone, how it is encrypted, and whether it can be copied |

## Good to know

* It listens. The dongle can't transmit, and Bluetooth stays silent unless you turn on "Active scanning". That asks devices for more
  and calls out for classic ones, without giving away the phone's own address. There are two exceptions: to find Wi-Fi networks
  Android also calls out to them, from a random address, and a badge only answers once the phone powers it and asks.
* It can't go online, because it does not have the internet permission. It logs nothing and writes nothing to disk. The only libraries
  in it are Google's Compose and Material 3, for the screen, and what those need.
* Only the tab on the screen listens. The dongle stays with the group you pick or the device you open, so the signal graph is quick
  enough to walk towards a device.
* Encrypted traffic is never decrypted, and what pager messages say is not shown.
* Red is open or broken, amber is weak, green is strong, and blue is a Wi-Fi network with company logins. WPS is orange.
* "Vulnerable unless patched" is a match with the [WhisperPair list](https://whisperpair.eu/vulnerable-devices), not a test.
* "Used in skimmers" is said of small Bluetooth boards that
  [card thieves like to use](https://www.usenix.org/conference/usenixsecurity19/presentation/bhaskar), but so do hobbyists.
* Android allows a Wi-Fi scan every 31 seconds. Turn off "Wi-Fi scan throttling" in its developer options to get one every 5 seconds.
* Android tells apps nothing about masts of networks the phone has no SIM card for. The dongle finds those, but only up to 1766 MHz.
* That limit also rules out DECT. And a phone can't see badges at 125 kHz, such as HID Prox.
* Analogue radio can be played out loud. What you may listen to differs per country, so check first.

## How sure it is

The Wi-Fi, Bluetooth and Cellular tabs have run on a real phone, but the app has not met a real dongle or badge yet. The distance to a
mast is right on a Pixel from the 6 on, while other phones may show half of it.

* Right on real recordings: TETRA, DMR, FM radio, 2G, LoRa, ships, aircraft and smart meters.
* The same as another decoder on signals we made: remotes, sensors and building controls ([rtl_433](https://github.com/merbanan/rtl_433)),
  pagers ([multimon-ng](https://github.com/EliasOenal/multimon-ng)), who calls whom on DMR ([DSDcc](https://github.com/f4exb/dsdcc))
  and 5G ([py3gpp](https://pypi.org/project/py3gpp/)).
* Only on our own imitations: 3G, 4G, Z-Wave, privacy tones, microphones, jammers, and whether TETRA is encrypted.

## Files

| In `src/main/kotlin` | Purpose | Lines of code |
|---|---|---|
| `Screen.kt` | everything you see | 292 |
| `Glance.kt` | what goes on a card, and in which colour | 49 |
| `Source.kt` | what the tabs share | 129 |
| `DongleSource.kt` | the dongle, over USB | 171 |
| `CellularSource.kt` | the phone's own modem, next to the dongle | 93 |
| `WifiSource.kt` | Wi-Fi | 115 |
| `BluetoothSource.kt` | Bluetooth | 139 |
| `Bluetooth.kt` | what Bluetooth devices say about themselves | 407 |
| `NfcSource.kt` | NFC | 70 |
| `Badges.kt` | what a badge tells a reader | 84 |
| `Devices.kt` | what was heard lately | 56 |
| `Dongle.kt` | the tuner and USB chip in the dongle | 314 |
| `Scanner.kt` | where to listen, for what, and going round | 168 |
| `Maths.kt` | samples, filters, spectrum, checksums and error correction | 379 |
| `Voice.kt` | walkie-talkies, airband, wireless microphones and sound | 218 |
| `Dmr.kt` | digital walkie-talkies | 74 |
| `Pagers.kt` | pager networks | 92 |
| `Broadcast.kt` | FM radio | 85 |
| `Traffic.kt` | aircraft and ships | 163 |
| `ShortRange.kt` | smart meters, building controls and LoRa | 317 |
| `Remotes.kt` | finds the bursts of remotes and sensors, and their bits | 195 |
| `Formats.kt` | what those bits mean, per kind of remote or sensor | 224 |
| `Jammers.kt` | GPS and alarm jammers | 36 |
| `Masts.kt` | 5G, 4G, 3G, 2G and TETRA | 489 |
| **Total** | | **4,359** |

Build it with Gradle: `gradle testDebugUnitTest assembleRelease`.

## Licence

[GPL-3.0](LICENSE). `Dongle.kt` is based on the [maker's driver](https://github.com/rtlsdrblog/rtl-sdr-blog), and `Formats.kt` and
part of `ShortRange.kt` on what the people behind rtl_433 worked out. Both are GPL too, so if you give the app to someone, give them
the source under the same licence.
