package nl.valdetect

import java.util.Random
import kotlin.math.*
import kotlin.test.*

const val GSM_BITS = 270_833.0

class MastsTest {
  private fun gmsk(bits: IntArray): Wave {
    val turns = bits.indices.map { if (it > 0 && bits[it] != bits[it - 1]) -GSM_BITS / 4 else GSM_BITS / 4 }
    val bell = FloatArray(33) { exp(-2 * PI * PI * 0.09 / ln(2.0) * (it - 16) * (it - 16) / 64).toFloat() }
    val sum = bell.sum()
    return transmitFm(hold(turns, 8, FloatArray(33) { bell[it] / sum }), GSM_BITS * 8)
  }

  // Bursts are 156.25 bits long, so a frame of eight comes out whole.
  private fun mast(network: Int, station: Int): Wave {
    val message = IntArray(25)
    for (n in 0..2) {
      message[5 + n] = (network shr n) and 1
      message[2 + n] = (station shr n) and 1
    }
    message[12] = 1
    val check = remainder(message, 0, 25, 0x175, 10, 0) xor 0x3ff
    val coded = convolve(message + bitsOf(check.toLong(), 10) + IntArray(4), GSM_CODE)
    val codes = IntArray(3) + coded.copyOfRange(0, 39) + bitsOf(GSM_TRAINING) + coded.copyOfRange(39, 78) + IntArray(3)
    val frames = (0 until 26).map { frame ->
      val first = when (frame % 10) { 3 -> IntArray(148); 4 -> codes; else -> randomBits(148, frame.toLong()) }
      first + randomBits(1250 - 148, frame + 50L)
    }
    return gmsk(frames.reduce(IntArray::plus))
  }

  @Test
  fun finds2G() {
    val air = Air(942_000_000, GSM_RATE, 0.12)
    air.add(mast(5, 3), 942_600_900, -30.0)
    air.add(gmsk(randomBits(32_000, 77)), 941_400_000, -25.0)
    val found = Masts2G("2G", gsmChannels()).detect(air.capture()).single()
    assertEquals("Channel 38", found.name)
    assertEquals("5", found.facts["Network colour code"])
    assertEquals("3", found.facts["Mast colour code"])
  }

  // Random data, with the two signals where the standard puts them: moments 5 and 6 of a half frame for 4G, and 2 and 4 for 5G.
  private fun cell(signals: TwoSignals, number: Int, seed: Long): Wave {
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
        signals == Lte && place == 6 || signals == Nr && place == 2 -> signals.firsts[number % 3]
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

  private fun second(signals: TwoSignals, number: Int, root: Int, repeat: Int) =
    signals.second(number, root, repeat).let { Wave(it, FloatArray(it.size), 0.0) }

  @Test
  fun tells4GFrom5G() {
    val air = Air(806_500_000, CELL_RATE, 0.042)
    air.add(cell(Lte, 301, 1), 806_000_800, -30.0, 0.0013)
    air.add(cell(Lte, 77, 2), 806_000_800, -33.0, 0.0031)
    air.add(cell(Nr, 1007, 3), 806_550_600, -30.0, 0.0013)
    val capture = air.capture()
    val old = Cells("4G", Lte).detect(capture)
    assertEquals(setOf("Cell 301, 806 MHz", "Cell 77, 806 MHz"), old.map { "${it.name}, ${it.where}" }.toSet())
    assertEquals("B20", old[0].facts["Band"])
    val new = Cells("5G", Nr).detect(capture).single()
    assertEquals("Cell 1007, 806.55 MHz, n20", "${new.name}, ${new.where}, ${new.facts["Band"]}")
  }

  // A pilot, the signal at the start of each slot, and much more that means nothing here.
  private fun cell3G(code: Int): Wave {
    val pilot = Umts.pilot(code, 0)
    val first = symbolOf(Umts.firsts[0], Umts.tones)
    val random = Random(code.toLong())
    fun mix(pilot: FloatArray, first: FloatArray) = FloatArray(4 * pilot.size) { n ->
      0.3f * pilot[n % pilot.size] + 4 * first.getOrElse(n % Umts.period) { 0f } + 0.8f * random.nextGaussian().toFloat()
    }
    return Wave(mix(pilot.i, first.i), mix(pilot.q, first.q), CELL_RATE.toDouble())
  }

  @Test
  fun finds3G() {
    val air = Air(957_700_000, CELL_RATE, 0.042)
    air.add(cell3G(123), 957_400_600, -30.0, 0.0013)
    val found = Cells("3G", Umts).detect(air.capture()).single()
    assertEquals("Cell 123", found.name)
    assertEquals("957.4 MHz", found.where)
    assertEquals("B8", found.facts["Band"])
    assertEquals(0, Cells("4G", Lte).detect(air.capture()).size)
    assertEquals(0, Cells("3G", Umts).detect(Air(957_700_000, CELL_RATE, 0.042).capture()).size)
  }

  // As made by a script of its own, straight from the standard.
  @Test
  fun makesTheCodesOf3G() {
    val pilot = Umts.pilot(123, 0)
    assertEquals("00111100100001011010010100010101", pilot.i.take(32).joinToString("") { if (it > 0) "0" else "1" })
    assertEquals("01000101000000111101101011100100", pilot.q.take(32).joinToString("") { if (it > 0) "0" else "1" })
  }

  @Test
  fun knowsWhereAChannelIs() {
    fun placeOf4G(channel: Int) = bandOf4G(channel)?.let { "${bandName("4G", it.number)}, ${megahertz(it.hzOf(channel))}" }
    assertEquals(listOf("B20, 806 MHz", "B3, 1815 MHz", "B66, 2145 MHz", null), listOf(6_300, 1_300, 66_786, 30_000).map(::placeOf4G))
    assertEquals(listOf(3_540_000_000, 627_250_000, 28_000_080_000, null), listOf(636_000, 125_450, 2_079_167, Int.MAX_VALUE).map(::hzOf5G))
    assertEquals(listOf("n78", "n41", "n71", null), listOf(3_540_000_000, 2_520_000_000, 627_250_000, 28_000_080_000).map { bandName("5G", bandAt(it)) })
    assertEquals(listOf(957_400_000L, 2_152_600_000L, null), listOf(3_087, 10_763, 0).map(::hzOf3G))
    assertEquals(listOf(942_600_000L, 1_805_200_000L, 925_200_000L, null), listOf(38, 512, 975, 300).map(::hzOf2G))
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
