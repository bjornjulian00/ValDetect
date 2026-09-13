#!/usr/bin/env python3
"""
Hop test - find a way to make this card actually change channel.

Some drivers accept a channel change, write it into the kernel's records, and
never retune the radio. The kernel then reports the channel you asked for while
the hardware sits where its last connection left it. That looks exactly like a
working program that hears nothing.

Asking while the interface is down does not work at all, so this tries the three
sequences that are left, and lets the frame counts say which one the driver
wants. If none of them find frames away from one channel, this card cannot hop
in monitor mode and no amount of software will make it.

Usage:  sudo ./hoptest.py wlo1
"""

import os
import sys

import detector

from scapy.config import conf
from scapy.layers.dot11 import Dot11
from scapy.sendrecv import sniff


LISTEN_SECONDS = 1.0              # How long to listen on each channel before judging it
TEST_CHANNELS = [1, 6, 11, 36, 44, 48]   # A spread of channels, enough to show the pattern
OUR_MONITOR = "mon0"              # The name we give a monitor interface we make ourselves


# ---- Counting ------------------------------------------------------------

frameCount = 0              # How many frames arrived while testing one channel
senders = []                # The different devices heard while testing one channel


def handleFrame(frame):
  global frameCount                               # Counting every frame that reaches us
  frameCount = frameCount + 1                     # Count it before we look at it at all
  if not frame.haslayer(Dot11): return            # Is not a wifi frame?
  if frame.addr2 is None: return                  # Has no transmitter address?
  if frame.addr2 in senders: return               # Have we already counted this device?
  senders.append(frame.addr2)                     # Note a device we had not heard before


def startCounting():
  global frameCount                               # Both counters start again for each channel
  frameCount = 0                                  # No frames heard on this channel yet
  del senders[:]                                  # No devices heard on this channel yet


# ---- The three ways to ask -----------------------------------------------

def tuneTheCard(interface, frequency, way):
  if way == "ask":                                          # Simply ask, the way we do now
    detector.tuneTo(interface, frequency)
  if way == "bounce":                                       # Ask, then make the firmware reload
    detector.tuneTo(interface, frequency)                   # The records now hold the new channel
    detector.runCommand(["ip", "link", "set", interface, "down"])   # Make the radio let go
    detector.runCommand(["ip", "link", "set", interface, "up"])     # Coming up reloads the records
  if way == "ownvif":                                       # Ask on an interface we made ourselves
    detector.tuneTo(interface, frequency)


# ---- Testing one channel -------------------------------------------------

def testChannel(interface, channel, way):
  startCounting()                                 # Forget whatever the last channel did
  asked = channel["freq"]                         # Where we want the radio to go
  tuneTheCard(interface, asked, way)              # Ask for it, however we are asking this time

  actually = detector.readTunedFrequency(interface)   # What the kernel believes, which may be wrong
  sniffSocket = conf.L2listen(iface=interface)        # A fresh socket, in case the link bounced
  sniff(opened_socket=sniffSocket, prn=handleFrame, timeout=LISTEN_SECONDS, store=0)
  sniffSocket.close()                                 # Done with it, the next channel gets its own

  print("%4d  %8d  %8d  %7d  %8d" % (channel["number"], asked, actually,
                                     frameCount, len(senders)))


def testEveryChannel(interface, channels, way):
  print("  CH     ASKED   ACTUALLY    FRAMES   DEVICES")
  for channel in channels:                        # Work through the short list one at a time
    testChannel(interface, channel, way)          # Ask for it, listen, print what happened


# ---- An interface of our own ---------------------------------------------

def addOurMonitor(interface):
  detector.runCommand(["ip", "link", "set", interface, "down"])   # Get the old one out of the way
  detector.runCommand(["iw", "dev", interface, "interface", "add", OUR_MONITOR, "type", "monitor"])
  detector.runCommand(["ip", "link", "set", OUR_MONITOR, "up"])   # Bring ours up to listen
  return os.path.isdir("/sys/class/net/" + OUR_MONITOR)           # Did it actually appear?


def removeOurMonitor(interface):
  detector.runCommand(["iw", "dev", OUR_MONITOR, "del"])          # Take our interface away again
  detector.runCommand(["ip", "link", "set", interface, "up"])     # Put the real one back up


# ---- Main ----------------------------------------------------------------

def pickChannels(channels):
  picked = []                                     # The few channels we are going to test
  for channel in channels:                        # Look through everything the card has
    if channel["number"] in TEST_CHANNELS:        # Is this one on our short list?
      picked.append(channel)                      # Keep it
  return picked                                   # Hand back the short list


def main():
  if len(sys.argv) != 2:                                # Did the user forget the interface name?
    print("Usage: sudo %s <interface>" % sys.argv[0])
    return 1

  interface = sys.argv[1]                               # The wifi interface to test
  if not detector.checksPassed(interface): return 1     # Stop here if anything is not ready

  try:
    if not detector.borrowCard(interface):              # Take the card the way the detector does
      detector.printMonitorHelp(interface)
      return 1

    channels = pickChannels(detector.readChannelList(interface))
    if len(channels) == 0:                              # Did the card have none of our test channels?
      print("This card has none of the channels this test knows about.")
      return 1

    print("")
    print("WAY ONE: ask while the interface is up. This is what the detector does.")
    testEveryChannel(interface, channels, "ask")

    print("")
    print("WAY TWO: ask while up, then take the interface down and back up.")
    testEveryChannel(interface, channels, "bounce")

    print("")
    print("WAY THREE: put the card's own interface down and use one we made.")
    if addOurMonitor(interface):                        # Could we make a second interface?
      testEveryChannel(OUR_MONITOR, channels, "ownvif")
      removeOurMonitor(interface)
    else:
      print("This card would not let us make a monitor interface of our own.")

    print("")
    print("Whichever table found frames on more than one channel is the way to go.")
    print("If none of them did, this card cannot hop channels in monitor mode.")
  except KeyboardInterrupt:
    pass                                                # Control-C is a normal way to stop
  finally:
    detector.returnCard(interface)                      # Put everything back the way we found it

  return 0


if __name__ == "__main__":
  sys.exit(main())
