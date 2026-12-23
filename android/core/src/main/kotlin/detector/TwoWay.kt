package detector

import kotlin.math.abs
import kotlin.math.sqrt

const val TWO_WAY_RATE = 2_304_000
const val NARROW_SHRINK = 48     // Leaves 48,000 samples a second
const val VOICE_WIDTH = 12_500.0
const val DMR_SYMBOL = 10        // Samples in each symbol
const val DMR_SYNC_SYMBOLS = 24
const val SURE = 0.9             // How closely a known pattern has to match, out of 1
const val FM_SWING = 0.35        // FM is always as strong, so anything that swings more is something else
const val BARE_CARRIER = 0.9
const val EVEN_SWING = 0.2
const val TALK_BLOCK = 960        // A fiftieth of a second

// Inaudible tones that radios send so that a group only hears itself.
val PRIVACY_TONES = doubleArrayOf(
  67.0, 71.9, 74.4, 77.0, 79.7, 82.5, 85.4, 88.5, 91.5, 94.8, 97.4, 100.0, 103.5, 107.2, 110.9, 114.8, 118.8, 123.0,
  127.3, 131.8, 136.5, 141.3, 146.2, 151.4, 156.7, 162.2, 167.9, 173.8, 179.9, 186.2, 192.8, 203.5, 210.7, 218.1,
  225.7, 233.6, 241.8, 250.3)

// Sync symbols are only ever the highest or the lowest of the four, so the first bit of each tells which.
class DmrSync(val from: String, val isData: Boolean, sync: Long) {
  val pattern = (0 until DMR_SYNC_SYMBOLS).joinToString("") { if ((sync shr (47 - 2 * it)) and 1L == 0L) "1" else "0" }
}

val DMR_SYNCS = listOf(
  DmrSync("Repeater", false, 0x755FD7DF75F7),
  DmrSync("Repeater", true, 0xDFF57D75DF5D),
  DmrSync("Handset", false, 0x7F7D5DD57DFD),
  DmrSync("Handset", true, 0xD5D7F77FD757),
  DmrSync("Handset", false, 0x5D577F7757FF),
  DmrSync("Handset", true, 0xF7FDD5DDFD55),
  DmrSync("Handset", false, 0x7DFFD5F55D5F),
  DmrSync("Handset", true, 0xD7557F5FF7F5))

// Walkie-talkies and business radio: analogue FM, or DMR.
class TwoWay(override val group: String, private val channels: List<Channel>) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val spectrum = spectrumOf(capture.wave, 4096)
    return activeChannels(spectrum, capture, channels, VOICE_WIDTH).mapNotNull { sightingOn(it, capture) }
  }

  private fun sightingOn(channel: Channel, capture: Capture): Sighting? {
    val wide = channel(capture.wave, capture.offsetOf(channel.hz), 2 * VOICE_WIDTH, NARROW_SHRINK)
    val narrow = smooth(wide, lowPass(VOICE_WIDTH / 2, wide.rate, 65))
    val sound = frequencyOf(narrow)
    val sighting = Sighting(channel.name, channel.name, megahertz(channel.hz), capture.level(loudestPower(narrow)))
    val digital = findDmr(sound)
    if (digital.isNotEmpty()) {
      sighting.facts["Type"] = "Digital (DMR)"
      sighting.facts.putAll(digital)
      return sighting
    }
    if (swingOf(narrow) > FM_SWING || carrierShare(wide, VOICE_WIDTH) > BARE_CARRIER) return null
    val spoken = whileLoud(sound, strengthOf(narrow))
    val tone = findTone(spoken)
    if (tone == "None" && isEven(spoken)) {
      sighting.facts["Type"] = "Digital, not DMR"
      return sighting
    }
    sighting.facts["Type"] = "Analogue FM"
    sighting.facts["Privacy tone"] = tone
    sighting.station = Station(channel.hz, Sound.NARROW_FM)
    return sighting
  }

  // Data keeps swinging just as far, while speech rises and falls with every word.
  private fun isEven(sound: FloatArray): Boolean {
    val swings = blocksOf(sound).map { block -> sqrt(block.sumOf { it.toDouble() * it } / TALK_BLOCK).toFloat() }
    return spreadOf(swings.toFloatArray()) < EVEN_SWING
  }

  // Leaves out the noise from before the button was pressed and after it was let go.
  private fun whileLoud(sound: FloatArray, strength: FloatArray): FloatArray {
    val levels = blocksOf(strength).map { it.average() }
    return blocksOf(sound).filterIndexed { n, _ -> levels[n] > levels.max() / 2 }.flatMap { it.toList() }.toFloatArray()
  }

  private fun blocksOf(samples: FloatArray): List<FloatArray> {
    return List(samples.size / TALK_BLOCK) { samples.copyOfRange(it * TALK_BLOCK, (it + 1) * TALK_BLOCK) }
  }

  private fun findTone(sound: FloatArray): String {
    val shrink = 48
    val slow = FloatArray(sound.size / shrink) { block ->
      var sum = 0f
      for (n in 0 until shrink) sum = sum + sound[block * shrink + n]
      sum / shrink
    }
    val middle = slow.average().toFloat()
    for (n in slow.indices) slow[n] = slow[n] - middle
    val best = PRIVACY_TONES.maxBy { toneStrength(slow, it, 1000.0) }
    if (toneStrength(slow, best, 1000.0) < 0.3) return "None"
    return "$best Hz"
  }

  private fun findDmr(sound: FloatArray): Map<String, String> {
    val shaped = smooth(sound, rootCosine(0.2, DMR_SYMBOL, 8))
    val facts = LinkedHashMap<String, String>()
    for (start in 5 * DMR_SYMBOL until shaped.size - (DMR_SYNC_SYMBOLS + 5) * DMR_SYMBOL) {
      for (sync in DMR_SYNCS) {
        if (likeness(shaped, start, DMR_SYMBOL.toDouble(), sync.pattern) < SURE) continue
        facts["Sent by"] = sync.from
        if (!sync.isData) continue
        val colour = colourCode(shaped, start)
        if (colour >= 0) facts["Colour code"] = colour.toString()
      }
    }
    return facts
  }

  // Five symbols either side of the sync carry the colour code, its data type and 12 check bits.
  private fun colourCode(shaped: FloatArray, start: Int): Int {
    val sync = FloatArray(DMR_SYNC_SYMBOLS) { shaped[start + it * DMR_SYMBOL] }
    val middle = (sync.max() + sync.min()) / 2
    val inner = sync.map { abs(it - middle) }.average() * 2 / 3
    val bits = IntArray(20)
    for (n in 0 until 10) {
      val symbol = if (n < 5) n - 5 else n - 5 + DMR_SYNC_SYMBOLS
      val value = shaped[start + symbol * DMR_SYMBOL] - middle
      bits[2 * n] = if (value < 0) 1 else 0
      bits[2 * n + 1] = if (abs(value) > inner) 1 else 0
    }
    val received = numberFrom(bits, 0, 20)
    for (word in 0..255) {
      if (Integer.bitCount(received xor golay(word)) <= 2) return word shr 4
    }
    return -1
  }
}

// Golay (20,8): 8 bits, their remainder, and one more bit that makes the count of ones even.
fun golay(word: Int): Int {
  val bits = IntArray(8) { (word shr (7 - it)) and 1 }
  val code = (word shl 11) or remainder(bits, 0, 8, 0x475, 11, 0)
  return (code shl 1) or (Integer.bitCount(code) and 1)
}
