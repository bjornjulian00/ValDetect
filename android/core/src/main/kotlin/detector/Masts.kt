package detector

import kotlin.math.*

// The masts of phone networks and of TETRA, by what each announces about itself.

const val LTE_RATE = 1_920_000
const val LTE_SYMBOL = 128
const val LTE_HALF_FRAME = 9_600   // Samples between repeats
const val LTE_REPEATS = 4
const val LTE_SEARCH = 16_384      // Room for a half frame, and a power of two
const val LTE_BACK = 137           // From the first signal back to the second
const val LTE_FIRST_MATCH = 0.06   // Out of 1. Noise stays under 0.04
const val LTE_SECOND_MATCH = 0.45  // Out of 1. Noise stays under 0.3
val LTE_ROOTS = listOf(25, 29, 34)

// 4G. Every cell repeats two short signals, 200 times a second, that together give its number from 0 to 503.
// 3GPP TS 36.211, section 6.11.
class Masts4G(override val group: String) : Detector {
  private class Peak(val offset: Int, val root: Int, val at: Int, val match: Double)

  // The first signal, made for one of three roots and shifted to a possible carrier, ready to compare with
  private inner class Wanted(val offset: Int, val root: Int) {
    val spectrum = spectrumFor(turned(lteSymbol(lteFirst(LTE_ROOTS[root]))) { 2 * PI * offset * it / LTE_RATE })
  }

  private val fourier = Fourier(LTE_SEARCH)
  private val symbol = Fourier(LTE_SYMBOL)
  private val wanted = (-600_000..600_000 step 100_000).flatMap { offset -> LTE_ROOTS.indices.map { Wanted(offset, it) } }

  override fun detect(capture: Capture): List<Sighting> {
    val peaks = search(capture.wave)
    val best = peaks.maxBy { it.match }
    return peaks.filter { it.offset == best.offset && it.match > LTE_FIRST_MATCH }.mapNotNull { sightingOf(it, capture) }
  }

  private fun sightingOf(peak: Peak, capture: Capture): Sighting? {
    val cell = cellNumber(peak, capture.wave) ?: return null
    val hz = capture.hz + peak.offset
    val band = if (hz < 790_000_000) "28 (700 MHz)" else if (hz < 900_000_000) "20 (800 MHz)" else "8 (900 MHz)"
    val power = spectrumOf(capture.wave, 256).powerAt(peak.offset.toDouble(), 900_000.0)
    return Sighting("$hz $cell", "Cell $cell", megahertz(hz), capture.level(power), mapOf("Band" to band))
  }

  private fun spectrumFor(wave: Wave) = Wave(wave.i.copyOf(LTE_SEARCH), wave.q.copyOf(LTE_SEARCH), wave.rate).also { fourier.forward(it.i, it.q) }

  // The best match for every carrier and root, added up over a few repeats.
  private fun search(wave: Wave): List<Peak> {
    val totals = wanted.map { FloatArray(LTE_HALF_FRAME) }
    for (repeat in 0 until LTE_REPEATS) {
      val part = wave.part(repeat * LTE_HALF_FRAME, (repeat + 1) * LTE_HALF_FRAME + LTE_SYMBOL)
      val energy = sumsOf(FloatArray(part.size) { part.i[it] * part.i[it] + part.q[it] * part.q[it] })
      val spectrum = spectrumFor(part)
      for (n in wanted.indices) addMatches(spectrum, wanted[n].spectrum, energy, totals[n])
    }
    return wanted.zip(totals) { it, total ->
      val at = total.indices.maxBy { total[it] }
      Peak(it.offset, it.root, at, total[at].toDouble() / LTE_REPEATS)
    }
  }

  // Multiplying two spectra and going back compares them at every starting point at once.
  private fun addMatches(one: Wave, other: Wave, energy: DoubleArray, total: FloatArray) {
    val i = FloatArray(LTE_SEARCH) { one.i[it] * other.i[it] + one.q[it] * other.q[it] }
    val q = FloatArray(LTE_SEARCH) { one.q[it] * other.i[it] - one.i[it] * other.q[it] }
    fourier.backward(i, q)
    val scale = 1f / LTE_SEARCH / LTE_SEARCH
    for (n in total.indices) {
      total[n] = total[n] + (i[n] * i[n] + q[n] * q[n]) * scale / (energy[n + LTE_SYMBOL] - energy[n] + 1e-9).toFloat()
    }
  }

