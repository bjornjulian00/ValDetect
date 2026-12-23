package detector

import kotlin.math.*

// Remotes, alarm sensors, thermometers and tyre sensors: short bursts on the free bands at 433 and 868 MHz. Formats.kt knows
// what they send. What it does not know is told apart by the shape of its signal.

const val BURST_RATE = 250_000
const val BURST_WIDTH = 220_000.0  // Wide enough for both tones of any FSK sensor
const val BURST_STEP = 50_000
const val BURST_BLOCK = 1_024      // Half a millisecond
const val BURST_LOUD = 15.0        // Times louder than the quiet
const val BURST_GAP = 40           // Blocks of quiet that end a burst
const val BURST_SHORTEST = 6       // Blocks
const val BURST_MARGIN = 3         // Blocks, as a message can end in silence
const val GHOST = 10.0             // Times weaker than the signal it comes from
const val CLIMB_SAMPLES = 50       // A fifth of a millisecond
const val CLIMB_HZ = 1_500
val PULSE_MICROS = 100..3_000      // Shorter is noise or speech, longer is a bare carrier

private class Burst(val hz: Int, val start: Int, val end: Int, val power: Double) {
  fun overlaps(other: Burst) = start < other.end && other.start < end
  fun isBeside(other: Burst) = overlaps(other) && abs(hz - other.hz) <= 4 * BURST_STEP
}

private data class Shape(val hz: Int, val isSwitching: Boolean, val micros: Int)

private class Message(val signal: Signal, val format: Format, val found: Found) {
  val key = "${format.name} ${found.key}"
}

class Remotes(override val group: String, private val bands: List<IntRange>, private val leaveOut: List<IntRange>) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val band = bands.find { capture.hz in it } ?: return emptyList()
    val blocks = List(capture.wave.size / BURST_BLOCK) { spectrumOf(capture.wave.part(it * BURST_BLOCK, (it + 1) * BURST_BLOCK), BURST_BLOCK) }
    val bursts = (band step BURST_STEP).flatMap { hz -> burstsIn(blocks.map { it.powerAt(capture.offsetOf(hz), 2.0 * BURST_STEP) }, hz) }
    val loudest = bursts.filter { burst ->
      // A signal too strong for the dongle also turns up weaker in other places, at the same moment
      bursts.none { it.isBeside(burst) && it.power > burst.power || it.overlaps(burst) && it.power > GHOST * burst.power }
    }
    val signals = loudest.map { burst -> signalOf(burst, bursts.filter { it.isBeside(burst) }, capture) }
    val messages = signals.flatMap { messagesIn(it) }.groupBy { it.key }.values.filter { it.size >= it[0].format.times }
    val known = messages.flatten().map { it.signal }.toSet()
    val shapes = (signals - known).groupBy { shapeOf(it) } - known.map { shapeOf(it) }.toSet()
    return messages.map { sightingFrom(it.last()) } + shapes.mapNotNull { (shape, same) -> shape?.let { sightingFrom(it, same) } }
  }

  private fun burstsIn(powers: List<Double>, hz: Int): List<Burst> {
    val loud = powers.sorted()[powers.size / 4] * BURST_LOUD
    val runs = ArrayList<IntRange>()
    for (block in powers.indices.filter { powers[it] > loud }) {
      val isSame = runs.isNotEmpty() && block - runs.last().last <= BURST_GAP
      runs.add(if (isSame) runs.removeLast().first..block else block..block)
    }
    return runs.filter { it.last - it.first >= BURST_SHORTEST }.map { run -> Burst(hz, run.first, run.last + 1, run.maxOf { powers[it] }) }
  }

  private fun signalOf(burst: Burst, parts: List<Burst>, capture: Capture): Signal {
    val middle = (parts.sumOf { it.hz * it.power } / parts.sumOf { it.power }).toInt()
    val from = maxOf(0, parts.minOf { it.start } - BURST_MARGIN) * BURST_BLOCK
    val until = minOf(capture.wave.size, (parts.maxOf { it.end } + BURST_MARGIN) * BURST_BLOCK)
    val shrink = (capture.wave.rate / BURST_RATE).toInt()
    return Signal(channel(capture.wave.part(from, until), capture.offsetOf(middle), BURST_WIDTH, shrink), middle, capture.level(burst.power))
  }

  private fun messagesIn(signal: Signal): List<Message> {
    for ((writing, formats) in FORMATS) {
      val read = writing.readerFor(signal)
      for (format in formats) format.foundBy(read).ifEmpty { null }?.let { found -> return found.map { Message(signal, format, it) } }
    }
    return emptyList()
  }

  private fun shapeOf(signal: Signal): Shape? {
    if (leaveOut.any { signal.hz in it } || isLora(signal)) return null
    val micros = (signal.shortest / 100).roundToInt() * 100
    return if (micros in PULSE_MICROS) Shape((signal.hz / 20_000.0).roundToInt() * 20_000, signal.isSwitching, micros) else null
  }

  // LoRa climbs steadily through its channel, where the rest hops between two places or stays in one.
  private fun isLora(signal: Signal): Boolean {
    val places = 0 until signal.pitch.size - CLIMB_SAMPLES
    return places.count { signal.pitch[it + CLIMB_SAMPLES] - signal.pitch[it] > CLIMB_HZ } > 0.55 * signal.pitch.size
  }

  private fun sightingFrom(message: Message): Sighting {
    val facts = message.found.facts + mapOf("Frequency" to megahertz(message.signal.hz), "Modulation" to message.signal.modulation)
    return Sighting(message.key, message.format.name, message.found.where, message.signal.level, facts)
  }

  private fun sightingFrom(shape: Shape, signals: List<Signal>): Sighting {
    val first = signals.first()
    return Sighting(shape.toString(), if (shape.isSwitching) "Remote or sensor" else "Sensor", megahertz(shape.hz), first.level, mapOf(
      "Modulation" to first.modulation,
      "Shortest pulse" to "${shape.micros} µs",
      "Identified by" to "Signal shape only",
      "Bursts" to "${signals.size} in a row"))
  }
}

