package detector

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class TetraTest {
  private val detector = Tetra("TETRA", channelsFrom(390_012_500, 394_987_500, 25_000) { megahertz(it) })

  // A synchronisation burst, built the way osmo-tetra and EN 300 392-2 lay it out.
  private fun announcement(country: Int, network: Int, colour: Int): IntArray {
    val message = bitsOf(1, 4) + bitsOf(colour.toLong(), 6) + bitsOf(0, 21) + bitsOf(country.toLong(), 10) + bitsOf(network.toLong(), 14) + bitsOf(0, 5)
    val check = remainder(message, 0, 60, 0x1021, 16, 0xffff) xor 0xffff
    val coded = convolve(message + bitsOf(check.toLong(), 16) + IntArray(4), TETRA_CODE)
    val sent = IntArray(120)
    for (n in 1..120) sent[(11 * n) % 120] = coded[tetraKept(n)]
    val scramble = tetraScramble(120)
    return IntArray(120) { sent[it] xor scramble[it] }
  }

  private fun bitsOf(text: String): IntArray {
    return IntArray(text.length) { text[it] - '0' }
  }

  private fun transmit(bits: IntArray): Wave {
    var angle = 0.0
    val i = FloatArray(bits.size / 2 * TETRA_SYMBOL)
    val q = FloatArray(i.size)
    for (n in 0 until bits.size / 2) {
      val size = if (bits[2 * n + 1] == 1) 3 * PI / 4 else PI / 4
      angle = angle + if (bits[2 * n] == 1) -size else size
      i[n * TETRA_SYMBOL] = 2 * cos(angle).toFloat()
      q[n * TETRA_SYMBOL] = 2 * sin(angle).toFloat()
    }
    return smooth(Wave(i, q, 18_000.0 * TETRA_SYMBOL), rootCosine(0.35, TETRA_SYMBOL, 10))
  }

  private fun slot(seed: Long): IntArray {
    return randomBits(244, seed) + bitsOf(SLOT_TRAINING[0]) + randomBits(244, seed + 1)
  }

  @Test
  fun readsWhichNetworkItIs() {
    val sync = randomBits(94, 5) + announcement(202, 1234, 17) + bitsOf(SYNC_TRAINING) + randomBits(258, 6)
    val air = Air(392_500_000, TETRA_RATE, 0.1)
    air.add(transmit(slot(1) + slot(2) + sync + slot(3)), 393_112_900, -35.0)
    val found = detector.detect(air.capture()).single()
    assertEquals("393.1125 MHz", found.name)
    assertEquals(mapOf("Country code" to "202", "Network code" to "1234", "Colour code" to "17"), found.facts.toMap())
  }

  @Test
  fun knowsTetraWithoutAnAnnouncement() {
    val air = Air(392_500_000, TETRA_RATE, 0.1)
    air.add(transmit(slot(1) + slot(2) + slot(3) + slot(4) + slot(5)), 391_612_500, -35.0)
    assertEquals("391.6125 MHz", detector.detect(air.capture()).single().name)
  }

  @Test
  fun ignoresOtherDigitalSignals() {
    val air = Air(392_500_000, TETRA_RATE, 0.3)
    air.add(transmit(randomBits(10_000, 9)), 391_612_500, -20.0)
    assertEquals(0, detector.detect(air.capture()).size)
  }
}
