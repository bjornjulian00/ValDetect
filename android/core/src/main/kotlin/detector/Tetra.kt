package detector

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// TETRA, the digital network of emergency services, airports and transport. Only what every mast announces about
// itself is read: country, network and colour code. EN 300 392-2, chapters 8 and 9.

const val TETRA_RATE = 2_304_000
const val TETRA_SHRINK = 32  // Leaves 72,000 samples a second
const val TETRA_SYMBOL = 4   // Samples in each symbol
const val TETRA_WIDTH = 25_000.0
const val TETRA_SURE = 0.95  // One wrong symbol in the short training still scores 0.91
const val MOST_DRIFT = 0.4   // Radians a symbol, about 1,100 Hz off frequency
const val TETRA_SLOTS = 3    // Ordinary slots to see before calling something TETRA without its announcement

const val SYNC_TRAINING = "11000001100111001110100111000001100111"
val SLOT_TRAINING = listOf("1101000011101001110100", "0111101001000011011110")

class Tetra(override val group: String, private val channels: List<Channel>) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val spectrum = spectrumOf(capture.wave, 4096)
    return activeChannels(spectrum, capture, channels, TETRA_WIDTH).mapNotNull { sightingOn(it, capture) }
  }

  private fun sightingOn(channel: Channel, capture: Capture): Sighting? {
    val wave = smooth(channel(capture.wave, capture.offsetOf(channel.hz), 36_000.0, TETRA_SHRINK), rootCosine(0.35, TETRA_SYMBOL, 8))
    val turns = turnsOf(wave)
    val sighting = Sighting(channel.name, channel.name, "TETRA carrier", capture.level(loudestPower(wave)))
    val announcement = findAnnouncement(turns)
    if (announcement != null) sighting.facts.putAll(announcement)
    if (announcement == null && SLOT_TRAINING.sumOf { matches(turns, it).size } < TETRA_SLOTS) return null
    return sighting
  }

  // How far the signal turned over each symbol, which is where TETRA keeps its bits.
  private fun turnsOf(wave: Wave): Wave {
    val i = FloatArray(wave.size)
    val q = FloatArray(wave.size)
    for (n in TETRA_SYMBOL until wave.size) {
      val m = n - TETRA_SYMBOL
      i[n] = wave.i[n] * wave.i[m] + wave.q[n] * wave.q[m]
      q[n] = wave.q[n] * wave.i[m] - wave.i[n] * wave.q[m]
    }
    return Wave(i, q, wave.rate)
  }

  private class Match(val start: Int, val drift: Double)

  // Being off frequency adds the same drift to every turn, so it does not spoil the match and can be read from it.
  private fun matches(turns: Wave, training: String): List<Match> {
    val expected = training.chunked(2).map { angleOf(it) }
    val c = FloatArray(expected.size) { cos(expected[it]).toFloat() }
    val s = FloatArray(expected.size) { sin(expected[it]).toFloat() }
    val found = ArrayList<Match>()
    for (start in 0 until turns.size - expected.size * TETRA_SYMBOL) {
      var i = 0f
      var q = 0f
      var total = 0f
      for (n in expected.indices) {
        val at = start + n * TETRA_SYMBOL
        i = i + turns.i[at] * c[n] + turns.q[at] * s[n]
        q = q + turns.q[at] * c[n] - turns.i[at] * s[n]
        total = total + sqrt(turns.i[at] * turns.i[at] + turns.q[at] * turns.q[at])
      }
      if (sqrt(i * i + q * q) < TETRA_SURE * total) continue
      val drift = atan2(q, i).toDouble()
      if (abs(drift) > MOST_DRIFT) continue
      if (found.isNotEmpty() && start - found.last().start < TETRA_SYMBOL) continue
      found.add(Match(start, drift))
    }
    return found
  }

  private fun angleOf(pair: String): Double {
    val size = if (pair[1] == '1') 3 * PI / 4 else PI / 4
    return if (pair[0] == '1') -size else size
  }

  private fun findAnnouncement(turns: Wave): Map<String, String>? {
    for (match in matches(turns, SYNC_TRAINING)) {
      for (nudge in 0..2) {
        val start = match.start + nudge - 60 * TETRA_SYMBOL  // It is the 60 symbols just before the training
        if (start < 0) continue
        val bits = decodeBlock(bitsAt(turns, start, 60, match.drift)) ?: continue
        return mapOf(
          "Country code" to numberFrom(bits, 31, 10).toString(),
          "Network code" to numberFrom(bits, 41, 14).toString(),
          "Colour code" to numberFrom(bits, 4, 6).toString())
      }
    }
    return null
  }

  private fun bitsAt(turns: Wave, start: Int, symbols: Int, drift: Double): IntArray {
    val bits = IntArray(2 * symbols)
    for (n in 0 until symbols) {
      val at = start + n * TETRA_SYMBOL
      val i = turns.i[at] * cos(drift) + turns.q[at] * sin(drift)
      val q = turns.q[at] * cos(drift) - turns.i[at] * sin(drift)
      bits[2 * n] = if (q < 0) 1 else 0
      bits[2 * n + 1] = if (i < 0) 1 else 0
    }
    return bits
  }

  // Undoes the scrambling, shuffling and error correction. Null if the check sum is wrong.
  private fun decodeBlock(received: IntArray): IntArray? {
    val scramble = tetraScramble(received.size)
    val coded = IntArray(4 * 80) { UNKNOWN }
    for (n in 1..received.size) {
      val from = (11 * n) % 120
      coded[tetraKept(n)] = received[from] xor scramble[from]
    }
    val bits = mostLikely(coded, TETRA_CODE)
    if (remainder(bits, 0, 76, 0x1021, 16, 0xffff) != 0x1d0f) return null
    return bits
  }
}

val TETRA_CODE = intArrayOf(0b10011, 0b11101, 0b10111, 0b11011)

// Of every eight coded bits only the first, second and fifth are sent.
fun tetraKept(n: Int): Int {
  return 8 * ((n - 1) / 3) + intArrayOf(0, 1, 4)[(n - 1) % 3]
}

fun tetraScramble(count: Int): IntArray {
  val taps = intArrayOf(32, 26, 23, 22, 16, 12, 11, 10, 8, 7, 5, 4, 2, 1)
  var register = 3
  return IntArray(count) {
    var bit = 0
    for (tap in taps) bit = bit xor (register ushr (32 - tap))
    register = (register ushr 1) or (bit shl 31)
    bit and 1
  }
}
