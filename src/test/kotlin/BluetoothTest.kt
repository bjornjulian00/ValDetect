package nl.valdetect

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
    check("AirPods, separated", AUDIO, emptyMap(), "1eff4c00121930$key")
    check("Apple device", COMPUTERS, emptyMap(), "1eff4c00121900$key")
    check("Samsung SmartTag", TRACKERS, mapOf("Owner" to "Away", "Battery" to "Full"), part("16", "5afd 13 000000 0000000000000000 03"))
    check("Samsung SmartTag", TRACKERS, mapOf("Owner" to "Nearby"), part("16", "5afd 15 000000 0000000000000000 03"))
    check("Google Find Hub tracker", TRACKERS, mapOf("Owner" to "Away"), part("16", "aafe 41" + "00".repeat(20)))
    check("Google Find Hub tracker", TRACKERS, mapOf("Owner" to "Away"), part("16", "b2fc 02 00"))
    check("Tile tracker", TRACKERS, emptyMap(), part("03", "edfe"))
  }

  @Test
  fun readsBatteries() {
    check("AirPods Pro", AUDIO, mapOf("Left battery" to "100%, charging", "Right battery" to "90%, charging", "Case battery" to "70%"),
      part("ff", "4c00 0719 01 0e20 75 9a b7 39 00 00" + "00".repeat(16)))
    check("AirPods Pro", AUDIO, mapOf("Left battery" to null, "Right battery" to "100%, charging"),
      part("ff", "4c00 0719 01 0e20 55 fa 1f 39 00 00" + "00".repeat(16)))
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
    check("Apple device", COMPUTERS, mapOf("Activity" to "Screen on", "Wi-Fi" to "On"), "0aff4c001005471c839096")
    check("Apple Watch", COMPUTERS, emptyMap(), "0aff4c0010050a14839096")
    check("Windows laptop", COMPUTERS, mapOf("Nearby sharing" to "Everyone"), "1eff0600010f2102" + "00".repeat(23))
    check("iPhone or iPad, hotspot on", COMPUTERS, mapOf("Battery" to "80%"), part("ff", "4c00 0e06 0100 50 0007 03"))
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
    check("Flipper Zero", GADGETS, mapOf("Colour" to "White"), part("03", "8230") + name("Flipper Dolphin"))
    check("Ray-Ban or Oakley smart glasses", GADGETS, emptyMap(), part("ff", "530d 01"))
  }

  @Test
  fun addsUpWhatAnAddressSends() {
    check("AirTag", TRACKERS, mapOf("Services" to "Battery level"), name("Bag"), "1eff4c00121910" + "00".repeat(24), part("03", "0f18"))
  }

  @Test
  fun survivesDamagedMessages() {
    val random = Random(1)
    val starts = listOf("ff4c0007", "ff4c0010", "ff4c0012", "ff4c000e", "ff4c0002", "ff060001", "165afd", "16aafe20", "16aafe10", "162cfe00",
      "16faff0d01f2", "16faff0d0112", "16b2fc")
    repeat(200_000) {
      val rest = random.nextBytes(random.nextInt(40)).toHexString()
      val message = starts[it % starts.size] + rest
      hear("%02x".format(message.length / 2) + message)
      hear(rest)
    }
  }
}
