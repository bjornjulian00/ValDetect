#!/usr/bin/env python3

import curses
import select
import subprocess
import sys
import time
from collections import defaultdict

from scapy.config import conf
from scapy.data import MANUFDB
from scapy.layers.dot11 import Dot11, Dot11Elt, Dot11EltDSSSet, Dot11EltMicrosoftWPA, Dot11EltRSN


# ---- Configuration -------------------------------------------------------

DWELL_SECONDS = 0.25        # How long we listen on each channel before moving on
FORGET_SWEEPS = 3           # Forget a device after this many laps without hearing it
SUPPLICANT = "wpa_supplicant"   # The service that keeps hold of the radio if we let it
MONITOR_NAME = "mon0"       # The name of the monitor interface we make for ourselves
NO_SIGNAL = -100            # Stands in for a driver that does not report signal strength
ROW = "%-6s %-6s %-29.29s %-17s %-3s %-6s %s"   # One column shape for the header and every row, cut to fit
NO_ADDRESS = "00:00:00:00:00:00"   # What a mangled frame leaves where an address should be
PANE_WIDTH = 38             # How wide the detail pane down the right hand side is
FIRST_ROW = 4               # The screen row the list starts on
MAX_CHANNELS = 6            # How many channels we remember one device using
MAX_PROBES = 5              # How many networks we remember one device asking for
INDENT = 2                  # How far each level of the tree sits in from the one above
HIDDEN = "(hidden)"         # What we call a network that keeps its name to itself
UNHEARD = "(access point not heard)"   # Where clients go when we cannot hear the access point they joined
LONERS = "(not connected)"  # Where clients go when they have not joined anything
SAE = [8, 9, 24, 25]        # Key management suites meaning WPA3 with a password
PSK = [2, 4, 6]             # Key management suites meaning WPA2 with a password
ENTERPRISE = [1, 3, 5, 11, 12, 13]   # Key management suites meaning a login instead of a password
OWE = [18]                  # The key management suite for open networks that encrypt anyway


# ---- Shared state --------------------------------------------------------

devices = {}                # Every device we can hear, keyed by its MAC address
tuned = {"channel": 0, "freq": 0}   # The channel we are listening on right now, and its frequency in MHz
lockedFreqs = []            # The frequencies enter locked us to, empty while we roam the band
scrollTop = 0               # How many rows we have scrolled down past
selectedKey = ""            # The row the pane is showing, empty until you move the cursor
expanded = []               # The groups opened with enter, by key
frozenSignal = {}           # How loud everything was when the cursor first moved
stoppedSupplicant = False   # Whether we owe wpa_supplicant a restart
frameCount = 0              # How many frames we have heard since the program started


# ---- Running commands ----------------------------------------------------

def runCommand(command):
  try:
    result = subprocess.run(command, capture_output=True)  # Run it, keeping its output quiet
  except FileNotFoundError:
    return False                                           # That program is not installed here
  return result.returncode == 0                            # Whether it worked


# ---- Identity ------------------------------------------------------------

def cleanText(text):
  clean = ""                                      # Start with an empty string
  for letter in text:                             # For each letter in the text
    if letter.isprintable(): clean = clean + letter   # Keep it only if we can safely draw it
  return clean                                    # Hand back only the safe letters


def lookupVendor(mac):
  if int(mac[0:2], 16) & 0x02: return "(randomized)"   # Locally administered means a made up address
  vendor = MANUFDB._get_manuf(mac)                # Ask scapy's OUI table who owns this MAC
  if vendor == mac: return "(unknown)"            # Scapy hands the MAC back when it finds nothing
  return cleanText(vendor)                        # Otherwise it found a real maker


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
  device["channels"] = []                         # The last few channels we have heard it on
  device["probes"] = []                           # The last few networks it has asked for by name
  device["frames"] = 0                            # How many frames we have heard from it
  device["channel"] = 0                           # The channel it is on, as far as we can tell
  device["freq"] = 0                              # And that channel's frequency, for locking onto it
  device["signal"] = NO_SIGNAL                    # How strong it last sounded
  device["strongest"] = NO_SIGNAL                 # The best we have ever heard it
  device["weakest"] = NO_SIGNAL                   # The worst we have ever heard it
  device["firstSeen"] = time.monotonic()          # When we first heard it
  device["lastSeen"] = 0.0                        # When we last heard it
  return device                                   # Hand back the finished record


