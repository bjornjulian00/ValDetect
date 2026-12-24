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

  private class Pretend(context: Context, name: String, icon: Int, unit: String, icons: Map<String, Int> = emptyMap(),
    private val groups: List<String>? = null, override val parts: String = "") : Source(context, name, icon, unit, emptyList(), icons) {
    override fun order(found: Set<String>) = groups?.sortedBy { it !in found } ?: found
    override fun listen() {}

    fun show(problem: Problem? = null, isOn: Boolean? = true, isActive: Boolean? = null, tuned: String = "") {
      this.problem = problem
      this.isOn = isOn
      this.isActive = isActive
      this.tuned = tuned
    }

    fun open(name: String, isAlone: Boolean = true) = open(devices.all().first { it.name == name }, isAlone)

    fun hear(group: String, name: String, where: String, level: Int, vararg facts: Pair<String, String>, key: String = "$name $where") {
      val station = if (group == "PMR446") Station(446_043_750, Sound.NARROW_FM) else null
      for (n in 0 until 30) devices.hear(group, Sighting(key, name, where, level + (n * 7) % 11 - 5, mapOf(*facts), station))
    }
  }

  private val radio = Pretend(context, "Radio", R.drawable.radio, "dB", RADIO_ICONS, RADIO.groups)
  private val cellular = Pretend(context, "Cellular", R.drawable.tower, "dB", groups = CELLULAR.groups)
  private val wifi = Pretend(context, "Wi-Fi", R.drawable.wifi, "dBm", parts = "APs")
  private val bluetooth = Pretend(context, "Bluetooth", R.drawable.bluetooth, "dBm", BLUETOOTH_ICONS)
  private val nfc = Pretend(context, "NFC", R.drawable.contactless, "")

  private var look = ""

  private fun draw(name: String, source: Source) = captureRoboImage("build/pictures/$name$look.png") {
    val tabs = listOf(radio, cellular, wifi, bluetooth, nfc)
    Screen(tabs, tabs.indexOf(source))
  }

  @Test
  fun radio() {
    radio.show(isOn = null, tuned = "446.1 MHz")
    radio.hear("Aircraft", "KLM1023", "ICAO 484CB8", -52, "Altitude" to "11000 ft (3353 m)", "Speed" to "310 kt (574 km/h)")
    radio.hear("Aircraft", "RYR4KP", "ICAO 4CA8E5", -71, "Altitude" to "38000 ft (11582 m)")
    radio.hear("TETRA", "393.1125 MHz", "Network 204-1234", -64, "Encryption" to "Offered by the network")
    radio.hear("PMR446", "Channel 4", "446.0438 MHz", -48, "Type" to "Analogue FM", "Privacy tone" to "88.5 Hz", "Encryption" to "None")
    radio.hear("PMR446", "Channel 7", "446.0813 MHz", -66, "Type" to "DMR", "Encryption" to "On")
    radio.hear("Smart meters", "Water meter", "BMT 18161270", -77, "Encryption" to "None")
    radio.hear("Remotes and sensors", "Gate remote", "Code B38", -58, "Code" to "Fixed, can be recorded and played back", "Button" to "1")
    radio.hear("Remotes and sensors", "Thermometer", "21.4 °C, 45%", -69, "Battery" to "Low")
    radio.hear("Building controls", "Z-Wave node 12", "Home D1F0A8B2", -61, "Encryption" to "S2")
    draw("radio", radio)
    radio.toggle("PMR446")
    radio.open("Channel 4", isAlone = false)
    draw("details", radio)
  }

  @Test
  fun cellular() {
    cellular.show(isOn = null, tuned = "796 MHz")
    cellular.hear("4G", "Cell 301", "796 MHz", -70, "Band" to "B20 (800 MHz)")
    cellular.hear("4G", "Cell 88", "806 MHz", -61, "Band" to "B20 (800 MHz)")
    cellular.hear("5G", "Cell 512", "763 MHz", -74, "Band" to "n28 (700 MHz)")
    cellular.hear("3G", "Cell 123", "957.4 MHz", -79, "Band" to "B8 (900 MHz)")
    cellular.hear("2G", "Channel 62", "947.4 MHz", -66, "Use" to "Public network", "Colour code" to "3")
    cellular.toggle("4G")
    draw("cellular", cellular)
  }

  @Test
  fun wifi() {
    fun hear(network: String, name: String, maker: String, level: Int, security: String, channel: Int, band: String, vararg facts: Pair<String, String>) =
      wifi.hear(network, name, maker, level, "Security" to security, "Channel" to "$channel", "Band" to "$band GHz", *facts,
        key = "72:1C:9A:04:%02X:%02X".format(-level, channel))
    wifi.show()
    hear("Office", "AP-Lobby", "Cisco", -41, "WPA3-E", 36, "5", "Standard" to "Wi-Fi 6", "Clients" to "12")
    hear("Office", "AP-Lobby", "Cisco", -47, "WPA3-E", 5, "6", "Standard" to "Wi-Fi 7", "Clients" to "3")
    hear("Office", "AP-Floor-1", "Cisco", -58, "WPA2-E", 11, "2.4", "Standard" to "Wi-Fi 6", "Clients" to "31")
    hear("Guest", "Guest", "Cisco", -44, "Open", 40, "5", "Standard" to "Wi-Fi 6", "Clients" to "7")
    hear("FRITZ!Box 7590", "FRITZ!Box 7590", "AVM", -63, "WPA2/3", 6, "2.4", "Standard" to "Wi-Fi 6", "WPS" to "On")
    hear("Ziggo4F21", "Ziggo4F21", "Arcadyan", -70, "WPA2", 11, "2.4", "Standard" to "Wi-Fi 4")
    hear("Ziggo4F21", "Ziggo4F21", "", -74, "WPA2", 44, "5", "Standard" to "Wi-Fi 5", "WPS" to "On")
    hear("Pixel_8812", "Pixel_8812", "", -66, "WPA3", 149, "5", "Standard" to "Wi-Fi 6")
    hear("Hidden network", "Hidden network", "TP-Link", -79, "WPA2", 1, "2.4")
    hear("Warehouse-scanners", "Warehouse-scanners", "Zebra", -81, "WEP", 3, "2.4", "Standard" to "802.11a/b/g")
    hear("HP-Print-A4", "HP-Print-A4", "HP", -86, "Open", 1, "2.4", "Standard" to "Wi-Fi 4", "WPS" to "On")
    draw("wifi", wifi)
    wifi.toggle("Office")
    wifi.toggle("Ziggo4F21")
    draw("wifi-open", wifi)
  }

  @Test
  fun bluetooth() {
    bluetooth.show(isActive = false)
    bluetooth.hear(TRACKERS, "AirTag", "C4:12:9A:33:01:7E", -52, "Owner" to "Away", "Battery" to "Full")
    bluetooth.hear(TRACKERS, "Samsung SmartTag", "5F:0B:C2:1D:88:43", -71, "Owner" to "Nearby", "Battery" to "Low")
    bluetooth.hear(GADGETS, "Flipper Zero", "80:E1:26:0C:7D:19", -60, "Watch out" to "Can copy badges")
    bluetooth.hear(AUDIO, "Sony WH-1000XM5", "4C:87:5D:20:11:9F", -63, "WhisperPair" to "Vulnerable unless patched", "Pairing mode" to "Off")
    for (n in 0 until 5) bluetooth.hear(COMPUTERS, "Apple device", "4F:0B:C2:1D:88:4$n", -60 - n, "Activity" to if (n == 0) "On a call" else "Idle")
    bluetooth.hear(BEACONS, "iBeacon", "E1:0A:44:9B:20:C6", -83)
    draw("bluetooth", bluetooth)
    bluetooth.toggle(TRACKERS)
    draw("bluetooth-open", bluetooth)
    bluetooth.toggleNew()
    assertEquals(10, bluetooth.known?.size)
    bluetooth.hear(TRACKERS, "Tile tracker", "D3:51:0C:7E:A2:94", -58)
    draw("new", bluetooth)
  }

  @Test
  fun nfc() {
    nfc.show()
    nfc.hear("MIFARE Classic 1K", "MIFARE Classic 1K", "Number 5A3C91E7", 0, "Can be copied" to "Yes", "Encryption" to "Crypto1 (broken)",
      "Number" to "Permanent", "Radio standard" to "ISO 14443-A")
    nfc.hear("MIFARE DESFire EV2", "MIFARE DESFire EV2", "Number 04612A9A7B5C80", 0, "Can be copied" to WITH_KEYS, "Encryption" to "3DES or AES")
    nfc.hear("MIFARE DESFire EV2", "MIFARE DESFire EV2", "Number 0461B0125D5C80", 0, "Can be copied" to WITH_KEYS, "Encryption" to "3DES or AES")
    nfc.hear("HID Seos", "HID Seos", "Randomized number", 0, "Can be copied" to WITH_KEYS, "Encryption" to "AES")
    nfc.open("MIFARE Classic 1K")
    draw("nfc", nfc)
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-notnight-xxhdpi")
  fun light() {
    look = "-light"
    wifi()
  }

  @Test
  @Config(qualifiers = "w360dp-h780dp-night-xxhdpi")
  fun smallPhoneWithBigLetters() {
    look = "-big"
    RuntimeEnvironment.setFontScale(1.3f)
    wifi()
  }

  @Test
  fun off() {
    wifi.show(Problem("Wi-Fi is off"), isOn = false)
    draw("off", wifi)
  }

  @Test
  fun opens() {
    val app = context as App
    ActivityScenario.launch(MainActivity::class.java).use {
      for (n in 0 until 100) if (app.sources[0].problem == null) Thread.sleep(100)
      assertEquals("No RTL-SDR dongle connected", app.sources[0].problem?.text)
    }
  }

  @Test
  fun asksForNoMoreThanItNeeds() {
    val asked = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!
    val needed = listOf("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_WIFI_STATE", "CHANGE_WIFI_STATE", "BLUETOOTH_SCAN",
      "BLUETOOTH_CONNECT", "NFC")
    assertEquals(needed.map { "android.permission.$it" }, asked.filter { it.startsWith("android.") })
  }
}
