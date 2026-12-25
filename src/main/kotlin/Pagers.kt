package nl.valdetect

import kotlin.math.*

// Pager networks, by POCSAG and FLEX. The app shows who is called and whether anyone can read along, and never what is said.

const val PAGER_CHECK = 0x369  // Both check every 32 bits with this
const val POCSAG_START = "01111100110100100001010111011000"
const val POCSAG_IDLE = 0x7a89c197
const val FLEX_START = "10100110110001101010101010101010"
const val FLEX_HEADER = 104    // Bits between the start and the first block: the speed, the time and two pauses
const val FLEX_BLOCK = 256
const val FLEX_BLOCKS = 11
const val P2000_HZ = 169_650_000

val FLEX_SPEEDS = mapOf(0x78f3 to 1_600, 0x84e7 to 3_200, 0x4f97 to 3_200, 0x215f to 6_400, 0xb383 to 6_400)
val FLEX_NUMBERS = 0x8001..0x1e0000  // The rest is for groups and for the network itself

class Pages(val protocol: String, val called: List<Int>, val letters: List<Int>) {
  // Text is mostly letters, digits and spaces, while a secret comes out as any sign at all.
  val isReadable = letters.size > 20 && letters.count { it.toChar().isLetterOrDigit() || it == ' '.code } > 0.8 * letters.size
}

class Pagers(group: String, channels: List<Channel>) : ChannelDetector(group, channels, VOICE_WIDTH, 4096) {
  override fun sightingOn(channel: Channel, capture: Capture): Sighting? {
    val wave = capture.channel(channel.hz, VOICE_WIDTH, NARROW_SHRINK)
    val pages = pagesIn(frequencyOf(wave)) ?: return null
    val name = if (channel.hz == P2000_HZ) "P2000" else "Pager network"
    return Sighting(channel.name, name, capture.level(loudestPower(wave)), mapOf(
      "Protocol" to pages.protocol,
      "Frequency" to channel.name,
      "Called" to pages.called.distinct().takeLast(8).joinToString { "%07d".format(it) },
      "Encryption" to if (pages.isReadable) "None" else null))
  }
}

fun pagesIn(sound: FloatArray) = listOf(512, 1_200, 2_400).firstNotNullOfOrNull { pocsagIn(sound, it) } ?: flexIn(sound)

// What follows every place where the sound opens this way, up to so many bits.
private fun messagesIn(sound: FloatArray, speed: Int, opening: String, most: Int): List<IntArray> {
  val spacing = SOUND_RATE.toDouble() / speed
  val soft = averaged(sound, (0.8 * spacing).toInt())
  val length = (opening.length * spacing).toInt()
  return messagesIn(soft.size - length, length) { start ->
    val count = minOf(most, ((soft.size - start) / spacing).toInt() - opening.length - 2)
    if (count < 32 || abs(likeness(soft, start, spacing, opening)) < SURE) null else bitsAfter(soft, start, spacing, opening, count)
  }
}

private fun wordsIn(bits: List<Int>) = bits.chunked(32).takeWhile { word ->
  word.size == 32 && word.sum() % 2 == 0 && remainder(word.toIntArray(), 0, 31, PAGER_CHECK, 10, 0) == 0
}

// Seven bits each, with the lowest first.
private fun lettersIn(words: List<List<Int>>) = words.flatten().chunked(7).filter { it.size == 7 }.map { lowFirst(it) }

private fun lowFirst(bits: List<Int>) = bits.foldRight(0) { bit, number -> number * 2 + bit }

// Eight pairs of words and then the start again. A pager only wakes for the pair that belongs to the last three bits of its number.
private fun pocsagIn(sound: FloatArray, speed: Int): Pages? {
  val called = ArrayList<Int>()
  val letters = ArrayList<Int>()
  val messages = messagesIn(sound, speed, POCSAG_START, Int.MAX_VALUE)
  for (message in messages) {
    val words = wordsIn(message.toList()).filterIndexed { n, _ -> n % 17 < 16 }
    for ((n, word) in words.withIndex()) {
      if (word[0] == 1 || numberFrom(word.toIntArray(), 0, 32) == POCSAG_IDLE) continue
      called.add(8 * numberFrom(word.toIntArray(), 1, 18) + n % 16 / 2)
      letters.addAll(lettersIn(words.drop(n + 1).takeWhile { it[0] == 1 }.map { it.slice(1..20) }))
    }
  }
  return if (messages.isEmpty()) null else Pages("POCSAG, $speed bit/s", called, letters)
}

// Blocks of eight words, which send the first bit of all eight, then the second, and so on. The first word says where the numbers are
// and where what belongs to them begins.
private fun flexIn(sound: FloatArray): Pages? {
  val called = ArrayList<Int>()
  val letters = ArrayList<Int>()
  val frames = messagesIn(sound, 1_600, FLEX_START, FLEX_HEADER + FLEX_BLOCKS * FLEX_BLOCK)
  val speed = frames.firstNotNullOfOrNull { FLEX_SPEEDS[numberFrom(it, 0, 16)] } ?: return null
  for (frame in frames.filter { speed == 1_600 }) {
    val blocks = flipped(frame).drop(FLEX_HEADER).chunked(FLEX_BLOCK).filter { it.size == FLEX_BLOCK }
    val words = wordsIn(blocks.flatMap { block -> (0 until FLEX_BLOCK).map { block[it % 32 * 8 + it / 32] } }).map { it.take(21) }
    val index = words.firstOrNull()?.takeIf { it.sum() in 1..20 }?.let { lowFirst(it) } ?: continue
    val first = 1 + (index shr 8 and 3)
    val second = index shr 10 and 63
    called.addAll(words.take(second).drop(first).map { lowFirst(it) }.filter { it in FLEX_NUMBERS }.map { it - 0x8000 })
    letters.addAll(lettersIn(words.drop(2 * second - first).filter { it.sum() in 1..20 }))
  }
  return Pages("FLEX, $speed bit/s", called, letters)
}
