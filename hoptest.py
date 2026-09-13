#!/usr/bin/env python3
"""
Hop test - find out what is really happening when the detector only ever hears
one channel.

Some drivers accept a channel change while the interface is up, write it into
the kernel's records, and never actually retune the radio. The kernel then
reports the channel you asked for while the hardware sits where it was. That
looks exactly like a working program that hears nothing.

So this tests each channel twice. Once by asking while the interface is up, and
once by taking the interface down, asking, and bringing it back up. If the
second table finds frames where the first found none, the driver needs the
interface bounced around every channel change.

Usage:  sudo ./hoptest.py wlo1
"""

import sys

import detector

from scapy.config import conf
from scapy.layers.dot11 import Dot11
from scapy.sendrecv import sniff


LISTEN_SECONDS = 1.0              # How long to listen on each channel before judging it
TEST_CHANNELS = [1, 6, 11, 36, 44, 48]   # A spread of channels, enough to show the pattern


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

def tuneWhileUp(interface, frequency):
  detector.tuneTo(interface, frequency)           # Just ask, the way the detector does now


def tuneWithBounce(interface, frequency):
  detector.runCommand(["ip", "link", "set", interface, "down"])   # Take the interface down first
  detector.tuneTo(interface, frequency)                           # Ask for the new channel
  detector.runCommand(["ip", "link", "set", interface, "up"])     # Bring it back up to listen


def testChannel(interface, channel, bounce):
  startCounting()                                 # Forget whatever the last channel did
  asked = channel["freq"]                         # Where we want the radio to go

  if bounce:                                      # Are we testing the down and up way?
    tuneWithBounce(interface, asked)              # Take it down, ask, bring it up
  else:
    tuneWhileUp(interface, asked)                 # Just ask while it is running

  actually = detector.readTunedFrequency(interface)   # What the kernel believes, which may be wrong
  sniffSocket = conf.L2listen(iface=interface)        # A fresh socket, in case the link bounced
  sniff(opened_socket=sniffSocket, prn=handleFrame, timeout=LISTEN_SECONDS, store=0)
  sniffSocket.close()                                 # Done with it, the next channel gets its own

  print("%4d  %8d  %8d  %7d  %8d" % (channel["number"], asked, actually,
                                     frameCount, len(senders)))


def testEveryChannel(interface, channels, bounce):
  print("  CH     ASKED   ACTUALLY    FRAMES   DEVICES")
  for channel in channels:                        # Work through the short list one at a time
    testChannel(interface, channel, bounce)       # Tune it the way we are testing, then listen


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
    if not detector.borrowCard(interface):              # Take the card the same way the detector does
      detector.printMonitorHelp(interface)
      return 1

    channels = pickChannels(detector.readChannelList(interface))
    if len(channels) == 0:                              # Did the card have none of our test channels?
      print("This card has none of the channels this test knows about.")
      return 1

    print("")
    print("FIRST WAY: ask for the channel while the interface is up.")
    testEveryChannel(interface, channels, False)

    print("")
    print("SECOND WAY: take the interface down, ask, bring it back up.")
    testEveryChannel(interface, channels, True)

    print("")
    print("If the second table found frames where the first found none, the")
    print("driver will not retune while the interface is up.")
  except KeyboardInterrupt:
    pass                                                # Control-C is a normal way to stop
  finally:
    detector.returnCard(interface)                      # Put everything back the way we found it

  return 0


if __name__ == "__main__":
  sys.exit(main())
