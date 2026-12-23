package detector

import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals

class MastsTest {
  private fun gmsk(bits: IntArray): Wave {
    val turns = DoubleArray(bits.size) { if (it > 0 && bits[it] != bits[it - 1]) -GSM_BITS / 4 else GSM_BITS / 4 }
    val held = FloatArray(turns.size * 8) { turns[it / 8].toFloat() }
    val sharpness = 2 * PI * PI * 0.09 / ln(2.0)
    val bell = FloatArray(33) { exp(-sharpness * (it - 16) * (it - 16) / 64.0).toFloat() }
    val sum = bell.sum()
    for (n in bell.indices) bell[n] = bell[n] / sum
    return transmitFm(smooth(held, bell).map { it.toDouble() }.toDoubleArray(), GSM_BITS * 8)
  }

  // Bursts are 156.25 bits long, so a frame of eight comes out whole.
  private fun mast(network: Int, station: Int): Wave {
    val message = IntArray(25)
    for (n in 0..2) message[7 - n] = (network shr (2 - n)) and 1
    for (n in 0..2) message[4 - n] = (station shr (2 - n)) and 1
    message[12] = 1
    val check = remainder(message, 0, 25, 0x175, 10, 0) xor 0x3ff
    val coded = convolve(message + bitsOf(check.toLong(), 10) + IntArray(4), GSM_CODE)
    val training = IntArray(64) { GSM_TRAINING[it] - '0' }
    val codes = IntArray(3) + coded.copyOfRange(0, 39) + training + coded.copyOfRange(39, 78) + IntArray(3)
    var bits = IntArray(0)
    for (frame in 0 until 26) {
      var first = randomBits(148, frame.toLong())
      if (frame % 10 == 3) first = IntArray(148)
      if (frame % 10 == 4) first = codes
      bits += first + randomBits(1250 - 148, frame + 50L)
    }
    return gmsk(bits)
  }

  @Test
  fun finds2G() {
    val air = Air(942_000_000, GSM_RATE, 0.12)
    air.add(mast(5, 3), 942_600_900, -30.0)
    air.add(gmsk(randomBits(32_000, 77)), 941_400_000, -25.0)
    val found = Masts2G("2G masts", gsmChannels()).detect(air.capture()).single()
    assertEquals("Channel 38", found.name)
    assertEquals("5", found.facts["Network colour code"])
    assertEquals("3", found.facts["Mast colour code"])
  }

  // Random data on 72 tones, with the two signals in their places.
  private fun cell(number: Int, seed: Long): Wave {
    val random = Random(seed)
    val i = FloatArray(LTE_HALF_FRAME * 5)
    val q = FloatArray(i.size)
    for (half in 0 until 5) {
      for (slot in 0 until 10) {
        var at = half * LTE_HALF_FRAME + slot * 960
        for (n in 0 until 7) {
          val prefix = if (n == 0) 10 else 9
          var tones = Wave(FloatArray(62) { if (random.nextBoolean()) 0.7f else -0.7f }, FloatArray(62) { if (random.nextBoolean()) 0.7f else -0.7f }, 0.0)
          if (slot == 0 && n == 6) tones = lteFirst(LTE_ROOTS[number % 3])
          if (slot == 0 && n == 5) tones = lteSecond(number / 3, number % 3, half % 2).let { s -> Wave(FloatArray(62) { s[it].toFloat() }, FloatArray(62), 0.0) }
          val sent = lteSymbol(tones)
          for (k in 0 until prefix + LTE_SYMBOL) {
            i[at + k] = sent.i[(k + LTE_SYMBOL - prefix) % LTE_SYMBOL] * 11f
            q[at + k] = sent.q[(k + LTE_SYMBOL - prefix) % LTE_SYMBOL] * 11f
          }
          at = at + prefix + LTE_SYMBOL
        }
      }
    }
    return Wave(i, q, LTE_RATE.toDouble())
  }

  @Test
  fun finds4G() {
    val air = Air(806_400_000, LTE_RATE, 0.03)
    air.add(cell(301, 1), 806_000_800, -30.0, 0.0013)
    air.add(cell(77, 2), 806_000_800, -33.0, 0.0031)
    val found = Masts4G("4G masts").detect(air.capture())
    assertEquals(setOf("Cell 301", "Cell 77"), found.map { it.name }.toSet())
    assertEquals("806 MHz", found[0].where)
    assertEquals("20 (800 MHz)", found[0].facts["Band"])
  }
}
