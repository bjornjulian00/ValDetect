package detector

import kotlin.math.atan2
import kotlin.math.PI
import kotlin.math.sqrt

// Aircraft announce who and where they are on 1090 MHz (ADS-B). ICAO Doc 9871.

const val ADSB_RATE = 2_000_000
const val ADSB_START = 16  // Samples in the opening pulses, before the first bit
const val ADSB_BITS = 112
const val LETTERS = "?ABCDEFGHIJKLMNOPQRSTUVWXYZ????? ???????????????0123456789??????"

class Aircraft(override val group: String) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val strength = strengthOf(capture.wave)
    val found = LinkedHashMap<String, Sighting>()
    var start = 0
    while (start < strength.size - ADSB_START - 2 * ADSB_BITS) {
      val bits = if (isOpening(strength, start)) readBits(strength, start + ADSB_START) else null
      if (bits == null) {
        start = start + 1
        continue
      }
      val address = "%06X".format(numberFrom(bits, 8, 24))
      val pulses = floatArrayOf(strength[start], strength[start + 2], strength[start + 7], strength[start + 9])
      val level = capture.level(pulses.average() * pulses.average())
      val before = found[address]
      val facts = (before?.facts ?: emptyMap()) + decode(bits)
      val sighting = Sighting(address, facts["Flight"] ?: address, "Address $address", level)
      sighting.facts.putAll(facts)
      found[address] = sighting
      start = start + ADSB_START + 2 * ADSB_BITS
    }
    return found.values.toList()
  }

  // Four pulses with set gaps between them.
  private fun isOpening(s: FloatArray, n: Int): Boolean {
    if (s[n] <= s[n + 1] || s[n + 2] <= s[n + 1] || s[n + 2] <= s[n + 3]) return false
    if (s[n + 7] <= s[n + 6] || s[n + 7] <= s[n + 8] || s[n + 9] <= s[n + 8] || s[n + 9] <= s[n + 10]) return false
    val quiet = (s[n] + s[n + 2] + s[n + 7] + s[n + 9]) / 6
    for (gap in intArrayOf(4, 5, 11, 12, 13, 14)) if (s[n + gap] > quiet) return false
    return true
  }

  private fun readBits(strength: FloatArray, start: Int): IntArray? {
    val bits = IntArray(ADSB_BITS) { if (strength[start + 2 * it] > strength[start + 2 * it + 1]) 1 else 0 }
    if (numberFrom(bits, 0, 5) !in 17..18) return null
    if (remainder(bits, 0, 88, 0xfff409, 24, 0) != numberFrom(bits, 88, 24)) return null
    return bits
  }

  private fun decode(bits: IntArray): Map<String, String> {
    val type = numberFrom(bits, 32, 5)
    if (type in 1..4) return flight(bits)
    if (type in 9..18) return altitude(bits)
    if (type == 19) return speed(bits)
    if (type in 5..8) return mapOf("Altitude" to "On the ground")
    return emptyMap()
  }

  private fun flight(bits: IntArray): Map<String, String> {
    val name = (0 until 8).map { LETTERS[numberFrom(bits, 40 + 6 * it, 6)] }.joinToString("").trim()
    if (name == "") return emptyMap()
    return mapOf("Flight" to name)
  }

  private fun altitude(bits: IntArray): Map<String, String> {
    if (bits[47] == 0) return emptyMap()  // An older code, only used above 50,000 feet
    val steps = numberFrom(bits, 40, 7) * 16 + numberFrom(bits, 48, 4)
    val feet = steps * 25 - 1000
    return mapOf("Altitude" to "$feet ft (${Math.round(feet * 0.3048)} m)")
  }

  private fun speed(bits: IntArray): Map<String, String> {
    if (numberFrom(bits, 37, 3) != 1) return emptyMap()  // Speed through the air instead of over the ground
    var east = numberFrom(bits, 46, 10) - 1
    var north = numberFrom(bits, 57, 10) - 1
    if (east < 0 || north < 0) return emptyMap()
    if (bits[45] == 1) east = -east
    if (bits[56] == 1) north = -north
    val knots = sqrt((east * east + north * north).toDouble())
    val heading = (atan2(east.toDouble(), north.toDouble()) * 180 / PI + 360) % 360
    val facts = linkedMapOf("Speed" to "${Math.round(knots)} kt (${Math.round(knots * 1.852)} km/h)", "Heading" to "${Math.round(heading)}°")
    val climb = (numberFrom(bits, 69, 9) - 1) * 64
    if (climb >= 0) facts["Climb"] = (if (bits[68] == 1) "-" else "") + "$climb ft/min"
    return facts
  }
}
