package detector

// Pilots and control towers, still on AM.

const val AIRBAND_WIDTH = 6_000.0
const val AM_CARRIER = 0.6  // Even the loudest sound leaves two thirds of the power in the carrier
const val AM_SOUND = 0.2    // Below this it is a bare carrier, or too weak to tell

class Airband(override val group: String, private val channels: List<Channel>) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val spectrum = spectrumOf(capture.wave, 4096)
    return activeChannels(spectrum, capture, channels, AIRBAND_WIDTH).mapNotNull { sightingOn(it, capture) }
  }

  private fun sightingOn(channel: Channel, capture: Capture): Sighting? {
    val wide = channel(capture.wave, capture.offsetOf(channel.hz), 2 * AIRBAND_WIDTH, NARROW_SHRINK)
    if (carrierShare(wide, AIRBAND_WIDTH) < AM_CARRIER) return null
    val wave = smooth(wide, lowPass(AIRBAND_WIDTH / 2, wide.rate, 129))
    if (swingOf(wave) < AM_SOUND) return null
    val sighting = Sighting(channel.name, channel.name, "AM", capture.level(loudestPower(wave)))
    sighting.station = Station(channel.hz, Sound.AM)
    return sighting
  }
}

// Channels 8.33 kHz apart go by names that end in 5, 10 or 15 thousandths, and 25 kHz ones by their frequency.
fun airbandChannels(): List<Channel> {
  val channels = ArrayList<Channel>()
  for (third in 0 until 760 * 3) {
    val hz = 118_000_000 + Math.round(third * 25_000 / 3.0).toInt()
    val name = 118_000 + third / 3 * 25 + third % 3 * 5
    channels.add(Channel(hz, "%d.%03d".format(name / 1000, name % 1000)))
  }
  return channels
}
