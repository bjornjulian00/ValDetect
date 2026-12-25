package nl.valdetect

import kotlin.test.*

// multimon-ng reads the same numbers from these.
class PagersTest {
  private val text = "7cd215d84b5a1a25a14f0c8ddd93b316f4cd966ab96efb5b9825fb57ed3f3a44c74dd8b3974f5f63ed8006577a89c1977a89c1977a89c1977a89c197" +
    "082904707a89c197"
  private val flex = "55555555870ca6c6aaaa78f3aaaa434bff70aaaaaaaaaa3c7c39fddaf898ded4ffff24a8f497ffda97fcf4f0d442e878d789086dd0d6aaf754adfd0e00257e" +
    "eafff7ee006309fbc2fb94204371bb1b5d7ce532a115c4a2"

  private fun sent(hex: String, speed: Int): Wave {
    return transmitFm(hold(bits(hex).map { if (it == '1') -4_500.0 else 4_500.0 }, 40, FloatArray(9) { 1f / 9 }), 40.0 * speed)
  }

  private fun factsAt(hz: Int, wave: Wave, stop: Int): List<Any> {
    val air = Air(stop, TWO_WAY_RATE, 1.0)
    air.add(wave, hz, -35.0, 0.1)
    val capture = air.capture()
    val found = SDR.stops.first { it.hz == stop }.detectors.flatMap { it.detect(capture) }.single()
    return listOf(found.name, found.facts)
  }

  @Test
  fun tellsWhoIsCalledAndWhetherItIsSecret() {
    assertEquals(listOf("P2000", mapOf("Protocol" to "FLEX, 1600 bit/s", "Frequency" to "169.65 MHz", "Called" to "0120901", "Encryption" to "None")),
      factsAt(169_650_000, sent(flex, 1_600), 169_600_000))
    assertEquals(listOf("Pager network", mapOf("Protocol" to "POCSAG, 1200 bit/s", "Frequency" to "466.075 MHz", "Called" to "1234560, 0133703", "Encryption" to "None")),
      factsAt(466_075_000, sent("aa".repeat(20) + text, 1_200), 467_000_000))
    val withoutText = text.take(16) + "7a89c197".repeat(3)
    assertEquals(mapOf("Protocol" to "POCSAG, 2400 bit/s", "Frequency" to "169.625 MHz", "Called" to "1234560"),
      factsAt(169_625_000, sent(withoutText, 2_400), 169_600_000)[1])
  }
}
