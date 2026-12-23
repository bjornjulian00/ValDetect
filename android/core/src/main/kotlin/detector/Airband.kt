package detector

import kotlin.math.sqrt

// Pilots and control towers, still on AM.

const val AIRBAND_WIDTH = 6_000.0

class Airband(override val group: String, private val channels: List<Channel>) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val spectrum = spectrumOf(capture.wave, 4096)
    return activeChannels(spectrum, capture, channels, AIRBAND_WIDTH).map { sightingOn(it, capture) }
  }

  private fun sightingOn(channel: Channel, capture: Capture): Sighting {
    val wave = smooth(channel(capture.wave, capture.offsetOf(channel.hz), 2 * AIRBAND_WIDTH, NARROW_SHRINK),
      lowPass(AIRBAND_WIDTH / 2, 48_000.0, 129))
    val sighting = Sighting(channel.name, channel.name, "AM", capture.level(loudestPower(wave)))
    sighting.facts["Signal"] = if (depthOf(wave) > 0.15) "Voice" else "Carrier, nobody talking"
    sighting.station = Station(channel.hz, Sound.AM)
    return sighting
  }

  // How much the strength swings around its average, which is what carries the sound.
  private fun depthOf(wave: Wave): Double {
    val strength = strengthOf(wave)
    val average = strength.average()
    var squares = 0.0
    for (value in strength) squares = squares + (value - average) * (value - average)
    return sqrt(squares / strength.size) / average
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
