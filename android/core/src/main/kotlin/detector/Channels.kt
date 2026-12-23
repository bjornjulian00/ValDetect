package detector

import kotlin.math.abs
import kotlin.math.sqrt

const val LOUD_ENOUGH = 10  // dB above empty air
const val CARRIER_BINS = 1024

class Channel(val hz: Int, val name: String)

fun channelsFrom(first: Int, last: Int, step: Int, name: (Int) -> String): List<Channel> {
  return (first..last step step).map { Channel(it, name(it)) }
}

fun megahertz(hz: Int): String {
  return "%.4f".format(java.util.Locale.ROOT, hz / 1e6).dropLastWhile { it == '0' }.removeSuffix(".") + " MHz"
}

// A loud signal spills into the channels beside it, so only the loudest of any three neighbours counts.
fun activeChannels(spectrum: Spectrum, capture: Capture, channels: List<Channel>, width: Double): List<Channel> {
  val edge = capture.wave.rate * 0.45
  val inRange = channels.filter { abs(capture.offsetOf(it.hz)) < edge }
  val powers = inRange.map { spectrum.powerAt(capture.offsetOf(it.hz), width) }
  val active = ArrayList<Channel>()
  for (n in inRange.indices) {
    if (n > 0 && powers[n - 1] > powers[n]) continue
    if (n < powers.size - 1 && powers[n + 1] > powers[n]) continue
    if (spectrum.aboveFloor(capture.offsetOf(inRange[n].hz), width) < LOUD_ENOUGH) continue
    active.add(inRange[n])
  }
  return active
}

// How much of a channel's power is one steady tone, from 0 to 1. AM always keeps most of its power there, and a tone with
// nothing else is usually a whistle from the dongle or a charger.
fun carrierShare(wave: Wave, width: Double): Double {
  val spectrum = spectrumOf(wave, CARRIER_BINS)
  val total = spectrum.powerAt(0.0, width) - spectrum.floor * width / spectrum.binHz
  val bins = (width / 2 / spectrum.binHz).toInt()
  return (-bins..bins).maxOf { spectrum.powerAt(it * spectrum.binHz, 3 * spectrum.binHz) } / total
}

// How much the strength swings around its average, where the signal is loudest.
fun swingOf(wave: Wave): Double {
  val strength = strengthOf(wave)
  val block = minOf(strength.size, (wave.rate / 20).toInt())
  val loudest = (0..strength.size - block step block).maxBy { start -> (start until start + block).sumOf { strength[it].toDouble() } }
  return spreadOf(strength.copyOfRange(loudest, loudest + block))
}

// The usual distance from the average, as a share of the average.
fun spreadOf(samples: FloatArray): Double {
  val average = samples.average()
  return sqrt(samples.sumOf { (it - average) * (it - average) } / samples.size) / average
}