def addRecent(items, item, limit):
  if item == "" or item in items: return          # Nothing to add, or we have it already
  if len(items) >= limit: items.pop(0)            # Full, so the oldest makes room
  items.append(item)                              # The newest goes on the end


def rememberChannel(device, where):
  device["channel"] = where["channel"]            # The channel it is on now
  device["freq"] = where["freq"]                  # And what we would tune to for it
  addRecent(device["channels"], where["channel"], MAX_CHANNELS)   # One of the last few it has used


def rememberDevice(frame):
  mac = frame.addr2                               # Address two is always the transmitter
  if mac not in devices: devices[mac] = newDevice(mac)   # Make a fresh record for anything new
  device = devices[mac]                           # Grab the record we are updating
  device["frames"] = device["frames"] + 1         # One more frame heard from this one
  device["lastSeen"] = time.monotonic()           # Save when we heard it
  signal = frame.dBm_AntSignal                    # How strong it sounded, in dBm
  if signal is None: return device                # The driver did not say, so that is all we learn
  device["signal"] = signal                       # How strong it sounded just now
  if signal > device["strongest"]: device["strongest"] = signal   # Better than we have heard it
  if device["weakest"] == NO_SIGNAL or signal < device["weakest"]: device["weakest"] = signal   # The first, or the worst yet
  return device                                   # Hand the record back to the caller


def rememberAccessPoint(device, frame):
  device["type"] = "AP"                           # A beacon proves this is an access point
  device["security"] = readSecurity(frame)        # How it keeps strangers out
  rememberChannel(device, readChannel(frame))     # Where it really is
  ssid = readSsid(frame)                          # The network name, if this frame carried one
  if ssid != "": device["ssid"] = ssid            # A hidden network keeps the name a client told us


def rememberClient(device, frame):
  if device["type"] == "AP": return               # Access points send ordinary frames too
  if isProbeRequest(frame): addRecent(device["probes"], readSsid(frame), MAX_PROBES)   # A network it is looking for
  network = readNetwork(frame)                    # The access point it is sending data to, or asking to join
  if network != "":                               # Is it talking to one?
    device["network"] = network                   # Then that is its network now
    device["networkSeen"] = time.monotonic()      # As of just now
  hidden = network in devices and devices[network]["ssid"] == ""   # Is that one keeping its name to itself?
  if hidden and isJoinRequest(frame): devices[network]["ssid"] = readSsid(frame)   # Asking to join it says the name
  rememberChannel(device, devices.get(device["network"], tuned))   # Its access point's channel if we hear it, or ours


def forgetSilentDevices(forgetAfter):
  now = time.monotonic()                          # Read the clock once
  for device in list(devices.values()):           # Walk a copy so we can delete while looping
    if now - device["networkSeen"] > forgetAfter: device["network"] = ""   # Too quiet to say it is still connected
    if now - device["lastSeen"] > forgetAfter: del devices[device["mac"]]   # Too quiet, so it has left the area


# ---- The tree ------------------------------------------------------------

def clientGroup(device):
  network = device["network"]                     # The access point it is talking to
  if network == "": return LONERS                 # Not talking to anything
  if network in devices and devices[network]["type"] == "AP": return network   # An access point in the list
  return UNHEARD                                  # Something we cannot hear, or have not heard beacon yet


def freezeOrder():
  frozenSignal.clear()                            # Let go of any order we were holding before
  for device in devices.values():                 # Every device, as loud as it is right now
    frozenSignal[device["mac"]] = device["signal"]


