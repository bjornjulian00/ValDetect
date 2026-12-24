package nl.valdetect

import kotlin.math.abs

// Digital walkie-talkies. Whoever talks keeps saying in the open who it is, to whom, and whether it is encrypted.
// ETSI TS 102 361-1, chapters 6 and 9 and annex B, and TS 102 361-2, chapter 7.

const val DMR_SYMBOL = 10       // Samples in each symbol
const val DMR_SYNC_SYMBOLS = 24
const val DMR_TURN = 288        // Symbols until the same radio sends again
const val DMR_EVERYONE = 0xFFFFFF

// Sync symbols are only ever the highest or the lowest of the four, so the first bit of each tells which.
class DmrSync(val from: String, val isData: Boolean, sync: Long) {
  val pattern = (0 until DMR_SYNC_SYMBOLS).joinToString("") { if ((sync shr (47 - 2 * it)) and 1L == 0L) "1" else "0" }
}

val DMR_SYNCS = listOf(
  DmrSync("Repeater", false, 0x755FD7DF75F7), DmrSync("Repeater", true, 0xDFF57D75DF5D),
  DmrSync("Handset", false, 0x7F7D5DD57DFD), DmrSync("Handset", true, 0xD5D7F77FD757),
  DmrSync("Handset", false, 0x5D577F7757FF), DmrSync("Handset", true, 0xF7FDD5DDFD55),
  DmrSync("Handset", false, 0x7DFFD5F55D5F), DmrSync("Handset", true, 0xD7557F5FF7F5))

fun dmrFrom(sound: FloatArray): Map<String, String> {
  val shaped = smooth(sound, rootCosine(0.2, DMR_SYMBOL, 8))
  val facts = LinkedHashMap<String, String>()
  for (start in 5 * DMR_SYMBOL until shaped.size - (DMR_SYNC_SYMBOLS + 5) * DMR_SYMBOL) {
    for (sync in DMR_SYNCS) {
      if (likeness(shaped, start, DMR_SYMBOL.toDouble(), sync.pattern) < SURE) continue
      facts["Sender"] = sync.from
      facts.putAll(if (sync.isData) colourCode(shaped, start) else callFrom(shaped, start))
    }
  }
  return facts
}

// The bits of some symbols, counted from the start of the sync. How far that swings tells how to read them.
private fun bitsAt(shaped: FloatArray, start: Int, symbols: Iterable<Int>): IntArray {
  val sync = FloatArray(DMR_SYNC_SYMBOLS) { shaped[start + it * DMR_SYMBOL] }
  val middle = (sync.max() + sync.min()) / 2
  val inner = sync.map { abs(it - middle) }.average() * 2 / 3
  val levels = symbols.map { shaped[start + it * DMR_SYMBOL] - middle }
  return levels.flatMap { listOf(if (it < 0) 1 else 0, if (abs(it) > inner) 1 else 0) }.toIntArray()
}

// Five symbols either side of the sync carry the colour code, its data type and 12 check bits.
private fun colourCode(shaped: FloatArray, start: Int): Map<String, String> {
  val received = numberFrom(bitsAt(shaped, start, (-5..-1) + (DMR_SYNC_SYMBOLS until DMR_SYNC_SYMBOLS + 5)), 0, 20)
  val word = (0..255).find { Integer.bitCount(received xor golay(it)) <= 2 } ?: return emptyMap()
  return mapOf("Colour code" to "${word shr 4}")
}

// The next four turns have a quarter of it each, where this one has its sync.
private fun callFrom(shaped: FloatArray, start: Int): Map<String, String> {
  if (start + (4 * DMR_TURN + DMR_SYNC_SYMBOLS) * DMR_SYMBOL > shaped.size) return emptyMap()
  val columns = bitsAt(shaped, start, (1..4).flatMap { turn -> (4 until 20).map { turn * DMR_TURN + it } }).toList().chunked(8)
  if (columns.any { it.sum() % 2 == 1 }) return emptyMap()
  val rows = List(7) { row -> columns.map { it[row] } }
  val call = bytesOf((rows.take(2).flatMap { it.take(11) } + rows.drop(2).flatMap { it.take(10) }).toIntArray())
  if (call.sum() % 31 != rows.drop(2).fold(0) { sum, row -> 2 * sum + row[10] }) return emptyMap()

  val kind = mapOf(0 to "Group", 3 to "Radio")[call[0] and 63] ?: return emptyMap()
  fun number(at: Int) = (call[at] shl 16) + (call[at + 1] shl 8) + call[at + 2]
  return mapOf(
    "Caller" to "Radio ${number(6)}",
    "Called" to if (number(3) == DMR_EVERYONE) "Everyone" else "$kind ${number(3)}",
    "Encryption" to if (call[2] and 64 != 0) "On" else "None")
}

// Golay (20,8): 8 bits, their remainder, and one more bit that makes the count of ones even.
fun golay(word: Int): Int {
  val code = (word shl 11) or remainder(bitsOf(word.toLong(), 8), 0, 8, 0x475, 11, 0)
  return (code shl 1) or (Integer.bitCount(code) and 1)
}
