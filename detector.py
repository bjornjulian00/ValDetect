#!/usr/bin/env python3

import curses
import select
import subprocess
import sys
import time

from scapy.config import conf
from scapy.data import MANUFDB
from scapy.layers.dot11 import Dot11, Dot11Elt, Dot11EltDSSSet, Dot11EltMicrosoftWPA, Dot11EltRSN


# ---- Configuration -------------------------------------------------------

DWELL_SECONDS = 0.25        # How long we listen on each channel before moving on
FORGET_SWEEPS = 3           # Forget a device after this many laps without hearing it
SUPPLICANT = "wpa_supplicant"   # The service that keeps hold of the radio if we let it
MONITOR_NAME = "mon0"       # The name of the monitor interface we make for ourselves
NO_SIGNAL = -100            # Stands in for a driver that does not report signal strength
ROW = "%-6s %-6s %-29s %-17s %-3s %-6s %s"   # One column shape for the header and every row
BAD_FCS = 0x40              # The radiotap flag meaning the frame arrived corrupted
TO_DS = 0x01                # The frame control bit meaning the frame is going to an access point
FROM_DS = 0x02              # The frame control bit meaning the frame is coming from an access point
NO_ADDRESS = "00:00:00:00:00:00"   # What a mangled frame leaves where an address should be
PANE_WIDTH = 38             # How wide the detail pane down the right hand side is
FIRST_ROW = 4               # The screen row the list starts on
MAX_CHANNELS = 6            # How many channels we remember one device using
MAX_PROBES = 5              # How many networks we remember one device asking for
INDENT = 2                  # How far each level of the tree sits in from the one above
HIDDEN = "(hidden)"         # What we call a network that keeps its name to itself
UNHEARD = "(access point not heard)"   # Where clients go when we cannot hear the access point they joined
LONERS = "(not connected)"  # Where clients go when they have not joined anything
SAE = [8, 9, 24]            # Key management suites meaning WPA3 with a password
PSK = [2, 4, 6]             # Key management suites meaning WPA2 with a password
ENTERPRISE = [1, 3, 5]      # Key management suites meaning a login instead of a password
OWE = [18]                  # The key management suite for open networks that encrypt anyway


# ---- Shared state --------------------------------------------------------

devices = {}                # Every device we can hear, keyed by its MAC address
currentChannel = 0          # The channel we are listening on right now
currentFreq = 0             # And its frequency in MHz
lockedFreqs = []            # The frequencies enter locked us to, empty while we roam the band
scrollTop = 0               # How many rows we have scrolled down past
selectedKey = ""            # The row the pane is showing, empty until you move the cursor
expanded = []               # The groups opened with enter, by key
frozenSignal = {}           # How loud everything was when the cursor first moved
forgetSeconds = 60          # How long a silent device stays, worked out from the lap time
stoppedSupplicant = False   # Whether we owe wpa_supplicant a restart
frameCount = 0              # How many frames we have heard since the program started


# ---- Running commands ----------------------------------------------------

def runCommand(command):
  try:
    result = subprocess.run(command, capture_output=True)  # Run it, keeping its output quiet
  except FileNotFoundError:
    return False                                           # That program is not installed here
  return result.returncode == 0                            # Whether it worked


def readCommand(command):
  result = subprocess.run(command, capture_output=True)    # Run it and keep hold of the output
  return result.stdout.decode("utf-8", "replace")          # Hand back whatever it printed


# ---- Identity ------------------------------------------------------------

def lookupVendor(mac):
  firstByte = int(mac[0:2], 16)                   # Take the first byte of the MAC
  if firstByte & 0x02: return "(randomized)"      # Locally administered means a made up address
  vendor = MANUFDB._get_manuf(mac)                # Ask scapy's OUI table who owns this MAC
  if vendor == mac: return "(unknown)"            # Scapy hands the MAC back when it finds nothing
  return vendor                                   # Otherwise it found a real maker


# ---- Device table --------------------------------------------------------

def newDevice(mac):
  device = {}                                     # Start an empty record
  device["mac"] = mac                             # The address we heard it transmit from
  device["type"] = "CLIENT"                       # Assume client until a beacon proves otherwise
  device["vendor"] = lookupVendor(mac)            # Look the maker up once, it never changes
  device["ssid"] = ""                             # Network name, only access points have one
  device["security"] = ""                         # How an access point keeps strangers out
  device["network"] = ""                          # The access point a client is talking to
  device["networkSeen"] = 0.0                     # When we last saw it talking to that access point
  device["channels"] = []                         # Every channel we have heard it on
  device["probes"] = []                           # The networks it has asked for by name
  device["frames"] = 0                            # How many frames we have heard from it
  device["channel"] = 0                           # The channel it is on, as far as we can tell
  device["freq"] = 0                              # And that channel's frequency, for locking onto it
  device["signal"] = NO_SIGNAL                    # How strong it last sounded
  device["strongest"] = NO_SIGNAL                 # The best we have ever heard it
  device["weakest"] = NO_SIGNAL                   # The worst we have ever heard it
  device["firstSeen"] = time.time()               # When we first heard it
  device["lastSeen"] = 0.0                        # When we last heard it
  return device                                   # Hand back the finished record


