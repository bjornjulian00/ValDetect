package detector

import kotlin.test.*

class GlanceTest {
  private fun device(name: String, vararg facts: Pair<String, String>) = Device(name, "Group", Sighting(name, name, "", -50, mapOf(*facts)), null, null)

  private fun marks(vararg facts: Pair<String, String>) = marksOf(device("Device", *facts)).map { it.text to it.tone }

  @Test
  fun putsTheLoudestFirst() {
    val wanted = listOf("Open" to Tone.ALERT, "WPS" to Tone.WEAK, "Wi-Fi 6" to Tone.PLAIN, "1 client" to Tone.PLAIN)
    assertEquals(wanted, marks("Standard" to "Wi-Fi 6", "WPS" to "On", "Clients" to "1", "Country" to "NL", "Security" to "Open"))
  }

  @Test
  fun givesEachKindOfWifiSecurityItsColour() {
    val wanted = mapOf("Open" to Tone.ALERT, "WEP" to Tone.ALERT, "WPA" to Tone.ALERT, "WPA2" to Tone.WEAK, "WPA2/3" to Tone.WEAK, "OWE" to Tone.WEAK,
      "WPA3" to Tone.SAFE, "WPA2-E" to Tone.COMPANY, "WPA3-E" to Tone.COMPANY, "Unknown security" to Tone.PLAIN)
    for ((security, tone) in wanted) assertEquals(listOf(security to tone), marks("Security" to security))
  }

  @Test
  fun saysWhetherOthersCanReadAlong() {
    val wanted = mapOf(
      "None" to ("Not encrypted" to Tone.ALERT),
      "None, but signed" to ("Signed" to Tone.SAFE),
      "Crypto1 (broken)" to ("Broken encryption" to Tone.ALERT),
      "S0" to ("Old encryption" to Tone.WEAK),
      "AES" to ("Encrypted" to Tone.SAFE))
    for ((encryption, mark) in wanted) assertEquals(listOf(mark), marks("Encryption" to encryption))
  }

  @Test
  fun leavesOutWhatIsFine() {
    assertEquals(emptyList(), marks("Battery" to "Full", "Pairing mode" to "Off", "Case" to "Closed", "Nearby sharing" to "Own devices"))
    assertEquals(listOf("Battery low" to Tone.PLAIN), marks("Battery" to "Critical"))
  }

  @Test
  fun findsTheChannel() {
    assertEquals("36", channelOf(device("AP-Lobby", "Channel" to "36")))
    assertEquals("16", channelOf(device("Channel 16 shore")))
    assertEquals("", channelOf(device("KLM1023")))
  }

  @Test
  fun sumsUpAGroup() {
    assertEquals("Ch 36, 5", summaryOf(listOf(device("A", "Channel" to "36"), device("B", "Channel" to "5"), device("C", "Channel" to "36"))))
    assertEquals("KLM1023, RYR4KP", summaryOf(listOf(device("KLM1023"), device("RYR4KP"), device("KLM1023"))))
    assertEquals("", summaryOf(listOf(device("Group"), device("Group"))))
  }
}
