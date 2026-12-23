package detector

import kotlin.math.abs

// Z-Wave locks, sockets and sensors (ITU-T G.9959, rates R2 and R3). Every message names its home and its sender.

const val HOME_START = "01010101010101010101010111110000"
const val HOME_SHRINK = 5  // Leaves 400,000 samples a second

class HomeRate(val hz: Int, val bits: Double, val width: Double, val hasLongCheck: Boolean)

val HOME_RATES = listOf(HomeRate(868_400_000, 40_000.0, 110_000.0, false), HomeRate(869_850_000, 100_000.0, 180_000.0, true))

class SmartHome(override val group: String) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    return HOME_RATES.flatMap { detectAt(it, capture) }.distinctBy { it.key }
  }

  private fun detectAt(rate: HomeRate, capture: Capture): List<Sighting> {
    val wave = channel(capture.wave, capture.offsetOf(rate.hz), rate.width, HOME_SHRINK)
    val spacing = wave.rate / rate.bits
    val sound = smooth(frequencyOf(wave), FloatArray(spacing.toInt()) { 1f / spacing.toInt() })
    val found = ArrayList<Sighting>()
    var start = 0
    while (start < sound.size - HOME_START.length * spacing) {
      val alike = likeness(sound, start, spacing, HOME_START)
      val message = if (abs(alike) > METER_SURE) readMessage(sound, start, spacing, alike < 0, rate.hasLongCheck) else null
      if (message == null) {
        start = start + 1
        continue
      }
      val part = Wave(wave.i.copyOfRange(start, start + 100), wave.q.copyOfRange(start, start + 100), wave.rate)
      found.add(sightingFrom(message, rate, capture.level(loudestPower(part))))
      start = start + (HOME_START.length * spacing).toInt()
    }
    return found
  }

  private fun readMessage(sound: FloatArray, start: Int, spacing: Double, upsideDown: Boolean, longCheck: Boolean): IntArray? {
    val length = readBytes(sound, start, spacing, upsideDown, 8)?.last() ?: return null
    if (length !in 10..170) return null
    val message = readBytes(sound, start, spacing, upsideDown, length) ?: return null
    if (longCheck) {
      val bits = message.flatMap { bitsOf(it.toLong(), 8).toList() }.toIntArray()
      return message.takeIf { remainder(bits, 0, bits.size, 0x1021, 16, 0x1d0f) == 0 }
    }
    return message.takeIf { it.fold(0xff) { sum, byte -> sum xor byte } == 0 }
  }

  private fun readBytes(sound: FloatArray, start: Int, spacing: Double, upsideDown: Boolean, count: Int): IntArray? {
    val bits = bitsAfter(sound, start, spacing, HOME_START, 8 * count) ?: return null
    return IntArray(count) { numberFrom(bits, 8 * it, 8) xor if (upsideDown) 0xff else 0 }
  }

  private fun sightingFrom(message: IntArray, rate: HomeRate, level: Int): Sighting {
    val home = message.take(4).joinToString("") { "%02X".format(it) }
    val sighting = Sighting(home + message[4], "Z-Wave device ${message[4]}", "Home $home", level)
    sighting.facts["Talking to"] = when (val to = message[if (rate.hasLongCheck) 9 else 8]) {
      0xff -> "Everyone"
      else -> "Device $to"
    }
    sighting.facts["Frequency"] = megahertz(rate.hz)
    return sighting
  }
}
