# Device Detector

Lists the wifi networks and devices around you, in the terminal. It only
listens; the radio never transmits.

## Install

    python3 -m venv venv
    ./venv/bin/pip install scapy

## Run

    sudo ./venv/bin/python detector.py ADAPTERNAME

- Use the venv's python: sudo does not see the venv.
- You have no wifi while it runs. It takes the card over and listens through a
  monitor interface called `mon0`.
- `q` or Control-C quits and gives the card back.
- If it is killed outright, give the card back yourself:

      sudo iw dev mon0 del
      sudo systemctl start wpa_supplicant
      sudo nmcli device connect ADAPTERNAME

## Keys

- **Up / down** move the cursor. The pane on the right shows what it is on.
- **Enter** opens or closes a network, and locks the radio to that network's
  channels.
- **r** closes the pane, releases the lock and lets the list re-rank.

## The list

```
=== Device Detector ===   channel 6 locked     11 devices   48,213 frames
[WiFi]   row 1   up and down pick, enter opens and locks, r resets

SIGNAL TYPE   NETWORK / VENDOR              MAC               CH  SEC    CLIENTS
 -52   NET    [-] MyNetwork                                       MIXED  3
 -52   AP       Apple, Inc.                 a4:5e:60:11:22:33 44  WPA2/3 1
 -60   CLIENT     Apple, Inc.               3c:22:fb:aa:bb:cc 44
 -66   AP       Apple, Inc.                 a4:5e:60:11:22:34 6   WPA2   2
 -71   CLIENT     (randomized)              7a:11:22:33:44:55 6
 -79   CLIENT     Apple, Inc.               d0:81:7a:00:00:04 6
 -70   NET    [+] SecretNet                                       WPA2   1
 -74   NET    [+] Corp                                            WPA2-E 0
 -81   NET    [+] Guest Network                                   OPEN   0
              [+] (access point not heard)                               1
              [+] (not connected)                                        1
```

- Networks are grouped by name and ranked by their loudest access point.
- An open network lists every access point broadcasting it, each with its
  clients underneath.
- `SEC` is OPEN, WEP, WPA, WPA2, WPA2-E (login instead of a password), WPA3,
  WPA2/3 (takes either) or OWE (open but encrypted). MIXED means the network's
  access points disagree.
- `(access point not heard)` holds clients of an access point that is out of
  range, or on a band your card cannot tune.
- `(not connected)` holds clients on no network, usually phones calling out for
  ones they remember.
- `(randomized)` is a device hiding its real address. It is still a real device.
- Signal is in dBm, so closer to zero is closer to you. `?` means the driver did
  not say.
- Once you move the cursor the order holds still. Anything new goes to the end
  of its group.

## The pane

- Signal now, and the best and worst it has been. Walk towards something and
  watch Best.
- Channels, frames, and when it was first and last heard.
- **Asked for** lists networks a phone has called out for by name, which often
  says where it has been.

## How it works

- Each channel gets a quarter second. A device is forgotten after three laps
  unheard, but not while locked. `DWELL_SECONDS` and `FORGET_SWEEPS` at the top
  of the file change this.
- An access point's channel comes from its own beacon. 2.4 GHz channels overlap,
  so a strong one is also heard from its neighbours.
- A client counts as connected once it sends data to an access point or asks to
  join one, until a disconnect or three quiet laps.
- A hidden network shows as `(hidden)` until a client asks to join it by name.
- Frames that fail their checksum are dropped. Nothing is written to disk.
