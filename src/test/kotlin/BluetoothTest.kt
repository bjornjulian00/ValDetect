package nl.valdetect

import java.util.UUID
import kotlin.random.Random
import kotlin.test.*

class BluetoothTest {
  private fun bytesOf(hex: String) = hex.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

  private fun hexOf(text: String) = text.toByteArray().joinToString("") { "%02x".format(it) }

  private fun hear(vararg messages: String) = identify(messages.fold(Advert()) { advert, hex -> advert.add(bytesOf(hex)) })

  // Only looks at the facts it is given, where null is for one that should be left out.
  private fun check(name: String, group: String, facts: Map<String, String?>, vararg messages: String) {
    val found = hear(*messages)
    assertEquals(Triple(name, group, facts), Triple(found.name, found.group, facts.mapValues { found.facts[it.key] }))
  }

  // Wraps the contents in their length and type.
  private fun part(type: String, contents: String) = "%02x".format(contents.replace(" ", "").length / 2 + 1) + type + contents

  private fun name(text: String) = part("09", hexOf(text))

  @Test
  fun tellsTrackersApart() {
    val key = "00".repeat(24)
    check("AirTag", TRACKERS, mapOf("Owner" to "Away", "Battery" to "Low"), "1eff4c00121990$key")
    check("AirTag", TRACKERS, mapOf("Owner" to "Nearby", "Battery" to "Full"), "07ff4c0012021000")
    check("Find My tracker", TRACKERS, mapOf("Owner" to "Away"), "1eff4c00121920$key")
    check("AirPods", AUDIO, mapOf("Activity" to "Away from owner"), "1eff4c00121930$key")
    check("Apple device", APPLE, emptyMap(), "1eff4c00121900$key")
    check("Samsung SmartTag", TRACKERS, mapOf("Owner" to "Away", "Battery" to "Full"), part("16", "5afd 13 000000 0000000000000000 03"))
    check("Samsung SmartTag", TRACKERS, mapOf("Owner" to "Nearby"), part("16", "5afd 15 000000 0000000000000000 03"))
    check("Find Hub tracker", TRACKERS, mapOf("Owner" to "Away"), part("16", "aafe 41" + "00".repeat(20)))
    check("Find Hub tracker", TRACKERS, mapOf("Owner" to "Away"), part("16", "b2fc 02 00"))
    check("Tile tracker", TRACKERS, emptyMap(), part("03", "edfe"))
  }

  @Test
  fun readsBatteries() {
    check("AirPods Pro", AUDIO, mapOf("Left battery" to "100%, charging", "Right battery" to "90%, charging", "Case battery" to "70%",
      "Activity" to "In the case"), part("ff", "4c00 0719 01 0e20 75 9a b7 39 00 00" + "00".repeat(16)))
    check("AirPods Pro", AUDIO, mapOf("Left battery" to null, "Right battery" to "100%", "Activity" to "In ears"),
      part("ff", "4c00 0719 01 0e20 0b fa 0f 39 00 00" + "00".repeat(16)))
    check("Fast Pair accessory", AUDIO, mapOf("Pairing mode" to "Off", "Left battery" to "64%", "Right battery" to "64%, charging", "Case battery" to null),
      part("16", "2cfe 00 40 11223344 11 55 33 40 c0 ff"))
  }

  @Test
  fun flagsModelsKnownForWhisperPair() {
    check("Sony WH-1000XM5", AUDIO, AFFECTED + ("Pairing mode" to "On"), part("16", "2cfe d446a7"))
    check("Sony WH-1000XM4", AUDIO, AFFECTED, name("LE_WH-1000XM4"))
    check("Fast Pair accessory", AUDIO, mapOf("WhisperPair" to null), name("JBL TUNE BEAM 2") + part("16", "2cfe 123456"))
    check("Unknown device", OTHERS, mapOf("WhisperPair" to null), name("4"))
  }

