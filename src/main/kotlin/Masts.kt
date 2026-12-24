package nl.valdetect

import kotlin.math.*

// The masts of phone networks and of TETRA, by what each announces about itself.

const val CELL_RATE = 1_920_000
const val CELL_SYMBOL = 128
const val CELL_SEARCH = 2_048       // Places to compare at once, a power of two. Less what overlaps, whole steps fit a period
const val CELL_STEP = CELL_SEARCH - CELL_SYMBOL
const val CELL_ROOM = 2 * 168       // Second signals to tell apart
const val CELL_SURE = 0.55          // How well both signals match, added up. Noise stays under 0.48
const val PILOT_SURE = 0.003        // How much of what is heard is the pilot of 3G. In noise that stays under 0.0015

// A band that phones use: its number, from where to where masts send in MHz, and its first channel in 4G if it has any.
class Band(val number: Int, private val from: Int, private val to: Int, first: Int? = null) {
  val megahertz = from until to
  val channels = if (first == null) IntRange.EMPTY else first until first + 10 * (to - from)  // One every 100 kHz

  fun hzOf(channel: Int) = from * 1_000_000L + (channel - channels.first) * 100_000L
}

// Some overlap, so those of Europe come before those of America.
private val BANDS = listOf(
  Band(20, 791, 821, 6150), Band(28, 758, 803, 9210), Band(8, 925, 960, 3450), Band(75, 1432, 1517), Band(32, 1452, 1496, 9920),
  Band(3, 1805, 1880, 1200), Band(1, 2110, 2170, 0), Band(40, 2300, 2400, 38650), Band(38, 2570, 2620, 37750), Band(7, 2620, 2690, 2750),
  Band(78, 3300, 3800),
  Band(71, 617, 652, 68586), Band(29, 717, 728, 9660), Band(12, 729, 746, 5010), Band(17, 734, 746, 5730), Band(13, 746, 756, 5180),
  Band(14, 758, 768, 5280), Band(26, 859, 894, 8690), Band(5, 869, 894, 2400), Band(25, 1930, 1995, 8040), Band(2, 1930, 1990, 600),
  Band(66, 2110, 2200, 66436), Band(4, 2110, 2155, 1950), Band(30, 2350, 2360, 9770), Band(41, 2496, 2690, 39650),
  Band(48, 3550, 3700, 55240), Band(77, 3300, 4200), Band(46, 5150, 5925, 46790))

fun bandAt(hz: Number) = BANDS.find { (hz.toLong() / 1_000_000).toInt() in it.megahertz }?.number

fun bandOf4G(channel: Int) = BANDS.find { channel in it.channels }

fun bandName(group: String, number: Int?) = number?.let { if (group == "5G") "n$it" else "B$it" }

// From the number of a channel to its frequency. 3GPP TS 38.104, 25.104 and 45.005.
fun hzOf5G(channel: Int) = when (channel) {
  in 1..599_999 -> channel * 5_000L
  in 600_000..2_016_666 -> 3_000_000_000 + (channel - 600_000) * 15_000L
  in 2_016_667..3_279_165 -> 24_250_080_000 + (channel - 2_016_667) * 60_000L
  else -> null
}

fun hzOf3G(channel: Int) = when (channel) {
  in 2_937..3_088 -> 340_000_000 + channel * 200_000L
  in 10_562..10_838 -> channel * 200_000L
  else -> null
}

fun hzOf2G(channel: Int) = when (channel) {
  in 0..124 -> 935_000_000 + channel * 200_000L
  in 512..885 -> 1_805_200_000 + (channel - 512) * 200_000L
  in 955..1_023 -> 935_000_000 + (channel - 1_024) * 200_000L
  else -> null
}

// A place where the first signal of a cell seems to be.
class Peak(val offset: Int, val root: Int, val at: Int, val match: Double)

// What the cells of 3G, 4G and 5G keep repeating, so that phones can find them: a short signal made of tones 15 kHz apart.
interface CellSignals {
  val tones: List<Int>    // Counted from the middle of the signal
  val offsets: List<Int>  // From the middle of a capture to where that can be
  val firsts: List<Wave>  // The signals it can be, one for each root
  val period: Int         // Samples from one repeat to the next
  val repeats: Int
  val hope: Double        // How many times better than the average place the best has to match. Noise mostly stays under it
  fun cellAt(peak: Peak, wave: Wave): Int?
}