def rankOf(device):
  if selectedKey == "": return (0, -device["signal"])   # Nothing picked, so the live signal decides
  if device["mac"] not in frozenSignal: return (1, -device["signal"])   # Turned up since you picked, so it goes last
  return (0, -frozenSignal[device["mac"]])        # Otherwise it keeps the place it had when you picked


def distinct(someDevices, field):
  values = []                                     # Each different value, once
  for device in someDevices:                      # Look at each one of them
    if device[field] not in values: values.append(device[field])
  return values                                   # Hand back what we found


def strongest(someDevices):
  return max(distinct(someDevices, "signal"))     # As loud as the loudest of them


def networkSecurity(accessPoints):
  kinds = distinct(accessPoints, "security")      # The kinds of security its access points use
  if len(kinds) == 1: return kinds[0]             # They all agree
  return "MIXED"                                  # They do not, which is worth a closer look


def deviceRow(device, depth, clients):
  row = {}                                        # Start an empty record
  row["key"] = device["mac"]                      # What the cursor remembers it by
  row["kind"] = "device"                          # One access point or client
  row["depth"] = depth                            # How far into the tree it sits
  row["device"] = device                          # The device it shows
  row["clients"] = ""                             # Only access points have clients
  if device["type"] == "AP": row["clients"] = len(clients[device["mac"]])   # How many have joined this one
  return row                                      # Hand back the finished row


def groupRow(key, kind, name, members, count):
  row = {}                                        # Start an empty record
  row["key"] = key                                # What the cursor remembers it by
  row["kind"] = kind                              # "network", or "catch-all" for the two at the bottom
  row["name"] = name                              # What it is called
  row["members"] = members                        # The devices directly under it
  row["clients"] = count                          # How many clients sit somewhere under it
  return row                                      # Hand back the finished row


def networkGroup(name, accessPoints, clients):
  count = 0                                       # How many clients are on any of its access points
  for accessPoint in accessPoints: count = count + len(clients[accessPoint["mac"]])   # Add up each one's
  shown = name                                    # What we call it on screen
  if name == "": shown = HIDDEN                   # Or what we call it when it will not say
  return groupRow("net:" + name, "network", shown, accessPoints, count)   # A key no MAC address can match


def addGroup(rows, group, clients):
  rows.append(group)                              # The group itself goes in first
  if group["key"] not in expanded: return         # Closed, so nothing shows underneath
  for member in group["members"]:                 # Loudest first, the order they were filed in
    rows.append(deviceRow(member, 1, clients))    # An access point, or a client in a catch-all
    for client in clients[member["mac"]]:         # And under an access point, its clients
      rows.append(deviceRow(client, 2, clients))


def treeRows():
  networks = defaultdict(list)                    # Network name to the access points broadcasting it
  clients = defaultdict(list)                     # Access point, or catch-all, to the clients under it
  for device in sorted(devices.values(), key=rankOf):   # Loudest first, so everything is filed in order
    if device["type"] == "AP": networks[device["ssid"]].append(device)
    if device["type"] == "CLIENT": clients[clientGroup(device)].append(device)
  rows = []                                       # The tree, flattened into rows from the top down
  for name in networks:                           # Loudest network first, as its loudest access point came first
    addGroup(rows, networkGroup(name, networks[name], clients), clients)
  for key in [UNHEARD, LONERS]:                   # Then the two catch-alls
    members = clients[key]                        # The clients that ended up in this one
    if len(members) == 0: continue                # Nobody in it, so no row at all
    addGroup(rows, groupRow(key, "catch-all", key, members, len(members)), clients)
  return rows                                     # Hand back every row we are showing


