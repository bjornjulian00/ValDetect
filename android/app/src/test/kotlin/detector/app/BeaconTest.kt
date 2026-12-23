package detector.app

import kotlin.test.Test
import kotlin.test.assertEquals

class BeaconTest {
  @Test
  fun readsClientsAndLoad() {
    val load = byteArrayOf(0x2c, 0x01, 0x80.toByte(), 0, 0)
    assertEquals(mapOf("Clients" to "300", "Channel in use" to "50%"), beaconFacts(LOAD, load))
  }

  @Test
  fun readsCountry() {
    assertEquals(mapOf("Country" to "NL"), beaconFacts(COUNTRY, "NL ".toByteArray()))
  }

  @Test
  fun readsMakerAndModel() {
    val wps = byteArrayOf(0, 0x50, 0xf2.toByte(), 4) + field(0x44, "\u0002") + field(0x21, "AVM") + field(0x23, "FRITZ!Box")
    assertEquals(mapOf("WPS" to "On", "Maker" to "AVM", "Model" to "FRITZ!Box"), beaconFacts(VENDOR, wps))
  }

  @Test
  fun survivesAFieldThatIsCutShort() {
    val wps = byteArrayOf(0, 0x50, 0xf2.toByte(), 4) + field(0x21, "AVM").dropLast(1)
    assertEquals(mapOf("WPS" to "On"), beaconFacts(VENDOR, wps))
  }

  @Test
  fun readsCiscoName() {
    val cisco = ByteArray(10) + "lobby-ap".toByteArray() + ByteArray(12)
    assertEquals(mapOf("AP name" to "lobby-ap"), beaconFacts(CISCO, cisco))
  }

  @Test
  fun ignoresOtherVendors() {
    assertEquals(emptyMap(), beaconFacts(VENDOR, byteArrayOf(0, 0x50, 0xf2.toByte(), 2, 1)))
  }

  private fun field(type: Int, value: String): ByteArray {
    return byteArrayOf(0x10, type.toByte(), 0, value.length.toByte()) + value.toByteArray()
  }
}