  private fun cellNumber(peak: Peak, wave: Wave): Int? {
    val first = lteFirst(LTE_ROOTS[peak.root])
    val scores = DoubleArray(2 * 168)  // Each number twice, as the second signal differs between halves of a frame
    for (repeat in 0 until LTE_REPEATS) {
      val at = peak.at + repeat * LTE_HALF_FRAME
      if (at < LTE_BACK || at + LTE_SYMBOL > wave.size) continue
      val known = tonesAt(wave, at, peak.offset)
      val unknown = tonesAt(wave, at - LTE_BACK, peak.offset)
      for (n in scores.indices) {
        scores[n] += agreement(known, unknown, first, lteSecond(n / 2, peak.root, (n + repeat) % 2)) / LTE_REPEATS
      }
    }
    val best = scores.indices.maxBy { scores[it] }
    return if (scores[best] < LTE_SECOND_MATCH) null else 3 * (best / 2) + peak.root
  }

  private fun tonesAt(wave: Wave, start: Int, offset: Int): Wave {
    val part = turned(wave.part(start, start + LTE_SYMBOL)) { -2 * PI * (offset.toLong() * (start + it) % LTE_RATE) / LTE_RATE }
    symbol.forward(part.i, part.q)
    return Wave(FloatArray(62) { part.i[lteBin(it)] }, FloatArray(62) { part.q[lteBin(it)] }, wave.rate)
  }

  // The first signal shows what the air did to each tone, which can then be taken out of the second.
  private fun agreement(known: Wave, unknown: Wave, first: Wave, second: IntArray): Double {
    var sumI = 0.0
    var sumQ = 0.0
    var total = 0.0
    for (n in 0 until 62) {
      val airI = known.i[n] * first.i[n] + known.q[n] * first.q[n]
      val airQ = known.q[n] * first.i[n] - known.i[n] * first.q[n]
      sumI = sumI + second[n] * (unknown.i[n] * airI + unknown.q[n] * airQ)
      sumQ = sumQ + second[n] * (unknown.q[n] * airI - unknown.i[n] * airQ)
      total = total + sqrt((airI * airI + airQ * airQ) * (unknown.i[n] * unknown.i[n] + unknown.q[n] * unknown.q[n]))
    }
    return sqrt(sumI * sumI + sumQ * sumQ) / (total + 1e-12)
  }
}

// The 62 tones around the middle one, which is left empty.
fun lteBin(n: Int) = if (n < 31) LTE_SYMBOL - 31 + n else n - 30

fun lteFirst(root: Int): Wave {
  val angles = DoubleArray(62) { n -> -PI * root * (if (n < 31) n * (n + 1) else (n + 1) * (n + 2)) / 63 }
  return Wave(FloatArray(62) { cos(angles[it]).toFloat() }, FloatArray(62) { sin(angles[it]).toFloat() }, 0.0)
}

fun lteSecond(number: Int, root: Int, half: Int): IntArray {
  val part = number / 30
  val row = (number + part * (part + 1) / 2) / 30
  val mixed = number + row * (row + 1) / 2
  val early = mixed % 31
  val late = (early + mixed / 31 + 1) % 31
  val one = if (half == 0) early else late
  val other = if (half == 0) late else early
  return IntArray(62) {
    val n = it / 2
    if (it % 2 == 0) LTE_S[(n + one) % 31] * LTE_C[(n + root) % 31]
    else LTE_S[(n + other) % 31] * LTE_C[(n + root + 3) % 31] * LTE_Z[(n + one % 8) % 31]
  }
}

private val LTE_S = lteSequence(2, 0)
private val LTE_C = lteSequence(3, 0)
private val LTE_Z = lteSequence(4, 2, 1, 0)

private fun lteSequence(vararg taps: Int): IntArray {
  val bits = IntArray(31)
  bits[4] = 1
  for (n in 5 until 31) bits[n] = taps.sumOf { bits[n - 5 + it] } % 2
  return IntArray(31) { 1 - 2 * bits[it] }
}

fun lteSymbol(tones: Wave): Wave {
  val i = FloatArray(LTE_SYMBOL)
  val q = FloatArray(LTE_SYMBOL)
  for (n in 0 until 62) {
    i[lteBin(n)] = tones.i[n] / sqrt(62f * LTE_SYMBOL)
    q[lteBin(n)] = tones.q[n] / sqrt(62f * LTE_SYMBOL)
  }
  Fourier(LTE_SYMBOL).backward(i, q)
  return Wave(i, q, LTE_RATE.toDouble())
}

const val GSM_RATE = 2_166_667
const val GSM_SHRINK = 4       // Leaves two samples for each bit
const val GSM_TONE = 280       // Samples in the tone, a little short of all of it
const val GSM_FRAME = 2_500    // Samples in one frame
const val GSM_LEAD = 36        // Samples to start early, as the start of the tone is not exact
const val GSM_TRAINING = "1011100101100010000001000000111100101101010001010111011000011011"
val GSM_CODE = intArrayOf(0b11001, 0b11011)

