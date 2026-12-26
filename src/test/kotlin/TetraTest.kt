package nl.valdetect

import kotlin.math.*
import kotlin.test.*

class TetraTest {
  private val tetra = Tetra("TETRA", channelsFrom(390_012_500, 394_987_500, 25_000))

  // Part of a slot, protected the way osmo-tetra and EN 300 392-2 lay it out.
  private fun protect(message: IntArray, shuffle: Int, scrambling: Int): IntArray {
    val check = remainder(message, 0, message.size, 0x1021, 16, 0xffff) xor 0xffff
    val coded = convolve(message + bitsOf(check.toLong(), 16) + IntArray(4), TETRA_CODE)
    val sent = IntArray(coded.size / 8 * 3)
    for (n in 1..sent.size) sent[(shuffle * n) % sent.size] = coded[tetraKept(n)]
    val scramble = tetraScramble(sent.size, scrambling)
    return IntArray(sent.size) { sent[it] xor scramble[it] }
  }

  // Network 202-1234 with colour code 17.
  private fun announcement() = protect(
    bitsOf(1, 4) + bitsOf(17, 6) + bitsOf(0, 21) + bitsOf(202, 10) + bitsOf(1234, 14) + bitsOf(0, 5), 11, 3)

  // What it offers in area 4321, with all else left at nothing.
  private fun offer(isEncrypted: Boolean): IntArray {
    val message = bitsOf(8, 4) + IntArray(78) + bitsOf(4321, 14) + IntArray(26) + (if (isEncrypted) 1 else 0) + 0
    return protect(message, 101, (202 shl 22) + (1234 shl 8) + (17 shl 2) + 3)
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

  private fun slot(seed: Long) = randomBits(244, seed) + bitsOf(SLOT_TRAINING[0]) + randomBits(244, seed + 1)

  private fun sync(rest: IntArray = randomBits(216, 6)) =
    randomBits(94, 5) + announcement() + bitsOf(SYNC_TRAINING) + randomBits(30, 7) + rest + randomBits(12, 8)

  private fun halves(rest: IntArray) = randomBits(244, 9) + bitsOf(SLOT_TRAINING[1]) + randomBits(16, 10) + rest + randomBits(12, 11)

  private fun tetraFrom(vararg slots: IntArray): Sighting {
    val air = Air(392_500_000, TETRA_RATE, 0.1)
    air.add(transmit(slots.fold(slot(1)) { all, slot -> all + slot }), 393_112_900, -35.0)
    return tetra.detect(air.capture()).single()
  }

  @Test
  fun readsWhichNetworkItIs() {
    val found = tetraFrom(slot(2), sync(), slot(3))
    assertEquals("393.1125 MHz", found.name)
    assertEquals(mapOf("Network" to "202-1234", "Colour code" to "17"), found.facts)
  }

  @Test
  fun readsWhetherItIsEncrypted() {
    for (found in listOf(tetraFrom(slot(2), sync(offer(true))), tetraFrom(halves(offer(true)), sync()))) {
      assertEquals("Offered by the network", found.facts["Encryption"])
      assertEquals("4321", found.facts["Location area"])
    }
    assertEquals("None", tetraFrom(sync(), halves(offer(false))).facts["Encryption"])
  }

  @Test
  fun knowsTetraFromOtherSignals() {
    fun namesOf(bits: IntArray): List<String> {
      val air = Air(392_500_000, TETRA_RATE, 0.1)
      air.add(transmit(bits), 391_612_500, -35.0)
      return tetra.detect(air.capture()).map { it.name }
    }
    assertEquals(listOf("391.6125 MHz"), namesOf((1L..5L).map(::slot).reduce(IntArray::plus)))
    assertEquals(emptyList(), namesOf(randomBits(2_550, 9)))
  }
}
