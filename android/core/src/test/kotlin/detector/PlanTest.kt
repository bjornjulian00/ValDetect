package detector

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlanTest {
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
  }

  @Test
  fun everyGroupHasAStop() {
    val covered = STOPS.flatMap { it.detectors }.map { it.group }.toSet()
    assertTrue(covered == GROUPS.toSet())
  }
}
