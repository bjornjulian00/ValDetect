package detector

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerTest {
  // Plays a 1 kHz note in ten pieces and measures how much of what comes out is that note.
  private fun purity(sound: Sound, signal: Wave): Double {
    val air = Air(100_000_000, PLAY_RATE, 1.0)
    air.add(signal, 100_000_000, -20.0)
    val whole = air.capture().wave
    val player = Player(Station(100_000_000, sound))
    var heard = ShortArray(0)
    for (n in 0 until 10) {
      val range = n * 24_000 until (n + 1) * 24_000
      heard += player.soundOf(Capture(Wave(whole.i.sliceArray(range), whole.q.sliceArray(range), whole.rate), 100_000_000, 0))
    }
    assertTrue(heard.size > 47_000)
    val middle = FloatArray(40_000) { heard[it + 4_000].toFloat() }
    return toneStrength(middle, 1_000.0, 48_000.0)
  }

  private fun note(shift: Double): Wave {
    return transmitFm(DoubleArray(240_100) { shift * sin(2 * PI * 1_000 * it / 240_000) }, 240_000.0)
  }

  @Test
  fun playsWithoutGaps() {
    assertTrue(purity(Sound.WIDE_FM, note(50_000.0)) > 0.98)
    assertTrue(purity(Sound.NARROW_FM, note(2_000.0)) > 0.98)
    val pilot = Wave(FloatArray(240_100) { (0.7 + 0.3 * sin(2 * PI * 1_000 * it / 240_000)).toFloat() }, FloatArray(240_100), 240_000.0)
    assertTrue(purity(Sound.AM, pilot) > 0.98)
  }

  @Test
  fun staysSilentWithoutASignal() {
    val sound = Player(Station(446_006_250, Sound.NARROW_FM)).soundOf(Air(446_006_250, PLAY_RATE, 0.1).capture())
    assertEquals(0, sound.maxOf { it.toInt() })
  }
}
