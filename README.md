# Device Detector

A terminal tool that shows you the wireless devices around you.

It listens to wifi frames on a monitor mode interface and lists every device it
hears, looking up the maker of each one from its MAC address.

The radio never transmits. It only ever listens to what is already in the air.

It borrows your wifi card while it runs and gives it back when you quit. That
means stopping wpa_supplicant, taking the card off NetworkManager, and switching
it into monitor mode. On the way out it undoes exactly what it did, in reverse,
and nothing it did not do: a card already in monitor mode is left that way.

## Install

    pip install scapy

## Use

    sudo ./detector.py wlan0

Press `q` to quit. Control-C works too, and puts your card back either way.

**While it runs you have no wifi.** A card has one radio and can only be on one
channel at a time, so anything still joined to a network pins it there. That is
why wpa_supplicant has to stop: it holds the radio on its own and will not let go
just because NetworkManager was asked nicely.

If the program is killed outright rather than quitting, it never gets to put
things back. Then:

    sudo systemctl start wpa_supplicant
    sudo nmcli device connect wlan0

## What you see

```
=== Device Detector ===   channel 44    5 devices   18,472 frames
[WiFi]

SIGNAL    TYPE   VENDOR                   MAC                CH  SSID
 -45 #### AP     Cisco Systems, Inc       a4:5e:60:11:22:33  6   MyNetwork
 -52 ###  CLIENT Apple, Inc.              3c:22:fb:aa:bb:cc  6
 -67 ##   CLIENT (randomized)             7a:11:22:33:44:55  11
 -81 #    AP     TP-LINK TECHNOLOGIES CO. b0:4e:26:99:88:77  44  Guest Network
   ?      CLIENT Raspberry Pi Trading Ltd dc:a6:32:00:00:03  1
```

`AP` is an access point, something bolted to a wall. `CLIENT` is everything else,
usually a phone or a laptop belonging to a person.

Most modern phones make up a new MAC address to stop you tracking them, so there
is no maker to look up. Those show as `(randomized)`. They are still real devices
standing near you.

A `?` in the signal column means your driver did not report a signal level for
that device.

The frame count in the title is a sign of life. If it is climbing, you are
definitely hearing the air. If it stays at zero, the problem is your capture
setup, not an empty room.

## Channels

At startup it asks your card which channels it can tune to, then tries each one
and keeps the ones the card really moves to, checked by reading the frequency
back. It walks whatever survives. That includes the DFS channels in the middle of
the 5GHz band, where a lot of access points live, and the 6GHz band if your card
has it.

It listens to each channel for a quarter of a second, so a dual band card takes
around ten seconds to get all the way round. Give it a full lap before believing
the list. `DWELL_SECONDS` at the top of the file is the knob if you want to trade
accuracy for speed.

A device is forgotten after three laps without hearing from it, so the list does
not churn just because a lap is slow. `FORGET_SWEEPS` sets how forgiving that is.
The program prints its channel count and lap time at startup.

There is no point asking for channels in between the standard ones. The kernel
checks a requested frequency against the list the card published and refuses
anything else outright, so a router cannot host on one of those frequencies
either. The standard centres are 20 MHz apart and each one hears 20 MHz, so they
cover the band with nothing in between them to miss.

## Not built yet

- A detail pane on the right showing more about the selected device, including
  the networks it has been probing for
- A Bluetooth LE tab

## Please behave

Only listen where you are allowed to. Rules about receiving wireless traffic vary
by country, and "it was only broadcast" is not a defence everywhere.
