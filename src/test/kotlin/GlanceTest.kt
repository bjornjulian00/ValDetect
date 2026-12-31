package nl.valdetect

import kotlin.test.*

class GlanceTest {
  private fun marks(vararg facts: Pair<String, String>) = marksOf(mapOf(*facts)).map { it.text to it.tone }

  private fun lineOf(name: String, vararg facts: Pair<String, String>): String {
    return lineOf(Device("1", "Audio", Sighting("1", name, -50, mapOf(*facts)), null, null))
  }

  @Test
  fun putsTheLoudestFirst() {
    val wanted = listOf("Not encrypted" to Tone.ALERT, "Pairing" to Tone.WEAK, "In use" to Tone.PLAIN, "Button 2" to Tone.PLAIN)
    assertEquals(wanted, marks("Activity" to "In use", "Button" to "2", "Battery" to "Full", "Pairing mode" to "On", "Encryption" to "None"))
  }

  @Test
  fun leavesTheRestToThePage() {
    val facts = mapOf("Address" to "00:11:22:33:44:55", "Address type" to "Permanent", "Connectable" to "Yes", "Maker" to "Sony",
      "Pairing mode" to "Off", "Case" to "Closed", "Frequency" to "868.3 MHz")
    assertEquals(emptyList(), marksOf(facts))
    assertEquals(listOf("11000 ft", "21.5 °C"), marksOf(facts + mapOf("Altitude" to "11000 ft (3353 m)", "Temperature" to "21.5 °C")).map { it.text })
  }

  @Test
  fun saysWhetherOthersCanReadAlong() {
    val wanted = mapOf("None" to Tone.ALERT, "None, but signed" to Tone.SAFE, "S0" to Tone.WEAK, "E0, 128 bits" to Tone.WEAK, "AES, 56 bits" to Tone.WEAK, "AES, 128 bits" to Tone.SAFE, "AES" to Tone.SAFE)
    for ((encryption, tone) in wanted) assertEquals(tone, marks("Encryption" to encryption).single().second, encryption)
  }

  @Test
  fun saysNothingTwice() {
    assertEquals("Audio · Sony WH-1000XM5 · LE", lineOf("Mine", "Maker" to "Sony", "Recognized as" to "Sony WH-1000XM5", "Type" to "LE"))
    assertEquals("Audio", lineOf("446.1 MHz", "Frequency" to "446.1 MHz", "Type" to "Audio"))
  }

  @Test
  fun givesAdviceOnWhatStandsOut() {
    assertEquals(emptyList(), adviceOn(mapOf("Pairing mode" to "Off", "Owner" to "Nearby", "Offers" to "Battery level")))
    assertEquals(2, adviceOn(mapOf("Pairing mode" to "On", "Offers" to "Matter setup, Mesh setup")).size)
    assertEquals(listOf("Not set up" to Tone.WEAK), marks("Offers" to "Matter setup"))
    for (warning in listOf("Can copy badges", "Used in skimmers", "Can film")) assertEquals(1, adviceOn(mapOf("Watch out" to warning)).size)
    assertEquals(1, adviceOn(AFFECTED).size)
    assertEquals(3, adviceOn(mapOf("Pairing" to "Works without a code", "Pairing method" to "Legacy", "Services" to "Serial port")).size)
    assertEquals(0, adviceOn(mapOf("Encryption" to "None", "Services" to "Matter setup")).size)
  }
}
