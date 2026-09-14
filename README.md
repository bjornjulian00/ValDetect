# Device Detector

A terminal tool that shows you the wireless devices around you.

It listens to wifi frames on a monitor mode interface and lists every device it
hears, looking up the maker of each one from its MAC address.

The radio never transmits. It only ever listens to what is already in the air.

It borrows your wifi card while it runs and gives it back when you quit. That
means stopping wpa_supplicant, taking the card off NetworkManager, holding the
card's own interface down, and making a monitor interface of its own called
`mon0` alongside it. On the way out it removes `mon0` and puts everything back,
in reverse order, and only what it actually changed.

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

    sudo iw dev mon0 del
    sudo systemctl start wpa_supplicant
    sudo nmcli device connect wlan0

## What you see

```
=== Device Detector ===   channel 6     4 devices   48,213 frames
[WiFi]   row 1   up and down pick a device, r goes back to the top

SIGNAL TYPE   VENDOR                                MAC                CH  SSID
 -52   AP     Apple, Inc.                           a4:5e:60:11:22:33  44  MyNetwork
 -60   CLIENT Apple, Inc.                           3c:22:fb:aa:bb:cc  6
 -70   AP     (randomized)                          7a:11:22:33:44:55  6
 -81   AP     TP-LINK TECHNOLOGIES CO.,LTD.         b0:4e:26:99:88:77  44  Guest Network
```

Up and down pick a device, `r` goes back to the top. There is usually far more in
the air than fits on a screen. Left and right do nothing yet.

With nothing picked, the list is ranked by signal, strongest first, and re-ranks
as signals move. Pick anything and it switches to address order, which does not
shift while you are reading it. The chosen device is followed by address rather
than by row, so it stays chosen wherever it ends up. `r` brings the ranking back.

## The detail pane

Picking a device opens a pane down the right hand side. It closes again on `r`,
so the list has the full width whenever you are not reading one device.

```
SELECTED DEVICE

MAC      3c:22:fb:aa:bb:cc
Vendor   Apple, Inc.
Type     CLIENT
Joined   MyNetwork

Signal   -60 dBm
Best     -49 dBm
Worst    -67 dBm

Channels 6, 11
Frames   184
First    2m 14s ago
Last     0s ago

ASKED FOR
  Heathrow WiFi
  Home-5G
  coffeeshop
```

**Joined** is the network a client is actually on. Every data frame heading for an
access point names it, and the name comes from that access point's own beacons,
so a nameless address becomes a network name as soon as the access point is
heard. **Serving** appears instead for an access point, being the network it runs.

**Best** and **Worst** are the strongest and weakest that device has ever sounded.
Walk towards something and watch Best move.

**Asked for** is the networks a device has called out for by name. Phones announce
the networks they remember, so this is often where a device has been even when
its address tells you nothing.

Nothing here is a history. Each device carries a handful of numbers, the last few
channels it used and the last few networks it asked for, and all of it is thrown
away when the device goes quiet. There is no database and nothing is written down.

A terminal around 120 columns wide fits the list and the pane side by side. Below
about 76 the pane is left out rather than squeezing the list to nothing.

`AP` is an access point, something bolted to a wall. `CLIENT` is everything else,
usually a phone or a laptop belonging to a person.

Most modern phones make up a new MAC address to stop you tracking them, so there
is no maker to look up. Those show as `(randomized)`. They are still real devices
standing near you.

Signal is in dBm, so closer to zero is closer to you. The list is sorted by it,
strongest first. A `?` means your driver did not report a level for that device,
and those sort to the bottom.

The frame count in the title is a sign of life. If it is climbing, you are
definitely hearing the air. If it stays at zero, the problem is your capture
setup, not an empty room.

## Junk frames

Radio is noisy, and a frame that arrives damaged still arrives. The radiotap
header carries a flag saying the checksum failed, and anything carrying it is
thrown away unread, because nothing inside a corrupted frame can be believed.
Frames whose sender address is all zeros go the same way: that is not an address,
it is what is left when a frame is mangled. Without those two checks they turn up
as devices made by Xerox, which owns the all-zero block, and as network names
full of replacement characters.

Names are checked as well. A name longer than the standard allows, or one whose
bytes are not valid text, is refused and the device keeps whatever good name it
already had. Real names in other alphabets come through fine.

## Why it makes its own interface

Switching your card into monitor mode in place looks like it works and often
does not. Some cards, Intel ones especially, leave the radio wherever their last
connection put it and ignore every request to move, while telling the kernel they
moved. You get a program that hops happily through the whole band and only ever
hears one channel.

A monitor interface made from scratch gets its own channel to work with, and
changes it properly. So that is what this does, and your card's own interface is
held down out of the way while it runs.

## Channels

At startup it asks your card which channels it can tune to, then tries each one
and keeps the ones the card really moves to, checked by reading the frequency
back, and walks whatever survives. That includes the DFS channels in the middle
of the 5GHz band, where a lot of access points live, and the 6GHz band if your
card has it.

Reading the frequency back only proves the kernel recorded the change, not that
the radio moved. That is exactly why the monitor interface matters.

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

- A Bluetooth LE tab

## Please behave

Only listen where you are allowed to. Rules about receiving wireless traffic vary
by country, and "it was only broadcast" is not a defence everywhere.