// The cells of 4G and 5G have a second signal close to the first, and only the two together give their number.
interface TwoSignals : CellSignals {
  val gap: Int  // Samples from the first signal to the second
  fun second(number: Int, root: Int, repeat: Int): FloatArray
  fun cellOf(number: Int, root: Int): Int

  override fun cellAt(peak: Peak, wave: Wave): Int? {
    val first = firsts[peak.root]
    val scores = DoubleArray(CELL_ROOM)
    for (repeat in 0 until repeats) {
      val at = peak.at + repeat * period
      if (at + gap < 0 || maxOf(at, at + gap) + CELL_SYMBOL > wave.size) continue
      val known = tonesOf(centred(wave, peak.offset, at, CELL_SYMBOL), tones)
      val unknown = tonesOf(centred(wave, peak.offset, at + gap, CELL_SYMBOL), tones)
      for (n in scores.indices) scores[n] += agreement(known, unknown, first, second(n, peak.root, repeat)) / repeats
    }
    val best = scores.indices.maxBy { scores[it] }
    return if (peak.match + scores[best] < CELL_SURE) null else cellOf(best, peak.root)
  }

  // The first signal shows what the air did to each tone, which can then be taken out of the second.
  private fun agreement(known: Wave, unknown: Wave, first: Wave, second: FloatArray): Double {
    var sumI = 0.0
    var sumQ = 0.0
    var total = 0.0
    for (n in second.indices) {
      val airI = known.i[n] * first.i[n] + known.q[n] * first.q[n]
      val airQ = known.q[n] * first.i[n] - known.i[n] * first.q[n]
      sumI = sumI + second[n] * (unknown.i[n] * airI + unknown.q[n] * airQ)
      sumQ = sumQ + second[n] * (unknown.q[n] * airI - unknown.i[n] * airQ)
      total = total + sqrt((airI * airI + airQ * airQ) * (unknown.i[n] * unknown.i[n] + unknown.q[n] * unknown.q[n]))
    }
    return sqrt(sumI * sumI + sumQ * sumQ) / (total + 1e-12)
  }
}

// 3GPP TS 36.211, section 6.11. The second signal differs between the two halves of a frame, so each number is in there twice.
object Lte : TwoSignals {
  override val tones = (-31..-1) + (1..31)
  override val offsets = (-600_000..600_000 step 100_000).toList()
  override val period = 9_600
  override val repeats = 4
  override val hope = 15.0
  override val gap = -137

  override val firsts = listOf(25, 29, 34).map { root ->
    val angles = List(62) { n -> -PI * root * (if (n < 31) n * (n + 1) else (n + 1) * (n + 2)) / 63 }
    Wave(FloatArray(62) { cos(angles[it]).toFloat() }, FloatArray(62) { sin(angles[it]).toFloat() }, 0.0)
  }

  override fun second(number: Int, root: Int, repeat: Int): FloatArray {
    val part = number / 2 / 30
    val row = (number / 2 + part * (part + 1) / 2) / 30
    val mixed = number / 2 + row * (row + 1) / 2
    val early = mixed % 31
    val late = (early + mixed / 31 + 1) % 31
    val (one, other) = if ((number + repeat) % 2 == 0) early to late else late to early
    return FloatArray(62) {
      val n = it / 2
      if (it % 2 == 0) S[(n + one) % 31] * C[(n + root) % 31]
      else S[(n + other) % 31] * C[(n + root + 3) % 31] * Z[(n + one % 8) % 31]
    }
  }

  override fun cellOf(number: Int, root: Int) = 3 * (number / 2) + root

  private val S = shifted("00001", 2, 0)
  private val C = shifted("00001", 3, 0)
  private val Z = shifted("00001", 4, 2, 1, 0)
}

// 3GPP TS 38.211, section 7.4.2. These sit on a raster of their own, at 50, 150 and 250 kHz above every 1.2 MHz.
object Nr : TwoSignals {
  override val tones = (-64..62).toList()
  override val offsets = listOf(-50_000, 50_000, 150_000)
  override val period = 38_400
  override val repeats = 2
  override val hope = 15.0
  override val gap = 274

  override val firsts = shifted("0110111", 4, 0).let { first ->
    List(3) { root -> Wave(FloatArray(127) { first[(it + 43 * root) % 127] }, FloatArray(127), 0.0) }
  }

