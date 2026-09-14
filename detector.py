#!/usr/bin/env python3

import curses
import os
import subprocess
import sys
import time

from scapy.config import conf
from scapy.data import MANUFDB
from scapy.layers.dot11 import Dot11, Dot11Elt, RadioTap
from scapy.sendrecv import sniff


# ---- Configuration -------------------------------------------------------

DWELL_SECONDS = 0.25        # How long we listen on each channel before moving on
FORGET_SWEEPS = 3           # Forget a device after this many laps without hearing it
MONITOR_MODE = 803          # The number the kernel uses for a monitor mode interface
SUPPLICANT = "wpa_supplicant"   # The service that keeps hold of the radio if we let it
MONITOR_NAME = "mon0"       # The name of the monitor interface we make for ourselves
NO_SIGNAL = -100            # Stands in for a driver that does not report signal strength
ROW = "%-6s %-6s %-37s %-18s %-3s %s"   # One column shape for the header and every device row
BAD_FCS = 0x40              # The radiotap flag meaning the frame arrived corrupted
TO_DS = 0x01                # The frame control bit meaning the frame is going to an access point
NO_ADDRESS = "00:00:00:00:00:00"   # What a mangled frame leaves where an address should be
PANE_WIDTH = 38             # How wide the detail pane down the right hand side is
FIRST_ROW = 4               # The screen row the first device is drawn on
MAX_CHANNELS = 6            # How many channels we remember one device using
MAX_PROBES = 5              # How many networks we remember one device asking for


# ---- Shared state --------------------------------------------------------

devices = {}                # Every device we can hear, keyed by its MAC address
currentChannel = 0          # The channel we are listening on right now
scrollTop = 0               # How many devices we have scrolled down past
selectedMac = ""            # The device the pane is showing, empty until you move the cursor
forgetSeconds = 60          # How long a silent device stays, worked out from the lap time
madeMonitor = False         # Whether we owe the card the removal of our monitor interface
stoppedSupplicant = False   # Whether we owe wpa_supplicant a restart
frameCount = 0              # How many frames we have heard since the program started


# ---- Running commands ----------------------------------------------------

def runCommand(command):
  try:
    result = subprocess.run(command, capture_output=True)  # Run it, keeping its output quiet
  except FileNotFoundError:
    return False                                           # That program is not installed here
  if result.returncode != 0: return False                  # It ran, but it did not work
  return True                                              # It worked


def readCommand(command):
  try:
    result = subprocess.run(command, capture_output=True)  # Run it and keep hold of the output
  except FileNotFoundError:
    return ""                                              # That program is not installed here
  return result.stdout.decode("utf-8", "replace")          # Hand back whatever it printed


def readSystemFile(path):
  with open(path) as systemFile:                  # Open the file the kernel keeps for us
    return systemFile.read().strip()              # Read what is in it and hand it back


def interfaceExists(interface):
  return os.path.isdir("/sys/class/net/" + interface)   # The kernel makes a folder per interface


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
  device["network"] = ""                          # The access point a client is talking to
  device["channels"] = []                         # Every channel we have heard it on
  device["probes"] = []                           # The networks it has asked for by name
  device["frames"] = 0                            # How many frames we have heard from it
  device["channel"] = 0                           # The channel we last heard it on
  device["signal"] = NO_SIGNAL                    # How strong it last sounded
  device["strongest"] = NO_SIGNAL                 # The best we have ever heard it
  device["weakest"] = NO_SIGNAL                   # The worst we have ever heard it
  device["firstSeen"] = 0.0                       # When we first heard it
  device["lastSeen"] = 0.0                        # When we last heard it
  return device                                   # Hand back the finished record


def rememberSignal(device, signal):
  device["signal"] = signal                       # How strong it sounded just now
  if device["weakest"] == NO_SIGNAL: device["weakest"] = signal   # The first one is both at once
  if signal > device["strongest"]: device["strongest"] = signal   # Better than we have heard it
  if signal < device["weakest"]: device["weakest"] = signal       # Worse than we have heard it


def rememberChannel(device, channel):
  if channel in device["channels"]: return        # We already know it uses this one
  if len(device["channels"]) >= MAX_CHANNELS: return   # Enough, this is not a database
  device["channels"].append(channel)              # A channel we had not heard it on before