// 2G, still on for alarms, lifts, meters and trains. One channel of each mast sends a pure tone for phones to tune to, and
// in the next frame the colour codes that tell it from its neighbours. 3GPP TS 45.002 and 45.003.
class Masts2G(group: String, channels: List<Channel>) : ChannelDetector(group, channels, 180_000.0, 1024) {
  private class Tone(val start: Int, val turn: Double, val purity: Double)

  override fun sightingOn(channel: Channel, capture: Capture): Sighting? {
    val wave = capture.channel(channel.hz, 220_000.0, GSM_SHRINK)
    val tones = findTones(wave)
    if (tones.none { one -> tones.any { isRepeat(it.start - one.start + 60) } }) return null
    val use = if (channel.hz < 925_000_000) "Railway (GSM-R)" else "Public network"
    return Sighting(channel.name, channel.name, megahertz(channel.hz), capture.level(loudestPower(wave)),
      mapOf("Use" to use) + tones.firstNotNullOfOrNull { colourCodes(wave, it) }.orEmpty())
  }

  private fun isRepeat(apart: Int) = apart / GSM_FRAME in 10..11 && apart % GSM_FRAME < 120

  // During the tone the signal turns an eighth of a circle every sample. Anything else it sends turns both ways.
  private fun findTones(wave: Wave): List<Tone> {
    val turns = turnsOf(wave, 1)
    val (i, q, total) = listOf(turns.i, turns.q, strengthOf(turns)).map { sumsOf(it) }
    val found = ArrayList<Tone>()
    for (n in 1 until wave.size - GSM_TONE) {
      val a = i[n + GSM_TONE] - i[n]
      val b = q[n + GSM_TONE] - q[n]
      val purity = sqrt(a * a + b * b) / (total[n + GSM_TONE] - total[n] + 1e-12)
      if (purity < 0.9 || abs(atan2(b, a) - PI / 4) > 0.1) continue
      val same = found.lastOrNull()?.takeIf { n - it.start < GSM_TONE }
      if (same != null && same.purity >= purity) continue
      if (same != null) found.removeLast()
      found.add(Tone(n, atan2(b, a), purity))
    }
    return found
  }

  private fun colourCodes(wave: Wave, tone: Tone): Map<String, String>? {
    val start = tone.start + GSM_FRAME - GSM_LEAD
    if (start + 370 > wave.size) return null
    // Each bit turns the signal a quarter either way. Turning it back a quarter a bit leaves ones and zeros opposite.
    val upright = turned(wave.part(start, start + 370)) { -tone.turn * it }
    val signs = GSM_TRAINING.map { if (it == '1') -1 else 1 }
    fun match(samples: FloatArray, place: Int) = signs.indices.sumOf { (signs[it] * samples[place + 2 * it]).toDouble() }
    val training = (78..158).maxBy { match(upright.i, it).pow(2) + match(upright.q, it).pow(2) }
    val angle = atan2(match(upright.q, training), match(upright.i, training))
    val levels = turned(upright) { -angle }.i
    val coded = ((-39 until 0) + (64 until 103)).map { if (levels[training + 2 * it] < 0) 1 else 0 }  // Either side of the training
    val bits = mostLikely(coded.toIntArray(), GSM_CODE)
    if (remainder(bits, 0, 25, 0x175, 10, 0) xor numberFrom(bits, 25, 10) != 0x3ff) return null
    val codes = (7 downTo 2).map { bits[it] }.toIntArray()
    return mapOf("Network colour code" to numberFrom(codes, 0, 3).toString(), "Mast colour code" to numberFrom(codes, 3, 3).toString())
  }
}

fun gsmChannels() = channelsFrom(921_200_000, 959_800_000, 200_000) {
  val number = (it - 935_000_000) / 200_000
  "Channel " + if (number < 0) number + 1024 else number
}

const val TETRA_RATE = 2_304_000
const val TETRA_SHRINK = 32  // Leaves 72,000 samples a second
const val TETRA_SYMBOL = 4   // Samples in each symbol
const val TETRA_SURE = 0.95  // One wrong symbol in the short training still scores 0.91
const val MOST_DRIFT = 0.4   // Radians a symbol, about 1,100 Hz off frequency
const val TETRA_SLOTS = 3    // Ordinary slots to see before calling something TETRA without its announcement
const val SYNC_TRAINING = "11000001100111001110100111000001100111"
val SLOT_TRAINING = listOf("1101000011101001110100", "0111101001000011011110")
val TETRA_CODE = intArrayOf(0b10011, 0b11101, 0b10111, 0b11011)