  override fun second(number: Int, root: Int, repeat: Int): FloatArray {
    val one = 15 * (number / 112) + 5 * root
    return FloatArray(127) { ONE[(it + one) % 127] * OTHER[(it + number % 112) % 127] }
  }

  override fun cellOf(number: Int, root: Int) = 3 * number + root

  private val ONE = shifted("1000000", 4, 0)
  private val OTHER = shifted("1000000", 1, 0)
}

// 3GPP TS 25.211 and 25.213. The masts of a network share one frequency, and start each slot with the same signal: a pattern of 16
// chips, sent 16 times, some of those upside down. What tells the masts apart is a pilot that never stops, in one of 512 codes.
// A sample is as long as two chips, so everything is compared with the even chips and with the odd ones. The root says which.
object Umts : CellSignals {
  private val PATTERN = signsOf(bitsOf("0000001101010110"))
  private val FLIPS = signsOf(bitsOf("0001101100010100"))
  private val sequences by lazy { shifted("100000000000000000", 7, 0) to shifted("111111111111111111", 10, 7, 5, 0) }

  override val tones = (-64..63).toList()
  override val offsets = (-500_000..500_000 step 200_000).toList()
  override val period = 1_280
  override val repeats = 60
  override val hope = 2.0

  override val firsts = List(2) { root ->
    val chips = FloatArray(256) { (it - root).mod(256).let { n -> PATTERN[n % 16] * FLIPS[n / 16] / 16 } }
    tonesOf(Wave(chips, FloatArray(256), 0.0), tones)
  }

  // Two slots show which code fits best, and two whole frames whether it really does.
  override fun cellAt(peak: Peak, wave: Wave): Int? {
    val long = centred(wave, peak.offset, peak.at + peak.root, 30 * period)
    val short = long.part(0, 2 * period)
    val code = (0 until 512).maxBy { shareOf(short, pilot(it, peak.root)) }
    return code.takeIf { shareOf(long, pilot(it, peak.root)) > PILOT_SURE }
  }

  // One frame of the pilot with this code.
  fun pilot(code: Int, root: Int): Wave {
    val (x, y) = sequences
    fun chips(from: Int) = FloatArray(15 * period) { x[from + 2 * it + 16 * code] * y[from + 2 * it] }
    return Wave(chips(root), chips(root + 131_072), 0.0)
  }

  // How much of a signal is this pilot, in the slot of the frame where it fits best.
  private fun shareOf(signal: Wave, pilot: Wave): Double {
    val total = powerOf(signal, 0, signal.size) * signal.size * 2 * CELL_SYMBOL
    return (0 until 15).maxOf { slot -> matchFrom(slot * period, signal, pilot) } / total
  }

  // Compares one moment at a time, as a small error of the dongle keeps turning the signal, and adds up what stays the same.
  private fun matchFrom(start: Int, signal: Wave, pilot: Wave): Float {
    val i = FloatArray(signal.size / CELL_SYMBOL)
    val q = FloatArray(i.size)
    for (moment in i.indices) {
      val here = moment * CELL_SYMBOL
      val there = (start + here) % pilot.size
      var sumI = 0f
      var sumQ = 0f
      for (n in 0 until CELL_SYMBOL) {
        sumI = sumI + signal.i[here + n] * pilot.i[there + n] + signal.q[here + n] * pilot.q[there + n]
        sumQ = sumQ + signal.q[here + n] * pilot.i[there + n] - signal.i[here + n] * pilot.q[there + n]
      }
      i[moment] = sumI
      q[moment] = sumQ
    }
    val turns = turnsOf(Wave(i, q, 0.0), 1)
    return hypot(turns.i.sum(), turns.q.sum())
  }
}

// A sequence where each bit follows from a few of the ones before it.
private fun shifted(first: String, vararg taps: Int): FloatArray {
  val bits = bitsOf(first).copyOf((1 shl first.length) - 1)
  for (n in first.length until bits.size) bits[n] = taps.sumOf { bits[n - first.length + it] } % 2
  return signsOf(bits)
}

private fun signsOf(bits: IntArray) = FloatArray(bits.size) { 1f - 2 * bits[it] }