// How long a signal is on and then off, in microseconds.
class Pulse(val on: Double, val off: Double) {
  val length = on + off
}

fun Double.isNear(other: Double) = abs(this - other) < 0.25 * other

// One burst moved to the middle: how strong it is and how high it sounds, moment by moment.
class Signal(wave: Wave, middle: Int, val level: Int) {
  val rate = wave.rate
  val strength = averaged(strengthOf(wave), 5)
  private val half = strength.sorted()[strength.size * 9 / 10] / 2
  private val sound = averaged(frequencyOf(wave), 5)
  private val loud = sound.filterIndexed { n, _ -> strength[n] > half }.sorted()
  private val low = loud[loud.size / 10]
  private val high = loud[loud.size * 9 / 10]
  val hz = middle + ((low + high) / 2).toInt()
  val pitch = FloatArray(sound.size) { if (strength[it] > half) sound[it] else (low + high) / 2 }

  // The pause after the last pulse counts as endless
  val pulses = (changesIn(strength, half).dropWhile { strength[it] <= half } + Int.MAX_VALUE).windowed(3, 2) { (on, off, next) ->
    Pulse(microsBetween(on, off), microsBetween(off, next))
  }
  val isSwitching = pulses.size > 5 && strength.count { it < half } > strength.size / 10
  val modulation = if (isSwitching) "On-off keying (OOK)" else "Frequency shift (FSK)"

  // Of all the stretches above or below the middle, the length that a tenth of them are shorter than
  val shortest: Double by lazy {
    val changes = listOf(0) + if (isSwitching) changesIn(strength, half) else changesIn(pitch, (low + high) / 2)
    val runs = changes.zipWithNext { one, next -> next - one }.filter { it > 4 }.sorted()
    microsBetween(0, runs.getOrElse(runs.size / 10) { sound.size })
  }

  private fun changesIn(samples: FloatArray, middle: Float) = (1 until samples.size).filter { samples[it] > middle != samples[it - 1] > middle }

