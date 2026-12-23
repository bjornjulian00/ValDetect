package detector

import kotlin.math.abs

// Doorbells, car keys, weather stations and the rest: short bursts with no name in them. They are told apart by where
// they send, how they send, and how short their shortest pulse is.

const val BURST_RATE = 250_000
const val BURST_WIDTH = 220_000.0  // Wide enough for both tones of any FSK sensor
const val BURST_STEP = 50_000
const val BURST_BLOCK = 128        // Half a millisecond
const val BURST_LOUD = 15.0        // Times louder than the quiet
const val BURST_GAP = 40           // Blocks of quiet that end a burst
const val GHOST = 10.0             // Times weaker than the signal it comes from
const val BURST_SHORTEST = 6       // Blocks
val PULSE_MICROS = 100..3_000      // Shorter is noise or speech, longer is a bare carrier
const val CLIMB_SAMPLES = 50       // A fifth of a millisecond
const val CLIMB_HZ = 1_500

class Bursts(override val group: String, private val bands: List<IntRange>, private val leaveOut: List<IntRange>) : Detector {
  private class Burst(val hz: Int, val start: Int, val end: Int, val power: Double)

  override fun detect(capture: Capture): List<Sighting> {
    val band = bands.first { capture.hz in it }
    val bursts = (band step BURST_STEP).flatMap { burstsAt(it, capture) }
    val loudest = bursts.filter { burst -> bursts.none { overlaps(it, burst) && it.power > burst.power || isGhost(burst, it) } }
    return loudest.mapNotNull { burst -> describe(burst, middleOf(bursts.filter { overlaps(it, burst) }), capture) }.groupBy { it.key }.map { (_, same) ->
      same.first().also { it.facts["Bursts"] = "${same.size} in a row" }
    }
  }

  private fun overlaps(one: Burst, other: Burst): Boolean {
    return one.start < other.end && other.start < one.end && abs(one.hz - other.hz) <= 4 * BURST_STEP
  }

  // A signal too strong for the dongle also turns up weaker in other places, at the same moment.
  private fun isGhost(burst: Burst, other: Burst): Boolean {
    return burst.start < other.end && other.start < burst.end && other.power > GHOST * burst.power
  }

  private fun middleOf(parts: List<Burst>): Int {
    return (parts.sumOf { it.hz * it.power } / parts.sumOf { it.power }).toInt()
  }

  private fun burstsAt(hz: Int, capture: Capture): List<Burst> {
    val wave = channel(capture.wave, capture.offsetOf(hz), 2.0 * BURST_STEP, (capture.wave.rate / BURST_RATE).toInt())
    val powers = FloatArray(wave.size / BURST_BLOCK) { block ->
      var sum = 0f
      for (n in block * BURST_BLOCK until (block + 1) * BURST_BLOCK) sum = sum + wave.i[n] * wave.i[n] + wave.q[n] * wave.q[n]
      sum / BURST_BLOCK
    }
    val loud = powers.sorted()[powers.size / 4] * BURST_LOUD
    val found = ArrayList<Burst>()
    var start = -1
    var last = -1
    for (block in 0..powers.size) {
      if (block < powers.size && powers[block] > loud) {
        if (start < 0) start = block
        last = block
      }
      if (start < 0 || block < powers.size && block - last < BURST_GAP) continue
      val power = (start..last).maxOf { powers[it] }.toDouble()
      if (last - start >= BURST_SHORTEST) found.add(Burst(hz, start, last + 1, power))
      start = -1
    }
    return found
  }

  private fun describe(burst: Burst, middle: Int, capture: Capture): Sighting? {
    val shrink = (capture.wave.rate / BURST_RATE).toInt()
    val range = burst.start * BURST_BLOCK * shrink until burst.end * BURST_BLOCK * shrink
    val part = Wave(capture.wave.i.sliceArray(range), capture.wave.q.sliceArray(range), capture.wave.rate)
    val wave = channel(part, capture.offsetOf(middle), BURST_WIDTH, shrink)
    val strength = smooth(strengthOf(wave), FloatArray(5) { 1 / 5f })
    val half = strength.sorted()[strength.size * 9 / 10] / 2
    val sound = smooth(frequencyOf(wave), FloatArray(5) { 1 / 5f })
    val loud = sound.filterIndexed { n, _ -> strength[n] > half }.sorted()
    if (loud.size < 100) return null
    val low = loud[loud.size / 10]
    val high = loud[loud.size * 9 / 10]
    val hz = middle + ((low + high) / 2).toInt()
    if (leaveOut.any { hz in it } || isLora(sound)) return null

    val switches = strength.count { it < half } > strength.size / 10
    val pulse = if (switches) shortestRun(strength, half) else shortestRun(sound, (low + high) / 2)
    val rounded = Math.round(hz / 20_000.0).toInt() * 20_000
    val name = if (switches) "Remote or sensor" else "Sensor"
    val micros = (Math.round(pulse * 1e6 / wave.rate / 100) * 100).toInt()
    if (micros !in PULSE_MICROS) return null
    val sighting = Sighting("$rounded $switches $micros", name, megahertz(rounded), capture.level(burst.power))
    sighting.facts["Sends by"] = if (switches) "Switching on and off (OOK)" else "Shifting frequency (FSK)"
    sighting.facts["Shortest pulse"] = "$micros µs"
    sighting.facts["Known by"] = "The shape of its signal only"
    sighting.facts["Lasts"] = "${Math.round(wave.size * 1000 / wave.rate)} ms"
    return sighting
  }

  // LoRa climbs steadily through its channel, where the rest hops between two places or stays in one.
  private fun isLora(sound: FloatArray): Boolean {
    val rises = (0 until sound.size - CLIMB_SAMPLES).count { sound[it + CLIMB_SAMPLES] - sound[it] > CLIMB_HZ }
    return rises > 0.55 * sound.size
  }

  // Of all the stretches above or below a level, the length that a tenth of them are shorter than.
  private fun shortestRun(samples: FloatArray, middle: Float): Int {
    val runs = ArrayList<Int>()
    var run = 0
    for (n in 1 until samples.size) {
      run = run + 1
      if (samples[n] > middle == samples[n - 1] > middle) continue
      if (run > 4) runs.add(run)
      run = 0
    }
    if (runs.isEmpty()) return samples.size
    return runs.sorted()[runs.size / 10]
  }
}
