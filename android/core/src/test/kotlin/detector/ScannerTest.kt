package detector

import kotlin.test.*

class ScannerTest {
  private class Always(override val group: String) : Detector {
    override fun detect(capture: Capture) = listOf(Sighting("one", "One", megahertz(capture.hz), -50))
  }

  private val devices = Devices()
  private val stops = listOf("A", "B", "A").mapIndexed { n, group -> Stop(100_000_000 + n, 2_048_000, 0, 0.001, listOf(Always(group))) }
  private val scanner = Scanner(Dongle(PretendDongle(1)), stops, devices, {}, {})

  private fun after(steps: Int): Map<String, Int> {
    repeat(steps) { scanner.step() }
    scanner.finish()
    return devices.all().associate { it.group to it.times }
  }

  @Test
  fun goesRoundLocksAndFollows() {
    assertEquals(mapOf("A" to 3, "B" to 1), after(4))
    scanner.lockedTo = "B"
    assertEquals(mapOf("A" to 3, "B" to 4), after(3))
    scanner.lockedTo = "A"
    scanner.following = "A/one"
    assertEquals(mapOf("A" to 7, "B" to 4), after(4))
    assertEquals("100 MHz", devices.all().find { it.group == "A" }?.where)
  }

  @Test
  fun forgetsWhatWentQuiet() {
    devices.hear("C", Sighting("gone", "Gone", "", -50))
    Thread.sleep(5)
    assertEquals(setOf("A", "B", "C"), after(3 * LAPS_TO_FORGET).keys)
    assertEquals(setOf("A", "B"), after(1).keys)
  }

  @Test
  fun staysQuietInEmptyAirAndKeepsUp() {
    for (stop in RADIO.stops + CELLULAR.stops) {
      val capture = Air(stop.hz, stop.rate, stop.seconds).capture()
      for (detector in stop.detectors) {
        val from = clock()
        assertEquals(emptyList(), detector.detect(capture).map { it.name }, detector.group)
        println("%-20s %10d %5d ms for %.2f s".format(detector.group, stop.hz, clock() - from, stop.seconds))
      }
    }
    for (round in listOf(RADIO, CELLULAR)) assertEquals(round.groups.toSet(), round.stops.flatMap { it.detectors }.map { it.group }.toSet())
  }
}
