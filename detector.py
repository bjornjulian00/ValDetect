#!/usr/bin/env python3
"""
Device Detector - see the wireless devices around you.

Listens to wifi frames on a monitor mode interface and lists every device it
hears, with the maker of each device looked up from its MAC address.

This program is completely passive. It only ever listens. It never transmits,
and it never changes your network settings.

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

CHANNELS = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13,    # The 2.4GHz channels
            36, 40, 44, 48,                               # The low 5GHz channels
            149, 153, 157, 161, 165]                      # The high 5GHz channels

DWELL_SECONDS = 0.25        # How long we listen on each channel before moving on
FORGET_SECONDS = 60         # How long a silent device stays in the list
MONITOR_MODE = 803          # The number the kernel uses for a monitor mode interface
NO_SIGNAL = -100            # Stands in for a driver that does not report signal strength


# ---- Shared state --------------------------------------------------------

devices = {}                # Every device we can hear, keyed by its MAC address
currentChannel = 0          # The channel we are listening on right now
frameCount = 0              # How many frames we have heard since the program started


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
    if silentFor > FORGET_SECONDS:                # Has it been quiet for too long?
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


# ---- Channel hopping -----------------------------------------------------

def setChannel(interface, channel):
  command = ["iw", "dev", interface, "set", "channel", str(channel)]
  result = subprocess.run(command, capture_output=True)   # Ask the card to tune to this channel
  if result.returncode != 0: return False                 # The card cannot use this channel
  return True                                             # The card is now listening there


def findWorkingChannels(interface):
  working = []                                    # Start with an empty list
  for channel in CHANNELS:                        # For each channel we would like to use
    if setChannel(interface, channel):            # Can this card actually tune to it?
      working.append(channel)                     # Keep it
  return working                                  # Hand back only the channels that work


# ---- Display -------------------------------------------------------------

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


def drawTitle(screen, channel):
  heard = "{:,}".format(frameCount)               # Put commas in the number so it reads easily
  title = "=== Device Detector ===   channel %-3d   %d devices   %s frames" % (
          channel, len(devices), heard)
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


def drawScreen(screen, channel):
  screen.erase()                                  # Empty the screen
  drawTitle(screen, channel)                      # Add the title and the tab bar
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
  if os.geteuid() == 0: return True               # User id zero is root
  return False                                    # Anyone else cannot open a capture socket


def interfaceExists(interface):
  return os.path.isdir("/sys/class/net/" + interface)   # The kernel makes a folder per interface


def isMonitorMode(interface):
  path = "/sys/class/net/" + interface + "/type"  # The kernel writes the mode number in here
  typeFile = open(path)                           # Open that file
  number = typeFile.read().strip()                # Read the number out of it
  typeFile.close()                                # Close it again
  if int(number) == MONITOR_MODE: return True     # 803 means the card is in monitor mode
  return False                                    # Any other number means a normal mode


def printMonitorHelp(interface):
  print("Interface %s is not in monitor mode." % interface)
  print("")
  print("Put it into monitor mode with these commands, then run this again:")
  print("")
  print("    sudo airmon-ng check kill")
  print("    sudo ip link set %s down" % interface)
  print("    sudo iw dev %s set type monitor" % interface)
  print("    sudo ip link set %s up" % interface)
  print("")
  print("The first command stops NetworkManager, which fights monitor mode.")
  print("This program will not change your settings for you, on purpose.")


def checksPassed(interface):
  if not isRoot():                                          # Are we running as an ordinary user?
    print("Capturing wifi frames needs root.")
    print("Try again with: sudo %s %s" % (sys.argv[0], interface))
    return False
  if not interfaceExists(interface):                        # Is there no such interface?
    print("This machine has no interface called %s." % interface)
    print("List the ones you do have with: ip link")
    return False
  if not isMonitorMode(interface):                          # Is it in the wrong mode?
    printMonitorHelp(interface)
    return False
  return True                                               # Everything we need is ready


# ---- Main loop -----------------------------------------------------------

def run(screen, interface, channels):
  global currentChannel                                 # The frame handler reads this

  curses.curs_set(0)                                    # Hide the blinking cursor
  screen.nodelay(True)                                  # Do not sit waiting for key presses
  sniffSocket = conf.L2listen(iface=interface)          # Open one capture socket for the whole run
  channelIndex = 0                                      # Start at the first channel in the list

  while True:
    currentChannel = channels[channelIndex]             # Pick the channel to listen on
    channelIndex = (channelIndex + 1) % len(channels)   # Step to the next one for next time
    setChannel(interface, currentChannel)               # Tune the card to it
    sniff(opened_socket=sniffSocket, prn=handleFrame,   # Listen for one dwell period
          timeout=DWELL_SECONDS, store=0)
    forgetSilentDevices()                               # Drop devices we have not heard lately
    drawScreen(screen, currentChannel)                  # Redraw the whole table
    if readKey(screen) == "quit": return                # Stop if the user pressed q


def main():
  if len(sys.argv) != 2:                                # Did the user forget the interface name?
    print("Usage: sudo %s <interface>" % sys.argv[0])
    print("Example: sudo %s wlan0" % sys.argv[0])
    return 1

  interface = sys.argv[1]                               # The monitor mode interface to listen on
  if not checksPassed(interface): return 1              # Stop here if anything is not ready

  print("Checking which channels this card supports...")
  channels = findWorkingChannels(interface)             # Try every channel once, keep the good ones
  if len(channels) == 0:                                # Could the card not tune to any of them?
    print("This card would not tune to any of the channels we know about.")
    return 1

  curses.wrapper(run, interface, channels)              # Hand the terminal over to the display
  return 0


if __name__ == "__main__":
  sys.exit(main())
