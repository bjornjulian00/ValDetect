package detector

import kotlin.random.Random
import kotlin.test.*

class BluetoothTest {
  private fun bytesOf(hex: String) = hex.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

  private fun hexOf(text: String) = text.toByteArray().joinToString("") { "%02x".format(it) }

  private fun hear(vararg messages: String) = identify(messages.fold(Advert()) { advert, hex -> advert.add(bytesOf(hex)) })

  // Wraps the contents in their length and type.
  private fun part(type: String, contents: String) = "%02x".format(contents.replace(" ", "").length / 2 + 1) + type + contents

  private fun name(text: String) = part("09", hexOf(text))

  private fun text(text: String) = hexOf(text).padEnd(40, '0')

  @Test
  fun tellsAirTagsFromOtherAppleDevices() {
    val key = "00".repeat(24)
    val away = hear("1eff4c00121990$key")
    assertEquals("AirTag", away.name)
    assertEquals(TRACKERS, away.group)
    assertEquals("Away", away.facts["Owner"])
    assertEquals("Low", away.facts["Battery"])
    assertEquals("Find My tracker", hear("1eff4c00121920$key").name)
    assertEquals("Nearby", hear("07ff4c0012021000").facts["Owner"])
    assertEquals(AUDIO, hear("1eff4c00121930$key").group)
    assertEquals(COMPUTERS, hear("1eff4c00121900$key").group)
  }

  @Test
  fun readsOtherTrackers() {
    assertEquals("Samsung SmartTag", hear(part("16", "5afd 13 000000 0000000000000000 03")).name)
    assertEquals("Full", hear(part("16", "5afd 13 000000 0000000000000000 03")).facts["Battery"])
    assertEquals("Nearby", hear(part("16", "5afd 15 000000 0000000000000000 03")).facts["Owner"])
    assertEquals("Google Find Hub tracker", hear(part("16", "aafe 41" + "00".repeat(20))).name)
    assertEquals("Away", hear(part("16", "b2fc 02 00")).facts["Owner"])
    assertEquals("Tile tracker", hear(part("03", "edfe")).name)
  }

  @Test
  fun readsAirPodsBatteries() {
    val pods = hear(part("ff", "4c00 0719 01 0e20 75 9a b7 39 00 00" + "00".repeat(16)))
    assertEquals("AirPods Pro", pods.name)
    assertEquals("100%, charging", pods.facts["Left battery"])
    assertEquals("90%, charging", pods.facts["Right battery"])
    assertEquals("70%", pods.facts["Case battery"])
    val swapped = hear(part("ff", "4c00 0719 01 0e20 55 fa 1f 39 00 00" + "00".repeat(16)))
    assertNull(swapped.facts["Left battery"])
    assertEquals("100%, charging", swapped.facts["Right battery"])
  }

  @Test
  fun flagsModelsKnownForWhisperPair() {
    val pairing = hear(part("16", "2cfe d446a7"))
    assertEquals("Sony WH-1000XM5", pairing.name)
    assertEquals("On", pairing.facts["Pairing mode"])
    assertEquals("Vulnerable unless patched", pairing.facts["WhisperPair"])
    assertEquals("Vulnerable unless patched", hear(name("LE_WH-1000XM4")).facts["WhisperPair"])
    assertNull(hear(name("JBL TUNE BEAM 2") + part("16", "2cfe 123456")).facts["WhisperPair"])
    assertNull(hear(name("4")).facts["WhisperPair"])
  }

  @Test
  fun readsFastPairBatteries() {
    val buds = hear(part("16", "2cfe 00 40 11223344 11 55 33 40 c0 ff"))
    assertEquals("Off", buds.facts["Pairing mode"])
    assertEquals("64%", buds.facts["Left battery"])
    assertEquals("64%, charging", buds.facts["Right battery"])
    assertNull(buds.facts["Case battery"])
  }

  @Test
  fun readsPhonesAndComputers() {
    val phone = hear("0aff4c001005471c839096")
    assertEquals("Screen on", phone.facts["Activity"])
    assertEquals("On", phone.facts["Wi-Fi"])
    assertEquals("Apple Watch", hear("0aff4c0010050a14839096").name)
    val laptop = hear("1eff0600010f2102" + "00".repeat(23))
    assertEquals("Windows laptop", laptop.name)
    assertEquals("Everyone", laptop.facts["Nearby sharing"])
    assertEquals("80%", hear(part("ff", "4c00 0e06 0100 50 0007 03")).facts["Battery"])
  }

  @Test
  fun readsBeacons() {
    val beacon = hear("0201061aff4c000215e2c56db5dffb48d2b060d0f5a71096e000010002c5")
    assertEquals("e2c56db5-dffb-48d2-b060-d0f5a71096e0", beacon.facts["UUID"])
    assertEquals("1, 2", beacon.facts["Major, minor"])
    assertEquals("https://example.com/", hear(part("16", "aafe 10 00 03 6578616d706c65 00")).facts["URL"])
    val state = hear(part("16", "aafe 20 00 0bb8 1580 00000001 000d2f00")).facts
    assertEquals("3000 mV", state["Battery"])
    assertEquals("21 °C", state["Temperature"])
    assertEquals("1 d 0 h", state["Uptime"])
  }

  @Test
  fun followsDrones() {
    val serial = "02 12" + text("1581F45T7229100S5G1T") + "000000"
    val flying = "12 20 5a 28 00 102b371f a8d3c202 0000 0000 3408 00 00 0000 00 00"
    val pilot = "42 00 102b371f a8d3c202" + "00".repeat(15)
    val operator = "52 00" + text("NLD87astrdge12k8") + "000000"
    val found = hear(part("16", "faff 0d01 f2 19 04" + serial + flying + pilot + operator))
    assertEquals(DRONES, found.group)
    assertEquals("1581F45T7229100S5G1T", found.facts["Serial number"])
    assertEquals("52.37092, 4.63226", found.facts["Position"])
    assertEquals("36 km/h", found.facts["Speed"])
    assertEquals("50 m", found.facts["Height"])
    assertEquals("52.37092, 4.63226", found.facts["Pilot position"])
    assertEquals("NLD87astrdge12k8", found.facts["Operator ID"])
    assertEquals("1581F45T7229100S5G1T", hear(part("16", "faff 0d02" + serial)).facts["Serial number"])
  }

  @Test
  fun spotsGadgets() {
    val flipper = hear(part("03", "8230") + name("Flipper Dolphin"))
    assertEquals("Flipper Zero", flipper.name)
    assertEquals("White", flipper.facts["Colour"])
    assertEquals("Ray-Ban or Oakley smart glasses", hear(part("ff", "530d 01")).name)
  }

  @Test
  fun addsUpWhatAnAddressSends() {
    val bag = hear(name("Bag"), "1eff4c00121910" + "00".repeat(24), part("03", "0f18"))
    assertEquals("AirTag", bag.name)
    assertEquals("Battery level", bag.facts["Services"])
  }

  @Test
  fun survivesDamagedMessages() {
    val random = Random(1)
    val starts = listOf("4c0007", "4c0010", "4c0012", "4c000e", "4c0002", "060001").map { "ff$it" } +
      listOf("5afd", "aafe20", "aafe10", "2cfe00", "faff0d01f2", "faff0d0112", "b2fc").map { "16$it" }
    repeat(200_000) {
      val rest = random.nextBytes(random.nextInt(40)).joinToString("") { byte -> "%02x".format(byte) }
      val message = starts[it % starts.size] + rest
      hear("%02x".format(message.length / 2) + message)
      hear(rest)
    }
  }
}
