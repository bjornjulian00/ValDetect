package detector

// Water, heat, gas and power meters that report by radio (Wireless M-Bus, EN 13757-4, modes T and C). The reading is
// usually encrypted, but the maker, serial number and kind are not.

const val METER_HZ = 868_950_000
const val METER_BITS = 100_000.0
const val METER_START = "0101010000111101"
const val METER_SURE = 0.8

val THREE_OF_SIX = listOf("010110", "001101", "001110", "001011", "011100", "011001", "011010", "010011", "101100", "100101",
  "100110", "100011", "110100", "110001", "110010", "101001").map { it.toInt(2) }

val METER_KINDS = mapOf(0x02 to "Electricity meter", 0x03 to "Gas meter", 0x04 to "Heat meter", 0x06 to "Hot water meter",
  0x07 to "Water meter", 0x08 to "Heat cost allocator", 0x0a to "Cooling meter", 0x0b to "Cooling meter", 0x0c to "Heat meter",
  0x0d to "Heating and cooling meter", 0x16 to "Cold water meter", 0x1a to "Smoke detector", 0x1b to "Room sensor",
  0x31 to "Gateway", 0x36 to "Repeater", 0x37 to "Repeater")

class Meters(override val group: String) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val wave = channel(capture.wave, capture.offsetOf(METER_HZ), 260_000.0, (capture.wave.rate / 500_000).toInt())
    val spacing = wave.rate / METER_BITS
    val sound = smooth(frequencyOf(wave), FloatArray(spacing.toInt()) { 1f / spacing.toInt() })
    val found = LinkedHashMap<String, Sighting>()
    var start = 0
    while (start < sound.size - METER_START.length * spacing) {
      val header = if (likeness(sound, start, spacing, METER_START) > METER_SURE) readHeader(sound, start, spacing) else null
      if (header == null) {
        start = start + 1
        continue
      }
      val part = Wave(wave.i.copyOfRange(start, start + 100), wave.q.copyOfRange(start, start + 100), wave.rate)
      val sighting = sightingFrom(header, capture.level(loudestPower(part)))
      found[sighting.key] = sighting
      start = start + (100 * spacing).toInt()
    }
    return found.values.toList()
  }

  private fun readHeader(sound: FloatArray, start: Int, spacing: Double): IntArray? {
    val mark = bitsAfter(sound, start, spacing, METER_START, 16) ?: return null
    val format = numberFrom(mark, 0, 16)
    if (format == 0x54cd) return readBytes(sound, start, spacing, 14)?.drop(2)?.toIntArray()?.takeIf { isWhole(it, 10) }
    if (format == 0x543d) return readLongBlock(sound, start, spacing)
    val bits = bitsAfter(sound, start, spacing, METER_START, 144) ?: return null
    val halves = IntArray(24) { THREE_OF_SIX.indexOf(numberFrom(bits, 6 * it, 6)) }
    if (halves.contains(-1)) return null
    return IntArray(12) { halves[2 * it] * 16 + halves[2 * it + 1] }.takeIf { isWhole(it, 10) }
  }

  // This format has one check sum at the end instead of one after the header.
  private fun readLongBlock(sound: FloatArray, start: Int, spacing: Double): IntArray? {
    val length = readBytes(sound, start, spacing, 3)?.last() ?: return null
    if (length !in 12..127) return null
    return readBytes(sound, start, spacing, 3 + length)?.drop(2)?.toIntArray()?.takeIf { isWhole(it, length - 1) }
  }

  private fun readBytes(sound: FloatArray, start: Int, spacing: Double, count: Int): IntArray? {
    val bits = bitsAfter(sound, start, spacing, METER_START, 8 * count) ?: return null
    return IntArray(count) { numberFrom(bits, 8 * it, 8) }
  }

  private fun isWhole(bytes: IntArray, count: Int): Boolean {
    val bits = bytes.flatMap { bitsOf(it.toLong(), 8).toList() }.toIntArray()
    return remainder(bits, 0, 8 * count, 0x3d65, 16, 0) xor 0xffff == numberFrom(bits, 8 * count, 16)
  }

  private fun sightingFrom(header: IntArray, level: Int): Sighting {
    val code = header[2] + 256 * header[3]
    val maker = listOf(code shr 10, code shr 5, code).map { (64 + (it and 31)).toChar() }.joinToString("")
    val serial = (7 downTo 4).joinToString("") { "%02X".format(header[it]) }
    val sighting = Sighting(maker + serial, METER_KINDS[header[9]] ?: "Meter", "$maker $serial", level)
    sighting.facts["Maker"] = maker
    sighting.facts["Serial number"] = serial
    sighting.facts["Version"] = header[8].toString()
    return sighting
  }
}
