package nl.valdetect

import kotlin.random.Random
import kotlin.test.*

class WifiTest {
  private val wps = "0050f204".hexToByteArray()

  private fun field(type: Int, value: String) = byteArrayOf(0x10, type.toByte(), 0, value.length.toByte()) + value.toByteArray()

  @Test
  fun readsBeacons() {
    assertEquals(mapOf("Clients" to "300", "Channel load" to "50%"), beaconFacts(LOAD, "2c01800000".hexToByteArray()))
    assertEquals(mapOf("Country" to "NL"), beaconFacts(COUNTRY, "NL ".toByteArray()))
    assertEquals("lobby-ap", readable(beaconFacts(CISCO, ByteArray(10) + "lobby-ap".toByteArray() + ByteArray(12))["AP name"]))
    val both = wps + field(0x44, "\u0002") + field(0x21, "AVM") + field(0x23, "FRITZ!Box")
    assertEquals(mapOf("WPS" to "On", "Maker" to "AVM", "Model" to "FRITZ!Box"), beaconFacts(VENDOR, both))
    assertEquals(mapOf("WPS" to "On"), beaconFacts(VENDOR, wps + field(0x21, "AVM").dropLast(1)))
    assertEquals(emptyMap(), beaconFacts(VENDOR, "0050f20201".hexToByteArray()))
  }

  @Test
  fun survivesOddBeacons() {
    val random = Random(1)
    val starts = listOf(ByteArray(0), wps, wps + byteArrayOf(0x10, 0x21))
    repeat(200_000) { beaconFacts(listOf(COUNTRY, LOAD, CISCO, VENDOR)[it % 4], starts.random(random) + random.nextBytes(random.nextInt(40))) }
  }
}
