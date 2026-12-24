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
  fun saysWhetherOthersCanReadAlong() {
    val wanted = mapOf("None" to Tone.ALERT, "None, but signed" to Tone.SAFE, "Crypto1 (broken)" to Tone.ALERT, "S0" to Tone.WEAK, "AES" to Tone.SAFE)
    for ((encryption, tone) in wanted) assertEquals(tone, marks("Encryption" to encryption).single().second, encryption)
  }

  @Test
  fun coloursACardByItsLoudestMark() {
    assertEquals(Tone.WEAK, Card("Office", marksOf(mapOf("Channel" to "36", "Security" to "WPA2"))).tone)
    assertEquals(Tone.PLAIN, Card("Office", emptyList()).tone)
  }
}