def rememberProbe(device, ssid):
  if ssid == "": return                           # A probe with no name asks for anything at all
  if ssid in device["probes"]: return             # We already know it asks for this one
  if len(device["probes"]) >= MAX_PROBES:         # Is the list full?
    device["probes"].pop(0)                       # Drop the oldest to make room
  device["probes"].append(ssid)                   # The newest goes on the end


def rememberDevice(mac, signal):
  if mac not in devices:                          # Have we never heard this one before?
    devices[mac] = newDevice(mac)                 # Make a fresh record for it
    devices[mac]["firstSeen"] = time.time()       # Note the moment it turned up
  device = devices[mac]                           # Grab the record we are updating
  device["frames"] = device["frames"] + 1         # One more frame heard from this one
  device["channel"] = currentChannel              # Save the channel we heard it on
  rememberChannel(device, currentChannel)         # And add it to the ones it uses
  if signal != NO_SIGNAL:                         # Did this frame come with a signal level?
    rememberSignal(device, signal)                # Save it, and the best and worst so far
  device["lastSeen"] = time.time()                # Save when we heard it
  return device                                   # Hand the record back to the caller


def rememberAccessPoint(mac, ssid, signal):
  device = rememberDevice(mac, signal)            # Update the things every device has
  device["type"] = "AP"                           # A beacon proves this is an access point
  if ssid != "":                                  # Did this frame carry a network name?
    device["ssid"] = ssid                         # Save the network name


def rememberClient(mac, frame, signal):
  device = rememberDevice(mac, signal)            # Update the things every device has
  if device["type"] == "AP": return               # Access points send ordinary frames too
  device["type"] = "CLIENT"                       # Anything else is a client device
  if isProbeRequest(frame):                       # Is it calling out for a network by name?
    rememberProbe(device, readSsid(frame))        # Note which one it was looking for
  network = readNetwork(frame)                    # The access point it is talking to, if any
  if network != "":                               # Did this frame name one?
    device["network"] = network                   # Remember which network it is on


def forgetSilentDevices():
  now = time.time()                               # Read the clock once
  for mac in list(devices.keys()):                # Walk a copy so we can delete while looping
    silentFor = now - devices[mac]["lastSeen"]    # How long since we last heard this one?
    if silentFor > forgetSeconds:                 # Has it been quiet for too long?
      del devices[mac]                            # Forget it, it has left the area


def sortedDevices():
  everyDevice = list(devices.values())            # Take every device we know about
  if selectedMac != "":                           # Is the cursor somewhere in the list?
    everyDevice.sort(key=lambda device: device["mac"])   # Address order never shifts as you read
    return everyDevice                            # Hand back the steady list
  everyDevice.sort(key=lambda device: device["signal"], reverse=True)   # Strongest at the top
  return everyDevice                              # Hand back the ranked list


def selectedRow(everyDevice):
  for row in range(len(everyDevice)):             # Look down the list for the selected device
    if everyDevice[row]["mac"] == selectedMac: return row   # Found where it is sitting now
  return 0                                        # It has gone quiet, so fall back to the top


def moveSelection(step):
  global selectedMac                              # The cursor is remembered by address
  everyDevice = sortedDevices()                   # The list exactly as it is on screen
  if len(everyDevice) == 0: return                # Nothing has been heard yet to select
  where = selectedRow(everyDevice) + step         # One step up or down from where we are
  if where < 0: where = 0                         # Do not run off the top
  if where > len(everyDevice) - 1: where = len(everyDevice) - 1   # Or off the bottom
  selectedMac = everyDevice[where]["mac"]         # Whatever is sitting there is now selected


def resetView():
  global scrollTop                                # Back to the start of the list
  global selectedMac                              # And back to the live ranking
  scrollTop = 0                                   # Show the list from its first row
  selectedMac = ""                                # Nothing selected, so nothing holds the order


# ---- Sniffer -------------------------------------------------------------

