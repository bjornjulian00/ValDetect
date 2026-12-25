package nl.valdetect

import kotlin.test.*

class GlanceTest {
  private fun marks(vararg facts: Pair<String, String>) = marksOf(mapOf(*facts)).map { it.text to it.tone }

  @Test
  fun putsTheLoudestFirst() {
    val wanted = listOf("Not encrypted" to Tone.ALERT, "WPA2" to Tone.WEAK, "WPS" to Tone.SIDE_DOOR, "Ch 6" to Tone.PLAIN, "1 client" to Tone.PLAIN)
    assertEquals(wanted, marks("Channel" to "6", "Clients" to "1", "WPS" to "On", "Country" to "NL", "Battery" to "Full", "Security" to "WPA2",
      "Encryption" to "None"))
  }

  @Test
  fun leavesTheRestToTheDetails() {
    val facts = mapOf("BSSID" to "00:11:22:33:44:55", "Maker" to "Netgear", "Model" to "R7000", "Standard" to "Wi-Fi 6",
      "Channel width" to "80 MHz", "Frequency" to "868.3 MHz", "Address type" to "Permanent", "Connectable" to "Yes")
    assertEquals(emptyList(), marksOf(facts))
    assertEquals(listOf("In use", "21.5 °C"), marksOf(facts + mapOf("Activity" to "In use", "Temperature" to "21.5 °C")).map { it.text })
  }

  @Test
  fun saysWhetherOthersCanReadAlong() {
    val wanted = mapOf("None" to Tone.ALERT, "None, but signed" to Tone.SAFE, "Crypto1 (broken)" to Tone.ALERT, "S0" to Tone.WEAK, "AES" to Tone.SAFE)
    for ((encryption, tone) in wanted) assertEquals(tone, marks("Encryption" to encryption).single().second, encryption)
  }
}
