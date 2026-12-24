package detector

import java.util.Random
import kotlin.math.*
import kotlin.test.*

const val GSM_BITS = 270_833.0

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
    val codes = IntArray(3) + coded.copyOfRange(0, 39) + bitsOf(GSM_TRAINING) + coded.copyOfRange(39, 78) + IntArray(3)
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

  // Random data, with the two signals where the standard puts them: moments 5 and 6 of a half frame for 4G, and 2 and 4 for 5G.
  private fun cell(signals: CellSignals, number: Int, seed: Long): Wave {
    val random = Random(seed)
    val size = signals.tones.size
    fun data() = FloatArray(size) { if (random.nextBoolean()) 0.7f else -0.7f }
    val i = FloatArray(Lte.period * 9)
    val q = FloatArray(i.size)
    for (moment in 0 until 9 * 70) {
      val at = moment / 7 * 960 + moment % 7 * 137 + if (moment % 7 == 0) 0 else 1
      val repeat = moment / (signals.period / 960 * 7)
      val place = moment % (signals.period / 960 * 7)
      val tones = when {
        signals == Lte && place == 6 || signals == Nr && place == 2 -> signals.first(number % 3)
        signals == Lte && place == 5 -> second(Lte, number / 3 * 2, number % 3, repeat)
        signals == Nr && place == 4 -> second(Nr, number / 3, number % 3, repeat)
        else -> Wave(data(), data(), 0.0)
      }
      val sent = symbolOf(tones, signals.tones)
      val prefix = if (moment % 7 == 0) 10 else 9
      for (k in 0 until prefix + CELL_SYMBOL) {
        i[at + k] = sent.i[(k + CELL_SYMBOL - prefix) % CELL_SYMBOL] * 11f
        q[at + k] = sent.q[(k + CELL_SYMBOL - prefix) % CELL_SYMBOL] * 11f
      }
    }
    return Wave(i, q, CELL_RATE.toDouble())
  }

  private fun second(signals: CellSignals, number: Int, root: Int, repeat: Int) =
    signals.second(number, root, repeat).let { s -> Wave(FloatArray(s.size) { s[it].toFloat() }, FloatArray(s.size), 0.0) }

  @Test
  fun finds4G() {
    val air = Air(806_500_000, CELL_RATE, 0.042)
    air.add(cell(Lte, 301, 1), 806_000_800, -30.0, 0.0013)
    air.add(cell(Lte, 77, 2), 806_000_800, -33.0, 0.0031)
    val found = Cells("4G masts", Lte).detect(air.capture())
    assertEquals(setOf("Cell 301", "Cell 77"), found.map { it.name }.toSet())
    assertEquals("806 MHz", found[0].where)
    assertEquals("B20 (800 MHz)", found[0].facts["Band"])
    assertEquals(0, Cells("5G masts", Nr).detect(air.capture()).size)
  }

  @Test
  fun finds5G() {
    val air = Air(763_300_000, CELL_RATE, 0.042)
    air.add(cell(Nr, 1007, 1), 763_350_600, -30.0, 0.0013)
    val found = Cells("5G masts", Nr).detect(air.capture()).single()
    assertEquals("Cell 1007", found.name)
    assertEquals("763.35 MHz", found.where)
    assertEquals("n28 (700 MHz)", found.facts["Band"])
    assertEquals(0, Cells("4G masts", Lte).detect(air.capture()).size)
  }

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
    assertEquals("Network 202-1234", found.where)
    assertEquals(mapOf("Country code" to "202", "Network code" to "1234", "Colour code" to "17"), found.facts)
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
  fun knowsTetraWithoutAnAnnouncement() {
    val air = Air(392_500_000, TETRA_RATE, 0.1)
    air.add(transmit(slot(1) + slot(2) + slot(3) + slot(4) + slot(5)), 391_612_500, -35.0)
    assertEquals("391.6125 MHz", tetra.detect(air.capture()).single().name)
  }

  @Test
  fun ignoresOtherDigitalSignals() {
    val air = Air(392_500_000, TETRA_RATE, 0.3)
    air.add(transmit(randomBits(10_000, 9)), 391_612_500, -20.0)
    assertEquals(0, tetra.detect(air.capture()).size)
  }
}
