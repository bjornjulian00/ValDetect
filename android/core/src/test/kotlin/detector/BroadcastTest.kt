package detector

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class BroadcastTest {
  private val detector = Broadcast("FM radio", channelsFrom(87_500_000, 108_000_000, 100_000) { megahertz(it) })

  private fun block(value: Int, offset: Int): IntArray {
    val bits = bitsOf(value.toLong(), 16)
    return bits + bitsOf((rdsCheck(bits, 0) xor offset).toLong(), 10)
  }

  private fun station(name: String): Wave {
    var bits = IntArray(0)
    for (n in 0 until 12) {
      val place = n % 4
      val letters = name[2 * place].code * 256 + name[2 * place + 1].code
      bits += block(0x1234, RDS_OFFSETS[0]) + block((1 shl 10) + (10 shl 5) + place, RDS_OFFSETS[1]) +
        block(0xe0e0, RDS_OFFSETS[2]) + block(letters, RDS_OFFSETS[3])
    }
    val pulses = DoubleArray(2 * bits.size)
    var level = 1.0
    for (n in bits.indices) {
      if (bits[n] == 1) level = -level
      pulses[2 * n] = level
      pulses[2 * n + 1] = -level
    }
    val data = shape(pulses, 96, lowPass(2_400.0, 228_000.0, 301))
    return transmitFm(DoubleArray(data.size) {
      val t = it / 228_000.0
      30_000 * sin(2 * PI * 900 * t) + 6_750 * sin(2 * PI * 19_000 * t) + 3_000 * data[it] * sin(2 * PI * 57_000 * t)
    }, 228_000.0)
  }

  @Test
  fun readsTheStationName() {
    val air = Air(100_000_000, FM_RATE, 1.0)
    air.add(station("RADIO 1 "), 99_500_000, -20.0)
    val found = detector.detect(air.capture()).single()
    assertEquals("RADIO 1", found.name)
    assertEquals("99.5 MHz", found.where)
    assertEquals(mapOf("Sound" to "Stereo", "Programme ID" to "1234", "Programme" to "Pop", "Traffic news" to "Yes"), found.facts.toMap())
  }
}