def readSignal(frame):
  if not frame.haslayer(RadioTap): return NO_SIGNAL   # Has no radiotap header?
  signal = frame.dBm_AntSignal                        # The signal level the driver measured
  if signal is None: return NO_SIGNAL                 # Did the driver not report one?
  return signal                                       # Signal level in dBm, always negative


def hasBadChecksum(frame):
  if not frame.haslayer(RadioTap): return False   # No radiotap header to tell us either way
  flags = frame.Flags                             # The radiotap flags, if the driver sent any
  if flags is None: return False                  # The driver did not say, so let it through
  return (int(flags) & BAD_FCS) != 0              # This bit means the frame arrived corrupted


def isAccessPoint(frame):
  if frame.type != 0: return False                # Is not a management frame?
  if frame.subtype == 8: return True              # Beacon, only access points send these
  if frame.subtype == 5: return True              # Probe response, only access points send these
  return False                                    # Anything else came from a client device


def isProbeRequest(frame):
  if frame.type != 0: return False                # Is not a management frame?
  return frame.subtype == 4                       # Subtype four is a device asking for a network


def readSsid(frame):
  if not frame.haslayer(Dot11Elt): return ""      # Frame carries no information elements?
  element = frame[Dot11Elt]                       # The first element is the one we want
  if element.ID != 0: return ""                   # Element zero holds the name, others do not
  if element.info == b"": return ""               # Hidden networks send an empty name
  if len(element.info) > 32: return ""            # A network name cannot be longer than this
  name = element.info.decode("utf-8", "replace")  # Turn the raw bytes into readable text
  if "�" in name: return ""                  # Bytes that are not text mean a mangled frame
  return name                                     # A name we can believe


def readNetwork(frame):
  if frame.type != 2: return ""                   # Only data frames say which network they are on
  if frame.FCfield is None: return ""             # No frame control flags to read?
  if not int(frame.FCfield) & TO_DS: return ""    # Not heading for an access point?
  if frame.addr1 is None: return ""               # No address where the access point should be?
  if frame.addr1 == NO_ADDRESS: return ""         # All zeros is not an address, the frame is junk
  return frame.addr1                              # Address one is the access point it is talking to


def handleFrame(frame):
  global frameCount                               # A sign of life, so we count every frame
  frameCount = frameCount + 1                     # Count it before we decide whether to ignore it
  if not frame.haslayer(Dot11): return            # Is not a wifi frame?
  if hasBadChecksum(frame): return                # Arrived corrupted, so nothing in it is true
  if frame.type == 1: return                      # Is a control frame? It has no sender address
  mac = frame.addr2                               # Address two is always the transmitter
  if mac is None: return                          # Has no transmitter address?
  if mac == NO_ADDRESS: return                    # All zeros is not an address, the frame is junk
  signal = readSignal(frame)                      # Find out how strong the frame was
  if isAccessPoint(frame):                        # Did an access point send this frame?
    rememberAccessPoint(mac, readSsid(frame), signal)
  else:
    rememberClient(mac, frame, signal)            # Everything else came from a client device


def listenHere(interface):
  sniffSocket = conf.L2listen(iface=interface)    # A fresh socket, so a broken one cannot linger
  sniff(opened_socket=sniffSocket, prn=handleFrame, timeout=DWELL_SECONDS, store=0)
  sniffSocket.close()                             # Done with it, the next channel gets its own


# ---- Monitor mode --------------------------------------------------------

def addMonitorInterface(interface):
  runCommand(["nmcli", "device", "disconnect", interface])             # Drop any live connection
  runCommand(["nmcli", "device", "set", interface, "managed", "no"])   # Ask NetworkManager to let go
  runCommand(["ip", "link", "set", interface, "down"])                 # Hold the card's own one down
  runCommand(["iw", "dev", interface, "interface", "add", MONITOR_NAME, "type", "monitor"])
  runCommand(["ip", "link", "set", MONITOR_NAME, "up"])                # Bring ours up to listen
  if not interfaceExists(MONITOR_NAME): return False                   # It never turned up
  mode = readSystemFile("/sys/class/net/" + MONITOR_NAME + "/type")     # What the kernel calls it
  return int(mode) == MONITOR_MODE                                     # 803 means it is listening


