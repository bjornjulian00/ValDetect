package nl.valdetect

import kotlin.test.*

// Real messages. The answers for aircraft are from "The 1090 MHz Riddle" by Junzi Sun, those for ships from pyais.
class TrafficTest {
  private fun aircraft(message: String): Sighting {
    val pulses = "1010000101000000" + bitsOf(message.chunked(2).map { it.toInt(16) }).joinToString("") { if (it == 1) "10" else "01" } + "00"
    val air = Air(1_090_000_000, ADSB_RATE, 0.01)
    air.add(Wave(FloatArray(pulses.length) { (pulses[it] - '0').toFloat() }, FloatArray(pulses.length), 2e6), 1_090_000_000, -20.0, 0.002)
    return Aircraft("Aircraft").detect(air.capture()).single()
  }

  @Test
  fun readsTheFlight() {
    val found = aircraft("8D4840D6202CC371C32CE0576098")
    assertEquals("KLM1023", found.name)
    assertEquals("4840D6", found.facts["ICAO address"])
    assertEquals(-20.0, found.level.toDouble(), 1.0)
  }

  @Test
  fun readsAltitudeAndSpeed() {
    assertEquals("38000 ft (11582 m)", aircraft("8D40621D58C382D690C8AC2863A7").facts["Altitude"])
    assertEquals(mapOf("Speed" to "159 kt (295 km/h)", "Heading" to "183°", "Climb" to "-832 ft/min", "ICAO address" to "485020"),
      aircraft("8D485020994409940838175B284F").facts)
  }

  private fun ship(sentence: String): Wave {
    val six = sentence.map { val n = it.code - 48; if (n > 40) n - 8 else n }.flatMap { bitsOf(it.toLong(), 6).toList() }
    val backwards = IntArray(six.size / 8 * 8) { six[it / 8 * 8 + 7 - it % 8] }
    val check = remainder(backwards, 0, backwards.size, 0x1021, 16, 0xffff) xor 0xffff
    val padded = (backwards + bitsOf(check.toLong(), 16)).joinToString("").replace("11111", "111110")
    var level = 2400.0
    val levels = ("010101".repeat(4) + "01111110" + padded + "01111110" + "00000000").map {
      if (it == '0') level = -level
      level
    }
    return transmitFm(hold(levels, 5, lowPass(3_840.0, 48_000.0, 21)), 48_000.0)
  }

  private fun hear(sentence: String, seconds: Double): Sighting {
    val air = Air(161_500_000, TWO_WAY_RATE, seconds)
    air.add(ship(sentence), AIS_CHANNELS[0], -30.0, 0.01)
    return Ships("Ships").detect(air.capture()).single()
  }

  @Test
  fun readsShips() {
    val moving = hear("15M67FC000G?ufbE`FepT@3n00Sa", 0.1)
    assertEquals("366053209", moving.key)
    assertEquals(mapOf("Status" to "Restricted", "Speed" to "0.0 kt", "Course" to "219°", "MMSI" to "366053209"), moving.facts)
    val named = hear("55?MbV02;H;s<HtKR20EHE:0@T4@Dn2222222216L961O5Gf0NSQEp6ClRp888888888880", 0.1)
    assertEquals("EVER DIADEM", named.name)
    assertEquals("Cargo", named.facts["Type"])
    assertEquals("NEW YORK", named.facts["Destination"])
  }

  @Test
  fun readsAShortMessageAtTheVeryEnd() {
    assertEquals("366053209", hear(":5M67FC000G?", 0.026).key)
  }
}
