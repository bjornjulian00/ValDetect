package detector

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// 2G masts, still on for alarms, lifts, meters and trains. One channel of each sends a pure tone for phones to tune
// to, and in the next frame the colour codes that tell it from its neighbours. 3GPP TS 45.002 and 45.003.

const val GSM_BITS = 270_833.0
const val GSM_RATE = 2_166_667
const val GSM_SHRINK = 4           // Leaves two samples for each bit
const val GSM_TONE = 280           // Samples in the tone, a little short of all of it
const val GSM_FRAME = 2_500        // Samples in one frame
const val GSM_TRAINING_AT = 42     // Bits into the burst after the tone
const val GSM_TRAINING = "1011100101100010000001000000111100101101010001010111011000011011"

val GSM_CODE = intArrayOf(0b11001, 0b11011)

class Masts2G(override val group: String, private val channels: List<Channel>) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val spectrum = spectrumOf(capture.wave, 1024)
    return activeChannels(spectrum, capture, channels, 180_000.0).mapNotNull { sightingOn(it, capture) }
  }

  private fun sightingOn(channel: Channel, capture: Capture): Sighting? {
    val wave = channel(capture.wave, capture.offsetOf(channel.hz), 220_000.0, GSM_SHRINK)
    val tones = findTones(wave)
    val isMast = tones.any { one -> tones.any { (it.start - one.start + 60) / GSM_FRAME in 10..11 && (it.start - one.start + 60) % GSM_FRAME < 120 } }
    if (!isMast) return null
    val sighting = Sighting(channel.name, channel.name, megahertz(channel.hz), capture.level(loudestPower(wave)))
    sighting.facts["Used for"] = if (channel.hz < 925_000_000) "Trains (GSM-R)" else "Phones and machines"
    tones.firstNotNullOfOrNull { colourCodes(wave, it) }?.let {
      sighting.facts["Network colour code"] = numberFrom(it, 0, 3).toString()
      sighting.facts["Mast colour code"] = numberFrom(it, 3, 3).toString()
    }
    return sighting
  }

  private class Tone(val start: Int, val turn: Double)

  // During the tone the signal turns an eighth of a circle every sample. Anything else it sends turns both ways.
  private fun findTones(wave: Wave): List<Tone> {
    val i = DoubleArray(wave.size + 1)
    val q = DoubleArray(wave.size + 1)
    val total = DoubleArray(wave.size + 1)
    for (n in 1 until wave.size) {
      val a = wave.i[n] * wave.i[n - 1] + wave.q[n] * wave.q[n - 1]
      val b = wave.q[n] * wave.i[n - 1] - wave.i[n] * wave.q[n - 1]
      i[n + 1] = i[n] + a
      q[n + 1] = q[n] + b
      total[n + 1] = total[n] + sqrt(a * a + b * b)
    }
    val found = ArrayList<Tone>()
    var best = 0.0
    for (n in 1 until wave.size - GSM_TONE) {
      val a = i[n + GSM_TONE] - i[n]
      val b = q[n + GSM_TONE] - q[n]
      val steady = sqrt(a * a + b * b) / (total[n + GSM_TONE] - total[n] + 1e-12)
      if (steady < 0.9 || abs(atan2(b, a) - PI / 4) > 0.1) continue
      val isSame = found.isNotEmpty() && n - found.last().start < GSM_TONE
      if (isSame && steady <= best) continue
      if (isSame) found.removeLast()
      found.add(Tone(n, atan2(b, a)))
      best = steady
    }
    return found
  }

  private fun colourCodes(wave: Wave, tone: Tone): IntArray? {
    val expected = tone.start + GSM_FRAME + 2 * GSM_TRAINING_AT
    if (expected + 250 > wave.size) return null
    val upright = straighten(wave, expected - 120, 370, tone.turn)
    val signs = FloatArray(GSM_TRAINING.length) { if (GSM_TRAINING[it] == '1') -1f else 1f }
    var best = 0.0
    var at = 0
    var angle = 0.0
    for (start in 2 * 39..2 * 39 + 80) {
      var i = 0.0
      var q = 0.0
      for (n in signs.indices) {
        i = i + signs[n] * upright.i[start + 2 * n]
        q = q + signs[n] * upright.q[start + 2 * n]
      }
      if (i * i + q * q <= best) continue
      best = i * i + q * q
      at = start
      angle = atan2(q, i)
    }
    val places = (0 until 39).map { at + 2 * (it - 39) } + (0 until 39).map { at + 2 * (it + 64) }
    val coded = places.map { if (upright.i[it] * cos(angle) + upright.q[it] * sin(angle) < 0) 1 else 0 }.toIntArray()
    val bits = mostLikely(coded, GSM_CODE)
    if (remainder(bits, 0, 25, 0x175, 10, 0) xor numberFrom(bits, 25, 10) != 0x3ff) return null
    return intArrayOf(bits[7], bits[6], bits[5], bits[4], bits[3], bits[2])
  }

  // Each bit turns the signal a quarter either way. Turning it back a quarter a bit leaves ones and zeros opposite.
  private fun straighten(wave: Wave, start: Int, count: Int, turn: Double): Wave {
    val i = FloatArray(count)
    val q = FloatArray(count)
    for (n in 0 until count) {
      val angle = -turn * n
      i[n] = (wave.i[start + n] * cos(angle) - wave.q[start + n] * sin(angle)).toFloat()
      q[n] = (wave.i[start + n] * sin(angle) + wave.q[start + n] * cos(angle)).toFloat()
    }
    return Wave(i, q, wave.rate)
  }
}

fun gsmChannels(): List<Channel> {
  return channelsFrom(921_200_000, 959_800_000, 200_000) {
    val number = (it - 935_000_000) / 200_000
    "Channel " + if (number < 0) number + 1024 else number
  }
}