def removeMonitorInterface(interface):
  runCommand(["iw", "dev", MONITOR_NAME, "del"])                       # Take our interface away
  runCommand(["ip", "link", "set", interface, "up"])                   # Put the card's own one back


def borrowCard(interface):
  global madeMonitor                              # We may owe the card an interface removal
  global stoppedSupplicant                        # We may owe wpa_supplicant a restart

  if runCommand(["systemctl", "is-active", "--quiet", SUPPLICANT]):   # Is it holding the radio?
    print("Stopping %s." % SUPPLICANT)
    runCommand(["systemctl", "stop", SUPPLICANT]) # Stop it for as long as we are listening
    stoppedSupplicant = True                      # Remember to start it again afterwards

  if interfaceExists(MONITOR_NAME):               # Left behind by a run that did not finish?
    runCommand(["iw", "dev", MONITOR_NAME, "del"])   # Clear it away before we make a new one

  print("Making monitor interface %s." % MONITOR_NAME)
  if not addMonitorInterface(interface): return False   # The card would not give us one
  madeMonitor = True                              # Remember to take it away again
  return True                                     # The card is ours for now


def returnCard(interface):
  if madeMonitor:                                 # Did we make ourselves an interface?
    print("Removing %s." % MONITOR_NAME)
    removeMonitorInterface(interface)             # Remove it and put the card's own one back up
  if stoppedSupplicant:                           # Did we stop wpa_supplicant?
    print("Starting %s." % SUPPLICANT)
    runCommand(["systemctl", "start", SUPPLICANT])   # Nothing can join a network without it
  if madeMonitor:                                 # Only now is it worth reconnecting
    runCommand(["nmcli", "device", "set", interface, "managed", "yes"])  # It can have the card back
    runCommand(["nmcli", "device", "connect", interface])                # Undo the disconnect


# ---- Channel hopping -----------------------------------------------------

def readChannelLine(line):
  parts = line.split()                            # Split "* 5180 MHz [36] (23.0 dBm)" into pieces
  if len(parts) < 4: return None                  # Too short to be a frequency line?
  if not parts[3].startswith("["): return None    # Channel number is not where we expect it?
  channel = {}                                    # Start an empty record
  channel["freq"] = int(float(parts[1]))          # The frequency in MHz, which is what we tune to
  channel["number"] = int(parts[3].strip("[]"))   # The channel number, which is what we show you
  return channel                                  # Hand back the finished record


def readChannelList(interface):
  phy = readSystemFile("/sys/class/net/" + interface + "/phy80211/name")
  output = readCommand(["iw", "phy", phy, "info"])   # Ask the driver what this card can tune to
  channels = []                                      # Start with an empty list
  frequencies = []                                   # The frequencies we have already added
  for line in output.splitlines():                   # For each line the driver printed
    if "MHz [" not in line: continue                 # Is not a frequency line?
    if "disabled" in line: continue                  # Is switched off where we are?
    channel = readChannelLine(line)                  # Pull the two numbers out of the line
    if channel is None: continue                     # Could we not make sense of the line?
    if channel["freq"] in frequencies: continue      # Have we already got this one?
    frequencies.append(channel["freq"])              # Note that we have it now
    channels.append(channel)                         # Keep it
  return channels                                    # Hand back every channel this card can use


def tuneTo(interface, frequency):
  command = ["iw", "dev", interface, "set", "freq", str(frequency)]
  return runCommand(command)                      # Ask the card to listen on this frequency


def readTunedFrequency(interface):
  output = readCommand(["iw", "dev", interface, "info"])   # Ask the card where it actually is
  for line in output.splitlines():                         # For each line it printed back
    parts = line.split()                                   # Split the line into pieces
    if len(parts) < 3: continue                            # Too short to be the channel line?
    if parts[0] != "channel": continue                     # Is not the channel line?
    return int(parts[2].strip("("))                        # "channel 44 (5220 MHz)" holds the MHz
  return 0                                                 # The card did not tell us


def findTunableChannels(interface, channels):
  tunable = []                                    # The channels the card really listens on
  for channel in channels:                        # Try every one of them exactly once
    if not tuneTo(interface, channel["freq"]): continue              # Did the card refuse it?
    if readTunedFrequency(interface) != channel["freq"]: continue    # Did it not actually move?
    tunable.append(channel)                       # It went there, so we can use it
  return tunable                                  # Hand back only the ones that work


