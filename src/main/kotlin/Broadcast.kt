package nl.valdetect

import kotlin.math.*

// FM radio stations, with the name and programme type they send alongside the music (RDS, EN 50067).

const val FM_RATE = 2_280_000
const val FM_SHRINK = 10      // Leaves 228,000 samples a second, four for each turn of the 57 kHz RDS carrier
const val FM_WIDTH = 180_000.0
const val RDS_SHRINK = 12     // And then 19,000, which is 16 for each bit
const val RDS_BIT = 16
const val RDS_GROUP = 104     // Bits
const val RDS_OTHER_THIRD = 0x350
val RDS_OFFSETS = listOf(0x0fc, 0x198, 0x168, 0x1b4)  // Added to the check bits, so each of the four blocks is known by its place

val PROGRAMMES = listOf("", "News", "Current affairs", "Information", "Sport", "Education", "Drama", "Culture", "Science",
  "Varied", "Pop", "Rock", "Easy listening", "Light classical", "Serious classical", "Other music", "Weather", "Finance",
  "Children", "Social affairs", "Religion", "Phone in", "Travel", "Leisure", "Jazz", "Country", "National music", "Oldies",
  "Folk", "Documentary", "Alarm test", "Alarm")

class Broadcast(group: String, channels: List<Channel>) : ChannelDetector(group, channels, FM_WIDTH / 2, 1024) {
  private val names = HashMap<Int, Array<String?>>()  // Arrives two letters at a time, so it takes a few visits to fill in

  override fun sightingOn(channel: Channel, capture: Capture): Sighting? {
    val wave = capture.channel(channel.hz, FM_WIDTH, FM_SHRINK)
    if (carrierShare(wave, FM_WIDTH) > BARE_CARRIER) return null
    val sound = frequencyOf(wave)
    val isStereo = toneShare(sound.copyOf(minOf(sound.size, 22_800)), 19_000.0, 228_000.0) > 0.002
    val bits = rdsBits(sound)
    val groups = messagesIn(bits.size - RDS_GROUP + 1, RDS_GROUP) { start ->
      bits.copyOfRange(start, start + RDS_GROUP).takeIf { isGroup(it) }
    }
    val facts = mapOf("Sound" to if (isStereo) "Stereo" else "Mono") + groups.flatMap { readGroup(it, channel.hz) }
    val name = names[channel.hz]?.takeIf { null !in it }?.joinToString("")?.trim()
    return Sighting(channel.name, name?.ifEmpty { null } ?: channel.name, channel.name, capture.level(loudestPower(wave)), facts,
      Station(channel.hz, Sound.WIDE_FM))
  }

  private fun rdsBits(sound: FloatArray): IntArray {
    val carrier = channel(Wave(sound, FloatArray(sound.size), 228_000.0), 57_000.0, 4_800.0, RDS_SHRINK)
    val symbols = biphase(uprightPart(carrier))
    val start = (0 until RDS_BIT).maxBy { offset -> (offset until symbols.size step RDS_BIT).sumOf { abs(symbols[it]).toDouble() } }
    val levels = (start until symbols.size step RDS_BIT).map { symbols[it] > 0 }
    return levels.zipWithNext { one, next -> if (one != next) 1 else 0 }.toIntArray()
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
    return turned(carrier) { -angle }.i
  }

  // Each bit is one way up for its first half and the other way up for its second.
  private fun biphase(wave: FloatArray) = FloatArray(maxOf(0, wave.size - RDS_BIT)) { start ->
    var sum = 0f
    for (n in 0 until RDS_BIT) sum = sum + wave[start + n] * sin(2 * PI * (n + 0.5) / RDS_BIT).toFloat()
    sum
  }

  private fun isGroup(bits: IntArray) = (0..3).all { block ->
    val check = rdsCheck(bits, 26 * block) xor numberFrom(bits, 26 * block + 16, 10)
    check == RDS_OFFSETS[block] || block == 2 && check == RDS_OTHER_THIRD
  }

  private fun readGroup(bits: IntArray, hz: Int): List<Pair<String, String>> {
    val second = numberFrom(bits, 26, 16)
    val letters = listOf(numberFrom(bits, 78, 8), numberFrom(bits, 86, 8))
    if (second shr 12 == 0 && letters.all { it in 32..126 }) {
      names.getOrPut(hz) { arrayOfNulls(4) }[second and 3] = letters.joinToString("") { it.toChar().toString() }
    }
    val programme = PROGRAMMES[(second shr 5) and 31]
    return listOfNotNull(
      "Programme ID" to "%04X".format(numberFrom(bits, 0, 16)),
      ("Programme" to programme).takeIf { programme != "" },
      "Traffic news" to if ((second shr 10) and 1 == 1) "Yes" else "No")
  }
}

fun rdsCheck(bits: IntArray, start: Int) = remainder(bits, start, 16, 0x1b9, 10, 0)