def rememberSignal(device, signal):
  device["signal"] = signal                       # How strong it sounded just now
  if device["weakest"] == NO_SIGNAL: device["weakest"] = signal   # The first one is both at once
  if signal > device["strongest"]: device["strongest"] = signal   # Better than we have heard it
  if signal < device["weakest"]: device["weakest"] = signal       # Worse than we have heard it


def rememberChannel(device, channel, freq):
  device["channel"] = channel                     # The channel it is on now
  device["freq"] = freq                           # And what we would tune to for it
  if channel in device["channels"]: return        # We already know it uses this one
  if len(device["channels"]) >= MAX_CHANNELS: return   # Enough, this is not a database
  device["channels"].append(channel)              # A channel we had not seen it on before


def rememberProbe(device, ssid):
  if ssid == "": return                           # A probe with no name asks for anything at all
  if ssid in device["probes"]: return             # We already know it asks for this one
  if len(device["probes"]) >= MAX_PROBES:         # Is the list full?
    device["probes"].pop(0)                       # Drop the oldest to make room
  device["probes"].append(ssid)                   # The newest goes on the end


def rememberDevice(mac, signal):
  if mac not in devices: devices[mac] = newDevice(mac)   # Make a fresh record for anything new
  device = devices[mac]                           # Grab the record we are updating
  device["frames"] = device["frames"] + 1         # One more frame heard from this one
  if signal != NO_SIGNAL: rememberSignal(device, signal)   # Save it, and the best and worst so far
  device["lastSeen"] = time.time()                # Save when we heard it
  return device                                   # Hand the record back to the caller


def rememberAccessPoint(mac, frame, signal):
  device = rememberDevice(mac, signal)            # Update the things every device has
  device["type"] = "AP"                           # A beacon proves this is an access point
  device["security"] = readSecurity(frame)        # How it keeps strangers out
  channel, freq = readChannel(frame)              # Where it really is
  rememberChannel(device, channel, freq)          # Note that down
  ssid = readSsid(frame)                          # The network name, if this frame carried one
  if ssid != "": device["ssid"] = ssid            # A hidden network keeps the name a client told us


def rememberClient(mac, frame, signal):
  device = rememberDevice(mac, signal)            # Update the things every device has
  if device["type"] == "AP": return               # Access points send ordinary frames too
  device["type"] = "CLIENT"                       # Anything else is a client device
  if isProbeRequest(frame): rememberProbe(device, readSsid(frame))   # A network it is looking for
  network = readNetwork(frame)                    # The access point it is sending data to, if any
  if isJoinRequest(frame):                        # Is it asking an access point to let it join?
    network = frame.addr1                         # Then that is its network now
    if network in devices and devices[network]["ssid"] == "":   # Joining one that hides its name?
      devices[network]["ssid"] = readSsid(frame)  # The request says what it is called
  if network != "": rememberJoin(device, network) # It is on that network, as of now
  joined = devices.get(device["network"])         # The access point it is on, if we can hear it
  if joined is None:                              # Not on one we can hear?
    rememberChannel(device, currentChannel, currentFreq)   # Then it is wherever we heard it
  else:
    rememberChannel(device, joined["channel"], joined["freq"])   # Otherwise it is on its access point's


def rememberJoin(device, network):
  device["network"] = network                     # The access point it is talking to
  device["networkSeen"] = time.time()             # And when we last saw it doing so


def leave(mac):
  if mac in devices: devices[mac]["network"] = "" # Whatever it was joined to, it is not any more


def forgetSilentDevices():
  now = time.time()                               # Read the clock once
  for mac in list(devices.keys()):                # Walk a copy so we can delete while looping
    silentFor = now - devices[mac]["lastSeen"]    # How long since we last heard this one?
    if silentFor > forgetSeconds: del devices[mac]   # Too long, so it has left the area
  for device in devices.values():                 # Then for everything still here
    quietFor = now - device["networkSeen"]        # How long since we saw it talk to its network?
    if quietFor > forgetSeconds: device["network"] = ""   # Too long to say it is still connected


# ---- The tree ------------------------------------------------------------

def clientGroup(device):
  network = device["network"]                     # The access point it is talking to
  if network == "": return LONERS                 # Not talking to anything
  if network not in devices: return UNHEARD       # Talking to something we cannot hear
  if devices[network]["type"] != "AP": return UNHEARD   # Or something we have not heard beacon yet
  return network                                  # An access point we can see in the list