# ---- Drawing on the screen -----------------------------------------------

def paneColumn(screen):
  height, width = screen.getmaxyx()               # Find out how big the terminal is
  if selectedMac == "": return 0                  # Nothing picked out, so the list gets the screen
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


def drawPane(screen, everyDevice):
  if paneColumn(screen) == 0: return              # The terminal is too narrow for a pane
  if len(everyDevice) == 0: return                # Nothing heard yet, so nothing to show
  device = everyDevice[selectedRow(everyDevice)]  # The device the cursor is sitting on
  row = 0                                         # The pane runs from the very top down
  for line in paneLines(device):                  # For each line of the pane
    drawAt(screen, row, paneColumn(screen), line, 0)   # Draw it against the right hand edge
    row = row + 1                                 # Move down ready for the next one


# ---- The device list -----------------------------------------------------

def followSelection(screen, everyDevice):
  global scrollTop                                # We move the view to keep the cursor in it
  where = selectedRow(everyDevice)                # Which row the selected device is on now
  if where < scrollTop: scrollTop = where         # It has gone above the view, so follow it up
  if where > scrollTop + listRows(screen) - 1:    # Has it gone below the bottom of the view?
    scrollTop = where - listRows(screen) + 1      # Follow it down far enough to show it
  if scrollTop > len(everyDevice) - 1: scrollTop = len(everyDevice) - 1   # Not past the end
  if scrollTop < 0: scrollTop = 0                 # And never above the start


def drawTitle(screen):
  heard = "{:,}".format(frameCount)               # Put commas in the number so it reads easily
  drawListLine(screen, 0, "=== Device Detector ===   channel %-3d   %d devices   %s frames" % (
               currentChannel, len(devices), heard), 0)
  drawListLine(screen, 1, "[WiFi]   row %d   up and down pick a device, r goes back to the top" % (
               scrollTop + 1), 0)


def drawDevice(screen, row, device, chosen):
  signal = signalText(device["signal"])           # Turn the signal level into something readable
  vendor = cleanText(device["vendor"])[:37]       # Cut the maker name down to its column width
  ssid = cleanText(device["ssid"])[:32]           # Cut the network name down to its column width
  style = 0                                       # Ordinary text for most rows
  if chosen: style = curses.A_REVERSE             # The one under the cursor stands out
  drawListLine(screen, row, ROW % (signal, device["type"], vendor,
                                   device["mac"], device["channel"], ssid), style)


def drawScreen(screen):
  screen.erase()                                  # Empty the screen
  everyDevice = sortedDevices()                   # The list in the order we are showing it
  followSelection(screen, everyDevice)            # Move the view to keep the cursor visible
  cursor = selectedRow(everyDevice)               # Which row the cursor is on
  drawTitle(screen)                               # Add the title and the tab bar
  drawListLine(screen, 3, ROW % ("SIGNAL", "TYPE", "VENDOR", "MAC", "CH", "SSID"), 0)
  row = FIRST_ROW                                 # The first device goes just below the headings
  where = scrollTop                               # Which device in the list that is
  for device in everyDevice[scrollTop:]:          # Skip whatever we have scrolled down past
    drawDevice(screen, row, device, where == cursor)   # Draw it, highlighted if it is selected
    row = row + 1                                 # Move down ready for the next one
    where = where + 1                             # And count along the list as we go
  drawPane(screen, everyDevice)                   # Add the detail pane down the right
  screen.refresh()                                # Write everything to the terminal


def readKey(screen):
  key = screen.getch()                            # Read a key press, or -1 if there was none
  while key != -1:                                # Work through everything that has piled up
    if key == ord("q"): return "quit"             # The q key means stop the program
    if key == ord("Q"): return "quit"             # The same with caps lock on
    if key == ord("r"): resetView()               # The r key goes back to the live ranking
    if key == ord("R"): resetView()               # The same with caps lock on
    if key == curses.KEY_UP: moveSelection(-1)    # One device back up the list
    if key == curses.KEY_DOWN: moveSelection(1)   # One device further down it
    key = screen.getch()                          # Whatever that was, look at the next one
  return "none"                                   # Nothing left waiting, so carry on