// The digital network of emergency services, airports and transport. Only what every mast announces about itself is
// read: country, network and colour code. EN 300 392-2, chapters 8 and 9.
class Tetra(group: String, channels: List<Channel>) : ChannelDetector(group, channels, 25_000.0, 4096) {
  private class Match(val start: Int, val drift: Double)

  override fun sightingOn(channel: Channel, capture: Capture): Sighting? {
    val wave = smooth(capture.channel(channel.hz, 36_000.0, TETRA_SHRINK), rootCosine(0.35, TETRA_SYMBOL, 8))
    val turns = turnsOf(wave, TETRA_SYMBOL)  // TETRA keeps its bits in how far the signal turns over each symbol
    val announcement = findAnnouncement(turns)
    if (announcement == null && SLOT_TRAINING.sumOf { matches(turns, it).size } < TETRA_SLOTS) return null
    val network = announcement?.let { "Network ${it["Country code"]}-${it["Network code"]}" } ?: "Unknown network"
    return Sighting(channel.name, channel.name, network, capture.level(loudestPower(wave)), announcement.orEmpty())
  }

  // Being off frequency adds the same drift to every turn, so it does not spoil the match and can be read from it.
  private fun matches(turns: Wave, training: String): List<Match> {
    val expected = training.chunked(2).map { (if (it[0] == '1') -1 else 1) * (if (it[1] == '1') 3 * PI / 4 else PI / 4) }
    val c = FloatArray(expected.size) { cos(expected[it]).toFloat() }
    val s = FloatArray(expected.size) { sin(expected[it]).toFloat() }
    val strength = strengthOf(turns)
    val found = ArrayList<Match>()
    for (start in 0 until turns.size - expected.size * TETRA_SYMBOL) {
      var i = 0f
      var q = 0f
      var total = 0f
      for (n in expected.indices) {
        val at = start + n * TETRA_SYMBOL
        i = i + turns.i[at] * c[n] + turns.q[at] * s[n]
        q = q + turns.q[at] * c[n] - turns.i[at] * s[n]
        total = total + strength[at]
      }
      if (sqrt(i * i + q * q) < TETRA_SURE * total || abs(atan2(q, i)) > MOST_DRIFT) continue
      if (found.isEmpty() || start - found.last().start >= TETRA_SYMBOL) found.add(Match(start, atan2(q, i).toDouble()))
    }
    return found
  }

  private fun findAnnouncement(turns: Wave): Map<String, String>? {
    val bits = matches(turns, SYNC_TRAINING).firstNotNullOfOrNull { match ->
      val start = match.start - 60 * TETRA_SYMBOL  // It is the 60 symbols just before the training
      if (start < 0) null else (0..2).firstNotNullOfOrNull { decodeBlock(bitsAt(turns, start + it, match.drift)) }
    }
    if (bits == null) return null
    return mapOf(
      "Country code" to numberFrom(bits, 31, 10).toString(),
      "Network code" to numberFrom(bits, 41, 14).toString(),
      "Colour code" to numberFrom(bits, 4, 6).toString())
  }

  private fun bitsAt(turns: Wave, start: Int, drift: Double): IntArray {
    val upright = turned(turns.part(start, start + 60 * TETRA_SYMBOL)) { -drift }
    return IntArray(120) { if ((if (it % 2 == 0) upright.q else upright.i)[it / 2 * TETRA_SYMBOL] < 0) 1 else 0 }
  }

  // Undoes the scrambling, shuffling and error correction. Null if the check sum is wrong.
  private fun decodeBlock(received: IntArray): IntArray? {
    val scramble = tetraScramble(received.size)
    val coded = IntArray(4 * 80) { UNKNOWN }
    for (n in 1..received.size) {
      val from = (11 * n) % 120
      coded[tetraKept(n)] = received[from] xor scramble[from]
    }
    return mostLikely(coded, TETRA_CODE).takeIf { remainder(it, 0, 76, 0x1021, 16, 0xffff) == 0x1d0f }
  }
}

// Of every eight coded bits only the first, second and fifth are sent.
fun tetraKept(n: Int) = 8 * ((n - 1) / 3) + intArrayOf(0, 1, 4)[(n - 1) % 3]

fun tetraScramble(count: Int): IntArray {
  val taps = intArrayOf(32, 26, 23, 22, 16, 12, 11, 10, 8, 7, 5, 4, 2, 1)
  var register = 3
  return IntArray(count) {
    val bit = taps.fold(0) { sum, tap -> sum xor (register ushr (32 - tap)) }
    register = (register ushr 1) or (bit shl 31)
    bit and 1
  }
}