def addTo(table, key, device):
  if key not in table: table[key] = []            # The first one to go under this key
  table[key].append(device)                       # Add this one


def strongest(someDevices):
  best = NO_SIGNAL                                # Start from nothing heard at all
  for device in someDevices:                      # For each one of them
    if device["signal"] > best: best = device["signal"]   # Louder than the loudest so far
  return best                                     # The loudest of them


def freezeOrder():
  frozenSignal.clear()                            # Let go of any order we were holding before
  for device in devices.values():                 # Every device, as loud as it is right now
    frozenSignal[device["mac"]] = device["signal"]


def rankOf(device):
  signal = device["signal"]                       # How loud it is now
  if selectedKey == "": return (0, -signal)       # Nothing picked, so the live signal decides
  if device["mac"] not in frozenSignal: return (1, -signal)   # Turned up since you picked, so it goes last
  return (0, -frozenSignal[device["mac"]])        # Otherwise it keeps the place it had when you picked


def ranked(someDevices):
  inOrder = list(someDevices)                     # A copy, so the list we were given is left alone
  inOrder.sort(key=rankOf)                        # Loudest first
  return inOrder                                  # Hand back the ranked copy


def rankedNetworks(networks):
  names = list(networks.keys())                   # Every network name we have heard
  names.sort(key=lambda name: rankOf(ranked(networks[name])[0]))   # By their loudest access point
  return names                                    # Hand back the ranked names


def networkSecurity(accessPoints):
  kinds = []                                      # The kinds of security its access points use
  for accessPoint in accessPoints:                # For each one of them
    if accessPoint["security"] not in kinds: kinds.append(accessPoint["security"])
  if len(kinds) == 1: return kinds[0]             # They all agree
  return "MIXED"                                  # They do not, which is worth a closer look


def deviceRow(device, depth, clients):
  row = {}                                        # Start an empty record
  row["key"] = device["mac"]                      # What the cursor remembers it by
  row["kind"] = "device"                          # One access point or client
  row["depth"] = depth                            # How far into the tree it sits
  row["device"] = device                          # The device it shows
  row["clients"] = len(clients.get(device["mac"], []))   # Clients joined to it, if it is an access point
  return row                                      # Hand back the finished row


def groupRow(key, kind, name, members, count):
  row = {}                                        # Start an empty record
  row["key"] = key                                # What the cursor remembers it by
  row["kind"] = kind                              # "network", or "catch-all" for the two at the bottom
  row["depth"] = 0                                # Groups sit at the top level
  row["device"] = None                            # A group is not one device
  row["name"] = name                              # What it is called
  row["members"] = members                        # The devices directly under it
  row["clients"] = count                          # How many clients sit somewhere under it
  return row                                      # Hand back the finished row


def networkGroup(name, accessPoints, clients):
  count = 0                                       # How many clients are on any of its access points
  for accessPoint in accessPoints:                # Add up each one's
    count = count + len(clients.get(accessPoint["mac"], []))
  shown = name                                    # What we call it on screen
  if name == "": shown = HIDDEN                   # Or what we call it when it will not say
  return groupRow("net:" + name, "network", shown, accessPoints, count)   # A key no MAC address can match


def addGroup(rows, group, clients):
  rows.append(group)                              # The group itself goes in first
  if group["key"] not in expanded: return         # Closed, so nothing shows underneath
  for member in ranked(group["members"]):         # Loudest first
    rows.append(deviceRow(member, 1, clients))    # An access point, or a client in a catch-all
    for client in ranked(clients.get(member["mac"], [])):   # And under an access point, its clients
      rows.append(deviceRow(client, 2, clients))


def treeRows():
  networks = {}                                   # Network name to the access points broadcasting it
  clients = {}                                    # Access point, or catch-all, to the clients under it
  for device in devices.values():                 # Sort everything we can hear into those two
    if device["type"] == "AP": addTo(networks, device["ssid"], device)
    if device["type"] == "CLIENT": addTo(clients, clientGroup(device), device)
  rows = []                                       # The tree, flattened into rows from the top down
  for name in rankedNetworks(networks):           # Loudest network first
    addGroup(rows, networkGroup(name, networks[name], clients), clients)
  for key in [UNHEARD, LONERS]:                   # Then the two catch-alls
    members = clients.get(key, [])                # The clients that ended up in this one
    if len(members) == 0: continue                # Nobody in it, so no row at all
    addGroup(rows, groupRow(key, "catch-all", key, members, len(members)), clients)
  return rows                                     # Hand back every row we are showing


def selectedRow(rows):
  for where in range(len(rows)):                  # Look down the rows for the selected one
    if rows[where]["key"] == selectedKey: return where   # Found where it is sitting now
  return 0                                        # It has gone, so fall back to the top


