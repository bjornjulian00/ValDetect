package detector

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class AirbandTest {
  @Test
  fun findsATower() {
    val voice = Wave(FloatArray(24_000) { (1 + 0.6 * sin(2 * PI * 800 * it / 48_000)).toFloat() }, FloatArray(24_000), 48_000.0)
    val quiet = Wave(FloatArray(24_000) { 1f }, FloatArray(24_000), 48_000.0)
    val air = Air(118_900_000, TWO_WAY_RATE, 0.25)
    air.add(voice, 118_100_000, -35.0)
    air.add(quiet, 119_708_333, -30.0)
    val found = Airband("Airband", airbandChannels()).detect(air.capture())
    assertEquals(listOf("118.100", "119.705"), found.map { it.name })
    assertEquals(listOf("Voice", "Carrier, nobody talking"), found.map { it.facts["Signal"] })
  }
}
