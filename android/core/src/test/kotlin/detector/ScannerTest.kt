package detector

import kotlin.test.*

class ScannerTest {
  private class Always(override val group: String) : Detector {
    override fun detect(capture: Capture) = listOf(Sighting("one", "One", megahertz(capture.hz), -50))
  }

  private val devices = Devices()
  private val stops = listOf("A", "B", "A").mapIndexed { n, group -> Stop(100_000_000 + n, 2_048_000, 0, 0.001, listOf(Always(group))) }
  private val scanner = Scanner(Dongle(PretendDongle(1)), stops, devices, {}, {})

  @Test
  fun goesRoundAndLocks() {
    repeat(4) { scanner.step() }
    assertEquals(mapOf("A" to 3, "B" to 1), devices.all().associate { it.group to it.times })
    scanner.lockedTo = "B"
    repeat(3) { scanner.step() }
    assertEquals(mapOf("A" to 3, "B" to 4), devices.all().associate { it.group to it.times })
  }

  @Test
  fun forgetsWhatWentQuiet() {
    devices.hear("C", Sighting("gone", "Gone", "", -50))
    Thread.sleep(5)
    repeat(3 * LAPS_TO_FORGET) { scanner.step() }
    assertEquals(3, devices.all().size)
    scanner.step()
    assertEquals(2, devices.all().size)
  }

  @Test
  fun staysQuietInEmptyAirAndKeepsUp() {
    for (stop in STOPS) {
      val capture = Air(stop.hz, stop.rate, stop.seconds).capture()
      for (detector in stop.detectors) {
        val from = clock()
        assertEquals(emptyList(), detector.detect(capture).map { it.name }, detector.group)
        println("%-20s %10d %5d ms for %.2f s".format(detector.group, stop.hz, clock() - from, stop.seconds))
      }
    }
    assertEquals(GROUPS.toSet(), STOPS.flatMap { it.detectors }.map { it.group }.toSet())
  }
}