def groupOf(rows, where):
  while rows[where]["depth"] > 0:                 # Is this row inside a group?
    where = where - 1                             # Then step up until we reach the group itself
  return rows[where]                              # The group's own row


def moveSelection(step):
  global selectedKey                              # The cursor is remembered by key
  if selectedKey == "": freezeOrder()             # The first move holds the order still from here on
  rows = treeRows()                               # The rows exactly as they are on screen
  if len(rows) == 0: return                       # Nothing has been heard yet to select
  where = selectedRow(rows) + step                # One step up or down from where we are
  if where < 0: where = 0                         # Do not run off the top
  if where > len(rows) - 1: where = len(rows) - 1 # Or off the bottom
  selectedKey = rows[where]["key"]                # Whatever is sitting there is now selected


def toggleGroup():
  global selectedKey                              # Enter picks whatever the cursor is on
  if selectedKey == "": freezeOrder()             # Opening a group holds the order still too
  rows = treeRows()                               # The rows exactly as they are on screen
  if len(rows) == 0: return                       # Nothing has been heard yet to open
  group = groupOf(rows, selectedRow(rows))        # The group under the cursor, or the one it sits in
  selectedKey = group["key"]                      # The cursor ends up on the group either way
  if group["key"] in expanded:                    # Is it open?
    expanded.remove(group["key"])                 # Then close it
    return
  expanded.append(group["key"])                   # Otherwise open it
  if group["kind"] == "network": lockTo(group["members"])   # And listen only where it lives


def lockTo(accessPoints):
  lockedFreqs.clear()                             # Let go of any lock we already had
  for accessPoint in accessPoints:                # Every access point broadcasting the network
    if accessPoint["freq"] not in lockedFreqs: lockedFreqs.append(accessPoint["freq"])


def resetView():
  global scrollTop                                # Back to the start of the list
  global selectedKey                              # And back to the live ranking
  scrollTop = 0                                   # Show the list from its first row
  selectedKey = ""                                # Nothing picked, so nothing holds the order
  lockedFreqs.clear()                             # And roam the whole band again


# ---- Sniffer -------------------------------------------------------------

def readSignal(frame):
  signal = frame.dBm_AntSignal                    # The signal level the driver measured
  if signal is None: return NO_SIGNAL             # Did the driver not report one?
  return signal                                   # Signal level in dBm, always negative


def hasBadChecksum(frame):
  if frame.Flags is None: return False            # The driver did not say, so let it through
  return (int(frame.Flags) & BAD_FCS) != 0        # This bit means the frame arrived corrupted


def isAccessPoint(frame):
  return frame.type == 0 and frame.subtype in [5, 8]   # Probe responses and beacons only come from access points


def isProbeRequest(frame):
  return frame.type == 0 and frame.subtype == 4   # A device calling out for a network


def isJoinRequest(frame):
  return frame.type == 0 and frame.subtype in [0, 2]   # A device asking to join, or rejoin while moving


def isDisconnect(frame):
  return frame.type == 0 and frame.subtype in [10, 12]   # One side leaving, or throwing the other off


def readSsid(frame):
  if not frame.haslayer(Dot11Elt): return ""      # Frame carries no information elements?
  element = frame[Dot11Elt]                       # The first element is the one we want
  if element.ID != 0: return ""                   # Element zero holds the name, others do not
  if element.info.strip(b"\x00") == b"": return ""   # Hidden networks send no name, or one made of zeros
  if len(element.info) > 32: return ""            # A network name cannot be longer than this
  name = element.info.decode("utf-8", "replace")  # Turn the raw bytes into readable text
  if "\ufffd" in name: return ""                  # Bytes that are not text mean a mangled frame
  return name                                     # A name we can believe


def readNetwork(frame):
  if frame.type != 2: return ""                   # Only data frames say which network they are on
  direction = int(frame.FCfield) & (TO_DS | FROM_DS)   # The two bits saying which way it is going
  if direction != TO_DS: return ""                # Only to an access point, not from one or between two
  return frame.addr1                              # Address one is the access point it is talking to


def readChannel(frame):
  if currentFreq > 3000: return currentChannel, currentFreq   # Above 2.4 GHz channels do not overlap, so the tuner is right
  element = frame.getlayer(Dot11EltDSSSet)        # On 2.4 GHz a beacon says which channel it is really on
  if element is None: return currentChannel, currentFreq   # It did not say, so the tuner will have to do
  return element.channel, 2407 + element.channel * 5   # Maybe heard from next door, but this is where it lives


def offers(rsn, suites):
  for akm in rsn.akm_suites:                      # Each way in the network lists
    if akm.suite in suites: return True           # One of the ones we are asking about
  return False                                    # None of them