// The masts of 3G, 4G and 5G.
class Cells(override val group: String, private val signals: CellSignals) : Detector {
  // The first signal, made for one of the roots and shifted to a possible carrier, ready to compare with
  private inner class Wanted(val offset: Int, val root: Int) {
    val spectrum = spectrumFor(turned(symbolOf(signals.firsts[root], signals.tones)) { 2 * PI * offset * it / CELL_RATE })
  }

  private val fourier = Fourier(CELL_SEARCH)
  private val wanted = signals.offsets.flatMap { offset -> signals.firsts.indices.map { Wanted(offset, it) } }

  override fun detect(capture: Capture): List<Sighting> {
    if (capture.wave.size < signals.repeats * signals.period + CELL_SYMBOL) return emptyList()
    val peaks = search(capture.wave)
    val best = peaks.maxByOrNull { it.match } ?: return emptyList()
    return peaks.filter { it.offset == best.offset }.mapNotNull { sightingOf(it, capture) }.distinctBy { it.key }
  }

  private fun sightingOf(peak: Peak, capture: Capture): Sighting? {
    val cell = signals.cellAt(peak, capture.wave) ?: return null
    val hz = capture.hz + peak.offset
    val power = spectrumOf(capture.wave, 256).powerAt(peak.offset.toDouble(), 900_000.0)
    return Sighting("$hz $cell", "Cell $cell", megahertz(hz), capture.level(power), mapOf("Band" to bandName(group, bandAt(hz))))
  }

  private fun spectrumFor(wave: Wave): Wave {
    return Wave(wave.i.copyOf(CELL_SEARCH), wave.q.copyOf(CELL_SEARCH), wave.rate).also { fourier.forward(it.i, it.q) }
  }

  // The best match for every carrier and root, added up over a few repeats. Most places have no mast, so it gives up early.
  private fun search(wave: Wave): List<Peak> {
    val totals = wanted.map { FloatArray(signals.period) }
    fun standsOut(total: FloatArray) = total.max() > signals.hope * total.average()
    for (repeat in 0 until signals.repeats) {
      if (2 * repeat == signals.repeats && totals.none(::standsOut)) return emptyList()
      val from = repeat * signals.period
      for (start in 0 until signals.period step CELL_STEP) {
        val count = minOf(CELL_STEP, signals.period - start)
        val part = wave.part(from + start, from + start + count + CELL_SYMBOL)
        val energy = sumsOf(FloatArray(part.size) { part.i[it] * part.i[it] + part.q[it] * part.q[it] })
        val spectrum = spectrumFor(part)
        for (n in wanted.indices) addMatches(spectrum, wanted[n].spectrum, energy, totals[n], start, count)
      }
    }
    return wanted.zip(totals).filter { (_, total) -> standsOut(total) }.map { (it, total) ->
      val at = total.indices.maxBy { n -> total[n] }
      Peak(it.offset, it.root, at, total[at].toDouble() / signals.repeats)
    }
  }

  // Multiplying two spectra and going back compares them at every starting point at once.
  private fun addMatches(one: Wave, other: Wave, energy: DoubleArray, total: FloatArray, start: Int, count: Int) {
    val i = FloatArray(CELL_SEARCH) { one.i[it] * other.i[it] + one.q[it] * other.q[it] }
    val q = FloatArray(CELL_SEARCH) { one.q[it] * other.i[it] - one.i[it] * other.q[it] }
    fourier.backward(i, q)
    val scale = 1f / CELL_SEARCH / CELL_SEARCH
    for (n in 0 until count) {
      total[start + n] += (i[n] * i[n] + q[n] * q[n]) * scale / (energy[n + CELL_SYMBOL] - energy[n] + 1e-9).toFloat()
    }
  }
}

// One moment of a signal made of tones.
fun symbolOf(sizes: Wave, tones: List<Int>): Wave {
  val i = FloatArray(CELL_SYMBOL)
  val q = FloatArray(CELL_SYMBOL)
  val scale = sqrt(tones.size.toFloat() * CELL_SYMBOL)
  for ((n, tone) in tones.withIndex()) {
    i[tone.mod(CELL_SYMBOL)] = sizes.i[n] / scale
    q[tone.mod(CELL_SYMBOL)] = sizes.q[n] / scale
  }
  Fourier(CELL_SYMBOL).backward(i, q)
  return Wave(i, q, CELL_RATE.toDouble())
}

