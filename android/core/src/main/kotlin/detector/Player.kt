package detector

// Turns an analogue signal into sound.

const val PLAY_RATE = 240_000
const val PLAY_GAIN = 297
const val PLAY_SECONDS = 0.1
const val SOUND_RATE = 48_000
const val SOUND_SHRINK = PLAY_RATE / SOUND_RATE
const val SOUND_TAPS = 161
const val SQUELCH = 4.0  // Times louder than the air beside it

enum class Sound(val width: Double, val loudest: Float) {
  AM(8_000.0, 1f),
  NARROW_FM(12_500.0, 3_000f),
  WIDE_FM(30_000.0, 75_000f)
}

data class Station(val hz: Int, val sound: Sound)

class Player(val station: Station) {
  private var left = Wave(FloatArray(0), FloatArray(0), PLAY_RATE.toDouble())  // Not used up by the last piece
  private var before = Wave(FloatArray(1), FloatArray(1), PLAY_RATE.toDouble())
  private var softened = 0f

  fun soundOf(capture: Capture): ShortArray {
    val sound = station.sound
    val samples = if (sound == Sound.WIDE_FM) wideSound(capture.wave) else narrowSound(capture.wave, sound)
    return ShortArray(samples.size) { (samples[it] / sound.loudest * 24_000).coerceIn(-32_000f, 32_000f).toInt().toShort() }
  }

  private fun narrowSound(wave: Wave, sound: Sound): FloatArray {
    val narrow = shrink(wave, sound.width)
    val inside = loudestPower(narrow) / sound.width
    val outside = (loudestPower(wave) - loudestPower(narrow)) / (PLAY_RATE - sound.width)
    if (inside < SQUELCH * outside) return FloatArray(narrow.size)
    if (sound == Sound.NARROW_FM) return shiftsOf(narrow)
    val strength = strengthOf(narrow)
    val average = strength.average().toFloat()
    return FloatArray(strength.size) { strength[it] / average - 1 }
  }

  // Stations boost the high notes, so they have to be softened again.
  private fun wideSound(wave: Wave): FloatArray {
    val shifts = shiftsOf(wave)
    val sound = shrink(Wave(shifts, FloatArray(shifts.size), wave.rate), Sound.WIDE_FM.width).i
    return FloatArray(sound.size) {
      softened = softened + 0.34f * (sound[it] - softened)
      softened
    }
  }

  private fun shiftsOf(wave: Wave): FloatArray {
    val joined = Wave(before.i + wave.i, before.q + wave.q, wave.rate)
    before = Wave(wave.i.takeLast(1).toFloatArray(), wave.q.takeLast(1).toFloatArray(), wave.rate)
    return frequencyOf(joined).copyOfRange(1, joined.size)
  }

  private fun shrink(wave: Wave, width: Double): Wave {
    val joined = Wave(left.i + wave.i, left.q + wave.q, wave.rate)
    val out = channel(joined, 0.0, width, SOUND_SHRINK, SOUND_TAPS)
    val used = out.size * SOUND_SHRINK
    left = Wave(joined.i.copyOfRange(used, joined.size), joined.q.copyOfRange(used, joined.size), wave.rate)
    return out
  }
}