def readSecurity(frame):
  rsn = frame.getlayer(Dot11EltRSN)               # Where WPA2 and WPA3 networks describe themselves
  if rsn is None:                                 # Nothing newer than the first WPA?
    if frame.haslayer(Dot11EltMicrosoftWPA): return "WPA"   # The first WPA, in a vendor element
    if frame.cap.privacy: return "WEP"            # Encrypted, but older than any WPA
    return "OPEN"                                 # No encryption at all
  if offers(rsn, SAE) and offers(rsn, PSK): return "WPA2/3"   # A password, the old way or the new
  if offers(rsn, SAE): return "WPA3"              # A password, the new way only
  if offers(rsn, ENTERPRISE): return "WPA2-E"     # A login rather than a password
  if offers(rsn, OWE): return "OWE"               # No password, but encrypted all the same
  return "WPA2"                                   # A password, the old way


def handleFrame(frame):
  global frameCount                               # A sign of life, so we count every frame
  frameCount = frameCount + 1                     # Count it before we decide whether to ignore it
  if not frame.haslayer(Dot11): return            # Is not a wifi frame?
  if hasBadChecksum(frame): return                # Arrived corrupted, so nothing in it is true
  if frame.type == 1: return                      # Is a control frame? It has no sender address
  mac = frame.addr2                               # Address two is always the transmitter
  if mac is None: return                          # Too short to have one?
  if mac == NO_ADDRESS: return                    # All zeros is not an address, the frame is junk
  signal = readSignal(frame)                      # Find out how strong the frame was
  if isDisconnect(frame):                         # Is one side cutting the connection?
    leave(mac)                                    # Then the sender is not joined to anything now
    leave(frame.addr1)                            # And neither is whoever it sent it to
  if isAccessPoint(frame):                        # Did an access point send this frame?
    rememberAccessPoint(mac, frame, signal)
  else:
    rememberClient(mac, frame, signal)            # Everything else came from a client device


def listenHere(screen, interface):
  sniffSocket = conf.L2listen(iface=interface)    # A fresh socket, so a broken one cannot linger
  waiting = [sniffSocket, sys.stdin]              # The radio, and the keyboard
  stopAt = time.monotonic() + DWELL_SECONDS       # When this turn ends, on a clock that never jumps
  answer = "none"                                 # Carry on, unless a key says otherwise
  while True:
    timeLeft = stopAt - time.monotonic()          # How much of this turn is left
    if timeLeft <= 0: break                       # None, so on to the next channel
    ready, _, _ = select.select(waiting, [], [], timeLeft)   # Sleep until a frame or a key arrives
    if sys.stdin in ready:                        # Was it a key?
      answer = readKey(screen)                    # Act on it now, not at the end of the turn
      if answer == "quit": break                  # That was q, so stop listening
      drawScreen(screen)                          # Show what it did straight away
    if sniffSocket not in ready: continue         # Only a key, so back to sleep
    try:
      frame = sniffSocket.recv()                  # Take the frame off the radio
    except OSError:
      break                                       # The socket broke, the next channel gets a new one
    if frame is not None: handleFrame(frame)      # Scapy hands back None when there was nothing to read
  sniffSocket.close()                             # Done with it, the next channel gets its own
  return answer                                   # Tell the main loop whether to stop


# ---- Monitor mode --------------------------------------------------------

def borrowCard(interface):
  global stoppedSupplicant                                             # We may owe wpa_supplicant a restart
  if runCommand(["systemctl", "is-active", "--quiet", SUPPLICANT]):    # Is it holding the radio?
    runCommand(["systemctl", "stop", SUPPLICANT])                      # Stop it for as long as we are listening
    stoppedSupplicant = True                                           # Remember to start it again afterwards
  runCommand(["nmcli", "device", "disconnect", interface])             # Drop any live connection
  runCommand(["nmcli", "device", "set", interface, "managed", "no"])   # Ask NetworkManager to let go
  runCommand(["ip", "link", "set", interface, "down"])                 # Hold the card's own one down
  runCommand(["iw", "dev", MONITOR_NAME, "del"])                       # Clear away one a crashed run left
  runCommand(["iw", "dev", interface, "interface", "add", MONITOR_NAME, "type", "monitor"])
  runCommand(["ip", "link", "set", MONITOR_NAME, "up"])                # Bring ours up to listen


def returnCard(interface):
  runCommand(["iw", "dev", MONITOR_NAME, "del"])                       # Take our interface away
  runCommand(["ip", "link", "set", interface, "up"])                   # Put the card's own one back
  if stoppedSupplicant: runCommand(["systemctl", "start", SUPPLICANT]) # Nothing can join a network without it
  runCommand(["nmcli", "device", "set", interface, "managed", "yes"])  # It can have the card back
  runCommand(["nmcli", "device", "connect", interface])                # Undo the disconnect


# ---- Channel hopping -----------------------------------------------------

