package detector

import kotlin.math.*

// Voices: walkie-talkies, business and marine radio on FM or DMR, and pilots on AM. And how to hear them.

const val TWO_WAY_RATE = 2_304_000
const val NARROW_SHRINK = 48     // Leaves 48,000 samples a second
const val VOICE_WIDTH = 12_500.0
const val AIRBAND_WIDTH = 6_000.0
const val CARRIER_BINS = 1024
const val DMR_SYMBOL = 10        // Samples in each symbol
const val DMR_SYNC_SYMBOLS = 24
const val SURE = 0.9             // How closely a known pattern has to match, out of 1
const val FM_SWING = 0.35        // FM is always as strong, so anything that swings more is something else
const val BARE_CARRIER = 0.9
const val AM_CARRIER = 0.6       // Even the loudest sound leaves two thirds of the power in the carrier
const val AM_SOUND = 0.2         // Below this it is a bare carrier, or too weak to tell
const val EVEN_SWING = 0.2
const val TALK_BLOCK = 960       // A fiftieth of a second

const val PLAY_RATE = 240_000
const val PLAY_GAIN = 297
const val PLAY_SECONDS = 0.1
const val SOUND_RATE = 48_000
const val SOUND_SHRINK = PLAY_RATE / SOUND_RATE
const val SOUND_TAPS = 161
const val SQUELCH = 4.0          // Times louder than the air beside it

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
  DmrSync("Repeater", false, 0x755FD7DF75F7), DmrSync("Repeater", true, 0xDFF57D75DF5D),
  DmrSync("Handset", false, 0x7F7D5DD57DFD), DmrSync("Handset", true, 0xD5D7F77FD757),
  DmrSync("Handset", false, 0x5D577F7757FF), DmrSync("Handset", true, 0xF7FDD5DDFD55),
  DmrSync("Handset", false, 0x7DFFD5F55D5F), DmrSync("Handset", true, 0xD7557F5FF7F5))

// How much of a channel's power is one steady tone, from 0 to 1. AM always keeps most of its power there, and a tone with
// nothing else is usually a whistle from the dongle or a charger.
fun carrierShare(wave: Wave, width: Double): Double {
  val spectrum = spectrumOf(wave, CARRIER_BINS)
  val total = spectrum.powerAt(0.0, width) - spectrum.floor * width / spectrum.binHz
  val bins = (width / 2 / spectrum.binHz).toInt()
  return (-bins..bins).maxOf { spectrum.powerAt(it * spectrum.binHz, 3 * spectrum.binHz) } / total
}

// How much the strength swings around its average, where the signal is loudest.
private fun swingOf(wave: Wave) = spreadOf(blocksOf(strengthOf(wave), minOf(wave.size, (wave.rate / 20).toInt())).maxBy { it.sum() })

// The usual distance from the average, as a share of the average.
private fun spreadOf(samples: FloatArray): Double {
  val average = samples.average()
  return sqrt(samples.sumOf { (it - average) * (it - average) } / samples.size) / average
}

class TwoWay(group: String, channels: List<Channel>) : ChannelDetector(group, channels, VOICE_WIDTH, 4096) {
  override fun sightingOn(channel: Channel, capture: Capture): Sighting? {
    val wide = capture.channel(channel.hz, 2 * VOICE_WIDTH, NARROW_SHRINK)
    val narrow = smooth(wide, lowPass(VOICE_WIDTH / 2, wide.rate, 65))
    val sound = frequencyOf(narrow)
    val level = capture.level(loudestPower(narrow))
    fun sighting(facts: Map<String, String>, station: Station? = null) =
      Sighting(channel.name, channel.name, megahertz(channel.hz), level, facts, station)

    val dmr = findDmr(sound)
    if (dmr.isNotEmpty()) return sighting(mapOf("Type" to "Digital (DMR)") + dmr)
    if (swingOf(narrow) > FM_SWING || carrierShare(wide, VOICE_WIDTH) > BARE_CARRIER) return null
    val spoken = whileLoud(sound, strengthOf(narrow))
    val tone = findTone(spoken)
    if (tone == null && isEven(spoken)) return if (pagesIn(sound) == null) sighting(mapOf("Type" to "Other digital")) else null
    return sighting(mapOf("Type" to "Analogue FM", "Privacy tone" to (tone ?: "None")), Station(channel.hz, Sound.NARROW_FM))
  }

  // Data keeps swinging just as far, while speech rises and falls with every word.
  private fun isEven(sound: FloatArray): Boolean {
    val swings = blocksOf(sound, TALK_BLOCK).map { block -> sqrt(block.sumOf { it.toDouble() * it } / TALK_BLOCK).toFloat() }
    return spreadOf(swings.toFloatArray()) < EVEN_SWING
  }

  // Leaves out the noise from before the button was pressed and after it was let go.
  private fun whileLoud(sound: FloatArray, strength: FloatArray): FloatArray {
    val levels = blocksOf(strength, TALK_BLOCK).map { it.average() }
    return blocksOf(sound, TALK_BLOCK).filterIndexed { n, _ -> levels[n] > levels.max() / 2 }.flatMap { it.toList() }.toFloatArray()
  }

  private fun findTone(sound: FloatArray): String? {
    val slow = blocksOf(sound, 48).map { it.average() }
    val middle = slow.average()
    val even = FloatArray(slow.size) { (slow[it] - middle).toFloat() }
    val best = PRIVACY_TONES.maxBy { toneShare(even, it, 1000.0) }
    return if (toneShare(even, best, 1000.0) < 0.3) null else "$best Hz"
  }

