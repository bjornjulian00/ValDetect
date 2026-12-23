package detector

import kotlin.test.Test
import kotlin.test.assertEquals

// Real messages, with the answers from "The 1090 MHz Riddle" by Junzi Sun.
class AircraftTest {
  private fun transmit(message: String): Wave {
    val pulses = "1010000101000000" + message.map { it.digitToInt(16).toString(2).padStart(4, '0') }.joinToString("")
      .map { if (it == '1') "10" else "01" }.joinToString("") + "00"
    return Wave(FloatArray(pulses.length) { (pulses[it] - '0').toFloat() }, FloatArray(pulses.length), 2e6)
  }

  private fun factsFrom(message: String): Sighting {
    val air = Air(1_090_000_000, ADSB_RATE, 0.01)
    air.add(transmit(message), 1_090_000_000, -20.0, 0.002)
    return Aircraft("Aircraft").detect(air.capture()).single()
  }

  @Test
  fun readsTheFlight() {
    val found = factsFrom("8D4840D6202CC371C32CE0576098")
    assertEquals("KLM1023", found.name)
    assertEquals("Address 4840D6", found.where)
    assertEquals(-20.0, found.level.toDouble(), 1.0)
  }

  @Test
  fun readsAltitudeAndSpeed() {
    assertEquals("38000 ft (11582 m)", factsFrom("8D40621D58C382D690C8AC2863A7").facts["Altitude"])
    val moving = factsFrom("8D485020994409940838175B284F").facts
    assertEquals("159 kt (295 km/h)", moving["Speed"])
    assertEquals("183°", moving["Heading"])
    assertEquals("-832 ft/min", moving["Climb"])
  }
}
