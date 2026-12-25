package nl.valdetect

import kotlin.test.*

class DevicesTest {
  private val devices = Devices()

  @Test
  fun remembersWhatWasSaidBefore() {
    devices.hear("Ships", Sighting("244", "EVER DIADEM", -40, mapOf("Kind" to "Cargo", "Speed" to "3 kt")))
    devices.hear("Ships", Sighting("244", "244", -50, mapOf("Speed" to "4 kt", "Course" to null)))
    val ship = devices.all().single()
    assertEquals("EVER DIADEM", ship.name)
    assertEquals(mapOf("Kind" to "Cargo", "Speed" to "4 kt"), ship.facts)
    assertEquals(listOf(-40, -50), ship.levels)
    assertEquals(-40, ship.best)
    assertEquals(2, ship.times)
  }

  @Test
  fun forgetsWhatIsOver() {
    devices.hear("Apple", Sighting("1", "iPhone", -40, mapOf("Activity" to "On a call", "Wi-Fi" to "On")))
    devices.hear("Apple", Sighting("1", "iPhone", -40))
    assertEquals(mapOf("Wi-Fi" to "On"), devices.all().single().facts)
  }

  @Test
  fun keepsAFloodOutOfTheMemory() {
    repeat(3 * DEVICES_KEPT) {
      devices.hear("Trackers", Sighting("real", "AirTag", -40))
      devices.hear("Trackers", Sighting("$it", "Made up", -40))
    }
    assertEquals(DEVICES_KEPT, devices.all().size)
    assertTrue(devices.all().any { it.name == "AirTag" && it.times == 3 * DEVICES_KEPT })
  }

  @Test
  fun letsNoHiddenLettersThrough() {
    val sighting = Sighting("1", "Free\u202e\u200b Wi-Fi\u0007\n", -40, mapOf("Maker" to "\u0000", "Model" to "x".repeat(500)))
    assertEquals("Free Wi-Fi", sighting.name)
    assertEquals(mapOf("Model" to "x".repeat(LETTERS_KEPT)), sighting.facts)
    assertEquals("1", Sighting("1", "\u200b", -40).name)
  }
}
