package nl.valdetect

import kotlin.math.*

// What aircraft and ships announce about themselves, so that they do not run into each other.

const val ADSB_RATE = 2_000_000
const val ADSB_START = 16  // Samples in the opening pulses, before the first bit
const val ADSB_BITS = 112
const val ADSB_LETTERS = "?ABCDEFGHIJKLMNOPQRSTUVWXYZ????? ???????????????0123456789??????"

const val AIS_SYMBOL = 5   // Samples in each bit
const val AIS_LETTERS = "@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_ !\"#$%&'()*+,-./0123456789:;<=>?"
val AIS_CHANNELS = listOf(161_975_000, 162_025_000)

val SHIP_STATUS = listOf("Under way", "At anchor", "Not under command", "Restricted", "Constrained by draught", "Moored", "Aground",
  "Fishing", "Sailing")
val SHIP_KINDS = mapOf(2 to "Wing in ground", 4 to "High speed craft", 6 to "Passenger", 7 to "Cargo", 8 to "Tanker", 9 to "Other")
val SHIP_THIRTIES = listOf("Fishing", "Towing", "Towing", "Dredging", "Diving", "Military", "Sailing", "Pleasure craft")
val SHIP_FIFTIES = listOf("Pilot", "Search and rescue", "Tug", "Port tender", "Anti-pollution", "Police")

// Letters of six bits each.
private fun textFrom(bits: IntArray, start: Int, count: Int, letters: String): String {
  return (0 until count).map { letters[numberFrom(bits, start + 6 * it, 6)] }.joinToString("").substringBefore("@").trim()
}

// ADS-B on 1090 MHz, ICAO Doc 9871.
class Aircraft(override val group: String) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val strength = strengthOf(capture.wave)
    val length = ADSB_START + 2 * ADSB_BITS
    return messagesIn(strength.size - length, length) { start ->
      val bits = if (isOpening(strength, start)) readBits(strength, start + ADSB_START) else null
      bits?.let { sightingFrom(it, capture.level(listOf(0, 2, 7, 9).map { pulse -> strength[start + pulse] }.average().pow(2))) }
    }
  }

  // Four pulses with set gaps between them.
  private fun isOpening(s: FloatArray, n: Int): Boolean {
    if (s[n] <= s[n + 1] || s[n + 2] <= s[n + 1] || s[n + 2] <= s[n + 3]) return false
    if (s[n + 7] <= s[n + 6] || s[n + 7] <= s[n + 8] || s[n + 9] <= s[n + 8] || s[n + 9] <= s[n + 10]) return false
    val quiet = (s[n] + s[n + 2] + s[n + 7] + s[n + 9]) / 6
    return s[n + 4] <= quiet && s[n + 5] <= quiet && (11..14).all { s[n + it] <= quiet }
  }

  private fun readBits(strength: FloatArray, start: Int): IntArray? {
    val bits = IntArray(ADSB_BITS) { if (strength[start + 2 * it] > strength[start + 2 * it + 1]) 1 else 0 }
    if (numberFrom(bits, 0, 5) !in 17..18) return null
    return bits.takeIf { remainder(it, 0, 88, 0xfff409, 24, 0) == numberFrom(it, 88, 24) }
  }

  private fun sightingFrom(bits: IntArray, level: Int): Sighting {
    val address = "%06X".format(numberFrom(bits, 8, 24))
    val facts = when (numberFrom(bits, 32, 5)) {
      in 1..4 -> mapOf("Flight" to textFrom(bits, 40, 8, ADSB_LETTERS)).filterValues { it != "" }
      in 5..8 -> mapOf("Altitude" to "On the ground")
      in 9..18 -> altitude(bits)
      19 -> speed(bits)
      else -> emptyMap()
    }
    return Sighting(address, facts["Flight"] ?: address, "ICAO $address", level, facts)
  }

  private fun altitude(bits: IntArray): Map<String, String> {
    if (bits[47] == 0) return emptyMap()  // An older code, only used above 50,000 feet
    val feet = (numberFrom(bits, 40, 7) * 16 + numberFrom(bits, 48, 4)) * 25 - 1000
    return mapOf("Altitude" to "$feet ft (${(feet * 0.3048).roundToInt()} m)")
  }

  private fun speed(bits: IntArray): Map<String, String> {
    if (numberFrom(bits, 37, 3) != 1) return emptyMap()  // Speed through the air instead of over the ground
    val east = (numberFrom(bits, 46, 10) - 1) * if (bits[45] == 1) -1.0 else 1.0
    val north = (numberFrom(bits, 57, 10) - 1) * if (bits[56] == 1) -1.0 else 1.0
    val climb = (numberFrom(bits, 69, 9) - 1) * if (bits[68] == 1) -64 else 64
    if (numberFrom(bits, 46, 10) == 0 || numberFrom(bits, 57, 10) == 0) return emptyMap()
    val knots = hypot(east, north)
    val facts = mapOf("Speed" to "${knots.roundToInt()} kt (${(knots * 1.852).roundToInt()} km/h)",
      "Heading" to "${((atan2(east, north) * 180 / PI + 360) % 360).roundToInt()}°")
    return if (numberFrom(bits, 69, 9) == 0) facts else facts + ("Climb" to "$climb ft/min")
  }
}

