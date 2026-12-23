package detector

// Ships announce who and where they are on two marine channels (AIS, ITU-R M.1371).

const val AIS_SYMBOL = 5  // Samples in each bit
const val AIS_LETTERS = "@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_ !\"#$%&'()*+,-./0123456789:;<=>?"

val AIS_CHANNELS = listOf(161_975_000, 162_025_000)

val SHIP_STATES = listOf("Under way", "At anchor", "Not under command", "Restricted", "Limited by draught", "Moored", "Aground",
  "Fishing", "Sailing")

val SHIP_KINDS = mapOf(2 to "Wing in ground", 4 to "High speed craft", 6 to "Passenger", 7 to "Cargo", 8 to "Tanker", 9 to "Other")
val SHIP_THIRTIES = listOf("Fishing", "Towing", "Towing", "Dredging", "Diving", "Military", "Sailing", "Pleasure craft")
val SHIP_FIFTIES = listOf("Pilot", "Search and rescue", "Tug", "Port tender", "Anti-pollution", "Police")

class Ships(override val group: String) : Detector {
  private val names = HashMap<String, String>()  // Only sent every few minutes

  override fun detect(capture: Capture): List<Sighting> {
    val found = ArrayList<Sighting>()
    for (hz in AIS_CHANNELS) {
      val wave = smooth(channel(capture.wave, capture.offsetOf(hz), 25_000.0, NARROW_SHRINK), lowPass(8_000.0, 48_000.0, 33))
      val sound = smooth(frequencyOf(wave), lowPass(5_500.0, 48_000.0, 13))
      for (phase in 0 until AIS_SYMBOL) {
        val levels = IntArray((sound.size - phase) / AIS_SYMBOL) { if (sound[phase + it * AIS_SYMBOL] > 0) 1 else 0 }
        for (message in messagesIn(levels)) {
          val from = phase + message.start * AIS_SYMBOL
          val to = minOf(from + 800, wave.size)
          val part = Wave(wave.i.copyOfRange(from, to), wave.q.copyOfRange(from, to), wave.rate)
          found.add(sightingFrom(message.bits, hz, capture.level(loudestPower(part))) ?: continue)
        }
      }
    }
    return found.distinctBy { it.key + it.facts }
  }

  private class Message(val start: Int, val bits: IntArray)

  // Messages sit between two flags of 01111110. A bit is a one when the level stayed the same.
  private fun messagesIn(levels: IntArray): List<Message> {
    val found = ArrayList<Message>()
    val bits = ArrayList<Int>()
    var ones = 0
    for (n in 1 until levels.size) {
      val bit = if (levels[n] == levels[n - 1]) 1 else 0
      if (bit == 1) {
        ones = ones + 1
        bits.add(1)
        continue
      }
      if (ones == 6) {
        val message = checked(bits.dropLast(7).toIntArray())
        if (message != null) found.add(Message(maxOf(0, n - bits.size), message))
      }
      if (ones >= 6) bits.clear()
      if (ones < 5) bits.add(0)  // After five ones a zero is only padding
      ones = 0
    }
    return found
  }

  private fun checked(bits: IntArray): IntArray? {
    if (bits.size < 72 || bits.size % 8 != 0 || bits.size > 1024) return null
    if (remainder(bits, 0, bits.size, 0x1021, 16, 0xffff) != 0x1d0f) return null
    return IntArray(bits.size - 16) { bits[it / 8 * 8 + 7 - it % 8] }  // Each byte is sent backwards
  }

  private fun sightingFrom(bits: IntArray, hz: Int, level: Int): Sighting? {
    val type = numberFrom(bits, 0, 6)
    val identity = "%09d".format(numberFrom(bits, 8, 30))
    val facts = LinkedHashMap<String, String>()
    if (type in 1..3 && bits.size >= 168) {
      SHIP_STATES.getOrNull(numberFrom(bits, 38, 4))?.let { facts["State"] = it }
      facts.putAll(movement(bits, 50, 116))
    }
    if (type == 18 && bits.size >= 168) facts.putAll(movement(bits, 46, 112))
    if (type == 4) facts["Kind"] = "Shore station"
    if (type == 21) facts["Kind"] = "Buoy or beacon"
    if (type == 5 && bits.size >= 424) {
      names[identity] = textFrom(bits, 112, 20)
      facts["Kind"] = kindOf(numberFrom(bits, 232, 8))
      facts["Call sign"] = textFrom(bits, 70, 7)
      facts["Going to"] = textFrom(bits, 302, 20)
    }
    if (type == 24 && bits.size >= 160 && numberFrom(bits, 38, 2) == 0) names[identity] = textFrom(bits, 40, 20)
    if (type == 24 && bits.size >= 160 && numberFrom(bits, 38, 2) == 1) facts["Kind"] = kindOf(numberFrom(bits, 40, 8))
    val sighting = Sighting(identity, names[identity] ?: identity, "MMSI $identity", level)
    sighting.facts.putAll(facts.filterValues { it != "" })
    sighting.facts["Channel"] = megahertz(hz)
    return sighting
  }

  private fun movement(bits: IntArray, speedAt: Int, courseAt: Int): Map<String, String> {
    val facts = LinkedHashMap<String, String>()
    val speed = numberFrom(bits, speedAt, 10)
    val course = numberFrom(bits, courseAt, 12)
    if (speed < 1023) facts["Speed"] = "${speed / 10}.${speed % 10} kt"
    if (course < 3600) facts["Course"] = "${course / 10}°"
    return facts
  }

  private fun kindOf(code: Int): String {
    if (code in 30..37) return SHIP_THIRTIES[code - 30]
    if (code in 50..55) return SHIP_FIFTIES[code - 50]
    return SHIP_KINDS[code / 10] ?: ""
  }

  private fun textFrom(bits: IntArray, start: Int, letters: Int): String {
    val text = (0 until letters).map { AIS_LETTERS[numberFrom(bits, start + 6 * it, 6)] }.joinToString("")
    return text.substringBefore("@").trim()
  }
}
