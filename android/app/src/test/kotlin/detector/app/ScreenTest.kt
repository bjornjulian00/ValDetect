package detector.app

import com.github.takahirom.roborazzi.captureRoboImage
import detector.Devices
import detector.GROUPS
import detector.Sighting
import detector.Sound
import detector.Station
import detector.clock
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Draws the screen with pretend devices, for a look at it without a phone. The pictures end up in build/pictures.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenTest {
  private class Pretend(override val name: String, override val groups: List<String>, override val status: String) : Source {
    override val devices = Devices()
    override var lockedTo = ""
    override fun start() {}
    override fun stop() {}
  }

  private val radio = Pretend("Radio", GROUPS, "Listening at 446.1 MHz")

  private fun hear(group: String, name: String, where: String, level: Int, vararg facts: Pair<String, String>) {
    for (n in 0 until 30) {
      val sighting = Sighting(name, name, where, level + (n * 7) % 11 - 5)
      sighting.facts.putAll(facts)
      if (group == "PMR446") sighting.station = Station(446_043_750, Sound.NARROW_FM)
      radio.devices.hear(group, sighting)
    }
  }

  private fun fill() {
    hear("Aircraft", "AEE601", "Address 468123", -52, "Altitude" to "11000 ft (3353 m)")
    hear("Aircraft", "RYR4KP", "Address 4CA8E5", -71, "Altitude" to "38000 ft (11582 m)")
    hear("TETRA", "393.1125 MHz", "TETRA carrier", -64, "Country code" to "202")
    hear("PMR446", "Channel 4", "446.0438 MHz", -48, "Type" to "Analogue FM", "Privacy tone" to "88.5 Hz")
    hear("Smart meters", "Water meter", "BMT 18161270", -77, "Maker" to "BMT")
  }

  @Test
  fun list() {
    fill()
    captureRoboImage("build/pictures/list.png") { Screen(listOf(radio, Pretend("Wi-Fi", emptyList(), ""), Pretend("Bluetooth", emptyList(), ""))) }
  }

  @Test
  fun details() {
    fill()
    captureRoboImage("build/pictures/details.png") {
      Group("PMR446", radio.devices.all().filter { it.group == "PMR446" }, true, "PMR446Channel 4", null, clock(), {}, {}, {})
    }
  }

  @Test
  fun empty() {
    captureRoboImage("build/pictures/empty.png") { Screen(listOf(Pretend("Radio", GROUPS, "Plug in the RTL-SDR dongle"))) }
  }
}
