package nl.valdetect

const val QUIET_HZ = 1_415_000_000  // Kept free for radio telescopes, so all there is to hear is our own noise
const val GPS_HZ = 1_575_420_000
const val GPS_DROWNED = 10          // dB above that noise, where the satellites themselves stay far below it
const val ALARMS_DROWNED = 20       // More, as these bands have some noise of their own
const val STEADY_ENOUGH = 20        // dB above the empty air beside it
val ALARM_BANDS = listOf(433_770_000..434_070_000, 868_000_000..869_250_000)

// Something that drowns out the rest. Alarm sensors and remotes only send for a moment, so whatever never stops is out of place.
class Jammers(override val group: String) : Detector {
  private var quiet: Int? = null

  override fun detect(capture: Capture): List<Sighting> {
    val spectrum = spectrumOf(capture.wave, BLOCK)
    val strips = (-4..4).map { spectrum.powerAt(it * 200_000.0, 200_000.0) }
    val air = capture.level(strips.sorted()[4])  // The one in the middle, as an ordinary signal only fills one or two
    if (capture.hz == QUIET_HZ) quiet = air
    val above = air - (quiet ?: air)
    val isDrowned = above >= if (capture.hz == GPS_HZ) GPS_DROWNED else ALARMS_DROWNED
    if (isDrowned) return listOf(sighting(capture.hz, "The whole band", air, above))
    val band = ALARM_BANDS.find { capture.hz in it } ?: return emptyList()
    val (hz, power) = band.step(50_000).associateWith { steadyPower(it, capture) }.maxBy { it.value }
    val louder = decibels(power * spectrum.binHz / (spectrum.floor * 100_000))
    return if (louder < STEADY_ENOUGH) emptyList() else listOf(sighting(hz, "One channel", capture.level(power), louder))
  }

  // What is left of a channel in its quietest moments.
  private fun steadyPower(hz: Int, capture: Capture) = capture.powersAt(hz, 100_000.0).sorted().let { it[it.size / 20] }

  private fun sighting(hz: Int, covers: String, level: Int, above: Int) = Sighting("$hz", "Possible jammer", level, mapOf(
    "Blocks" to if (hz == GPS_HZ) "GPS and Galileo" else "Alarm sensors and remotes",
    "Frequency" to megahertz(hz),
    "Covers" to covers,
    "Above empty air" to "$above dB"))
}