// AIS on two marine channels, ITU-R M.1371.
class Ships(override val group: String) : Detector {
  private class Message(val start: Int, val bits: IntArray)

  override fun detect(capture: Capture): List<Sighting> {
    return AIS_CHANNELS.flatMap { sightingsOn(it, capture) }.distinctBy { it.key + it.facts }
  }

  private fun sightingsOn(hz: Int, capture: Capture): List<Sighting> {
    val wave = smooth(capture.channel(hz, 25_000.0, NARROW_SHRINK), lowPass(8_000.0, 48_000.0, 33))
    val sound = smooth(frequencyOf(wave), lowPass(5_500.0, 48_000.0, 13))
    return (0 until AIS_SYMBOL).flatMap { phase ->
      messagesIn(IntArray((sound.size - phase) / AIS_SYMBOL) { if (sound[phase + it * AIS_SYMBOL] > 0) 1 else 0 }).map {
        val from = phase + it.start * AIS_SYMBOL
        sightingFrom(it.bits, hz, capture.level(loudestPower(wave.part(from, minOf(from + 800, wave.size)))))
      }
    }
  }

  // Messages sit between two flags of 01111110. A bit is a one when the level stayed the same.
  private fun messagesIn(levels: IntArray): List<Message> {
    val found = ArrayList<Message>()
    val bits = ArrayList<Int>()
    var ones = 0
    for (n in 1 until levels.size) {
      if (levels[n] == levels[n - 1]) {
        ones = ones + 1
        bits.add(1)
        continue
      }
      if (ones == 6) checked(bits.dropLast(7).toIntArray())?.let { found.add(Message(maxOf(0, n - bits.size), it)) }
      if (ones >= 6) bits.clear()
      if (ones < 5) bits.add(0)  // After five ones a zero is only padding
      ones = 0
    }
    return found
  }

  private fun checked(bits: IntArray): IntArray? {
    if (bits.size !in 72..1024 || bits.size % 8 != 0) return null
    if (remainder(bits, 0, bits.size, 0x1021, 16, 0xffff) != 0x1d0f) return null
    return IntArray(bits.size - 16) { bits[it / 8 * 8 + 7 - it % 8] }  // Each byte is sent backwards
  }

  private fun sightingFrom(bits: IntArray, hz: Int, level: Int): Sighting {
    val type = numberFrom(bits, 0, 6)
    val isStatic = type == 24 && bits.size >= 160
    val identity = "%09d".format(numberFrom(bits, 8, 30))
    val name = when {
      type == 5 && bits.size >= 424 -> textFrom(bits, 112, 20, AIS_LETTERS)
      isStatic && numberFrom(bits, 38, 2) == 0 -> textFrom(bits, 40, 20, AIS_LETTERS)
      else -> ""
    }
    val facts = when {
      type in 1..3 && bits.size >= 168 ->
        mapOf("Status" to SHIP_STATUS.getOrElse(numberFrom(bits, 38, 4)) { "" }) + movement(bits, 50, 116)
      type == 18 && bits.size >= 168 -> movement(bits, 46, 112)
      type == 4 -> mapOf("Type" to "Shore station")
      type == 21 -> mapOf("Type" to "Buoy or beacon")
      type == 5 && bits.size >= 424 -> mapOf("Type" to kindOf(numberFrom(bits, 232, 8)),
        "Call sign" to textFrom(bits, 70, 7, AIS_LETTERS), "Destination" to textFrom(bits, 302, 20, AIS_LETTERS))
      isStatic && numberFrom(bits, 38, 2) == 1 -> mapOf("Type" to kindOf(numberFrom(bits, 40, 8)))
      else -> emptyMap()
    }
    return Sighting(identity, name.ifEmpty { identity }, "MMSI $identity", level,
      facts.filterValues { it != "" } + ("Frequency" to megahertz(hz)))
  }

  private fun movement(bits: IntArray, speedAt: Int, courseAt: Int): Map<String, String> {
    val speed = numberFrom(bits, speedAt, 10)
    val course = numberFrom(bits, courseAt, 12)
    return mapOf(
      "Speed" to if (speed < 1023) "${speed / 10}.${speed % 10} kt" else "",
      "Course" to if (course < 3600) "${course / 10}°" else "")
  }

  private fun kindOf(code: Int) = when (code) {
    in 30..37 -> SHIP_THIRTIES[code - 30]
    in 50..55 -> SHIP_FIFTIES[code - 50]
    else -> SHIP_KINDS[code / 10] ?: ""
  }
}
