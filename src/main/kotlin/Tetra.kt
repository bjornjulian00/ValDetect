package nl.valdetect

import kotlin.math.*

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
    return Sighting(channel.name, channel.name, capture.level(loudestPower(wave)), announcement.orEmpty())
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
      "Network" to "$country-$code",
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
