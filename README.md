# Device Detector

A terminal tool that shows you the wireless devices around you.

It listens to wifi frames on a monitor mode interface and lists every device it
hears, looking up the maker of each one from its MAC address.

The radio never transmits. It only ever listens to what is already in the air.

It does put your wifi card into monitor mode when it starts, and puts it back the
way it found it when you quit. If the card was already in monitor mode, it leaves
it alone on the way out.

## Install

    pip install scapy

## Use

    sudo ./detector.py wlan0

Press `q` to quit. Control-C works too, and puts your card back either way.

While it runs, that card is not on the network. NetworkManager is told to leave
it alone, and told to take it back when you quit.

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

At startup it asks your card which channels it can tune to, and walks every one
of them. That includes the DFS channels in the middle of the 5GHz band, where a
lot of access points live, and the 6GHz band if your card has it.

It then fills in the gaps. The 5GHz band is normally listed in steps of four
channels, because a 20 MHz channel takes up four channel numbers. Nothing stops
a router being set to one of the numbers in between, so every 5 MHz step gets
listened to as well. A box on channel 53 gets heard on channel 53.

Channels it only skips are the ones your country switches off entirely. Channels
marked "no IR" are kept, because that rule is about transmitting and we never
transmit. The gaps between bands are left alone, so it does not waste time
listening to frequencies no card can use.

Not every card accepts the steps in between. The kernel checks a requested
frequency against the list the card published, so a card that only published the
standard centres will refuse the rest. At startup the program tries every channel
once, keeps the ones the card really moves to, and tells you how many survived:

    Listening on 40 of 116 channels, 10 seconds a lap.

If those two numbers are far apart, your driver would not take the fine steps.
Nothing is broken, and nothing is lost either, since the standard centres already
cover the band. `DWELL_SECONDS` at the top of the file is the knob if you would
rather have speed.

A device is forgotten after three laps without hearing from it, so the list does
not churn just because a lap is slow. `FORGET_SWEEPS` sets how forgiving that is.
The program prints its lap time at startup.

## Not built yet

- A detail pane on the right showing more about the selected device, including
  the networks it has been probing for
- A Bluetooth LE tab

## Please behave

Only listen where you are allowed to. Rules about receiving wireless traffic vary
by country, and "it was only broadcast" is not a defence everywhere.