def selectedRow(rows):
  for where in range(len(rows)):                  # Look down the rows for the selected one
    if rows[where]["key"] == selectedKey: return where   # Found where it is sitting now
  return 0                                        # It has gone, so fall back to the top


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
  where = selectedRow(rows)                       # The row the cursor is on
  while rows[where]["kind"] == "device": where = where - 1   # Step up until we reach the group it sits in
  group = rows[where]                             # That group's own row
  selectedKey = group["key"]                      # The cursor ends up on the group either way
  if group["key"] in expanded:                    # Is it open?
    expanded.remove(group["key"])                 # Then close it
    return
  expanded.append(group["key"])                   # Otherwise open it
  if group["kind"] != "network": return           # A catch-all has no channels of its own to lock to
  lockedFreqs.clear()                             # Let go of any lock we already had
  for accessPoint in group["members"]: lockedFreqs.append(accessPoint["freq"])   # And listen only where it lives


def resetView():
  global scrollTop                                # Back to the start of the list
  global selectedKey                              # And back to the live ranking
  scrollTop = 0                                   # Show the list from its first row
  selectedKey = ""                                # Nothing picked, so nothing holds the order
  lockedFreqs.clear()                             # And roam the whole band again


# ---- Sniffer -------------------------------------------------------------

def isAccessPoint(frame):
  return frame.type == 0 and frame.subtype in [5, 8]   # Probe responses and beacons only come from access points


def isProbeRequest(frame):
  return frame.type == 0 and frame.subtype == 4   # A device calling out for a network


def isJoinRequest(frame):
  return frame.type == 0 and frame.subtype in [0, 2]   # A device asking to join, or rejoin while moving


def isDisconnect(frame):
  return frame.type == 0 and frame.subtype in [10, 12]   # One side leaving, or throwing the other off


def readSsid(frame):
  element = frame.getlayer(Dot11Elt)              # The first information element, if it has any
  if element is None or element.ID != 0: return ""   # Element zero holds the name, others do not
  if len(element.info) > 32: return ""            # A network name cannot be longer than this
  name = element.info.decode("utf-8", "replace")  # Turn the raw bytes into readable text
  if "\ufffd" in name: return ""                  # Bytes that are not text mean a mangled frame
  return cleanText(name)                          # A hidden network sends no name, or zeros, and both come out empty


def readNetwork(frame):
  if isJoinRequest(frame): return frame.addr1     # Asking to join an access point puts it on that network
  if frame.type != 2: return ""                   # Otherwise only data frames say which network they are on
  if frame.FCfield.to_DS and not frame.FCfield.from_DS: return frame.addr1   # Going to an access point, address one
  return ""                                       # Coming from one, or passed between two


def readChannel(frame):
  element = frame.getlayer(Dot11EltDSSSet)        # On 2.4 GHz a beacon says which channel it is really on
  if tuned["freq"] > 3000 or element is None: return tuned   # Above 2.4 GHz, or if it does not say, the tuner will do
  return {"channel": element.channel, "freq": 2407 + element.channel * 5}   # Maybe heard from next door, but it lives here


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
  if frame.Flags is not None and frame.Flags.badFCS: return   # Arrived corrupted, so nothing in it is true
  if frame.type == 1: return                      # Is a control frame? It has no sender address
  if frame.addr2 in [None, NO_ADDRESS]: return    # Too short to have a sender, or so mangled it is all zeros
  if isDisconnect(frame):                         # Is one side cutting the connection?
    for mac in [frame.addr1, frame.addr2]:        # Then neither end is joined to anything now
      if mac in devices: devices[mac]["network"] = ""
  device = rememberDevice(frame)                  # Update the things every device has
  if isAccessPoint(frame): rememberAccessPoint(device, frame)   # An access point sent this frame
  if not isAccessPoint(frame): rememberClient(device, frame)    # Everything else came from a client device


