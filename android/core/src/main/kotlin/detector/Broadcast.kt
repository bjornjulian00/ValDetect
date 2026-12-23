package detector

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

// FM radio stations, with the name and programme type they send alongside the music (RDS, EN 50067).

const val FM_RATE = 2_280_000
const val FM_SHRINK = 10      // Leaves 228,000 samples a second, four for each turn of the 57 kHz RDS carrier
const val FM_WIDTH = 180_000.0
const val RDS_SHRINK = 12     // And then 19,000, which is 16 for each bit
const val RDS_BIT = 16

val RDS_OFFSETS = intArrayOf(0x0fc, 0x198, 0x168, 0x1b4)  // Added to the check bits, so each of the four blocks is known by its place
const val RDS_OTHER_THIRD = 0x350
const val NOT_YET = '\u0000'

val PROGRAMMES = listOf("", "News", "Current affairs", "Information", "Sport", "Education", "Drama", "Culture", "Science",
  "Varied", "Pop", "Rock", "Easy listening", "Light classical", "Serious classical", "Other music", "Weather", "Finance",
  "Children", "Social affairs", "Religion", "Phone in", "Travel", "Leisure", "Jazz", "Country", "National music", "Oldies",
  "Folk", "Documentary", "Alarm test", "Alarm")

class Broadcast(override val group: String, private val channels: List<Channel>) : Detector {
  private val names = HashMap<Int, CharArray>()  // Arrives two letters at a time, so it takes a few visits to fill in

  override fun detect(capture: Capture): List<Sighting> {
    val spectrum = spectrumOf(capture.wave, 1024)
    return activeChannels(spectrum, capture, channels, FM_WIDTH / 2).mapNotNull { sightingOn(it, capture) }
  }

  private fun sightingOn(channel: Channel, capture: Capture): Sighting? {
    val wave = channel(capture.wave, capture.offsetOf(channel.hz), FM_WIDTH, FM_SHRINK)
    if (carrierShare(wave, FM_WIDTH) > BARE_CARRIER) return null
    val sound = frequencyOf(wave)
    val facts = readRds(rdsBits(sound), channel.hz)
    val name = facts.remove("Name") ?: channel.name
    val sighting = Sighting(channel.name, name, channel.name, capture.level(loudestPower(wave)))
    sighting.facts["Sound"] = if (isStereo(sound)) "Stereo" else "Mono"
    sighting.facts.putAll(facts)
    sighting.station = Station(channel.hz, Sound.WIDE_FM)
    return sighting
  }

  private fun isStereo(sound: FloatArray): Boolean {
    val part = sound.copyOf(minOf(sound.size, 22_800))
    return toneStrength(part, 19_000.0, 228_000.0) > 0.002
  }

  private fun rdsBits(sound: FloatArray): IntArray {
    val carrier = channel(Wave(sound, FloatArray(sound.size), 228_000.0), 57_000.0, 4_800.0, RDS_SHRINK)
    val symbols = biphase(uprightPart(carrier))
    val start = (0 until RDS_BIT).maxBy { offset -> (offset until symbols.size step RDS_BIT).sumOf { abs(symbols[it]).toDouble() } }
    val levels = (start until symbols.size step RDS_BIT).map { symbols[it] > 0 }
    return IntArray(maxOf(0, levels.size - 1)) { if (levels[it] != levels[it + 1]) 1 else 0 }
  }

  // The carrier flips between two opposite angles. Squaring hides the flips and leaves twice the angle.
  private fun uprightPart(carrier: Wave): FloatArray {
    var i = 0.0
    var q = 0.0
    for (n in 0 until carrier.size) {
      i = i + carrier.i[n] * carrier.i[n] - carrier.q[n] * carrier.q[n]
      q = q + 2 * carrier.i[n] * carrier.q[n]
    }
    val angle = atan2(q, i) / 2
    return FloatArray(carrier.size) { (carrier.i[it] * cos(angle) + carrier.q[it] * sin(angle)).toFloat() }
  }

  // Each bit is one way up for its first half and the other way up for its second.
  private fun biphase(wave: FloatArray): FloatArray {
    return FloatArray(maxOf(0, wave.size - RDS_BIT)) { start ->
      var sum = 0f
      for (n in 0 until RDS_BIT) sum = sum + wave[start + n] * sin(2 * PI * (n + 0.5) / RDS_BIT).toFloat()
      sum
    }
  }

  private fun readRds(bits: IntArray, hz: Int): MutableMap<String, String> {
    val facts = LinkedHashMap<String, String>()
    var start = 0
    while (start + 104 <= bits.size) {
      if (!isGroup(bits, start)) {
        start = start + 1
        continue
      }
      val second = numberFrom(bits, start + 26, 16)
      facts["Programme ID"] = "%04X".format(numberFrom(bits, start, 16))
      val programme = PROGRAMMES[(second shr 5) and 31]
      if (programme != "") facts["Programme"] = programme
      facts["Traffic news"] = if ((second shr 10) and 1 == 1) "Yes" else "No"
      if (second shr 12 == 0) addLetters(hz, second and 3, numberFrom(bits, start + 78, 16))
      start = start + 104
    }
    val name = names[hz] ?: return facts
    if (NOT_YET !in name && name.any { it != ' ' }) facts["Name"] = name.concatToString().trim()
    return facts
  }

  private fun addLetters(hz: Int, place: Int, letters: Int) {
    val name = names.getOrPut(hz) { CharArray(8) { NOT_YET } }
    val pair = listOf(letters shr 8, letters and 0xff)
    if (pair.any { it !in 32..126 }) return
    name[2 * place] = pair[0].toChar()
    name[2 * place + 1] = pair[1].toChar()
  }

  private fun isGroup(bits: IntArray, start: Int): Boolean {
    for (block in 0..3) {
      val check = rdsCheck(bits, start + 26 * block) xor numberFrom(bits, start + 26 * block + 16, 10)
      if (check == RDS_OFFSETS[block]) continue
      if (block == 2 && check == RDS_OTHER_THIRD) continue
      return false
    }
    return true
  }
}

fun rdsCheck(bits: IntArray, start: Int): Int {
  return remainder(bits, start, 16, 0x1b9, 10, 0)
}