def readChannelList(interface):
  phyFile = "/sys/class/net/" + interface + "/phy80211/name"   # Where the kernel names the radio behind it
  phy = open(phyFile).read().strip()                 # Which radio that is
  output = readCommand(["iw", "phy", phy, "info"])   # Ask the driver what this card can tune to
  channels = []                                      # Start with an empty list
  for line in output.splitlines():                   # For each line the driver printed
    if "MHz [" not in line: continue                 # Is not a frequency line?
    if "disabled" in line: continue                  # Is switched off where we are?
    parts = line.split()                             # Split "* 5180 MHz [36] (23.0 dBm)" into pieces
    channel = {}                                     # Start an empty record
    channel["freq"] = int(float(parts[1]))           # The frequency in MHz, which is what we tune to
    channel["number"] = int(parts[3].strip("[]"))    # The channel number, which is what we show you
    if channel not in channels: channels.append(channel)   # Some drivers list a channel twice
  return channels                                    # Hand back every channel this card can use


def tuneTo(interface, frequency):
  command = ["iw", "dev", interface, "set", "freq", str(frequency)]
  return runCommand(command)                      # Ask the card to listen on this frequency


def channelsToHop(channels):
  if len(lockedFreqs) == 0: return channels       # Not locked, so the whole band
  locked = []                                     # The channels the lock covers
  for channel in channels:                        # Look through every channel we have
    if channel["freq"] in lockedFreqs: locked.append(channel)
  if len(locked) == 0: return channels            # The card cannot tune to any of them
  return locked                                   # Just the locked ones


# ---- Drawing on the screen -----------------------------------------------

def paneColumn(screen):
  height, width = screen.getmaxyx()               # Find out how big the terminal is
  if selectedKey == "": return 0                  # Nothing picked out, so the list gets the screen
  if width < PANE_WIDTH * 2: return 0             # Too narrow to split, so there is no pane
  return width - PANE_WIDTH                       # The pane sits against the right hand edge


def listWidth(screen):
  height, width = screen.getmaxyx()               # Find out how big the terminal is
  if paneColumn(screen) == 0: return width - 1    # No pane, so the list gets the whole width
  return paneColumn(screen) - 2                   # Otherwise stop short and leave a gap


def listRows(screen):
  height, width = screen.getmaxyx()               # Find out how big the terminal is
  return height - FIRST_ROW                       # Every line below the column headings


def drawAt(screen, row, column, text, style):
  height, width = screen.getmaxyx()               # Find out how big the terminal is
  if row >= height: return                        # Is this line below the bottom of the screen?
  if column >= width - 1: return                  # Is this column off the right hand edge?
  screen.addstr(row, column, text[:width - column - 1], style)   # Cut it to the room left


def drawListLine(screen, row, text, style):
  drawAt(screen, row, 0, text[:listWidth(screen)], style)   # The list stops short of the pane


def cleanText(text):
  clean = ""                                      # Start with an empty string
  for letter in text:                             # For each letter in the text
    if letter.isprintable():                      # Is it something we can safely draw?
      clean = clean + letter                      # Keep it
  return clean                                    # Hand back only the safe letters


def signalText(signal):
  if signal == NO_SIGNAL: return "   ?"           # The driver never told us how loud it was
  return "%4d" % signal                           # How strong it was, in dBm


