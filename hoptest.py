#!/usr/bin/env python3
"""
Hop test - find out what is really happening when the detector shows devices
on only one channel.

For every channel the card has, this asks the card to tune there, reads back
where it actually went, listens for a second, and prints what arrived. It uses
the same functions the detector uses, so whatever it shows is what the detector
is working from.

There is no curses here, so warnings from the capture library are visible.

Usage:  sudo ./hoptest.py wlo1
"""

import sys

import detector

from scapy.config import conf
from scapy.layers.dot11 import Dot11
from scapy.sendrecv import sniff


LISTEN_SECONDS = 1.0        # Longer than the detector uses, to give every channel a fair go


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


# ---- Testing one channel -------------------------------------------------

def testChannel(interface, channel, sniffSocket):
  startCounting()                                                 # Forget the previous channel
  asked = channel["freq"]                                         # Where we want the card to go
  tuned = detector.tuneTo(interface, asked)                       # Ask it to go there
  actually = detector.readTunedFrequency(interface)               # Find out where it really is

  note = ""                                                       # Nothing worth saying yet
  if not tuned: note = "<-- the card refused this one"            # It would not take the request
  if tuned and actually != asked: note = "<-- IT DID NOT MOVE"    # It agreed and stayed put

  if tuned and actually == asked:                                 # Only listen if we got there
    sniff(opened_socket=sniffSocket, prn=handleFrame, timeout=LISTEN_SECONDS, store=0)

  print("%4d  %8d  %8d  %7d  %8d   %s" % (channel["number"], asked, actually,
                                          frameCount, len(senders), note))


# ---- Main ----------------------------------------------------------------

def main():
  if len(sys.argv) != 2:                                # Did the user forget the interface name?
    print("Usage: sudo %s <interface>" % sys.argv[0])
    return 1

  interface = sys.argv[1]                               # The wifi interface to test
  if not detector.checksPassed(interface): return 1     # Stop here if anything is not ready

  try:
    if not detector.borrowCard(interface):              # Take the card the same way as the detector
      detector.printMonitorHelp(interface)
      return 1

    channels = detector.readChannelList(interface)      # Every channel this card says it has
    print("The card says it has %d channels. Testing every one of them." % len(channels))
    print("")
    print("  CH     ASKED   ACTUALLY    FRAMES   DEVICES")
    sniffSocket = conf.L2listen(iface=interface)        # One socket, exactly like the detector
    for channel in channels:                            # Work through them one at a time
      testChannel(interface, channel, sniffSocket)      # Tune, check, listen, print a line
  except KeyboardInterrupt:
    pass                                                # Control-C is a normal way to stop
  finally:
    detector.returnCard(interface)                      # Put everything back the way we found it

  return 0


if __name__ == "__main__":
  sys.exit(main())