# ---- Startup checks ------------------------------------------------------

def isWifiInterface(interface):
  return os.path.isdir("/sys/class/net/" + interface + "/phy80211")  # Only wifi cards have this


def printMonitorHelp(interface):
  print("Could not make a monitor interface from %s. Some cards cannot." % interface)
  print("Check whether yours can with:  iw phy | grep -A6 'Supported interface modes'")


def printStuckHelp(interface, frequency):
  print("%s will not change channel. It is stuck on %d MHz." % (interface, frequency))
  print("")
  print("Something is holding the radio there. Nothing this program can reach")
  print("is doing it, so look for another interface sharing the same chip:")
  print("")
  print("    iw dev")


def checksPassed(interface):
  if os.geteuid() != 0:                                   # Are we running as an ordinary user?
    print("Changing wifi modes and capturing frames both need root.")
    print("Try again with: sudo %s %s" % (sys.argv[0], interface))
    return False
  if not interfaceExists(interface):                      # Is there no such interface?
    print("This machine has no interface called %s." % interface)
    print("List the ones you do have with: ip link")
    return False
  if not isWifiInterface(interface):                      # Is it a network card but not a wifi one?
    print("%s is not a wifi interface." % interface)
    print("List your wifi interfaces with: iw dev")
    return False
  return True                                             # Everything we need is ready


# ---- Main loop -----------------------------------------------------------

def run(screen, interface, channels):
  global currentChannel                                 # The frame handler reads this

  curses.curs_set(0)                                    # Hide the blinking cursor
  screen.nodelay(True)                                  # Do not sit waiting for key presses
  try:
    curses.use_default_colors()                         # Keep the terminal's own background
  except curses.error:
    pass                                                # Some terminals have no colours, never mind
  channelIndex = 0                                      # Start at the first channel in the list

  while True:
    channel = channels[channelIndex]                    # Pick the channel to listen on
    channelIndex = (channelIndex + 1) % len(channels)   # Step to the next one for next time
    tuneTo(interface, channel["freq"])                  # Tune the card, this one is known to work
    currentChannel = channel["number"]                  # Remember it so frames get tagged right
    listenHere(interface)                               # Listen for one dwell period
    forgetSilentDevices()                               # Drop devices we have not heard lately
    drawScreen(screen)                                  # Redraw the whole table
    if readKey(screen) == "quit": return                # Stop if the user pressed q


def main():
  global forgetSeconds                                  # Worked out once the channel list is known

  if len(sys.argv) != 2:                                # Did the user forget the interface name?
    print("Usage: sudo %s <interface>" % sys.argv[0])
    print("Example: sudo %s wlan0" % sys.argv[0])
    return 1

  interface = sys.argv[1]                               # The wifi interface to listen on
  if not checksPassed(interface): return 1              # Stop here if anything is not ready

  try:
    if not borrowCard(interface):                       # Take the card off the system for a while
      printMonitorHelp(interface)
      return 1
    channels = readChannelList(MONITOR_NAME)            # Every channel this card says it has
    if len(channels) == 0:                              # Did the driver name no channels at all?
      print("The driver reported no usable channels for %s." % interface)
      return 1
    channels = findTunableChannels(MONITOR_NAME, channels)   # Keep the ones it really tunes to
    if len(channels) < 2:                               # Would it not move off one channel?
      printStuckHelp(MONITOR_NAME, readTunedFrequency(MONITOR_NAME))
      return 1
    sweepSeconds = len(channels) * DWELL_SECONDS        # How long one lap of the band takes
    forgetSeconds = sweepSeconds * FORGET_SWEEPS        # Give a device a few laps to turn up
    print("Listening on %d channels, %d seconds a lap." % (len(channels), sweepSeconds))
    curses.wrapper(run, MONITOR_NAME, channels)         # Hand the terminal over to the display
  except KeyboardInterrupt:
    pass                                                # Control-C is a normal way to stop
  finally:
    returnCard(interface)                               # Put everything back the way we found it

  return 0


if __name__ == "__main__":
  sys.exit(main())