// The other way around.
private fun tonesOf(moment: Wave, tones: List<Int>): Wave {
  Fourier(moment.size).forward(moment.i, moment.q)
  val bins = tones.map { it.mod(moment.size) }
  return Wave(FloatArray(bins.size) { moment.i[bins[it]] }, FloatArray(bins.size) { moment.q[bins[it]] }, moment.rate)
}

// A part of a wave, with the signal that is this far from the middle moved to the middle.
private fun centred(wave: Wave, offset: Int, from: Int, count: Int): Wave {
  return turned(wave.part(from, from + count)) { -2 * PI * (offset.toLong() * (from + it) % CELL_RATE) / CELL_RATE }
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
val SLOT_TRAINING = listOf("1101000011101001110100", "0111101001000011011110")  // For a slot that is whole, and one in two halves
val TETRA_CODE = intArrayOf(0b10011, 0b11101, 0b10111, 0b11011)

// The digital network of emergency services, airports and transport. Only what every mast announces about itself is read: which
// network it is, and whether that is encrypted. EN 300 392-2, chapters 8, 9, 18 and 21.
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

  private fun findAnnouncement(turns: Wave): Map<String, String?>? {
    val syncs = matches(turns, SYNC_TRAINING)
    val network = syncs.firstNotNullOfOrNull { blockAt(turns, it, -60, 60, 11) } ?: return null
    val (country, code, colour) = listOf(numberFrom(network, 31, 10), numberFrom(network, 41, 14), numberFrom(network, 4, 6))

    // What it offers is in the last part of some slots, scrambled with the network's own numbers
    val scrambling = (country shl 22) or (code shl 8) or (colour shl 2) or 3
    val places = syncs.map { it to 34 } + matches(turns, SLOT_TRAINING[1]).map { it to 19 }
    val offer = places.firstNotNullOfOrNull { (match, away) ->
      blockAt(turns, match, away, 108, 101, scrambling)?.takeIf { numberFrom(it, 0, 4) == 8 }
    }
    return mapOf(
      "Country code" to "$country",
      "Network code" to "$code",
      "Colour code" to "$colour",
      "Location area" to offer?.let { "${numberFrom(it, 82, 14)}" },
      "Encryption" to offer?.let { if (it[122] == 1) "Offered by the network" else "None" })
  }

  // The message in the symbols this far from the training. Null if the check sum is wrong.
  private fun blockAt(turns: Wave, match: Match, away: Int, symbols: Int, shuffle: Int, scrambling: Int = 3): IntArray? {
    val start = match.start + away * TETRA_SYMBOL
    if (start < 0 || start + symbols * TETRA_SYMBOL + 2 > turns.size) return null
    return (0..2).firstNotNullOfOrNull { late ->
      val upright = turned(turns.part(start + late, start + late + symbols * TETRA_SYMBOL)) { -match.drift }
      val bits = IntArray(2 * symbols) { if ((if (it % 2 == 0) upright.q else upright.i)[it / 2 * TETRA_SYMBOL] < 0) 1 else 0 }
      decodeBlock(bits, shuffle, scrambling)
    }
  }

  // Undoes the scrambling, shuffling and error correction.
  private fun decodeBlock(received: IntArray, shuffle: Int, scrambling: Int): IntArray? {
    val scramble = tetraScramble(received.size, scrambling)
    val coded = IntArray(received.size / 3 * 8) { UNKNOWN }
    for (n in 1..received.size) {
      val from = (shuffle * n) % received.size
      coded[tetraKept(n)] = received[from] xor scramble[from]
    }
    return mostLikely(coded, TETRA_CODE).takeIf { remainder(it, 0, it.size - 4, 0x1021, 16, 0xffff) == 0x1d0f }
  }
}

// Of every eight coded bits only the first, second and fifth are sent.
fun tetraKept(n: Int) = 8 * ((n - 1) / 3) + intArrayOf(0, 1, 4)[(n - 1) % 3]

fun tetraScramble(count: Int, first: Int): IntArray {
  val taps = intArrayOf(32, 26, 23, 22, 16, 12, 11, 10, 8, 7, 5, 4, 2, 1)
  var register = first
  return IntArray(count) {
    val bit = taps.fold(0) { sum, tap -> sum xor (register ushr (32 - tap)) }
    register = (register ushr 1) or (bit shl 31)
    bit and 1
  }
}
