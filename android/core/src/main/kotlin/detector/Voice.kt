package detector

import kotlin.math.*

// Voices: walkie-talkies, business and marine radio on FM or DMR, pilots on AM, and wireless microphones. And how to hear them.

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

const val MIC_WIDTH = 200_000
const val MIC_STEP = 25_000
const val MIC_SHRINK = 8         // Leaves 288,000 samples a second
const val MIC_ALONE = 10.0       // Times louder than the air on either side
const val MIC_GONE = 50_000.0    // Hz, as only noise swings this far
const val PILOT = 0.5            // Share of its part of the sound
const val SPOKEN = 0.6           // Share of the sound that people can hear
const val TELEVISION_END = 694_000_000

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

private fun swingOf(sound: FloatArray) = sqrt(sound.sumOf { it.toDouble() * it } / sound.size)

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
    if (dmr.isNotEmpty()) return sighting(mapOf("Type" to "DMR") + dmr)
    if (swingOf(narrow) > FM_SWING || carrierShare(wide, VOICE_WIDTH) > BARE_CARRIER) return null
    val spoken = whileLoud(sound, strengthOf(narrow))
    val tone = findTone(spoken)
    if (tone == null && isEven(spoken)) return if (pagesIn(sound) == null) sighting(mapOf("Type" to "Other digital")) else null
    val facts = mapOf("Type" to "Analogue FM", "Privacy tone" to (tone ?: "None"), "Encryption" to "None")
    return sighting(facts, Station(channel.hz, Sound.NARROW_FM))
  }

  // Data keeps swinging just as far, while speech rises and falls with every word.
  private fun isEven(sound: FloatArray): Boolean {
    val swings = blocksOf(sound, TALK_BLOCK).map { swingOf(it).toFloat() }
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
    val levels = symbols.map { shaped[start + it * DMR_SYMBOL] - middle }
    val bits = levels.flatMap { listOf(if (it < 0) 1 else 0, if (abs(it) > inner) 1 else 0) }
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

// Wireless microphones and headphones. One stands alone, while the television beside it fills whole blocks.
class Microphones(override val group: String) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val spectrum = spectrumOf(capture.wave, 4096)
    fun power(hz: Int, width: Int) = spectrum.powerAt(capture.offsetOf(hz), width.toDouble())
    fun middleOf(hz: Int): Int {
      val powers = (-4..4).associateWith { power(hz + it * MIC_STEP, MIC_STEP) }
      return hz + MIC_STEP * (powers.entries.sumOf { it.key * it.value } / powers.values.sum()).roundToInt()
    }
    val alone = (capture.hz - 1_000_000..capture.hz + 1_000_000 step MIC_STEP).filter { hz ->
      power(hz, MIC_WIDTH) > MIC_ALONE * 4 * maxOf(power(hz - 6 * MIC_STEP, MIC_WIDTH / 4), power(hz + 6 * MIC_STEP, MIC_WIDTH / 4))
    }
    return alone.map { middleOf(middleOf(it)) }.distinct().mapNotNull { sightingAt(it, capture) }
  }

  private fun sightingAt(hz: Int, capture: Capture): Sighting? {
    val wave = capture.channel(hz, MIC_WIDTH.toDouble(), MIC_SHRINK)
    val sound = frequencyOf(wave)
    val middle = sound.average().toFloat()
    val tones = spectrumOf(Wave(FloatArray(sound.size) { sound[it] - middle }, FloatArray(sound.size), wave.rate), 2048)
    val pilot = pilotIn(tones, 30_000..35_000)
    val isStereo = pilotIn(tones, 17_000..21_000) != null
    if (pilot == null && !isStereo && carrierShare(wave, MIC_WIDTH.toDouble()) > BARE_CARRIER) return null
    val isSpoken = swingOf(wave) < FM_SWING && tones.powerAt(0.0, 30_000.0) > SPOKEN * tones.powerAt(0.0, 120_000.0)
    val isAnalogue = pilot != null || isStereo || isSpoken
    if (!isAnalogue && hz > TELEVISION_END) return null  // Up there it can be anything
    val name = if (isStereo) "Wireless headphones" else "Wireless microphone"
    return Sighting("$hz", name, megahertz(hz), capture.level(loudestPower(wave)), mapOf(
      "Type" to if (isAnalogue) "Analogue FM" else "Digital",
      "Pilot tone" to pilot?.let { "${(it / 1000.0).roundToInt()} kHz" },
      "Encryption" to if (isAnalogue) "None" else null), if (isAnalogue) Station(hz, Sound.MICROPHONE) else null)
  }

  // A steady tone too high to hear, by which a receiver knows its own microphone, or that there are two channels.
  private fun pilotIn(tones: Spectrum, range: IntRange): Int? {
    val best = (range.first + 500..range.last - 500 step 100).maxBy { tones.powerAt(it.toDouble(), 500.0) }
    val whole = tones.powerAt((range.first + range.last) / 2.0, (range.last - range.first).toDouble())
    return best.takeIf { tones.powerAt(it.toDouble(), 500.0) > PILOT * whole }
  }
}

enum class Sound(val width: Double, val loudest: Float) {
  AM(8_000.0, 1f),
  NARROW_FM(12_500.0, 3_000f),
  MICROPHONE(30_000.0, 30_000f),
  WIDE_FM(30_000.0, 75_000f)
}

data class Station(val hz: Int, val sound: Sound)

// Turns an analogue signal into sound, one piece after another.
class Player(val station: Station) {
  private var left = Wave(FloatArray(0), FloatArray(0), 0.0)  // Not used up by the last piece
  private var before = Wave(FloatArray(1), FloatArray(1), 0.0)
  private var softened = 0f

  fun soundOf(capture: Capture): ShortArray {
    val samples = if (station.sound >= Sound.MICROPHONE) wideSound(capture.wave) else narrowSound(capture.wave)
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

  // Stations and microphones boost the high notes, so they have to be softened again.
  private fun wideSound(wave: Wave): FloatArray {
    val shifts = shiftsOf(wave)
    if (station.sound == Sound.MICROPHONE && swingOf(shifts) > MIC_GONE) return FloatArray(wave.size / SOUND_SHRINK)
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
