#!/usr/bin/env python3
"""
Device Detector - see the wireless devices around you.

Listens to wifi frames on a monitor mode interface and lists every device it
hears, with the maker of each device looked up from its MAC address.

The radio never transmits. This program only ever listens to what is already
in the air around you.

It does put your wifi card into monitor mode when it starts, and puts it back
the way it found it when you quit.

Usage:  sudo ./detector.py wlan0
"""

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
NO_SIGNAL = -100            # Stands in for a driver that does not report signal strength


# ---- Shared state --------------------------------------------------------

devices = {}                # Every device we can hear, keyed by its MAC address
currentChannel = 0          # The channel we are listening on right now
forgetSeconds = 60          # How long a silent device stays, worked out from the lap time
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
  systemFile = open(path)                         # Open the file the kernel keeps for us
  contents = systemFile.read().strip()            # Read what is in it
  systemFile.close()                              # Close it again
  return contents                                 # Hand back the contents


# ---- Identity ------------------------------------------------------------

def isRandomMac(mac):
  firstByte = int(mac[0:2], 16)                   # Take the first byte of the MAC
  if firstByte & 0x02: return True                # The locally administered bit means randomized
  return False                                    # A real address burned in by a real maker


def lookupVendor(mac):
  if isRandomMac(mac): return "(randomized)"      # A randomized MAC hides who made the device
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
  device["channel"] = 0                           # The channel we last heard it on
  device["signal"] = NO_SIGNAL                    # How strong it last sounded
  device["lastSeen"] = 0.0                        # When we last heard it
  return device                                   # Hand back the finished record


def rememberDevice(mac, signal):
  if mac not in devices:                          # Have we never heard this one before?
    devices[mac] = newDevice(mac)                 # Make a fresh record for it
  device = devices[mac]                           # Grab the record we are updating
  device["channel"] = currentChannel              # Save the channel we heard it on
  if signal != NO_SIGNAL:                         # Did this frame come with a signal level?
    device["signal"] = signal                     # Save how strong it was
  device["lastSeen"] = time.time()                # Save when we heard it
  return device                                   # Hand the record back to the caller


def rememberAccessPoint(mac, ssid, signal):
  device = rememberDevice(mac, signal)            # Update the things every device has
  device["type"] = "AP"                           # A beacon proves this is an access point
  if ssid != "":                                  # Did this frame carry a network name?
    device["ssid"] = ssid                         # Save the network name


def rememberClient(mac, signal):
  device = rememberDevice(mac, signal)            # Update the things every device has
  if device["type"] == "AP": return               # Access points send ordinary frames too
  device["type"] = "CLIENT"                       # Anything else is a client device


def forgetSilentDevices():
  now = time.time()                               # Read the clock once
  for mac in list(devices.keys()):                # Walk a copy so we can delete while looping
    silentFor = now - devices[mac]["lastSeen"]    # How long since we last heard this one?
    if silentFor > forgetSeconds:                 # Has it been quiet for too long?
      del devices[mac]                            # Forget it, it has left the area


def signalOf(device):
  return device["signal"]                         # Sorting helper, reads the one field we sort on


def sortedDevices():
  everyDevice = list(devices.values())            # Take every device we know about
  everyDevice.sort(key=signalOf, reverse=True)    # Put the strongest signals at the top
  return everyDevice                              # Hand back the sorted list


# ---- Sniffer -------------------------------------------------------------

def readSignal(frame):
  if not frame.haslayer(RadioTap): return NO_SIGNAL   # Has no radiotap header?
  signal = frame.dBm_AntSignal                        # The signal level the driver measured
  if signal is None: return NO_SIGNAL                 # Did the driver not report one?
  return signal                                       # Signal level in dBm, always negative


def isAccessPoint(frame):
  if frame.type != 0: return False                # Is not a management frame?
  if frame.subtype == 8: return True              # Beacon, only access points send these
  if frame.subtype == 5: return True              # Probe response, only access points send these
  return False                                    # Anything else came from a client device


def readSsid(frame):
  if not frame.haslayer(Dot11Elt): return ""      # Frame carries no information elements?
  element = frame[Dot11Elt]                       # The first element is the one we want
  if element.ID != 0: return ""                   # Element zero holds the name, others do not
  if element.info == b"": return ""               # Hidden networks send an empty name
  return element.info.decode("utf-8", "replace")  # Turn the raw bytes into readable text


def handleFrame(frame):
  global frameCount                               # A sign of life, so we count every frame
  frameCount = frameCount + 1                     # Count it before we decide whether to ignore it
  if not frame.haslayer(Dot11): return            # Is not a wifi frame?
  if frame.type == 1: return                      # Is a control frame? It has no sender address
  mac = frame.addr2                               # Address two is always the transmitter
  if mac is None: return                          # Has no transmitter address?
  signal = readSignal(frame)                      # Find out how strong the frame was
  if isAccessPoint(frame):                        # Did an access point send this frame?
    rememberAccessPoint(mac, readSsid(frame), signal)
  else:
    rememberClient(mac, signal)                   # Everything else came from a client device