  private fun findDmr(sound: FloatArray): Map<String, String> {
    val shaped = smooth(sound, rootCosine(0.2, DMR_SYMBOL, 8))
    val facts = LinkedHashMap<String, String>()
    for (start in 5 * DMR_SYMBOL until shaped.size - (DMR_SYNC_SYMBOLS + 5) * DMR_SYMBOL) {
      for (sync in DMR_SYNCS) {
        if (likeness(shaped, start, DMR_SYMBOL.toDouble(), sync.pattern) < SURE) continue
        facts["Sender"] = sync.from
        if (sync.isData) colourCode(shaped, start)?.let { facts["Colour code"] = it.toString() }
      }
    }
    return facts
  }

  // Five symbols either side of the sync carry the colour code, its data type and 12 check bits.
  private fun colourCode(shaped: FloatArray, start: Int): Int? {
    val sync = FloatArray(DMR_SYNC_SYMBOLS) { shaped[start + it * DMR_SYMBOL] }
    val middle = (sync.max() + sync.min()) / 2
    val inner = sync.map { abs(it - middle) }.average() * 2 / 3
    val symbols = (-5..-1) + (DMR_SYNC_SYMBOLS until DMR_SYNC_SYMBOLS + 5)
    val bits = symbols.map { shaped[start + it * DMR_SYMBOL] - middle }.flatMap { listOf(if (it < 0) 1 else 0, if (abs(it) > inner) 1 else 0) }
    val received = numberFrom(bits.toIntArray(), 0, 20)
    return (0..255).find { Integer.bitCount(received xor golay(it)) <= 2 }?.shr(4)
  }
}

// Golay (20,8): 8 bits, their remainder, and one more bit that makes the count of ones even.
fun golay(word: Int): Int {
  val code = (word shl 11) or remainder(bitsOf(word.toLong(), 8), 0, 8, 0x475, 11, 0)
  return (code shl 1) or (Integer.bitCount(code) and 1)
}

// Pilots and control towers.
class Airband(group: String, channels: List<Channel>) : ChannelDetector(group, channels, AIRBAND_WIDTH, 4096) {
  override fun sightingOn(channel: Channel, capture: Capture): Sighting? {
    val wide = capture.channel(channel.hz, 2 * AIRBAND_WIDTH, NARROW_SHRINK)
    if (carrierShare(wide, AIRBAND_WIDTH) < AM_CARRIER) return null
    val wave = smooth(wide, lowPass(AIRBAND_WIDTH / 2, wide.rate, 129))
    if (swingOf(wave) < AM_SOUND) return null
    return Sighting(channel.name, channel.name, "AM voice", capture.level(loudestPower(wave)), station = Station(channel.hz, Sound.AM))
  }
}

// Channels 8.33 kHz apart go by names that end in 5, 10 or 15 thousandths, and 25 kHz ones by their frequency.
fun airbandChannels() = List(760 * 3) {
  val name = 118_000 + it / 3 * 25 + it % 3 * 5
  Channel(118_000_000 + (it * 25_000 / 3.0).roundToInt(), "%d.%03d".format(name / 1000, name % 1000))
}

enum class Sound(val width: Double, val loudest: Float) {
  AM(8_000.0, 1f),
  NARROW_FM(12_500.0, 3_000f),
  WIDE_FM(30_000.0, 75_000f)
}

data class Station(val hz: Int, val sound: Sound)

// Turns an analogue signal into sound, one piece after another.
class Player(val station: Station) {
  private var left = Wave(FloatArray(0), FloatArray(0), 0.0)  // Not used up by the last piece
  private var before = Wave(FloatArray(1), FloatArray(1), 0.0)
  private var softened = 0f

  fun soundOf(capture: Capture): ShortArray {
    val samples = if (station.sound == Sound.WIDE_FM) wideSound(capture.wave) else narrowSound(capture.wave)
    return ShortArray(samples.size) { (samples[it] / station.sound.loudest * 24_000).coerceIn(-32_000f, 32_000f).toInt().toShort() }
  }

  private fun narrowSound(wave: Wave): FloatArray {
    val width = station.sound.width
    val narrow = shrink(wave, width)
    val inside = loudestPower(narrow) / width
    val outside = (loudestPower(wave) - loudestPower(narrow)) / (PLAY_RATE - width)
    if (inside < SQUELCH * outside) return FloatArray(narrow.size)
    if (station.sound == Sound.NARROW_FM) return shiftsOf(narrow)
    val strength = strengthOf(narrow)
    val average = strength.average().toFloat()
    return FloatArray(strength.size) { strength[it] / average - 1 }
  }

  // Stations boost the high notes, so they have to be softened again.
  private fun wideSound(wave: Wave): FloatArray {
    val shifts = shiftsOf(wave)
    val sound = shrink(Wave(shifts, FloatArray(shifts.size), wave.rate), station.sound.width).i
    return FloatArray(sound.size) {
      softened = softened + 0.34f * (sound[it] - softened)
      softened
    }
  }

  private fun shiftsOf(wave: Wave): FloatArray {
    val joined = Wave(before.i + wave.i, before.q + wave.q, wave.rate)
    before = wave.part(wave.size - 1, wave.size)
    return frequencyOf(joined).copyOfRange(1, joined.size)
  }

  private fun shrink(wave: Wave, width: Double): Wave {
    val joined = Wave(left.i + wave.i, left.q + wave.q, wave.rate)
    val out = channel(joined, 0.0, width, SOUND_SHRINK, SOUND_TAPS)
    left = joined.part(out.size * SOUND_SHRINK, joined.size)
    return out
  }
}