def listenHere(screen, interface):
  sniffSocket = conf.L2listen(iface=interface)    # A fresh socket, so a broken one cannot linger
  stopAt = time.monotonic() + DWELL_SECONDS       # When this turn ends, on a clock that never jumps
  while True:
    timeLeft = stopAt - time.monotonic()          # How much of this turn is left
    if timeLeft <= 0: break                       # None, so on to the next channel
    ready, _, _ = select.select([sniffSocket, sys.stdin], [], [], timeLeft)   # Sleep until a frame or a key arrives
    if sys.stdin in ready: readKey(screen)        # A key, so act on it now, not at the end of the turn
    if sniffSocket not in ready: continue         # Only a key, so back to sleep
    try:
      frame = sniffSocket.recv()                  # Take the frame off the radio
    except OSError:
      break                                       # The socket broke, the next channel gets a new one
    if frame is not None: handleFrame(frame)      # Scapy hands back None when there was nothing to read
  sniffSocket.close()                             # Done with it, the next channel gets its own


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
  info = subprocess.run(["iw", "phy", phy, "info"], capture_output=True, text=True)   # What it can tune to
  channels = []                                      # Start with an empty list
  for line in info.stdout.splitlines():              # For each line the driver printed
    if "MHz [" not in line or "disabled" in line: continue   # Not a frequency, or one switched off where we are
    parts = line.split()                             # Split "* 5180 MHz [36] (23.0 dBm)" into pieces
    entry = {}                                       # One channel the card can use
    entry["channel"] = int(parts[3].strip("[]"))     # Its number, which is what we show you
    entry["freq"] = int(float(parts[1]))             # Its frequency in MHz, which is what we tune to
    if entry not in channels: channels.append(entry)   # Some drivers list a channel twice
  return channels                                    # Hand back every channel this card can use


def channelsToHop(channels):
  locked = []                                     # The channels the lock covers
  for channel in channels:                        # Look through every channel we have
    if channel["freq"] in lockedFreqs: locked.append(channel)
  if len(locked) == 0: return channels            # Not locked, or the card cannot tune to any of them
  return locked                                   # Just the locked ones


# ---- Drawing on the screen -----------------------------------------------

def paneColumn(screen):
  height, width = screen.getmaxyx()               # Find out how big the terminal is
  if selectedKey == "" or width < PANE_WIDTH * 2: return 0   # Nothing picked, or too narrow to split, so no pane
  return width - PANE_WIDTH                       # The pane sits against the right hand edge


def drawAt(screen, row, column, text, style):
  height, width = screen.getmaxyx()               # Find out how big the terminal is
  if row >= height: return                        # Is this line below the bottom of the screen?
  if column >= width - 1: return                  # Is this column off the right hand edge?
  screen.addstr(row, column, text[:width - column - 1], style)   # Cut it to the room left


def drawListLine(screen, row, text, style):
  if paneColumn(screen) > 0: text = text[:paneColumn(screen) - 2]   # Stop short of the pane and leave a gap
  drawAt(screen, row, 0, text, style)             # Otherwise the edge of the screen is the limit


def signalText(signal):
  if signal == NO_SIGNAL: return "   ?"           # The driver never told us how loud it was
  return "%4d" % signal                           # How strong it was, in dBm


