package detector.app

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.captureRoboImage
import detector.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

// Draws the screen with pretend devices, for a look at it without a phone. The pictures end up in build/pictures.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreenTest {
  private val context: Context = RuntimeEnvironment.getApplication()

  private class Pretend(context: Context, name: String, icon: Int, unit: String, line: String, button: String? = null, val groups: List<String>? = null) :
    Source(context, name, icon, unit, emptyList()) {
    init {
      status = line
      action = button?.let { Action(it) {} }
    }

    override fun order(found: Set<String>) = groups?.sortedBy { it !in found } ?: found
    override fun listen() {}
    fun open(name: String) = open(devices.all().first { it.name == name }, isAlone = true)

    fun hear(group: String, name: String, where: String, level: Int, vararg facts: Pair<String, String>) {
      val station = if (group == "PMR446") Station(446_043_750, Sound.NARROW_FM) else null
      for (n in 0 until 30) devices.hear(group, Sighting("$name $where", name, where, level + (n * 7) % 11 - 5, mapOf(*facts), station))
    }
  }

  private val radio = Pretend(context, "Radio", R.drawable.radio, "dB", "Listening at 446.1 MHz", groups = GROUPS)
  private val wifi = Pretend(context, "Wi-Fi", R.drawable.wifi, "dBm", "9 access points, a scan every 31 s")
  private val bluetooth = Pretend(context, "Bluetooth", R.drawable.bluetooth, "dBm", "Passive, 9 devices", "Go active")

  private val nfc = Pretend(context, "NFC", R.drawable.contactless, "", "Hold a badge against the phone")

  private fun draw(name: String, tab: Int) = captureRoboImage("build/pictures/$name.png") { Screen(listOf(radio, wifi, bluetooth, nfc), tab) }

  @Test
  fun radio() {
    radio.hear("Aircraft", "AEE601", "ICAO 468123", -52, "Altitude" to "11000 ft (3353 m)")
    radio.hear("Aircraft", "RYR4KP", "ICAO 4CA8E5", -71, "Altitude" to "38000 ft (11582 m)")
    radio.hear("TETRA", "393.1125 MHz", "Network 204-1234", -64, "Country code" to "204")
    radio.hear("PMR446", "Channel 4", "446.0438 MHz", -48, "Type" to "Analogue FM", "Privacy tone" to "88.5 Hz")
    radio.hear("Smart meters", "Water meter", "BMT 18161270", -77, "Maker" to "BMT")
    draw("radio", 0)
    radio.open("Channel 4")
    draw("details", 0)
  }

  @Test
  fun wifi() {
    wifi.hear("Office", "AP-Lobby", "Cisco, channel 36, 5 GHz, WPA3-Enterprise", -41)
    wifi.hear("Office", "AP-Lobby", "Cisco, channel 5, 6 GHz, WPA3-Enterprise", -47)
    wifi.hear("Office", "AP-Floor-1", "Cisco, channel 11, 2.4 GHz, WPA2-Enterprise", -58)
    wifi.hear("FRITZ!Box 7590", "FRITZ!Box 7590", "AVM, channel 6, 2.4 GHz, WPA2/3", -63)
    wifi.hear("Ziggo4F21", "Ziggo4F21", "Arcadyan, channel 11, 2.4 GHz, WPA2", -70)
    wifi.hear("Ziggo4F21", "Ziggo4F21", "Arcadyan, channel 44, 5 GHz, WPA2", -74)
    wifi.hear("Hidden network", "Hidden network", "Channel 1, 2.4 GHz, WPA2", -79)
    wifi.hear("Hidden network", "Hidden network", "Channel 6, 2.4 GHz, WPA2", -84)
    wifi.hear("HP-Print-A4", "HP-Print-A4", "HP, channel 1, 2.4 GHz, Open", -86)
    wifi.toggle("Office")
    wifi.toggle("Ziggo4F21")
    draw("wifi", 1)
  }

  @Test
  fun bluetooth() {
    bluetooth.hear(TRACKERS, "AirTag", "C4:12:9A:33:01:7E", -52)
    bluetooth.hear(TRACKERS, "Samsung SmartTag", "5F:0B:C2:1D:88:43", -71)
    bluetooth.hear(GADGETS, "Flipper Zero", "80:E1:26:0C:7D:19", -60)
    for (n in 0 until 5) bluetooth.hear(COMPUTERS, "Apple device", "4F:0B:C2:1D:88:4$n", -60 - n)
    bluetooth.hear(BEACONS, "iBeacon", "E1:0A:44:9B:20:C6", -83)
    draw("bluetooth", 2)
    bluetooth.toggleNew()
    assertEquals(9, bluetooth.known?.size)
    bluetooth.hear(TRACKERS, "Tile", "D3:51:0C:7E:A2:94", -58)
    draw("new", 2)
  }

  @Test
  fun nfc() {
    nfc.hear("MIFARE Classic 1K", "MIFARE Classic 1K", "Number 5A3C91E7", 0, "Can be copied" to "Yes", "Encryption" to "Crypto1 (broken)",
      "Number" to "Permanent", "Standard" to "ISO 14443-A")
    nfc.hear("MIFARE DESFire EV2", "MIFARE DESFire EV2", "Number 04612A9A7B5C80", 0)
    nfc.hear("MIFARE DESFire EV2", "MIFARE DESFire EV2", "Number 0461B0125D5C80", 0)
    nfc.hear("HID Seos", "HID Seos", "Randomized number", 0)
    nfc.open("MIFARE Classic 1K")
    draw("nfc", 3)
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-notnight-xxhdpi")
  fun off() {
    captureRoboImage("build/pictures/off.png") { Screen(listOf(Pretend(context, "Wi-Fi", R.drawable.wifi, "dBm", "Wi-Fi is off", "Turn on"))) }
  }

  @Test
  fun opens() {
    val app = context as App
    ActivityScenario.launch(MainActivity::class.java).use {
      for (n in 0 until 100) if (app.sources[0].status == "") Thread.sleep(100)
      assertEquals("No RTL-SDR dongle connected", app.sources[0].status)
    }
  }

  @Test
  fun asksForNoMoreThanItNeeds() {
    val asked = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!
    val needed = listOf("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_WIFI_STATE", "CHANGE_WIFI_STATE", "BLUETOOTH_SCAN", "NFC")
    assertEquals(needed.map { "android.permission.$it" }, asked.filter { it.startsWith("android.") })
  }
}
