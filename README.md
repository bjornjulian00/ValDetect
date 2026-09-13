# Device Detector

A terminal tool that shows you the wireless devices around you.

It listens to wifi frames on a monitor mode interface and lists every device it
hears, looking up the maker of each one from its MAC address.

It is completely passive. It only ever listens. It never transmits, and it never
changes your network settings.

## Install

    pip install scapy

## Use

    sudo ./detector.py wlan0

The interface must already be in monitor mode. If it is not, the program prints
the exact commands you need and exits without touching anything.

Press `q` to quit.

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

The program walks every channel in turn, listening to each for a quarter of a
second, so a device only appears once its channel comes back around. Devices you
have not heard from in a minute are forgotten.

## Not built yet

- A detail pane on the right showing more about the selected device, including
  the networks it has been probing for
- A Bluetooth LE tab

## Please behave

Only listen where you are allowed to. Rules about receiving wireless traffic vary
by country, and "it was only broadcast" is not a defence everywhere.
