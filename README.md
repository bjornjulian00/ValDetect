# Device Detector

A terminal tool that shows you the wireless devices around you. It listens to
wifi frames and lists every device it hears, looking up the maker of each one
from its MAC address.

The radio never transmits. It only ever listens to what is already in the air.

## Install

    pip install scapy

## Use

    sudo ./detector.py wlan0

`q` quits. Control-C works too, and puts your card back either way.

**While it runs you have no wifi.** A card has one radio and can only be on one
channel at a time, so it cannot sniff the band and hold a connection at once.
The program stops wpa_supplicant, takes the card off NetworkManager, holds its
interface down and makes a monitor interface called `mon0` alongside it. Quitting
undoes all of that, in reverse, and only what it actually did.

If it is killed outright it never gets to put things back:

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

`AP` is an access point, bolted to a wall. `CLIENT` is everything else, usually
a phone or a laptop belonging to a person. Signal is dBm, so closer to zero is
closer to you; `?` means your driver did not report a level.

Most modern phones make up a new MAC address to stop you tracking them, so there
is no maker to look up. Those show as `(randomized)`. They are still real devices
standing near you.

The frame count is a sign of life. Climbing means you are hearing the air; stuck
at zero means your capture setup is wrong, not that the room is empty.

With nothing picked the list is ranked by signal and re-ranks as signals move.
Pick anything and it switches to address order, which holds still while you read
it. The chosen device is followed by address, not by row, so it stays chosen
wherever it ends up. `r` brings the ranking back.

## The detail pane

Picking a device opens a pane on the right. `r` closes it, so the list has the
full width whenever you are not reading one device.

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

**Joined** is the network a client is actually on. Data frames heading for an
access point name it, and the name comes from that access point's own beacons.
**Serving** appears instead for an access point, being the network it runs.

**Best** and **Worst** are the strongest and weakest it has ever sounded. Walk
towards something and watch Best move.

**Asked for** is the networks a device has called out for by name. Phones
announce the networks they remember, so this often says where a device has been
even when its address says nothing.

None of it is history. Each device carries a few numbers, the last six channels
it used and the last five networks it asked for, and the lot is dropped when it
goes quiet. No database, nothing written down.

About 120 columns fits the list and the pane side by side. Below roughly 76 the
pane is left out rather than crushing the list.

## Why it makes its own interface

Switching a card into monitor mode in place looks like it works and often does
not. Some cards, Intel especially, leave the radio where their last connection
put it and ignore every request to move, while telling the kernel they moved.
You get a program that hops through the whole band and only ever hears one
channel. A monitor interface made from scratch gets its own channel to work with
and changes it properly.

## Channels

At startup it asks the card which channels it has, tries each one, and keeps the
ones the radio really moves to — checked by reading the frequency back. That
includes the DFS channels in the middle of the 5GHz band, where a lot of access
points live, and 6GHz if your card has it.

Each channel gets a quarter second, so a dual band card takes about ten seconds
to get round. Give it a full lap before believing the list. A device is forgotten
after three laps of silence. `DWELL_SECONDS` and `FORGET_SWEEPS` at the top of
the file are the knobs; the channel count and lap time are printed at startup.

There is no point asking for channels between the standard ones: the kernel
refuses any frequency the card did not publish, so nothing can host there either.

## Junk frames

Radio is noisy and damaged frames still arrive. Anything flagged as having failed
its checksum is dropped unread, as is anything whose sender address is all zeros.
Network names are checked too — too long, or bytes that are not text, and the
name is refused so a device keeps whatever good name it already had. Without
those checks you get devices made by Xerox, who own the all-zero block, and names
full of replacement characters.

## Not built yet

- A Bluetooth LE tab

## Please behave

Only listen where you are allowed to. Rules about receiving wireless traffic vary
by country, and "it was only broadcast" is not a defence everywhere.