# ---- Monitor mode --------------------------------------------------------

def isMonitorMode(interface):
  number = readSystemFile("/sys/class/net/" + interface + "/type")
  if int(number) == MONITOR_MODE: return True     # 803 means the card is in monitor mode
  return False                                    # Any other number means an ordinary mode


def startMonitorMode(interface):
  runCommand(["nmcli", "device", "disconnect", interface])             # Drop any live connection
  runCommand(["nmcli", "device", "set", interface, "managed", "no"])   # Ask NetworkManager to let go
  runCommand(["ip", "link", "set", interface, "down"])                 # It only changes while down
  runCommand(["iw", "dev", interface, "set", "type", "monitor"])       # Switch it to monitor mode
  runCommand(["ip", "link", "set", interface, "up"])                   # Bring it back up to listen
  return isMonitorMode(interface)                                      # Check it really worked


def stopMonitorMode(interface):
  runCommand(["ip", "link", "set", interface, "down"])                 # It only changes while down
  runCommand(["iw", "dev", interface, "set", "type", "managed"])       # Switch it back to normal
  runCommand(["ip", "link", "set", interface, "up"])                   # Bring it back up
  runCommand(["nmcli", "device", "set", interface, "managed", "yes"])  # Give it to NetworkManager
  runCommand(["nmcli", "device", "connect", interface])                # Undo the earlier disconnect


# ---- Channel hopping -----------------------------------------------------

def readChannelLine(line):
  parts = line.split()                            # Split "* 5180 MHz [36] (23.0 dBm)" into pieces
  if len(parts) < 4: return None                  # Too short to be a frequency line?
  if not parts[3].startswith("["): return None    # Channel number is not where we expect it?
  channel = {}                                    # Start an empty record
  channel["freq"] = int(float(parts[1]))          # The frequency in MHz, which is what we tune to
  channel["number"] = int(parts[3].strip("[]"))   # The channel number, which is what we show you
  return channel                                  # Hand back the finished record


def madeUpChannel(below, frequency):
  channel = {}                                    # Start an empty record
  channel["freq"] = frequency                     # The frequency we will tune to
  channel["number"] = below["number"] + (frequency - below["freq"]) // 5
  return channel                                  # Hand back the finished record


def fillInGaps(channels):
  fine = []                                       # The longer list we are building up
  for i in range(len(channels) - 1):              # For each channel except the last one
    here = channels[i]                            # The channel we are standing on
    after = channels[i + 1]                       # The next one the card told us about
    fine.append(here)                             # Keep the real channel itself
    if after["freq"] - here["freq"] != 20: continue   # Only the 20 MHz gaps get filled in
    frequency = here["freq"] + 5                      # Start one small step above this one
    while frequency < after["freq"]:                  # Until we reach the next real channel
      fine.append(madeUpChannel(here, frequency))     # Add a step the card never mentioned
      frequency = frequency + 5                       # Move up another 5 MHz
  fine.append(channels[-1])                       # Keep the last real channel too
  return fine                                     # Hand back the filled in list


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
  return fillInGaps(channels)                        # Fill the gaps and hand the whole lot back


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


# ---- Display -------------------------------------------------------------

def useTerminalColours():
  try:
    curses.use_default_colors()                   # Draw on the terminal's own background, not black
  except curses.error:
    pass                                          # Some terminals have no colours at all, never mind


def cleanText(text):
  clean = ""                                      # Start with an empty string
  for letter in text:                             # For each letter in the text
    if letter.isprintable():                      # Is it something we can safely draw?
      clean = clean + letter                      # Keep it
  return clean                                    # Hand back only the safe letters


def signalText(signal):
  if signal == NO_SIGNAL: return "   ?"           # The driver never told us how loud it was
  return "%4d %s" % (signal, signalBars(signal))  # The level in dBm, then a little bar


def signalBars(signal):
  if signal > -50: return "####"                  # Very close by
  if signal > -65: return "###"                   # Somewhere nearby
  if signal > -80: return "##"                    # Some distance away
  return "#"                                      # Far away, or behind a wall


def drawLine(screen, row, text):
  height, width = screen.getmaxyx()               # Find out how big the terminal is
  if row >= height: return                        # Is this line below the bottom of the screen?
  screen.addstr(row, 0, text[:width - 1])         # Draw it, cut short so it fits the width


def drawTitle(screen):
  heard = "{:,}".format(frameCount)               # Put commas in the number so it reads easily
  title = "=== Device Detector ===   channel %-3d   %d devices   %s frames" % (
          currentChannel, len(devices), heard)
  drawLine(screen, 0, title)                      # Draw the title on the top line
  drawLine(screen, 1, "[WiFi]")                   # Draw the tab bar underneath it


