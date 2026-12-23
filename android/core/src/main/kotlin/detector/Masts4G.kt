package detector

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// 4G masts. Every cell repeats two short signals, 200 times a second, that together give its number from 0 to 503.
// 3GPP TS 36.211, section 6.11.

const val LTE_RATE = 1_920_000
const val LTE_SYMBOL = 128
const val LTE_HALF_FRAME = 9_600   // Samples between repeats
const val LTE_REPEATS = 4
const val LTE_SEARCH = 16_384      // Room for a half frame, and a power of two
const val LTE_BACK = 137           // From the first signal back to the second
const val LTE_FIRST_MATCH = 0.06   // Out of 1. Noise stays under 0.04
const val LTE_SECOND_MATCH = 0.45  // Out of 1. Noise stays under 0.3

val LTE_OFFSETS = (-600_000..600_000 step 100_000).toList()
val LTE_ROOTS = intArrayOf(25, 29, 34)

class Masts4G(override val group: String) : Detector {
  private val fourier = Fourier(LTE_SEARCH)
  private val symbol = Fourier(LTE_SYMBOL)
  private val wanted = LTE_OFFSETS.associateWith { offset -> LTE_ROOTS.map { spectrumFor(it, offset) } }

  private class Peak(val offset: Int, val root: Int, val at: Int, val match: Double)

  override fun detect(capture: Capture): List<Sighting> {
    val peaks = search(capture.wave)
    val best = peaks.maxBy { it.match }
    return peaks.filter { it.offset == best.offset && it.match > LTE_FIRST_MATCH }.mapNotNull { sightingOf(it, capture) }
  }

  private fun sightingOf(peak: Peak, capture: Capture): Sighting? {
    val cell = cellNumber(peak, capture.wave) ?: return null
    val hz = capture.hz + peak.offset
    val power = spectrumOf(capture.wave, 256).powerAt(peak.offset.toDouble(), 900_000.0)
    val sighting = Sighting("$hz $cell", "Cell $cell", megahertz(hz), capture.level(power))
    sighting.facts["Band"] = if (hz < 790_000_000) "28 (700 MHz)" else if (hz < 900_000_000) "20 (800 MHz)" else "8 (900 MHz)"
    return sighting
  }

  // The first signal, made for one of three roots and shifted to a possible carrier, ready to compare with.
  private fun spectrumFor(root: Int, offset: Int): Wave {
    val sent = lteSymbol(lteFirst(root))
    val i = FloatArray(LTE_SEARCH)
    val q = FloatArray(LTE_SEARCH)
    for (n in 0 until LTE_SYMBOL) {
      val angle = 2 * PI * offset * n / LTE_RATE
      i[n] = (sent.i[n] * cos(angle) - sent.q[n] * sin(angle)).toFloat()
      q[n] = (sent.i[n] * sin(angle) + sent.q[n] * cos(angle)).toFloat()
    }
    fourier.forward(i, q)
    return Wave(i, q, LTE_RATE.toDouble())
  }

  // The best match for every carrier and root, added up over a few repeats.
  private fun search(wave: Wave): List<Peak> {
    val totals = LTE_OFFSETS.associateWith { LTE_ROOTS.map { FloatArray(LTE_HALF_FRAME) } }
    for (repeat in 0 until LTE_REPEATS) {
      val start = repeat * LTE_HALF_FRAME
      val i = wave.i.copyOfRange(start, start + LTE_HALF_FRAME + LTE_SYMBOL).copyOf(LTE_SEARCH)
      val q = wave.q.copyOfRange(start, start + LTE_HALF_FRAME + LTE_SYMBOL).copyOf(LTE_SEARCH)
      val energy = energyAhead(i, q)
      fourier.forward(i, q)
      for (offset in LTE_OFFSETS) {
        for (root in LTE_ROOTS.indices) addMatches(i, q, wanted[offset]!![root], energy, totals[offset]!![root])
      }
    }
    return LTE_OFFSETS.flatMap { offset ->
      LTE_ROOTS.indices.map { root ->
        val total = totals[offset]!![root]
        val at = total.indices.maxBy { total[it] }
        Peak(offset, root, at, total[at].toDouble() / LTE_REPEATS)
      }
    }
  }

  private fun energyAhead(i: FloatArray, q: FloatArray): FloatArray {
    val energy = FloatArray(LTE_HALF_FRAME)
    var sum = 0.0
    for (n in 0 until LTE_HALF_FRAME + LTE_SYMBOL) {
      if (n >= LTE_SYMBOL) {
        val old = n - LTE_SYMBOL
        energy[old] = sum.toFloat() + 1e-9f
        sum = sum - i[old] * i[old] - q[old] * q[old]
      }
      sum = sum + i[n] * i[n] + q[n] * q[n]
    }
    return energy
  }

  // Multiplying two spectra and going back compares them at every starting point at once.
  private fun addMatches(i: FloatArray, q: FloatArray, sent: Wave, energy: FloatArray, total: FloatArray) {
    val a = FloatArray(LTE_SEARCH) { i[it] * sent.i[it] + q[it] * sent.q[it] }
    val b = FloatArray(LTE_SEARCH) { q[it] * sent.i[it] - i[it] * sent.q[it] }
    fourier.backward(a, b)
    val scale = 1f / LTE_SEARCH / LTE_SEARCH
    for (n in total.indices) total[n] = total[n] + (a[n] * a[n] + b[n] * b[n]) * scale / energy[n]
  }

  private fun cellNumber(peak: Peak, wave: Wave): Int? {
    val first = lteFirst(LTE_ROOTS[peak.root])
    val scores = Array(2) { DoubleArray(168) }
    for (repeat in 0 until LTE_REPEATS) {
      val at = peak.at + repeat * LTE_HALF_FRAME
      if (at < LTE_BACK || at + LTE_SYMBOL > wave.size) continue
      val known = tonesAt(wave, at, peak.offset)
      val unknown = tonesAt(wave, at - LTE_BACK, peak.offset)
      for (half in 0..1) {
        for (number in 0 until 168) {
          val second = lteSecond(number, peak.root, (half + repeat) % 2)
          scores[half][number] += agreement(known, unknown, first, second) / LTE_REPEATS
        }
      }
    }
    val best = (0 until 168).maxBy { maxOf(scores[0][it], scores[1][it]) }
    if (maxOf(scores[0][best], scores[1][best]) < LTE_SECOND_MATCH) return null
    return 3 * best + peak.root
  }

  private fun tonesAt(wave: Wave, start: Int, offset: Int): Wave {
    val i = FloatArray(LTE_SYMBOL)
    val q = FloatArray(LTE_SYMBOL)
    for (n in 0 until LTE_SYMBOL) {
      val angle = -2 * PI * (offset.toLong() * (start + n) % LTE_RATE) / LTE_RATE
      i[n] = (wave.i[start + n] * cos(angle) - wave.q[start + n] * sin(angle)).toFloat()
      q[n] = (wave.i[start + n] * sin(angle) + wave.q[start + n] * cos(angle)).toFloat()
    }
    symbol.forward(i, q)
    return Wave(FloatArray(62) { i[lteBin(it)] }, FloatArray(62) { q[lteBin(it)] }, wave.rate)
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
fun lteBin(n: Int): Int {
  return if (n < 31) LTE_SYMBOL - 31 + n else n - 30
}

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

private val LTE_S = lteSequence(intArrayOf(2, 0))
private val LTE_C = lteSequence(intArrayOf(3, 0))
private val LTE_Z = lteSequence(intArrayOf(4, 2, 1, 0))

private fun lteSequence(taps: IntArray): IntArray {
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
