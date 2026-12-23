package detector

import kotlin.test.Test
import kotlin.test.assertEquals

// Real messages as receivers pass them on, checked against the pyais library.
class ShipsTest {
  private fun bitsFrom(sentence: String): IntArray {
    val bits = sentence.map { val n = it.code - 48; if (n > 40) n - 8 else n }.flatMap { bitsOf(it.toLong(), 6).toList() }
    return bits.take(bits.size / 8 * 8).toIntArray()
  }

  private fun transmit(sentence: String): Wave {
    val bytes = bitsFrom(sentence)
    val backwards = IntArray(bytes.size) { bytes[it / 8 * 8 + 7 - it % 8] }
    val check = remainder(backwards, 0, backwards.size, 0x1021, 16, 0xffff) xor 0xffff
    val flag = bitsOf(0x7e, 8)
    val padded = ArrayList<Int>()
    var ones = 0
    for (bit in backwards + bitsOf(check.toLong(), 16)) {
      padded.add(bit)
      ones = if (bit == 1) ones + 1 else 0
      if (ones < 5) continue
      padded.add(0)
      ones = 0
    }
    var level = 1.0
    val levels = (bitsOf(0x555555, 24) + flag + padded + flag + IntArray(8)).map {
      if (it == 0) level = -level
      2400 * level
    }
    val held = FloatArray(levels.size * 5) { levels[it / 5].toFloat() }
    return transmitFm(smooth(held, lowPass(3_840.0, 48_000.0, 21)).map { it.toDouble() }.toDoubleArray(), 48_000.0)
  }

  private fun hear(vararg sentences: String): List<Sighting> {
    val air = Air(161_500_000, TWO_WAY_RATE, 0.1 * sentences.size)
    for (n in sentences.indices) air.add(transmit(sentences[n]), AIS_CHANNELS[n % 2], -30.0, 0.1 * n + 0.01)
    return Ships("Ships").detect(air.capture())
  }

  @Test
  fun readsMovement() {
    val found = hear("15M67FC000G?ufbE`FepT@3n00Sa").single()
    assertEquals("366053209", found.key)
    assertEquals(mapOf("State" to "Restricted", "Speed" to "0.0 kt", "Course" to "219°", "Channel" to "161.975 MHz"), found.facts.toMap())
  }

  @Test
  fun readsNames() {
    val found = hear("55?MbV02;H;s<HtKR20EHE:0@T4@Dn2222222216L961O5Gf0NSQEp6ClRp888888888880").single()
    assertEquals("EVER DIADEM", found.name)
    assertEquals("Cargo", found.facts["Kind"])
    assertEquals("NEW YORK", found.facts["Going to"])
  }

  @Test
  fun readsAShortMessageAtTheVeryEnd() {
    val air = Air(161_500_000, TWO_WAY_RATE, 0.026)
    air.add(transmit(":5M67FC000G?"), AIS_CHANNELS[0], -30.0, 0.01)
    assertEquals("366053209", Ships("Ships").detect(air.capture()).single().key)
  }
}