def drawHeader(screen):
  header = "%-9s %-6s %-24s %-18s %-3s %s" % ("SIGNAL", "TYPE", "VENDOR", "MAC", "CH", "SSID")
  drawLine(screen, 3, header)                     # Draw the column names


def drawDevice(screen, row, device):
  signal = signalText(device["signal"])           # Turn the signal level into something readable
  vendor = cleanText(device["vendor"])[:24]       # Cut the maker name down to its column width
  ssid = cleanText(device["ssid"])[:32]           # Cut the network name down to its column width
  line = "%-9s %-6s %-24s %-18s %-3d %s" % (signal, device["type"], vendor,
                                            device["mac"], device["channel"], ssid)
  drawLine(screen, row, line)                     # Draw the whole row in one go


def drawScreen(screen):
  screen.erase()                                  # Empty the screen
  drawTitle(screen)                               # Add the title and the tab bar
  drawHeader(screen)                              # Add the column names
  row = 4                                         # The first device goes on the fifth line
  for device in sortedDevices():                  # For each device, strongest signal first
    drawDevice(screen, row, device)               # Draw it on its own line
    row = row + 1                                 # Move down ready for the next one
  screen.refresh()                                # Write everything to the terminal


def readKey(screen):
  key = screen.getch()                            # Read a key press, or -1 if there was none
  if key == ord("q"): return "quit"               # The q key means stop the program
  return "none"                                   # Anything else means carry on


# ---- Startup checks ------------------------------------------------------

def isRoot():
  return os.geteuid() == 0                        # Only root can change modes or capture frames


def interfaceExists(interface):
  return os.path.isdir("/sys/class/net/" + interface)   # The kernel makes a folder per interface


def isWifiInterface(interface):
  return os.path.isdir("/sys/class/net/" + interface + "/phy80211")  # Only wifi cards have this


def printMonitorHelp(interface):
  print("Could not put %s into monitor mode. Some cards cannot do it." % interface)
  print("Check whether yours can with:  iw phy | grep -A6 'Supported interface modes'")


def printStuckHelp(interface, frequency):
  print("%s will not change channel. It is stuck on %d MHz." % (interface, frequency))
  print("")
  print("A wifi card has one radio, so it can only be on one channel at a time.")
  print("Something else is still holding it there. Look for another interface")
  print("sharing the same chip, and for wpa_supplicant still running:")
  print("")
  print("    iw dev")
  print("    sudo systemctl stop wpa_supplicant")


def checksPassed(interface):
  if not isRoot():                                        # Are we running as an ordinary user?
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
  useTerminalColours()                                  # Leave the terminal looking how it looks
  sniffSocket = conf.L2listen(iface=interface)          # Open one capture socket for the whole run
  channelIndex = 0                                      # Start at the first channel in the list

  while True:
    channel = channels[channelIndex]                    # Pick the channel to listen on
    channelIndex = (channelIndex + 1) % len(channels)   # Step to the next one for next time
    tuneTo(interface, channel["freq"])                  # Tune the card, this one is known to work
    currentChannel = channel["number"]                  # Remember it so frames get tagged right
    sniff(opened_socket=sniffSocket, prn=handleFrame,   # Listen for one dwell period
          timeout=DWELL_SECONDS, store=0)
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

  weChangedTheMode = False                              # Remember if we have anything to undo later
  if not isMonitorMode(interface):                      # Is the card still in its ordinary mode?
    print("Putting %s into monitor mode..." % interface)
    if not startMonitorMode(interface):                 # Did the switch not work?
      printMonitorHelp(interface)
      return 1
    weChangedTheMode = True                             # We must put it back when we are done

  try:
    wanted = readChannelList(interface)                 # Every channel we would like to walk
    if len(wanted) == 0:                                # Did the driver name no channels at all?
      print("The driver reported no usable channels for %s." % interface)
      return 1
    print("Trying %d channels to see which ones the card takes..." % len(wanted))
    channels = findTunableChannels(interface, wanted)   # Keep only the ones it really tunes to
    if len(channels) < 2:                               # Would it not move off one channel?
      printStuckHelp(interface, readTunedFrequency(interface))
      return 1
    sweepSeconds = len(channels) * DWELL_SECONDS        # How long one lap of the band takes
    forgetSeconds = sweepSeconds * FORGET_SWEEPS        # Give a device a few laps to turn up
    print("Listening on %d of %d channels, %d seconds a lap." % (
          len(channels), len(wanted), sweepSeconds))
    curses.wrapper(run, interface, channels)            # Hand the terminal over to the display
  except KeyboardInterrupt:
    pass                                                # Control-C is a normal way to stop
  finally:
    if weChangedTheMode:                                # Did we change the card when we started?
      print("Putting %s back to normal..." % interface)
      stopMonitorMode(interface)                        # Put it back the way we found it

  return 0


if __name__ == "__main__":
  sys.exit(main())