  @Test
  fun readsPhonesAndComputers() {
    check("Apple Watch", WEARABLES, mapOf("Activity" to "On a wrist"), "0aff4c0010050a14839096")
    check("Windows laptop", COMPUTERS, mapOf("Nearby sharing" to "Everyone"), "1eff0600010f2102" + "00".repeat(23))
    check("iPhone", APPLE, mapOf("Nearby sharing" to "Own devices"), "1eff060001062000" + "00".repeat(23))
    check("iPhone or iPad", APPLE, mapOf("Activity" to "Hotspot on", "Battery" to "80%"), part("ff", "4c00 0e06 0100 50 0007 03"))
    check("Apple TV or Mac", APPLE, mapOf("IP address" to "192.168.1.23"), part("ff", "4c00 0906 0301 c0a80117"))
    check("Samsung Galaxy", ANDROID, mapOf("Activity" to "Offline"), part("16", "69fd 00"))
  }

  @Test
  fun tellsWhatIsGoingOnNow() {
    val inUse = "0aff4c001005471c839096"
    val joining = part("ff", "4c00 0f05 90 08 aabbcc 1005 471c839096")
    check("Apple device", APPLE, mapOf("Activity" to "In use", "Wi-Fi" to "On"), inUse)
    check("Apple device", APPLE, mapOf("Activity" to "Asking for Wi-Fi"), inUse, joining)
    check("Apple device", APPLE, mapOf("Activity" to "In use"), joining, inUse)
  }

  @Test
  fun sortsByWhatItIs() {
    val samsung = part("ff", "7500 42")
    check("Samsung", OTHERS, emptyMap(), samsung)
    check("Samsung", HOME, emptyMap(), samsung, name("[TV] Samsung 7 Series (55)"))
    check("Samsung", WEARABLES, emptyMap(), samsung, part("19", "c200"))
    check("Keyboard or mouse", PERIPHERALS, emptyMap(), samsung, part("03", "1218"))
    check("Fast Pair accessory", PERIPHERALS, mapOf("Pairing mode" to "On"), part("16", "2cfe 123456"), part("19", "c203"))
    check("Swift Pair accessory", AUDIO, mapOf("Pairing mode" to "On"), part("ff", "0600 03 00 80"), name("JBL Flip 6"))
    check("Garmin", WEARABLES, emptyMap(), part("03", "0d18"), part("ff", "8700 01"))
    check("Sony camera", CAMERAS, emptyMap(), part("ff", "2d01 0300 64 00"))
    check("Tesla", VEHICLES, emptyMap(), "1aff4c00021574278bdab64445208f0c720eaf05993500010002c5")
    check("Unknown device", OTHERS, emptyMap(), part("19", "400a"))  // A hearing aid
    assertEquals("Tesla", Advert().add(bytesOf(name("S1a2b3c4d5e6f7a8bC"))).name)
    assertEquals("Bose QC35 II", Advert().add(bytesOf(name("LE-Bose QC35 II"))).name)
  }

  @Test
  fun tellsWhatOlderBluetoothIs() {
    fun check(kind: Int, name: String, group: String, called: String? = null, maker: String? = null) {
      val found = identify(Advert().add(bytesOf(part("ff", "7500 42"))).add(called, kind, now = 0), maker)
      assertEquals(name to group, found.name to found.group)
    }
    check(0x20c, "Phone", ANDROID)
    check(0x20c, "Phone", APPLE, maker = "Apple, Inc.")
    check(0x418, "Headphones", AUDIO, maker = "Apple, Inc.")
    check(0x10c, "Laptop", COMPUTERS, "DESKTOP-1")
    check(0x43c, "TV", HOME)
    check(0x404, "Headset", WEARABLES, "Galaxy Watch")
    check(0x44c, "Audio device", AUDIO)  // A hearing aid
    check(0x918, "Samsung", OTHERS)      // A heart rate monitor
    check(0x1f00, "Serial module", HACKING, "HC-05")
    check(0x1f00, "Serial module", HACKING, "Coffee", maker = "Roving Networks")
    check(0x680, "Printer", PERIPHERALS, "Labels", maker = "Roving Networks")
  }

  @Test
  fun readsBeacons() {
    check("iBeacon", BEACONS, mapOf("UUID" to "e2c56db5-dffb-48d2-b060-d0f5a71096e0", "Major, minor" to "1, 2"),
      "0201061aff4c000215e2c56db5dffb48d2b060d0f5a71096e000010002c5")
    check("Eddystone beacon", BEACONS, mapOf("URL" to "https://example.com/"), part("16", "aafe 10 00 03 6578616d706c65 00"))
    check("Eddystone beacon", BEACONS, mapOf("Battery" to "3000 mV", "Temperature" to "21 °C", "Uptime" to "1 d 0 h"),
      part("16", "aafe 20 00 0bb8 1580 00000001 000d2f00"))
  }