  private fun microsBetween(one: Int, other: Int) = (other - one) * 1e6 / rate
}

// A way to write bits. It goes through a signal once, and can then give every message of a certain number of bits.
interface Writing {
  fun readerFor(signal: Signal): (Int) -> List<IntArray>
}

// Some send every bit in two halves: ones that differ (Manchester), or with a change before every bit and one halfway each zero.
enum class Halves(val count: Int) {
  NONE(1), MANCHESTER(2), DIFFERENTIAL(2);

  fun bitsFrom(steps: IntArray, before: Int): IntArray? {
    if (this == NONE) return steps
    val pairs = steps.toList().chunked(2)
    val ends = listOf(before) + pairs.map { it[1] }
    if (this == MANCHESTER) return if (pairs.any { it[0] == it[1] }) null else IntArray(pairs.size) { pairs[it][0] }
    return if (pairs.indices.any { pairs[it][0] == ends[it] }) null else IntArray(pairs.size) { if (pairs[it][0] == pairs[it][1]) 1 else 0 }
  }
}

// Steps that all take equally long, after a known opening.
class Clocked(private val micros: Double, private val opening: String, private val halves: Halves = Halves.NONE,
  private val isSwitching: Boolean = false) : Writing {
  override fun readerFor(signal: Signal): (Int) -> List<IntArray> {
    val samples = if (isSwitching) signal.strength else signal.pitch
    val spacing = micros * signal.rate / 1e6
    val length = (opening.length * spacing).toInt()
    val reach = spacing.toInt()
    val match = FloatArray(maxOf(0, samples.size - length)) { abs(likeness(samples, it, spacing, opening)).toFloat() }
    val starts = match.indices.filter { match[it] > SURE_ENOUGH && match[it] == match.slice(maxOf(0, it - reach)..minOf(match.size - 1, it + reach)).max() }
    return { count ->
      starts.mapNotNull { bitsAfter(samples, it, spacing, opening, count * halves.count) }.mapNotNull { halves.bitsFrom(it, opening.last() - '0') }
    }
  }
}

// Bits that all take equally long: a short pulse with a long pause for 1, or the other way round for 0. The pause comes after the
// pulse or before it. After the last bit it can be longer.
class Widths(private val pauseFirst: Boolean = false) : Writing {
  override fun readerFor(signal: Signal): (Int) -> List<IntArray> {
    val pulses = if (pauseFirst) signal.pulses.zipWithNext { one, next -> Pulse(next.on, one.off) } else signal.pulses
    val rows = ArrayList<ArrayList<Pulse>>()
    for (pulse in pulses) {
      val row = rows.lastOrNull()
      val length = row?.first()?.length ?: 0.0
      val isNext = row != null && row.last().length.isNear(length) && (pulse.length.isNear(length) || !pauseFirst && pulse.length > length)
      if (isNext) row.add(pulse) else rows.add(arrayListOf(pulse))
    }
    return { count -> rows.filter { it.size == count }.mapNotNull { bitsOf(it) } }
  }

  private fun bitsOf(row: List<Pulse>): IntArray? {
    val shares = row.map { it.on / row[0].length }
    return if (shares.any { it in 0.42..0.58 }) null else IntArray(row.size) { if (shares[it] < 0.5) 1 else 0 }
  }
}

// Pulses that are all the same, with a short pause for 0 and a long one for 1. Lengths are in microseconds.
class Pauses(private val short: Double, private val long: Double, private val halves: Halves = Halves.NONE) : Writing {
  override fun readerFor(signal: Signal): (Int) -> List<IntArray> {
    val rows = arrayListOf(ArrayList<Int>())
    for (pulse in signal.pulses) {
      if (pulse.off.isNear(short)) rows.last().add(0)
      else if (pulse.off.isNear(long)) rows.last().add(1)
      else rows.add(ArrayList())
    }
    return { count -> rows.filter { it.size == count * halves.count }.mapNotNull { halves.bitsFrom(it.toIntArray(), 0) } }
  }
}