def agoText(when):
  seconds = int(time.time() - when)               # How long ago that was
  if seconds < 60: return "%ds ago" % seconds     # Under a minute, so seconds will do
  return "%dm %ds ago" % (seconds // 60, seconds % 60)   # Otherwise minutes and seconds


def listText(numbers):
  text = ""                                       # Start with nothing
  for number in numbers:                          # For each one in the list
    if text != "": text = text + ", "             # Put a comma before all but the first
    text = text + str(number)                     # Add it on the end
  return text                                     # Hand back the whole lot as one line


def networkName(device):
  if device["network"] == "": return ""           # We have not heard it talk to anything yet
  if device["network"] not in devices: return device["network"]   # That one has not spoken yet
  name = devices[device["network"]]["ssid"]       # The name that access point beacons
  if name == "": return device["network"]         # It has not told us its name yet either
  return name                                     # A real network name


# ---- The detail pane -----------------------------------------------------

def paneRow(label, value):
  return "%-9s%s" % (label, value)                # A label and its value, lined up in a column


def paneLines(device):
  lines = []                                      # The lines the pane is made of
  lines.append("SELECTED DEVICE")
  lines.append("")
  lines.append(paneRow("MAC", device["mac"]))
  lines.append(paneRow("Vendor", cleanText(device["vendor"])))
  lines.append(paneRow("Type", device["type"]))
  if device["ssid"] != "":                        # Does it announce a network of its own?
    lines.append(paneRow("Serving", cleanText(device["ssid"])))
  if device["type"] == "AP":                      # Access points say how they are secured
    lines.append(paneRow("Security", device["security"]))
  if networkName(device) != "":                   # Have we heard it talking to an access point?
    lines.append(paneRow("Joined", cleanText(networkName(device))))
  lines.append("")
  lines.append(paneRow("Signal", signalText(device["signal"]).strip() + " dBm"))
  lines.append(paneRow("Best", signalText(device["strongest"]).strip() + " dBm"))
  lines.append(paneRow("Worst", signalText(device["weakest"]).strip() + " dBm"))
  lines.append("")
  lines.append(paneRow("Channels", listText(device["channels"])))
  lines.append(paneRow("Frames", "{:,}".format(device["frames"])))
  lines.append(paneRow("First", agoText(device["firstSeen"])))
  lines.append(paneRow("Last", agoText(device["lastSeen"])))
  if len(device["probes"]) == 0: return lines     # It has not called out for anything by name
  lines.append("")
  lines.append("ASKED FOR")
  for probe in device["probes"]:                  # For each network it has called out for
    lines.append("  " + cleanText(probe))         # One to a line, tucked in a little
  return lines                                    # Hand back the finished pane


def channelsOf(accessPoints):
  channels = []                                   # Every channel the access points are on
  for accessPoint in accessPoints:                # For each one of them
    if accessPoint["channel"] in channels: continue   # Already listed
    channels.append(accessPoint["channel"])       # A channel we had not listed yet
  channels.sort()                                 # Lowest first
  return channels                                 # Hand back the list


def groupPaneLines(row):
  lines = []                                      # The lines the pane is made of
  if row["kind"] == "network": lines.append("SELECTED NETWORK")
  if row["kind"] == "catch-all": lines.append("SELECTED GROUP")
  lines.append("")
  lines.append(paneRow("Name", cleanText(row["name"])))
  lines.append(paneRow("Clients", str(row["clients"])))
  if row["kind"] == "catch-all": return lines     # A catch-all has nothing more to say
  lines.append(paneRow("APs", str(len(row["members"]))))
  lines.append(paneRow("Security", networkSecurity(row["members"])))
  lines.append("")
  lines.append(paneRow("Signal", signalText(strongest(row["members"])).strip() + " dBm"))
  lines.append(paneRow("Channels", listText(channelsOf(row["members"]))))
  return lines                                    # Hand back the finished pane


def drawPane(screen, rows):
  if paneColumn(screen) == 0: return              # The terminal is too narrow for a pane
  if len(rows) == 0: return                       # Nothing heard yet, so nothing to show
  row = rows[selectedRow(rows)]                   # The row the cursor is sitting on
  if row["device"] is None:                       # Is it a group rather than one device?
    lines = groupPaneLines(row)                   # Then sum the group up
  else:
    lines = paneLines(row["device"])              # Otherwise the device's own details
  line = 0                                        # The pane runs from the very top down
  for text in lines:                              # For each line of the pane
    drawAt(screen, line, paneColumn(screen), text, 0)   # Draw it against the right hand edge
    line = line + 1                               # Move down ready for the next one


# ---- The device list -----------------------------------------------------

def followSelection(screen, rows):
  global scrollTop                                # We move the view to keep the cursor in it
  where = selectedRow(rows)                       # Which row the selected one is on now
  if where < scrollTop: scrollTop = where         # It has gone above the view, so follow it up
  if where > scrollTop + listRows(screen) - 1:    # Has it gone below the bottom of the view?
    scrollTop = where - listRows(screen) + 1      # Follow it down far enough to show it
  if scrollTop > len(rows) - 1: scrollTop = len(rows) - 1   # Not past the end
  if scrollTop < 0: scrollTop = 0                 # And never above the start


def drawTitle(screen):
  heard = "{:,}".format(frameCount)               # Put commas in the number so it reads easily
  channel = str(currentChannel)                   # The channel we are on
  if len(lockedFreqs) > 0: channel = channel + " locked"   # And whether enter has pinned us there
  drawListLine(screen, 0, "=== Device Detector ===   channel %-10s   %d devices   %s frames" % (
               channel, len(devices), heard), 0)
  drawListLine(screen, 1, "[WiFi]   row %d   up and down pick, enter opens and locks, r resets" % (
               scrollTop + 1), 0)


def deviceText(row):
  device = row["device"]                          # The device this row shows
  signal = signalText(device["signal"])           # Turn the signal level into something readable
  indent = " " * (row["depth"] * INDENT)          # Pushed in under the row it belongs to
  vendor = (indent + cleanText(device["vendor"]))[:29]   # Cut down to its column width
  clients = ""                                    # Only access points have clients
  if device["type"] == "AP": clients = row["clients"]   # How many have joined this one
  return ROW % (signal, device["type"], vendor, device["mac"],
                device["channel"], device["security"], clients)


def rowText(row):
  if row["kind"] == "device": return deviceText(row)   # An access point or a client
  marker = "[+] "                                 # A closed group
  if row["key"] in expanded: marker = "[-] "      # An open one
  name = (marker + cleanText(row["name"]))[:29]   # Cut down to its column width
  if row["kind"] == "catch-all":                  # One of the groups at the bottom?
    return ROW % ("", "", name, "", "", "", row["clients"])   # Those have no signal of their own
  signal = signalText(strongest(row["members"]))  # A network is as loud as its loudest access point
  security = networkSecurity(row["members"])      # And secured however its access points are
  return ROW % (signal, "NET", name, "", "", security, row["clients"])


def drawScreen(screen):
  screen.erase()                                  # Empty the screen
  rows = treeRows()                               # The tree, flattened into the rows we show
  followSelection(screen, rows)                   # Move the view to keep the cursor visible
  cursor = selectedRow(rows)                      # Which row the cursor is on
  drawTitle(screen)                               # Add the title and the tab bar
  drawListLine(screen, 3, ROW % ("SIGNAL", "TYPE", "NETWORK / VENDOR", "MAC", "CH", "SEC", "CLIENTS"), 0)
  line = FIRST_ROW                                # The first row goes just below the headings
  where = scrollTop                               # Which row of the tree that is
  for row in rows[scrollTop:]:                    # Skip whatever we have scrolled down past
    style = 0                                     # Ordinary text for most rows
    if where == cursor: style = curses.A_REVERSE  # The one under the cursor stands out
    drawListLine(screen, line, rowText(row), style)
    line = line + 1                               # Move down ready for the next one
    where = where + 1                             # And count along the tree as we go
  drawPane(screen, rows)                          # Add the detail pane down the right
  screen.refresh()                                # Write everything to the terminal


def readKey(screen):
  key = screen.getch()                            # Read a key press, or -1 if there was none
  while key != -1:                                # Work through everything that has piled up
    if key == ord("q"): return "quit"             # The q key means stop the program
    if key == ord("Q"): return "quit"             # The same with caps lock on
    if key == ord("r"): resetView()               # The r key goes back to the live ranking
    if key == ord("R"): resetView()               # The same with caps lock on
    if key == curses.KEY_UP: moveSelection(-1)    # One row back up the list
    if key == curses.KEY_DOWN: moveSelection(1)   # One row further down it
    if key == ord("\n"): toggleGroup()            # Enter opens or closes the group under the cursor
    if key == ord("\r"): toggleGroup()            # Some terminals send a carriage return for it
    if key == curses.KEY_ENTER: toggleGroup()     # And the keypad has an enter of its own
    key = screen.getch()                          # Whatever that was, look at the next one
  return "none"                                   # Nothing left waiting, so carry on


# ---- Main loop -----------------------------------------------------------

def run(screen, interface, channels):
  global currentChannel                                 # The frame handler reads this
  global currentFreq                                    # And this, to tell 2.4 GHz from the rest

  curses.curs_set(0)                                    # Hide the blinking cursor
  screen.nodelay(True)                                  # Do not sit waiting for key presses
  curses.use_default_colors()                           # Keep the terminal's own background
  hops = 0                                              # How many channels we have listened on

  while True:
    hopList = channelsToHop(channels)                   # Every channel, or just the locked ones
    channel = hopList[hops % len(hopList)]              # The next one along
    hops = hops + 1                                     # Ready for the one after
    if not tuneTo(interface, channel["freq"]): continue # The card would not go there, so skip it
    currentChannel = channel["number"]                  # Remember it so frames get tagged right
    currentFreq = channel["freq"]                       # And its frequency
    if listenHere(screen, interface) == "quit": return  # Listen for one dwell, answering keys as they come
    if len(lockedFreqs) == 0: forgetSilentDevices()     # While locked we cannot hear the rest, so keep them
    drawScreen(screen)                                  # Redraw the whole table


def main():
  global forgetSeconds                                  # Worked out once the channel list is known

  if len(sys.argv) != 2: sys.exit("Usage: sudo ./venv/bin/python detector.py <interface>")
  interface = sys.argv[1]                               # The wifi interface to listen on

  try:
    borrowCard(interface)                               # Take the card off the system for a while
    channels = readChannelList(MONITOR_NAME)            # Every channel this card says it has
    forgetSeconds = len(channels) * DWELL_SECONDS * FORGET_SWEEPS   # Give a device a few laps to turn up
    curses.wrapper(run, MONITOR_NAME, channels)         # Hand the terminal over to the display
  except KeyboardInterrupt:
    pass                                                # Control-C is a normal way to stop
  finally:
    returnCard(interface)                               # Put everything back the way we found it


if __name__ == "__main__":
  main()