  @Test
  fun followsDrones() {
    fun text(text: String) = hexOf(text).padEnd(40, '0') + "000000"
    val serial = "02 12" + text("1581F45T7229100S5G1T")
    val flying = "12 20 5a 28 00 102b371f a8d3c202 0000 0000 3408 00 00 0000 00 00"
    val pilot = "42 00 102b371f a8d3c202" + "00".repeat(15)
    val operator = "52 00" + text("NLD87astrdge12k8")
    check("Drone", DRONES, mapOf("Serial number" to "1581F45T7229100S5G1T", "Position" to "52.37092, 4.63226", "Speed" to "36 km/h",
      "Height" to "50 m", "Pilot position" to "52.37092, 4.63226", "Operator ID" to "NLD87astrdge12k8"),
      part("16", "faff 0d01 f2 19 04" + serial + flying + pilot + operator))
    check("Drone", DRONES, mapOf("Serial number" to "1581F45T7229100S5G1T"), part("16", "faff 0d02" + serial))
  }

  @Test
  fun spotsGadgets() {
    check("White Flipper Zero", HACKING, mapOf("Watch out" to "Can copy badges"), part("03", "8230") + name("Dolphin"))
    check("Unknown device", HACKING, mapOf("Watch out" to "Can copy badges"), name("ChameleonUltra"))
    check("Meta smart glasses", CAMERAS, mapOf("Watch out" to "Can film"), part("ff", "530d 01"))
  }

  @Test
  fun addsUpWhatAnAddressSends() {
    check("AirTag", TRACKERS, mapOf("Owner" to "Away"), name("Bag"), "1eff4c00121910" + "00".repeat(24), part("03", "0f18"))
  }

  @Test
  fun tellsWhatItOffers() {
    fun offers(vararg messages: String) = messages.fold(Advert()) { advert, hex -> advert.add(bytesOf(hex)) }.offers
    assertEquals(listOf("Mesh setup", "Battery level"), offers(part("03", "0f18 2718")))
    assertEquals(listOf("Matter setup"), offers(part("16", "f6ff 00")))
    assertEquals(listOf("Serial port"), offers(part("07", "9ecadc240ee5a9e093f3a3b50100406e")))
    assertEquals(emptyList(), offers(part("03", "0818"), part("07", "00".repeat(16))))  // Blood sugar is nobody's business
    assertEquals(listOf("Battery level", "Audio"), Advert().add(bytesOf(part("03", "0f18"))).add(null, 0x404, 0, listOf("Audio")).offers)
  }

  @Test
  fun namesServices() {
    fun describe(vararg numbers: String) = describe(numbers.map { UUID.fromString("0000$it-0000-1000-8000-00805f9b34fb") })
    assertEquals("Serial port, Battery level, Audio, 1 unknown", describe("1800", "110b", "180f", "1101", "1808"))
    assertEquals("None", describe("1800", "1801"))
    assertEquals("Serial port, 1 unknown", describe(listOf("6e400001-b5a3-f393-e0a9-e50e24dcca9e", "00000000-1111-2222-3333-444444444444")
      .map(UUID::fromString)))
  }

  @Test
  fun seesPairingModeEnd() {
    val advert = Advert()
    fun pairing(flags: String) = advert.add(bytesOf(part("01", flags))).isPairing
    assertEquals(listOf(null, true, false), listOf("06", "05", "06").map(::pairing))
  }

  @Test
  fun survivesDamagedMessages() {
    val random = Random(1)
    val starts = listOf("01", "07", "ff4c0007", "ff4c0010", "ff4c0012", "ff4c000e", "ff4c0002", "ff4c0005", "ff4c0009", "ff4c000f", "ff060001", "ff060003", "ff2d01", "19", "165afd", "16aafe20", "16aafe10", "162cfe00",
      "16faff0d01f2", "16faff0d0112", "16b2fc")
    repeat(200_000) {
      val rest = random.nextBytes(random.nextInt(40)).toHexString()
      val message = starts[it % starts.size] + rest
      hear("%02x".format(message.length / 2) + message)
      hear(rest)
    }
  }
}