def agoText(when):
  seconds = int(time.monotonic() - when)          # How long ago that was
  if seconds < 60: return "%ds ago" % seconds     # Under a minute, so seconds will do
  return "%dm %ds ago" % (seconds // 60, seconds % 60)   # Otherwise minutes and seconds


def networkName(device):
  accessPoint = devices.get(device["network"])    # The access point it is talking to, if we can hear it
  if accessPoint is None or accessPoint["ssid"] == "": return device["network"]   # Its address is all we have, if that
  return accessPoint["ssid"]                      # A real network name


# ---- The detail pane -----------------------------------------------------

def paneRow(label, value):
  return "%-9s%s" % (label, value)                # A label and its value, lined up in a column


def paneLines(device):
  lines = ["SELECTED DEVICE", ""]                 # A heading, then a gap
  lines.append(paneRow("MAC", device["mac"]))
  lines.append(paneRow("Vendor", device["vendor"]))
  lines.append(paneRow("Type", device["type"]))
  if device["ssid"] != "": lines.append(paneRow("Serving", device["ssid"]))   # It announces a network of its own
  if device["type"] == "AP": lines.append(paneRow("Security", device["security"]))   # Access points say how they lock up
  if networkName(device) != "": lines.append(paneRow("Joined", networkName(device)))   # We heard it talk to one
  lines.append("")
  lines.append(paneRow("Signal", signalText(device["signal"]).strip() + " dBm"))
  lines.append(paneRow("Best", signalText(device["strongest"]).strip() + " dBm"))
  lines.append(paneRow("Worst", signalText(device["weakest"]).strip() + " dBm"))
  lines.append("")
  lines.append(paneRow("Channels", str(device["channels"]).strip("[]")))   # Written out as a list, minus the brackets
  lines.append(paneRow("Frames", "{:,}".format(device["frames"])))
  lines.append(paneRow("First", agoText(device["firstSeen"])))
  lines.append(paneRow("Last", agoText(device["lastSeen"])))
  if len(device["probes"]) == 0: return lines     # It has not called out for anything by name
  lines.append("")
  lines.append("ASKED FOR")
  for probe in device["probes"]: lines.append("  " + probe)   # One to a line, tucked in a little
  return lines                                    # Hand back the finished pane


def groupPaneLines(row):
  lines = ["SELECTED GROUP", ""]                  # A heading, then a gap
  if row["kind"] == "network": lines = ["SELECTED NETWORK", ""]   # Which says network when it is one
  lines.append(paneRow("Name", row["name"]))
  lines.append(paneRow("Clients", row["clients"]))
  if row["kind"] == "catch-all": return lines     # A catch-all has nothing more to say
  lines.append(paneRow("APs", len(row["members"])))
  lines.append(paneRow("Security", networkSecurity(row["members"])))
  lines.append("")
  lines.append(paneRow("Signal", signalText(strongest(row["members"])).strip() + " dBm"))
  channels = sorted(distinct(row["members"], "channel"))   # Every channel its access points are on, lowest first
  lines.append(paneRow("Channels", str(channels).strip("[]")))   # Written out as a list, minus the brackets
  return lines                                    # Hand back the finished pane


def drawPane(screen, rows):
  if paneColumn(screen) == 0 or len(rows) == 0: return   # No pane, or nothing left to show in it
  row = rows[selectedRow(rows)]                   # The row the cursor is sitting on
  if row["kind"] == "device": lines = paneLines(row["device"])   # One device's own details
  if row["kind"] != "device": lines = groupPaneLines(row)        # Or a whole group summed up
  for line in range(len(lines)):                  # The pane runs from the very top down
    drawAt(screen, line, paneColumn(screen), lines[line], 0)   # Against the right hand edge


# ---- The device list -----------------------------------------------------

def followSelection(screen, rows):
  global scrollTop                                # We move the view to keep the cursor in it
  height, width = screen.getmaxyx()               # Find out how big the terminal is
  fits = height - FIRST_ROW                       # How many rows fit below the column headings
  where = selectedRow(rows)                       # Which row the selected one is on now
  if where < scrollTop: scrollTop = where         # It has gone above the view, so follow it up
  if where >= scrollTop + fits: scrollTop = where - fits + 1   # Or below it, so follow it down


def drawTitle(screen):
  channel = str(tuned["channel"])                 # The channel we are on
  if len(lockedFreqs) > 0: channel = channel + " locked"   # And whether enter has pinned us there
  drawListLine(screen, 0, "=== Device Detector ===   channel %-10s   %d devices   %s frames" % (
               channel, len(devices), "{:,}".format(frameCount)), 0)   # Commas in the count so it reads easily
  drawListLine(screen, 1, "[WiFi]   row %d   up and down pick, enter opens and locks, r resets" % (
               scrollTop + 1), 0)


def deviceText(row):
  device = row["device"]                          # The device this row shows
  indent = " " * (row["depth"] * INDENT)          # Pushed in under the row it belongs to
  return ROW % (signalText(device["signal"]), device["type"], indent + device["vendor"], device["mac"],
                device["channel"], device["security"], row["clients"])


def rowText(row):
  if row["kind"] == "device": return deviceText(row)   # An access point or a client
  name = "[+] " + row["name"]                     # A closed group
  if row["key"] in expanded: name = "[-] " + row["name"]   # An open one
  if row["kind"] == "catch-all": return ROW % ("", "", name, "", "", "", row["clients"])   # No signal of their own
  signal = signalText(strongest(row["members"]))  # A network is as loud as its loudest access point
  return ROW % (signal, "NET", name, "", "", networkSecurity(row["members"]), row["clients"])


def drawScreen(screen):
  screen.erase()                                  # Empty the screen
  rows = treeRows()                               # The tree, flattened into the rows we show
  followSelection(screen, rows)                   # Move the view to keep the cursor visible
  cursor = selectedRow(rows)                      # Which row the cursor is on
  drawTitle(screen)                               # Add the title and the tab bar
  drawListLine(screen, 3, ROW % ("SIGNAL", "TYPE", "NETWORK / VENDOR", "MAC", "CH", "SEC", "CLIENTS"), 0)
  for where in range(scrollTop, len(rows)):       # From the top of the view down
    style = 0                                     # Ordinary text for most rows
    if where == cursor: style = curses.A_REVERSE  # The one under the cursor stands out
    drawListLine(screen, FIRST_ROW + where - scrollTop, rowText(rows[where]), style)   # Below the headings
  drawPane(screen, rows)                          # Add the detail pane down the right
  screen.refresh()                                # Write everything to the terminal


def readKey(screen):
  key = screen.getch()                            # Read a key press, or -1 if there was none
  while key != -1:                                # Work through everything that has piled up
    if key in [ord("q"), ord("Q")]: sys.exit()    # Stop the program, and main gives the card back
    if key in [ord("r"), ord("R")]: resetView()   # Back to the live ranking
    if key == curses.KEY_UP: moveSelection(-1)    # One row back up the list
    if key == curses.KEY_DOWN: moveSelection(1)   # One row further down it
    if key in [ord("\n"), ord("\r"), curses.KEY_ENTER]: toggleGroup()   # Enter, however the terminal sends it
    key = screen.getch()                          # Whatever that was, look at the next one
  drawScreen(screen)                              # Show what they did straight away


# ---- Main loop -----------------------------------------------------------

def run(screen, interface, channels):
  global tuned                                          # The frame handler reads this

  curses.curs_set(0)                                    # Hide the blinking cursor
  screen.nodelay(True)                                  # Do not sit waiting for key presses
  curses.use_default_colors()                           # Keep the terminal's own background
  forgetAfter = len(channels) * DWELL_SECONDS * FORGET_SWEEPS   # Give a device a few laps to turn up
  hops = 0                                              # How many channels we have listened on

  while True:
    hopList = channelsToHop(channels)                   # Every channel, or just the locked ones
    channel = hopList[hops % len(hopList)]              # The next one along
    hops = hops + 1                                     # Ready for the one after
    command = ["iw", "dev", interface, "set", "freq", str(channel["freq"])]   # Ask the card to listen there
    if not runCommand(command): continue                # It would not go there, so skip it
    tuned = channel                                     # Frames we hear from now on were sent here
    listenHere(screen, interface)                       # Listen for one dwell, answering keys as they come
    if len(lockedFreqs) == 0: forgetSilentDevices(forgetAfter)   # While locked we cannot hear the rest, so keep them
    drawScreen(screen)                                  # Redraw the whole table


def main():
  if len(sys.argv) != 2: sys.exit("Usage: sudo ./venv/bin/python detector.py <interface>")
  interface = sys.argv[1]                               # The wifi interface to listen on

  try:
    borrowCard(interface)                               # Take the card off the system for a while
    channels = readChannelList(MONITOR_NAME)            # Every channel this card says it has
    curses.wrapper(run, MONITOR_NAME, channels)         # Hand the terminal over to the display
  except KeyboardInterrupt:
    pass                                                # Control-C is a normal way to stop
  finally:
    returnCard(interface)                               # Put everything back the way we found it


if __name__ == "__main__":
  main()
